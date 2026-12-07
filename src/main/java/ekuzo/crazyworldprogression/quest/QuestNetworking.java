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

    /** action: open (the window), track (quest), untrack. */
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

    static String list(ServerPlayer player) {
        QuestLog log = QuestService.log(player);
        JsonObject root = new JsonObject();
        root.addProperty("tracked", log.tracked());
        JsonArray active = new JsonArray();
        JsonArray done = new JsonArray();
        for (var entry : log.quests().entrySet()) {
            QuestDefinition quest = QuestService.DEFINITIONS.get(entry.getKey());
            if (quest == null) continue;
            JsonObject item = new JsonObject();
            item.addProperty("id", quest.id());
            item.addProperty("title", quest.title());
            item.addProperty("description", quest.description());
            QuestLog.Entry state = entry.getValue();
            if (state.active()) {
                QuestDefinition.Step step = quest.step(state.step());
                item.addProperty("step", step == null ? "" : step.text());
                item.addProperty("progress", state.progress());
                item.addProperty("count", step == null ? 0 : step.count());
                item.addProperty("number", quest.index(state.step()) + 1);
                item.addProperty("steps", quest.steps().size());
                active.add(item);
            } else {
                item.addProperty("status", state.status() == QuestLog.Status.FAILED ? "failed" : "completed");
                item.addProperty("completions", state.completions());
                done.add(item);
            }
        }
        root.add("active", active);
        root.add("done", done);
        return root.toString();
    }
}
