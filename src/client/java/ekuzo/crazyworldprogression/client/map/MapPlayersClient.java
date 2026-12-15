package ekuzo.crazyworldprogression.client.map;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.social.MapPlayers;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.resources.Identifier;

import java.util.Set;
import java.util.UUID;

/**
 * Who the map shows of the other players (sent by the server, see {@link MapPlayers}): players within the radius, as dots
 * in the color of how they relate to this player. Map independent; JourneyMapIntegration applies it to the radar.
 */
public final class MapPlayersClient {
    public enum Relation {
        CLAN(0xF08A24, "player_clan"), FRIEND(0x428CF0, "player_friend"), OTHER(0xCDCDD2, "player_other");

        public final int color;
        public final Identifier icon;

        Relation(int color, String icon) {
            this.color = color;
            this.icon = CrazyWorldProgression.id("textures/map/" + icon + ".png");
        }
    }

    /** Until the server says otherwise (or on a server without CWP): the default radius, nobody is a friend. */
    private static volatile int radius = 128;
    private static volatile Set<UUID> friends = Set.of(), clan = Set.of();

    private MapPlayersClient() { }

    public static void register() {
        ClientPlayNetworking.registerGlobalReceiver(MapPlayers.Payload.TYPE, (payload, context) -> {
            radius = payload.radius();
            friends = Set.copyOf(payload.friends());
            clan = Set.copyOf(payload.clan());
        });
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> {
            radius = 128;
            friends = Set.of();
            clan = Set.of();
        });
    }

    public static int radius() { return radius; }

    public static Relation relation(UUID player) {
        if (clan.contains(player)) return Relation.CLAN;
        if (friends.contains(player)) return Relation.FRIEND;
        return Relation.OTHER;
    }
}
