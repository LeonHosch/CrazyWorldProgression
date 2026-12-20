package ekuzo.crazyworldprogression.quest;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.CwpPayloads;
import ekuzo.crazyworldprogression.CwpPermissions;
import ekuzo.crazyworldprogression.config.CwpModule;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.Map;
import java.util.TreeSet;

/**
 * The visual quest graph editor (admins only): the server sends a quest's fields as JSON with ID lists for
 * suggestions, the client edits steps as nodes and sends the fields back, the server checks and saves them.
 */
public final class QuestEditorNetworking {
    private static final Gson GSON = new Gson();
    private static final int MAX_JSON = 524_288;

    private QuestEditorNetworking() { }

    /** Opens the graph editor on the client: {quest: {fields}, lists: {npcs: [..], ...}}. */
    public record OpenPayload(String questId, String json) implements CustomPacketPayload {
        public static final Type<OpenPayload> TYPE = new Type<>(CrazyWorldProgression.id("quest_graph_open"));
        public static final StreamCodec<RegistryFriendlyByteBuf, OpenPayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, OpenPayload::questId, ByteBufCodecs.stringUtf8(MAX_JSON), OpenPayload::json,
                OpenPayload::new);

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** The edited quest fields as JSON. */
    public record SavePayload(String questId, String json) implements CustomPacketPayload {
        public static final Type<SavePayload> TYPE = new Type<>(CrazyWorldProgression.id("quest_graph_save"));
        public static final StreamCodec<RegistryFriendlyByteBuf, SavePayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, SavePayload::questId, ByteBufCodecs.stringUtf8(MAX_JSON), SavePayload::json,
                SavePayload::new);

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    /** What happened to a save. */
    public record ResultPayload(String message, boolean error) implements CustomPacketPayload {
        public static final Type<ResultPayload> TYPE = new Type<>(CrazyWorldProgression.id("quest_graph_result"));
        public static final StreamCodec<RegistryFriendlyByteBuf, ResultPayload> CODEC = StreamCodec.composite(
                ByteBufCodecs.STRING_UTF8, ResultPayload::message, ByteBufCodecs.BOOL, ResultPayload::error,
                ResultPayload::new);

        @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
    }

    static void initialize() {
        PayloadTypeRegistry.clientboundPlay().register(OpenPayload.TYPE, OpenPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(ResultPayload.TYPE, ResultPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(SavePayload.TYPE, SavePayload.CODEC);
        ServerPlayNetworking.registerGlobalReceiver(SavePayload.TYPE, (payload, context) -> context.server().execute(() -> {
            ServerPlayer player = context.player();
            if (!CwpPermissions.isAdmin(player)) return;
            try {
                if (!QuestFiles.validId(payload.questId())) throw new IllegalArgumentException("Invalid quest id");
                JsonElement json = JsonParser.parseString(payload.json());
                if (!(QuestFiles.fromJson(json) instanceof Map<?, ?> raw))
                    throw new IllegalArgumentException("The quest must be a map of fields");
                Map<String, Object> fields = new java.util.LinkedHashMap<>();
                raw.forEach((key, value) -> fields.put(String.valueOf(key), value));
                QuestDefinition saved = QuestFiles.save(context.server(), payload.questId(), fields);
                CwpPayloads.send(player, new ResultPayload("Saved " + saved.title() + " (" + saved.steps().size()
                        + " steps)", false));
            } catch (RuntimeException exception) {
                String message = exception.getMessage() == null ? exception.getClass().getSimpleName() : exception.getMessage();
                CwpPayloads.send(player, new ResultPayload(message, true));
            }
        }));
    }

    /** Sends the quest to the player's graph editor. */
    public static void open(ServerPlayer player, String questId) {
        JsonObject root = new JsonObject();
        root.add("quest", QuestFiles.toJson(QuestFiles.fields(questId)));
        root.add("lists", lists(player.level().getServer(), questId));
        CwpPayloads.send(player, new OpenPayload(questId, GSON.toJson(root)));
    }

    private static JsonObject lists(MinecraftServer server, String questId) {
        JsonObject lists = new JsonObject();
        lists.add("npcs", array(ekuzo.crazyworldprogression.npc.Npcs.DEFINITIONS.ids()));
        TreeSet<String> quests = new TreeSet<>(QuestService.DEFINITIONS.ids());
        quests.remove(questId);
        lists.add("quests", array(quests));
        TreeSet<String> dungeons = new TreeSet<>();
        if (CwpModule.PORTALS.enabled())
            ekuzo.crazyworldprogression.portals.PortalService.portals(server).forEach(portal -> {
                dungeons.add(portal.id().toString());
                dungeons.add(portal.id().getPath());
            });
        lists.add("dungeons", array(dungeons));
        TreeSet<String> mobs = new TreeSet<>();
        if (CwpModule.MOBFORGE.enabled())
            ekuzo.crazyworldprogression.mobforge.MobForge.TEMPLATES.all().forEach(template -> mobs.add(template.id()));
        lists.add("templates", array(mobs));
        return lists;
    }

    private static JsonArray array(Iterable<String> values) {
        JsonArray array = new JsonArray();
        values.forEach(array::add);
        return array;
    }
}
