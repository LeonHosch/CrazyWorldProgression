package ekuzo.crazyworldprogression.social;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.config.CwpConfig;
import ekuzo.crazyworldprogression.config.CwpModule;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.core.UUIDUtil;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tells each player's map which other players to show and how: the radius other players are shown in, and who of them are
 * friends (blue dots) and clan members (orange dots). Sent on join and again whenever it changes (checked every 2 seconds).
 * Without the social part, friend and clan lists are empty and only the radius applies.
 */
public final class MapPlayers {
    public record Payload(int radius, List<UUID> friends, List<UUID> clan) implements CustomPacketPayload {
        public static final Type<Payload> TYPE = new Type<>(CrazyWorldProgression.id("map_players"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Payload> CODEC = StreamCodec.composite(
                ByteBufCodecs.VAR_INT, Payload::radius,
                UUIDUtil.STREAM_CODEC.apply(ByteBufCodecs.list()), Payload::friends,
                UUIDUtil.STREAM_CODEC.apply(ByteBufCodecs.list()), Payload::clan, Payload::new);
        @Override public Type<Payload> type() { return TYPE; }
    }

    private static final Map<UUID, Payload> SENT = new ConcurrentHashMap<>();

    private MapPlayers() { }

    public static void initialize() {
        PayloadTypeRegistry.clientboundPlay().register(Payload.TYPE, Payload.CODEC);
        ServerTickEvents.END_SERVER_TICK.register(server -> {
            if (server.getTickCount() % 40 == 0) server.getPlayerList().getPlayers().forEach(MapPlayers::send);
        });
        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> send(handler.player));
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> SENT.remove(handler.player.getUUID()));
    }

    private static void send(ServerPlayer player) {
        if (!ServerPlayNetworking.canSend(player, Payload.TYPE)) return;
        UUID id = player.getUUID();
        List<UUID> friends = new ArrayList<>(), clan = new ArrayList<>();
        if (CwpModule.SOCIAL.enabled()) {
            MinecraftServer server = player.level().getServer();
            SocialData data = SocialData.get(server);
            friends.addAll(data.friendsOf(id));
            SocialData.Clan own = data.clanOf(id);
            if (own != null) clan.addAll(own.members());
            clan.remove(id);
            friends.sort(null);
            clan.sort(null);
        }
        Payload payload = new Payload(CwpConfig.get().mapPlayerRadius(), friends, clan);
        if (payload.equals(SENT.get(id))) return;
        SENT.put(id, payload);
        ServerPlayNetworking.send(player, payload);
    }
}
