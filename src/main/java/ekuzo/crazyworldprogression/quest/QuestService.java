package ekuzo.crazyworldprogression.quest;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.config.DefinitionFolder;
import ekuzo.crazyworldprogression.npc.NpcEntity;
import ekuzo.crazyworldprogression.npc.Npcs;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.minecraft.ChatFormatting;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Quests: the definitions in config/cwp/quests, every player's progress (saved on the player, kept on death) and the
 * game events that move it: kills, completed dungeon encounters, talking to NPCs, escorted NPCs arriving, and NPCs
 * dying for real (reset_to). Scripts and dialogs move quests with the quest_ functions ({@link QuestNatives}).
 */
public final class QuestService {
    public static final DefinitionFolder<QuestDefinition> DEFINITIONS = new DefinitionFolder<>("quest",
            Npcs.configDir().resolve("quests"), QuestDefinition::parse, QuestDefinition::id);
    /** Registered when this class loads (CwpContent), so saved progress loads even while the part is off. */
    public static final AttachmentType<QuestLog> LOG = AttachmentRegistry.create(CrazyWorldProgression.id("quests"),
            builder -> builder.persistent(QuestLog.CODEC).copyOnDeath().initializer(() -> QuestLog.EMPTY));

    private QuestService() { }

    public static void initialize() {
        QuestNetworking.initialize();
        if (ekuzo.crazyworldprogression.config.CwpModule.MOBFORGE.enabled()) QuestNatives.register();
        ServerLifecycleEvents.SERVER_STARTED.register(server -> reload(server));
        ServerLivingEntityEvents.AFTER_DEATH.register(QuestService::killed);
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> QuestNetworking.sync(handler.player));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> QuestGuide.forget(handler.player));
        net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % 20 == 0) for (ServerPlayer player : List.copyOf(server.getPlayerList().getPlayers())) reach(player);
        });
        Npcs.onDeath((npc, npcId, tag, level, position) -> npcDied(level.getServer(), npcId));
        Npcs.onArrival(QuestService::npcArrived);
    }

    public static int reload(MinecraftServer server) {
        int count = DEFINITIONS.reload();
        if (server != null) for (ServerPlayer player : server.getPlayerList().getPlayers()) QuestNetworking.sync(player);
        return count;
    }

    public static QuestDefinition definition(String id) {
        QuestDefinition quest = DEFINITIONS.get(id);
        if (quest == null) throw new IllegalArgumentException("unknown quest " + id + " (config/cwp/quests/" + id + ".yml)");
        return quest;
    }

    public static QuestLog log(ServerPlayer player) { return player.getAttachedOrCreate(LOG); }

    static void save(ServerPlayer player, QuestLog log) { player.setAttached(LOG, log); }

    // ---- changes ----

    /** Starts the quest; false (with the reason in chat when {@code tell}) when the player cannot start it now. */
    public static boolean start(ServerPlayer player, String questId, boolean tell) {
        QuestDefinition quest = definition(questId);
        String reason = QuestLogic.cannotStart(log(player), quest);
        if (reason != null) {
            if (tell) player.sendSystemMessage(Component.literal("Cannot start quest: " + reason).withStyle(ChatFormatting.RED));
            return false;
        }
        apply(player, quest, QuestLogic.start(log(player), quest));
        player.sendSystemMessage(Component.literal("Quest started: ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal(quest.title()).withStyle(ChatFormatting.YELLOW)));
        if (!quest.description().isBlank())
            player.sendSystemMessage(Component.literal(quest.description()).withStyle(ChatFormatting.GRAY, ChatFormatting.ITALIC));
        stepMessage(player, quest, quest.steps().getFirst().id());
        return true;
    }

    /** Progress on the step for a player on it; returns whether they were on it. */
    public static boolean progress(ServerPlayer player, String questId, String stepId, int amount) {
        QuestDefinition quest = definition(questId);
        QuestLogic.Change change = QuestLogic.progress(log(player), quest, stepId, amount);
        if (!change.changed()) return false;
        apply(player, quest, change);
        if (change.finished().isEmpty()) {
            QuestLog.Entry entry = change.log().entry(questId);
            QuestDefinition.Step step = quest.step(stepId);
            player.sendOverlayMessage(Component.literal(step.text() + " (" + entry.progress() + "/" + step.count() + ")")
                    .withStyle(ChatFormatting.YELLOW));
        }
        return true;
    }

    public static boolean onStep(ServerPlayer player, String questId, String stepId) {
        return stepId.equals(log(player).step(questId));
    }

    public static void setStep(ServerPlayer player, String questId, String stepId) {
        QuestDefinition quest = definition(questId);
        apply(player, quest, QuestLogic.setStep(log(player), quest, stepId));
        stepMessage(player, quest, stepId);
    }

    /** Completes the quest (with its rewards) whatever step the player is on. */
    public static void complete(ServerPlayer player, String questId) {
        QuestDefinition quest = definition(questId);
        apply(player, quest, QuestLogic.complete(log(player), quest));
    }

    public static boolean fail(ServerPlayer player, String questId) {
        QuestDefinition quest = definition(questId);
        QuestLogic.Change change = QuestLogic.fail(log(player), quest);
        if (!change.changed()) return false;
        apply(player, quest, change);
        player.sendSystemMessage(Component.literal("Quest failed: " + quest.title()).withStyle(ChatFormatting.RED));
        return true;
    }

    /** Forgets the player's progress on the quest (admin reset). */
    public static void reset(ServerPlayer player, String questId) {
        save(player, log(player).with(questId, null));
        QuestNetworking.sync(player);
    }

    /** Sets (or with null removes) one of the player's story variables (dialog var / set_var). */
    public static void setVar(ServerPlayer player, String name, String value) {
        save(player, log(player).var(name, value));
    }

    public static void track(ServerPlayer player, String questId) {
        QuestLog log = log(player);
        if (questId != null && !questId.isEmpty() && !log.active(questId)) return;
        save(player, log.track(questId));
        QuestNetworking.sync(player);
        QuestGuide.autoGuide(player);
    }

    /** Turns guiding to the tracked quest's goal on or off (the journal's switch). */
    public static void autoGuide(ServerPlayer player, boolean on) {
        save(player, log(player).var(QuestGuide.AUTO, on ? null : "False"));
        QuestNetworking.sync(player);
        if (on) {
            QuestGuide.forget(player);
            QuestGuide.autoGuide(player);
        }
    }

    /** Saves the change, hands out rewards of finished steps (and of the quest), tells the player and syncs. */
    private static void apply(ServerPlayer player, QuestDefinition quest, QuestLogic.Change change) {
        save(player, change.log());
        for (QuestDefinition.Step step : change.finished())
            QuestRewards.give(player, step.rewards(), quest.id() + "/" + step.id());
        if (change.completed()) {
            QuestRewards.give(player, quest.rewards(), quest.id());
            player.sendSystemMessage(Component.literal("Quest completed: ").withStyle(ChatFormatting.GREEN)
                    .append(Component.literal(quest.title()).withStyle(ChatFormatting.YELLOW)));
            for (QuestDefinition.Reward reward : quest.rewards())
                player.sendSystemMessage(Component.literal("  + " + reward.describe()).withStyle(ChatFormatting.GRAY));
            player.level().playSound(null, player.blockPosition(), net.minecraft.sounds.SoundEvents.PLAYER_LEVELUP, net.minecraft.sounds.SoundSource.PLAYERS, 0.6F, 1.2F);
        } else if (!change.finished().isEmpty()) {
            stepMessage(player, quest, change.step());
            player.level().playSound(null, player.blockPosition(), net.minecraft.sounds.SoundEvents.EXPERIENCE_ORB_PICKUP, net.minecraft.sounds.SoundSource.PLAYERS, 0.5F, 1.0F);
        }
        QuestNetworking.sync(player);
        QuestGuide.autoGuide(player);
    }

    private static void stepMessage(ServerPlayer player, QuestDefinition quest, String stepId) {
        QuestDefinition.Step step = quest.step(stepId);
        if (step == null) return;
        player.sendSystemMessage(Component.literal(quest.title() + ": ").withStyle(ChatFormatting.GOLD)
                .append(Component.literal(step.text()).withStyle(ChatFormatting.WHITE)));
    }

    /** Active quests of the player whose current step is of this type, with that step. */
    static List<Current> current(ServerPlayer player, QuestDefinition.Type type) {
        List<Current> found = new ArrayList<>();
        QuestLog log = log(player);
        for (var entry : log.quests().entrySet()) {
            if (!entry.getValue().active()) continue;
            QuestDefinition quest = DEFINITIONS.get(entry.getKey());
            QuestDefinition.Step step = quest == null ? null : quest.step(entry.getValue().step());
            if (step != null && step.type() == type) found.add(new Current(quest, step));
        }
        return found;
    }

    record Current(QuestDefinition quest, QuestDefinition.Step step) { }

    /** Reach steps: done once the player is within the step's location. */
    private static void reach(ServerPlayer player) {
        if (player.isSpectator()) return;
        String dimension = player.level().dimension().identifier().toString();
        for (Current current : current(player, QuestDefinition.Type.REACH))
            if (current.step().location().contains(dimension, player.getX(), player.getY(), player.getZ()))
                progress(player, current.quest().id(), current.step().id(), current.step().count());
    }

    // ---- game events ----

    /**
     * A kill counts for the killer and, inside portal instances (dungeons, raids), for every player in the instance.
     * A kill step matches the entity id (minecraft:wolf or wolf), the MobForge template or definition, or a tag.
     */
    private static void killed(LivingEntity entity, DamageSource source) {
        if (!(entity.level() instanceof ServerLevel level) || entity instanceof net.minecraft.world.entity.player.Player) return;
        Set<ServerPlayer> players = new LinkedHashSet<>();
        if (source.getEntity() instanceof ServerPlayer killer) players.add(killer);
        if (inInstance(level)) for (ServerPlayer player : level.players()) if (!player.isSpectator()) players.add(player);
        if (players.isEmpty()) return;
        Set<String> ids = killIds(entity);
        for (ServerPlayer player : players)
            for (Current current : current(player, QuestDefinition.Type.KILL))
                if (QuestLogic.killMatches(current.step().target(), ids)) progress(player, current.quest().id(), current.step().id(), 1);
    }

    /** Every name a kill step may use for this entity. */
    static Set<String> killIds(Entity entity) {
        Set<String> ids = new LinkedHashSet<>();
        var type = BuiltInRegistries.ENTITY_TYPE.getKey(entity.getType());
        ids.add(type.toString());
        if (type.getNamespace().equals("minecraft")) ids.add(type.getPath());
        ekuzo.crazyworldprogression.mobforge.entity.MobForgeEntityData.template(entity).ifPresent(template -> {
            ids.add(template);
            ids.add(CrazyWorldProgression.id(template).toString());
        });
        ekuzo.crazyworldprogression.mobforge.entity.MobForgeEntityData.definition(entity).ifPresent(id -> ids.add(id.toString()));
        ids.addAll(entity.entityTags());
        if (entity instanceof NpcEntity npc && !npc.definitionId().isEmpty()) ids.add(npc.definitionId());
        return ids;
    }


    private static boolean inInstance(ServerLevel level) {
        String dimension = level.dimension().identifier().toString();
        for (var instance : ekuzo.crazyworldprogression.portals.PortalService.activeInstances(level.getServer()))
            if (instance.slotDimension().toString().equals(dimension)) return true;
        return false;
    }

    /**
     * A dungeon or raid encounter ended (encounter_end): every player in that instance on a dungeon_phase step of this
     * portal or pocket, for this encounter or an earlier one, moves on.
     */
    public static void encounterCompleted(ServerLevel level, int encounters) {
        if (DEFINITIONS.all().isEmpty()) return;
        String dimension = level.dimension().identifier().toString();
        for (var instance : ekuzo.crazyworldprogression.portals.PortalService.activeInstances(level.getServer())) {
            if (!instance.slotDimension().toString().equals(dimension)) continue;
            for (ServerPlayer player : List.copyOf(level.players()))
                for (Current current : current(player, QuestDefinition.Type.DUNGEON_PHASE))
                    if (QuestLogic.dungeonMatches(current.step().dungeon(), instance.portalId().toString(), instance.templateId().toString())
                            && encounters >= current.step().encounter())
                        progress(player, current.quest().id(), current.step().id(), current.step().count());
        }
    }


    /** The player opened an NPC's dialog (or talked to an NPC without one): talk steps for it that complete on open. */
    public static void talked(ServerPlayer player, String npcId) {
        for (Current current : current(player, QuestDefinition.Type.TALK))
            if (current.step().npc().equals(npcId) && current.step().completeOnOpen())
                progress(player, current.quest().id(), current.step().id(), current.step().count());
    }

    /** An escorted NPC reached its target: players close by who escort it move on. */
    private static void npcArrived(NpcEntity npc) {
        if (!(npc.level() instanceof ServerLevel level) || npc.definitionId().isEmpty()) return;
        for (ServerPlayer player : List.copyOf(level.players())) {
            if (player.distanceToSqr(npc) > 32 * 32) continue;
            for (Current current : current(player, QuestDefinition.Type.ESCORT))
                if (current.step().npc().equals(npc.definitionId()))
                    progress(player, current.quest().id(), current.step().id(), current.step().count());
        }
    }

    /** An NPC died for real: every online player on a step for it with reset_to goes back to that step. */
    private static void npcDied(MinecraftServer server, String npcId) {
        if (npcId.isEmpty()) return;
        for (ServerPlayer player : List.copyOf(server.getPlayerList().getPlayers())) {
            QuestLog log = log(player);
            for (var entry : log.quests().entrySet()) {
                if (!entry.getValue().active()) continue;
                QuestDefinition quest = DEFINITIONS.get(entry.getKey());
                QuestDefinition.Step step = quest == null ? null : quest.step(entry.getValue().step());
                if (step == null || !step.npc().equals(npcId) || step.resetTo().isEmpty()) continue;
                var npc = Npcs.DEFINITIONS.get(npcId);
                player.sendSystemMessage(Component.literal(quest.title() + ": " + (npc == null ? npcId : npc.name())
                        + " has died.").withStyle(ChatFormatting.RED));
                setStep(player, quest.id(), step.resetTo());
            }
        }
    }
}
