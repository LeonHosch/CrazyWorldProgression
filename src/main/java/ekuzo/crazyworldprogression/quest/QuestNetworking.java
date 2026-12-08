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

    /** action: open (the journal on its quests), track / untrack, guide (to the quest's goal), start, autoguide (on/off). */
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
                case "start" -> {
                    QuestDefinition quest = QuestService.DEFINITIONS.get(payload.quest());
                    if (quest != null && quest.journal().journalStart()) QuestService.start(player, quest.id(), true);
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
        QuestLog log = QuestService.log(player);
        String tracked = log.tracked();
        if (tracked.isEmpty() || !log.active(tracked)) tracked = QuestLogic.nextTracked(log);
        QuestDefinition quest = QuestService.DEFINITIONS.get(tracked);
        if (quest == null) return TrackerPayload.NONE;
        QuestLog.Entry entry = log.entry(tracked);
        QuestDefinition.Step step = quest.step(entry.step());
        if (step == null) return TrackerPayload.NONE;
        return new TrackerPayload(quest.title(), step.text(), entry.progress(), step.count());
    }

    /**
     * Every quest the journal lists for the player, with its status (active, available, locked, done, failed), its
     * chain, the steps done so far and the current one, missing requirements, who starts it and its rewards.
     */
    static String list(ServerPlayer player) {
        QuestLog log = QuestService.log(player);
        JsonObject root = new JsonObject();
        root.addProperty("tracked", log.tracked());
        root.addProperty("autoguide", QuestGuide.auto(log));
        JsonArray quests = new JsonArray();
        for (QuestDefinition quest : QuestService.DEFINITIONS.all()) {
            if (!QuestLogic.listed(log, quest)) continue;
            QuestLogic.JournalStatus status = QuestLogic.journalStatus(log, quest);
            QuestLog.Entry entry = log.entry(quest.id());
            JsonObject item = new JsonObject();
            item.addProperty("id", quest.id());
            item.addProperty("title", quest.title());
            item.addProperty("description", quest.description());
            item.addProperty("status", status.name().toLowerCase(java.util.Locale.ROOT));
            item.addProperty("chain", quest.journal().chain());
            item.addProperty("order", quest.journal().order());
            item.addProperty("giver", quest.journal().giver());
            item.addProperty("start", quest.journal().journalStart() && QuestLogic.cannotStart(log, quest) == null);
            item.addProperty("repeatable", quest.repeatable());
            item.addProperty("completions", entry == null ? 0 : entry.completions());
            JsonArray missing = new JsonArray();
            for (String required : QuestLogic.missing(log, quest)) {
                QuestDefinition requiredQuest = QuestService.DEFINITIONS.get(required);
                missing.add(requiredQuest == null ? required : requiredQuest.title());
            }
            item.add("missing", missing);
            JsonArray done = new JsonArray();
            if (status == QuestLogic.JournalStatus.ACTIVE) {
                int index = quest.index(entry.step());
                for (int i = 0; i < index; i++) done.add(quest.steps().get(i).text());
                QuestDefinition.Step step = quest.step(entry.step());
                item.addProperty("step", step == null ? "" : step.text());
                item.addProperty("progress", entry.progress());
                item.addProperty("count", step == null ? 0 : step.count());
                item.addProperty("number", index + 1);
                item.addProperty("steps", quest.steps().size());
                item.addProperty("guide", QuestGuide.target(player, quest.id()) != null);
            }
            item.add("done_steps", done);
            JsonArray rewards = new JsonArray();
            for (QuestDefinition.Reward reward : quest.rewards()) rewards.add(reward.describe());
            item.add("rewards", rewards);
            quests.add(item);
        }
        root.add("quests", quests);
        return root.toString();
    }
}
