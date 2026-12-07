package ekuzo.crazyworldprogression.client;

import ekuzo.crazyworldprogression.portals.RaidLeashPayload;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.phys.Vec3;

/**
 * The local player while downed in a raid: they still spectate, but with block collision and a solid wall at the
 * leash radius around their revive point, instead of flying through everything (see the client mixins
 * DownedSpectatorCollisionMixin and DownedSpectatorLeashMixin).
 */
public final class RaidLeashClient {
    private static volatile RaidLeashPayload leash;

    private RaidLeashClient() { }

    static void initialize() {
        ClientPlayNetworking.registerGlobalReceiver(RaidLeashPayload.TYPE,
                (payload, context) -> leash = payload.downed() ? payload : null);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> leash = null);
    }

    /** Whether this player is the local one, downed and spectating: collision and the leash wall apply. */
    public static boolean downed(LocalPlayer player) {
        return leash != null && player.isSpectator();
    }

    /** The movement, shortened so the player ends up no farther than the leash radius from their revive point. */
    public static Vec3 limit(LocalPlayer player, Vec3 movement) {
        RaidLeashPayload current = leash;
        if (current == null || !player.isSpectator()) return movement;
        return limit(new Vec3(current.x(), current.y(), current.z()), current.radius(), player.position(), movement);
    }

    /**
     * Where the move would end, pulled back onto the sphere when it leaves it: the outward part of the move is
     * dropped, so the player slides along the wall instead of stopping dead.
     */
    static Vec3 limit(Vec3 point, double radius, Vec3 position, Vec3 movement) {
        Vec3 offset = position.add(movement).subtract(point);
        double distance = offset.length();
        if (distance <= radius || distance == 0.0) return movement;
        return point.add(offset.scale(radius / distance)).subtract(position);
    }
}
