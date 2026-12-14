package ekuzo.crazyworldprogression.quest;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.CwpPayloads;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

import java.util.List;

/**
 * The quest tracker (top right of the screen, the tracked quest's step and progress), the /quests window (active and
 * completed quests as JSON) and the window's buttons (track a quest).
 */
public final class QuestNetworking {
    private QuestNetworking() { }

    /** The tracked quest; an empty title hides the tracker. */
    public record TrackerPayload(String title, String step, int progress, int count) implements CustomPacketPayload {
        public static final Type<TrackerPayload> TYPE = new Type<>(CrazyWorldProgression.id("quest_tracker"));
        public static final StreamCodec<RegistryFriendlyByteBuf, TrackerPayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, TrackerPayload::title, ByteBufCodecs.STRING_UTF8, TrackerPayload::step,
                ByteBufCodecs.VAR_INT, TrackerPayload::progress, ByteBufCodecs.VAR_INT, TrackerPayload::count,
                TrackerPayload::new);
        public static final TrackerPayload NONE = new TrackerPayload("", "", 0, 0);

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** The quest list; {@code open} opens the window, else only an open window is updated. */
    public record ListPayload(String json, boolean open) implements CustomPacketPayload {
        public static final Type<ListPayload> TYPE = new Type<>(CrazyWorldProgression.id("quest_list"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ListPayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, ListPayload::json, ByteBufCodecs.BOOL, ListPayload::open, ListPayload::new);

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** Points the client's coordinate guide at a quest goal. */
    public record GuidePayload(String dimension, double x, double y, double z, String label) implements CustomPacketPayload {
        public static final Type<GuidePayload> TYPE = new Type<>(CrazyWorldProgression.id("quest_guide"));
        public static final StreamCodec<RegistryFriendlyByteBuf, GuidePayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, GuidePayload::dimension, ByteBufCodecs.DOUBLE, GuidePayload::x,
                ByteBufCodecs.DOUBLE, GuidePayload::y, ByteBufCodecs.DOUBLE, GuidePayload::z,
                ByteBufCodecs.STRING_UTF8, GuidePayload::label, GuidePayload::new);

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** action: open (the journal on its quests), track / untrack, guide (to the quest's goal, or where it starts), autoguide (on/off). */
    public record ActionPayload(String action, String quest) implements CustomPacketPayload {
        public static final Type<ActionPayload> TYPE = new Type<>(CrazyWorldProgression.id("quest_action"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ActionPayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, ActionPayload::action, ByteBufCodecs.STRING_UTF8, ActionPayload::quest,
                ActionPayload::new);

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    static void initialize() {
        PayloadTypeRegistry.clientboundPlay().register(TrackerPayload.TYPE, TrackerPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ListPayload.TYPE, ListPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(GuidePayload.TYPE, GuidePayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(ActionPayload.TYPE, ActionPayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(ActionPayload.TYPE, (payload, context) -> context.server().execute(() -> {
            ServerPlayer player = context.player();
            switch (payload.action()) {
                case "open" -> {
                    open(player);
                    return;
                }
                case "track" -> QuestService.track(player, payload.quest());
                case "untrack" -> QuestService.track(player, "");
                case "guide" -> {
                    QuestGuide.guide(player, payload.quest(), true);
                    return;
                }
                case "autoguide" -> QuestService.autoGuide(player, payload.quest().equals("on"));
                default -> { }
            }
            CwpPayloads.send(player, new ListPayload(list(player), false));
        }));
    }

    /** Sends the tracker (and refreshes an open quest window). */
    public static void sync(ServerPlayer player) {
        CwpPayloads.send(player, tracker(player));
        CwpPayloads.send(player, new ListPayload(list(player), false));
    }

    public static void open(ServerPlayer player) {
        CwpPayloads.send(player, new ListPayload(list(player), true));
    }

    static TrackerPayload tracker(ServerPlayer player) {
        QuestLog log = QuestService.view(player);
        String tracked = log.tracked();
        if (tracked.isEmpty() || !log.active(tracked)) tracked = QuestLogic.nextTracked(log);
        QuestDefinition quest = QuestService.DEFINITIONS.get(tracked);
        if (quest == null) return TrackerPayload.NONE;
        QuestLog.Entry entry = log.entry(tracked);
        QuestDefinition.Step step = quest.step(entry.step());
        if (step == null) return TrackerPayload.NONE;
        return new TrackerPayload((quest.clan() ? "[Clan] " : "") + quest.title(), step.text(), entry.progress(), step.count());
    }

    /**
     * Every quest the journal lists for the player (see QuestLogic.listed), with its status (active, available, done,
     * failed), its chain, the steps done so far and the current one, who starts it and its rewards; quests the player
     * has not started yet carry no title, description or rewards (the journal shows them as "???"). Also the NPCs the
     * player has reputation above 0 with.
     */
    /** Who or where starts the quest, for the journal: its giver, else the NPC's name, the place or the dungeon. */
    static String startHint(QuestDefinition quest) {
        if (!quest.journal().giver().isEmpty()) return quest.journal().giver();
        QuestDefinition.Start start = quest.start();
        if (!start.npc().isEmpty()) {
            var npc = ekuzo.crazyworldprogression.npc.Npcs.DEFINITIONS.get(start.npc());
            return npc == null ? start.npc() : npc.name();
        }
        if (start.location() != null)
            return "near " + Math.round(start.location().x()) + ", " + Math.round(start.location().z());
        if (start.box() != null) return "near " + Math.round(start.box().centerX()) + ", " + Math.round(start.box().centerZ());
        if (!start.dungeon().isEmpty()) return "entering " + start.dungeon();
        return "";
    }

    static String list(ServerPlayer player) {
        QuestLog log = QuestService.view(player);
        QuestLogic.Context context = QuestService.context(player);
        JsonObject root = new JsonObject();
        root.addProperty("tracked", log.tracked());
        root.addProperty("autoguide", QuestGuide.auto(log));
        JsonArray quests = new JsonArray();
        for (QuestDefinition quest : QuestService.DEFINITIONS.all()) {
            if (!QuestLogic.listed(log, quest, context)) continue;
            // Clan quests only for clan members (or players who already have them in their log).
            if (quest.clan() && log.entry(quest.id()) == null && QuestService.clan(player) == null) continue;
            QuestLogic.JournalStatus status = QuestLogic.journalStatus(log, quest, context);
            QuestLog.Entry entry = log.entry(quest.id());
            boolean secret = status == QuestLogic.JournalStatus.AVAILABLE && entry == null;
            JsonObject item = new JsonObject();
            item.addProperty("id", quest.id());
            item.addProperty("title", secret ? "" : quest.title());
            item.addProperty("description", secret ? "" : quest.description());
            item.addProperty("status", status.name().toLowerCase(java.util.Locale.ROOT));
            item.addProperty("chain", secret ? "" : quest.journal().chain());
            item.addProperty("order", quest.journal().order());
            item.addProperty("giver", quest.journal().giver());
            item.addProperty("start", startHint(quest));
            item.addProperty("repeatable", quest.repeatable());
            item.addProperty("daily", quest.isDaily());
            item.addProperty("clan", quest.clan());
            item.addProperty("completions", entry == null ? 0 : entry.completions());
            // Only the path the player took: the steps they finished, in order.
            JsonArray done = new JsonArray();
            List<String> path = entry == null ? List.of() : entry.path();
            if (entry != null && path.isEmpty() && entry.active())
                path = quest.steps().subList(0, Math.max(0, quest.index(entry.step()))).stream().map(QuestDefinition.Step::id).toList();
            for (String stepId : path) {
                QuestDefinition.Step step = quest.step(stepId);
                if (step != null) done.add(step.text());
            }
            if (status == QuestLogic.JournalStatus.ACTIVE) {
                QuestDefinition.Step step = quest.step(entry.step());
                item.addProperty("step", step == null ? "" : step.text());
                item.addProperty("progress", entry.progress());
                item.addProperty("count", step == null ? 0 : step.count());
                item.addProperty("number", path.size() + 1);
                item.addProperty("steps", quest.steps().size());
                item.add("map", mapInfo(player, quest, step));
                if (step != null && step.type() == QuestDefinition.Type.SEARCH) {
                    // A search step's finds, each with whether it was found.
                    java.util.Set<Integer> found = QuestService.found(player, quest, step);
                    JsonArray finds = new JsonArray();
                    for (int i = 0; i < step.finds().size(); i++) {
                        JsonObject find = new JsonObject();
                        find.addProperty("name", step.finds().get(i).name());
                        find.addProperty("found", found.contains(i));
                        finds.add(find);
                    }
                    item.add("finds", finds);
                }
            }
            item.addProperty("guide", status != QuestLogic.JournalStatus.DONE && QuestGuide.target(player, quest.id()) != null);
            item.add("done_steps", done);
            String outcome = entry == null || entry.active() ? "" : entry.outcome();
            QuestDefinition.Outcome ending = quest.outcomes().get(outcome);
            item.addProperty("outcome", ending == null ? "" : ending.text());
            JsonArray rewards = new JsonArray();
            if (!secret) for (QuestDefinition.Reward reward : quest.rewardsFor(outcome)) rewards.add(rewardText(reward));
            item.add("rewards", rewards);
            // The quest items the player collected on it (the journal's collection), as item stacks.
            JsonArray collected = items(player, QuestItems.collected(player, quest.id()));
            if (!collected.isEmpty()) item.add("collected", collected);
            quests.add(item);
        }
        root.add("quests", quests);
        JsonArray reputation = new JsonArray();
        ekuzo.crazyworldprogression.npc.Reputation.all(player).forEach((npc, value) -> {
            var definition = ekuzo.crazyworldprogression.npc.Npcs.DEFINITIONS.get(npc);
            if (definition == null || !definition.reputation().enabled() || value <= 0) return;
            JsonObject item = new JsonObject();
            item.addProperty("name", definition.name());
            item.addProperty("value", value);
            item.addProperty("max", definition.reputation().max());
            reputation.add(item);
        });
        root.add("reputation", reputation);
        return root.toString();
    }

    /**
     * Where an active quest leads on maps: {@code goal} (dimension, x, z, label: the guide's target) and {@code area}
     * (dimension, round, x, z, size_x, size_z: the step's area to search, where maps show it: moved by shown_at).
     * Either may be missing.
     */
    /** Item stacks as JSON (ItemStack's codec with the player's registries); ones that do not encode are left out. */
    private static JsonArray items(ServerPlayer player, List<net.minecraft.world.item.ItemStack> stacks) {
        JsonArray array = new JsonArray();
        var ops = player.registryAccess().createSerializationContext(com.mojang.serialization.JsonOps.INSTANCE);
        for (var stack : stacks)
            net.minecraft.world.item.ItemStack.CODEC.encodeStart(ops, stack).result().ifPresent(array::add);
        return array;
    }

    private static JsonObject mapInfo(ServerPlayer player, QuestDefinition quest, QuestDefinition.Step step) {
        JsonObject map = new JsonObject();
        QuestGuide.Target target = QuestGuide.target(player, quest.id());
        if (target != null) {
            JsonObject goal = new JsonObject();
            goal.addProperty("dimension", target.dimension());
            goal.addProperty("x", target.x());
            goal.addProperty("y", target.y());
            goal.addProperty("z", target.z());
            goal.addProperty("label", target.label());
            map.add("goal", goal);
        }
        if (step != null && step.area() != null) {
            QuestDefinition.Area area = step.area().shown();
            JsonObject shape = new JsonObject();
            shape.addProperty("dimension", area.dimension());
            shape.addProperty("round", area.round());
            shape.addProperty("x", area.x());
            shape.addProperty("z", area.z());
            shape.addProperty("size_x", area.sizeX());
            shape.addProperty("size_z", area.sizeZ());
            map.add("area", shape);
        }
        return map;
    }

    /** Rewards as players read them (NPC names instead of ids for reputation). */
    private static String rewardText(QuestDefinition.Reward reward) {
        if (!reward.kind().equals("reputation")) return reward.describe();
        var npc = ekuzo.crazyworldprogression.npc.Npcs.DEFINITIONS.get(reward.id());
        return (reward.amount() > 0 ? "+" : "") + reward.amount() + " reputation with " + (npc == null ? reward.id() : npc.name());
    }
}
