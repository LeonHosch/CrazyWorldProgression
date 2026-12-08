package ekuzo.crazyworldprogression.dialog;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.CwpPayloads;
import ekuzo.crazyworldprogression.config.CwpModule;
import ekuzo.crazyworldprogression.config.DefinitionFolder;
import ekuzo.crazyworldprogression.mobforge.MobForge;
import ekuzo.crazyworldprogression.mobforge.script.MobScript;
import ekuzo.crazyworldprogression.mobforge.script.ScriptCommands;
import ekuzo.crazyworldprogression.mobforge.script.ScriptHost;
import ekuzo.crazyworldprogression.mobforge.script.ScriptNatives;
import ekuzo.crazyworldprogression.npc.NpcDefinition;
import ekuzo.crazyworldprogression.npc.NpcEntity;
import ekuzo.crazyworldprogression.npc.Npcs;
import ekuzo.crazyworldprogression.quest.QuestDefinition;
import ekuzo.crazyworldprogression.quest.QuestService;
import ekuzo.crazyworldprogression.requirements.PlayerFacts;
import ekuzo.crazyworldprogression.script.lang.Builtin;
import ekuzo.crazyworldprogression.script.lang.ScriptError;
import ekuzo.crazyworldprogression.script.lang.Values;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.BlockPos;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.Entity;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Function;

/**
 * NPC dialogs on the server: right-clicking an NPC whose definition names a dialog opens it (entry rules pick the
 * start node, then talk steps for the NPC that complete on open move on), the player sees the node's text and only the
 * options whose {@code if} holds, and a chosen option is checked again before its {@code do}, {@code call} and
 * {@code run_script} run. The window closes when the player walks away or the NPC is gone or downed.
 */
public final class DialogService {
    public static final DefinitionFolder<DialogDefinition> DEFINITIONS = new DefinitionFolder<>("dialog",
            Npcs.configDir().resolve("dialogs"), DialogDefinition::parse, DialogDefinition::id);
    static final double MAX_DISTANCE = 8;

    /**
     * The dialog a player has open: where they are and what they were shown; {@code quests}: the node lists the NPC's
     * quest offers and deliveries (the node the dialog opened with).
     */
    private record Session(String dialog, String node, UUID npc, List<Choice> shown, boolean quests) { }

    /** A shown choice: option {@code option} of the node, or (option -1) accepting a quest or handing in its step. */
    private record Choice(int option, String quest, String step) { }

    private static final Map<UUID, Session> SESSIONS = new ConcurrentHashMap<>();

    private DialogService() { }

    public static void initialize() {
        DialogNetworking.initialize();
        Npcs.onTalk(DialogService::open);
        ServerLifecycleEvents.SERVER_STARTED.register(server -> reload(server));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> SESSIONS.remove(handler.player.getUUID()));
        ServerTickEvents.END_SERVER_TICK.register(DialogService::tick);
    }

    public static int reload(MinecraftServer server) {
        int count = DEFINITIONS.reload();
        if (server != null) for (UUID id : List.copyOf(SESSIONS.keySet())) {
            ServerPlayer player = server.getPlayerList().getPlayer(id);
            if (player != null) close(player);
        }
        return count;
    }

    /** The dialog id an NPC uses, or "". */
    static String dialogOf(NpcEntity npc) {
        NpcDefinition definition = Npcs.DEFINITIONS.get(npc.definitionId());
        return definition == null ? "" : definition.dialog();
    }

    /** The player right-clicked the NPC: opens its dialog, and talk steps for it move on. */
    public static void open(ServerPlayer player, NpcEntity npc) {
        String dialogId = dialogOf(npc);
        DialogDefinition dialog = dialogId.isEmpty() ? null : DEFINITIONS.get(dialogId);
        if (!dialogId.isEmpty() && dialog == null)
            CrazyWorldProgression.LOGGER.warn("NPC {} names dialog {}, but config/cwp/dialogs/{}.yml is not loaded",
                    npc.definitionId(), dialogId, dialogId);
        String start = dialog == null ? null : startNode(player, npc, dialog);
        // Talk steps complete after the entry rules looked at the quest state, so "report back" nodes still show.
        if (!npc.definitionId().isEmpty()) QuestService.talked(player, npc.definitionId());
        if (dialog != null) show(player, npc, dialog, start, true);
        else if (!npc.definitionId().isEmpty()) QuestService.talkWithoutDialog(player, npc.definitionId());
    }

    private static String startNode(ServerPlayer player, NpcEntity npc, DialogDefinition dialog) {
        for (DialogDefinition.Entry entry : dialog.entries()) {
            try {
                if (DialogScript.test(entry.condition(), natives(player, npc, dialog), globals(player, npc)))
                    return entry.node();
            } catch (ScriptError error) {
                report(player, dialog, "entry " + entry.node(), error);
            }
        }
        return dialog.start();
    }

    private static void show(ServerPlayer player, NpcEntity npc, DialogDefinition dialog, String nodeId, boolean quests) {
        DialogDefinition.Node node = dialog.nodes().get(nodeId);
        if (node == null) {
            close(player);
            return;
        }
        List<Choice> shown = new ArrayList<>();
        List<String> texts = new ArrayList<>();
        if (quests && !npc.definitionId().isEmpty()) {
            for (QuestService.Current current : QuestService.deliveries(player, npc.definitionId()))
                if (QuestService.carried(player, current.step()) >= current.step().count()) {
                    shown.add(new Choice(-1, current.quest().id(), current.step().id()));
                    texts.add("[Hand in] " + current.step().count() + "× " + QuestService.itemName(current.step()));
                }
            for (QuestDefinition quest : QuestService.offers(player, npc.definitionId())) {
                shown.add(new Choice(-1, quest.id(), ""));
                texts.add("[Quest] " + quest.title());
            }
        }
        for (int i = 0; i < node.options().size(); i++) {
            DialogDefinition.Option option = node.options().get(i);
            if (available(player, npc, dialog, node, option)) {
                shown.add(new Choice(i, "", ""));
                texts.add(DialogText.fill(option.label(), player.getName().getString(), npcName(npc)));
            }
        }
        SESSIONS.put(player.getUUID(), new Session(dialog.id(), nodeId, npc.getUUID(), List.copyOf(shown), quests));
        String speaker = node.speaker().isEmpty() ? npcName(npc) : node.speaker();
        CwpPayloads.send(player, new DialogNetworking.DialogPayload(speaker,
                DialogText.fill(node.text(), player.getName().getString(), npcName(npc)), texts, false));
    }

    private static boolean available(ServerPlayer player, NpcEntity npc, DialogDefinition dialog, DialogDefinition.Node node,
                                     DialogDefinition.Option option) {
        if (!PlayerFacts.missing(player, option.requirements()).isEmpty()) return false;
        try {
            return DialogScript.test(option.condition(), natives(player, npc, dialog), globals(player, npc));
        } catch (ScriptError error) {
            report(player, dialog, "node " + node.id() + " option \"" + option.text() + "\" if", error);
            return false;
        }
    }

    /** The player picked option {@code index} of the list they were sent (-1: they left). */
    static void choose(ServerPlayer player, int index) {
        Session session = SESSIONS.get(player.getUUID());
        if (session == null) return;
        if (index < 0) {
            SESSIONS.remove(player.getUUID());
            return;
        }
        DialogDefinition dialog = DEFINITIONS.get(session.dialog());
        NpcEntity npc = Npcs.find(player.level().getServer(), session.npc());
        if (dialog == null || npc == null || !inReach(player, npc) || index >= session.shown().size()) {
            close(player);
            return;
        }
        DialogDefinition.Node node = dialog.nodes().get(session.node());
        Choice choice = session.shown().get(index);
        if (choice.option() < 0) {
            // Accepting a quest or handing in a step; then the same node again (with what is offered now).
            try {
                if (choice.step().isEmpty()) QuestService.start(player, choice.quest(), true);
                else QuestService.deliver(player, choice.quest(), choice.step());
            } catch (IllegalArgumentException error) {
                report(player, dialog, "quest " + choice.quest(), error);
            }
            if (SESSIONS.get(player.getUUID()) == session) show(player, npc, dialog, session.node(), true);
            return;
        }
        DialogDefinition.Option option = node == null ? null : node.options().get(choice.option());
        // The option's condition is checked again: the quest state may have changed since the node was sent.
        if (option == null || !available(player, npc, dialog, node, option)) {
            show(player, npc, dialog, session.node(), session.quests());
            return;
        }
        try {
            DialogScript.run(option.action(), natives(player, npc, dialog), globals(player, npc));
            if (!option.call().isEmpty()) callFunction(player, option.call());
            if (!option.runScript().isEmpty()) runScript(player, option.runScript());
        } catch (ScriptError | IllegalArgumentException | IllegalStateException error) {
            report(player, dialog, "node " + node.id() + " option \"" + option.text() + "\"", error);
            close(player);
            return;
        }
        // The action may have opened another dialog (or closed this one); only go on in the same session.
        if (SESSIONS.get(player.getUUID()) != session) return;
        if (option.next().equals(DialogDefinition.END)) close(player);
        else show(player, npc, dialog, option.next(), option.next().equals(session.node()) && session.quests());
    }

    private static void callFunction(ServerPlayer player, String call) {
        if (!CwpModule.MOBFORGE.enabled()) throw new IllegalStateException("call: needs the mobforge part of CWP");
        int dot = call.lastIndexOf('.');
        String scriptId = call.substring(0, dot);
        MobScript script = MobForge.SCRIPTS.get(scriptId)
                .orElseThrow(() -> new IllegalArgumentException("unknown script " + scriptId));
        MobForge.SCRIPT_EXECUTOR.callFunction(script, player.level(), call.substring(dot + 1), player);
    }

    private static void runScript(ServerPlayer player, String scriptId) {
        if (!CwpModule.MOBFORGE.enabled()) throw new IllegalStateException("run_script: needs the mobforge part of CWP");
        MobScript script = MobForge.SCRIPTS.get(scriptId)
                .orElseThrow(() -> new IllegalArgumentException("unknown script " + scriptId));
        MobForge.SCRIPT_EXECUTOR.run(script, player.level(), Map.of("origin", player.position()), null, null);
    }

    public static void close(ServerPlayer player) {
        if (SESSIONS.remove(player.getUUID()) != null) CwpPayloads.send(player, DialogNetworking.DialogPayload.CLOSE);
    }

    private static void tick(MinecraftServer server) {
        if (SESSIONS.isEmpty() || server.getTickCount() % 10 != 0) return;
        for (Map.Entry<UUID, Session> entry : List.copyOf(SESSIONS.entrySet())) {
            ServerPlayer player = server.getPlayerList().getPlayer(entry.getKey());
            if (player == null) {
                SESSIONS.remove(entry.getKey());
                continue;
            }
            NpcEntity npc = Npcs.find(server, entry.getValue().npc());
            if (npc == null || !inReach(player, npc)) close(player);
        }
    }

    private static boolean inReach(ServerPlayer player, NpcEntity npc) {
        return npc.isAlive() && !npc.downed() && npc.level() == player.level()
                && player.distanceToSqr(npc) <= MAX_DISTANCE * MAX_DISTANCE;
    }

    private static String npcName(NpcEntity npc) { return npc.getName().getString(); }

    private static Map<String, Object> globals(ServerPlayer player, NpcEntity npc) {
        return Map.of("player", player.getName().getString(), "npc", npc.definitionId());
    }

    private static void report(ServerPlayer player, DialogDefinition dialog, String where, RuntimeException error) {
        String reason = error instanceof ScriptError script ? "line " + script.line() + ": " + script.reason() : error.getMessage();
        CrazyWorldProgression.LOGGER.warn("Dialog {} ({}): {}", dialog.id(), where, reason);
        if (ekuzo.crazyworldprogression.CwpPermissions.isAdmin(player))
            player.sendSystemMessage(Component.literal("Dialog " + dialog.id() + " (" + where + "): " + reason)
                    .withStyle(ChatFormatting.RED));
    }

    // ---- the script functions of dialog code ----

    /**
     * What dialog code can call: the game functions of Python-style scripts (quest_*, npc_*), acting on the talking
     * player, plus var / set_var (text the player's quest log keeps), tell (a chat line to the player) and log.
     */
    static Function<String, Object> natives(ServerPlayer player, NpcEntity npc, DialogDefinition dialog) {
        ScriptHost host = host(player, npc, dialog);
        return name -> switch (name) {
            case "var" -> new Builtin(name, (run, args) -> {
                args.allowOnly(2, "name", "default");
                String value = QuestService.log(player).vars().get(args.requireString(0, "name"));
                return value == null ? args.get(1, "default") : DialogText.parse(value);
            });
            case "set_var" -> new Builtin(name, (run, args) -> {
                args.allowOnly(2, "name", "value");
                Object value = args.get(1, "value");
                QuestService.setVar(player, args.requireString(0, "name"), value == null ? null : Values.str(value));
                return null;
            });
            case "tell" -> new Builtin(name, (run, args) -> {
                args.allowOnly(1, "text");
                player.sendSystemMessage(Component.literal(DialogText.fill(args.requireString(0, "text"),
                        player.getName().getString(), npcName(npc))));
                return null;
            });
            case "log" -> new Builtin(name, (run, args) -> {
                StringBuilder text = new StringBuilder();
                for (Object value : args.positional()) text.append(text.isEmpty() ? "" : " ").append(Values.str(value));
                CrazyWorldProgression.LOGGER.info("[dialog {}] {}", dialog.id(), text);
                return null;
            });
            default -> {
                if (!ScriptCommands.GAME.contains(name)) yield null;
                yield new Builtin(name, (run, args) -> {
                    ScriptNatives.Native function = ScriptNatives.get(name);
                    if (function == null) throw args.error("is not available (its part of CWP is switched off)");
                    try {
                        return function.call(host, args);
                    } catch (ScriptError error) {
                        throw error;
                    } catch (IllegalArgumentException | IllegalStateException error) {
                        throw args.error(error.getMessage());
                    }
                });
            }
        };
    }

    /**
     * Dialog code acts on the talking player: functions that take players default to them. The tag "npc" stands for
     * the NPC being talked to (npc_set("npc", ...)); other tags find NPCs in the world that carry them.
     */
    private static ScriptHost host(ServerPlayer player, NpcEntity npc, DialogDefinition dialog) {
        return new ScriptHost() {
            @Override public ServerLevel level() { return player.level(); }
            @Override public BlockPos offset() { return BlockPos.ZERO; }
            @Override public String scriptId() { return "dialog:" + dialog.id(); }
            @Override public void tag(String tag, Entity entity) { if (tag != null && !tag.isBlank()) entity.addTag(tag); }
            @Override public List<Entity> tagged(String tag) { return tag.equals("npc") ? List.of(npc) : List.of(); }
            @Override public List<ServerPlayer> players(Object spec) {
                if (spec == null) return List.of(player);
                List<ServerPlayer> players = new ArrayList<>();
                MinecraftServer server = player.level().getServer();
                List<?> names = spec instanceof List<?> list ? list : List.of(spec);
                for (Object value : names) {
                    String text = Values.str(value);
                    ServerPlayer found = server.getPlayerList().getPlayerByName(text);
                    if (found == null) try {
                        found = server.getPlayerList().getPlayer(UUID.fromString(text));
                    } catch (IllegalArgumentException ignored) { }
                    if (found != null && !players.contains(found)) players.add(found);
                }
                return players;
            }
            @Override public ServerPlayer speaker() { return player; }
        };
    }
}
