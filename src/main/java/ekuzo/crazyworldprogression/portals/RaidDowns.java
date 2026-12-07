package ekuzo.crazyworldprogression.portals;

import net.minecraft.world.phys.Vec3;

/**
 * Rules for downed raid players: where their revive point goes, how far they may fly from it as spectators,
 * and when they may revive themselves.
 */
final class RaidDowns {
    /**
     * Spectators stay inside a sphere of this radius around their revive point. Clients with CWP stop them at this
     * radius themselves (a solid wall, see RaidLeashPayload).
     */
    static final double LEASH_RADIUS = 10.0;
    /** The server only steps in this far beyond {@link #LEASH_RADIUS}: a safety net for lag and clients without CWP. */
    static final double LEASH_SAFETY = 1.0;
    /**
     * Crossing the server leash pulls the spectator this far back inside it. Clamping exactly onto the sphere left
     * them a hair outside after rounding, so they were teleported again every tick and the client's movement was
     * ignored while each teleport waited for confirmation: they got stuck at the edge.
     */
    static final double LEASH_PULLBACK = 1.5;
    /** A downed player may self-revive after this many ticks (15 seconds), where self-revive is allowed. */
    static final long SELF_REVIVE_DELAY_TICKS = 300L;
    /** Dungeons that keep inventory: self-revive during an encounter after this many ticks (60 seconds). */
    static final long ENCOUNTER_SELF_REVIVE_DELAY_TICKS = 1_200L;
    /** Player Revive mode: a downed player is sent out after this many ticks (1 minute) without a revive. */
    static final long PLAYER_REVIVE_WINDOW_TICKS = 1_200L;
    /** Reviving someone takes this many ticks (2 seconds) of staying at their marker. */
    static final long REVIVE_DURATION_TICKS = 40L;
    /** Flying within this distance of the revive point counts as touching it. */
    static final double REVIVE_TOUCH_DISTANCE = 1.0;
    /** Dying again this soon after a revive moves the revive point to the checkpoint spawn. */
    static final long QUICK_DEATH_TICKS = 100L;
    /** The same, for falling out of the world or drowning. */
    static final long QUICK_HAZARD_DEATH_TICKS = 400L;

    private RaidDowns() { }

    /**
     * Repeat deaths go to the checkpoint spawn: within 5 seconds of a revive for any cause, or within 20 seconds
     * when the new death is from the void or drowning. ticksSinceRevive is negative when the player was never revived.
     */
    static boolean useCheckpoint(long ticksSinceRevive, boolean voidOrDrowning) {
        if (ticksSinceRevive < 0) return false;
        return ticksSinceRevive <= QUICK_DEATH_TICKS || voidOrDrowning && ticksSinceRevive <= QUICK_HAZARD_DEATH_TICKS;
    }

    /** Self-revive needs: no active encounter, 15 seconds down, and touching the revive point. */
    static boolean canSelfRevive(boolean inEncounter, long ticksDown, double distanceToPoint) {
        return !inEncounter && canSelfRevive(ticksDown, distanceToPoint, SELF_REVIVE_DELAY_TICKS);
    }

    /** Self-revive after the given delay, touching the revive point. */
    static boolean canSelfRevive(long ticksDown, double distanceToPoint, long delay) {
        return ticksDown >= delay && distanceToPoint <= REVIVE_TOUCH_DISTANCE;
    }

    /**
     * How long a downed player waits before reviving themselves, or -1 when they cannot: during an encounter
     * there is no self-revive in raids and strict dungeons, and 60 seconds in dungeons that keep inventory.
     */
    static long selfReviveDelay(boolean encounterMode, boolean inEncounter, boolean raid, boolean strict) {
        if (!encounterMode || !inEncounter) return SELF_REVIVE_DELAY_TICKS;
        if (raid || strict) return -1L;
        return ENCOUNTER_SELF_REVIVE_DELAY_TICKS;
    }

    /**
     * The position itself when it is inside the leash sphere; otherwise a position pulled {@link #LEASH_PULLBACK}
     * blocks back inside along the same line, so the next tick finds it inside and the player can move again.
     */
    static Vec3 leash(Vec3 point, Vec3 position, double radius) {
        Vec3 offset = position.subtract(point);
        double distance = offset.length();
        if (distance <= radius || distance == 0.0) return position;
        return point.add(offset.scale(Math.max(0.0, radius - LEASH_PULLBACK) / distance));
    }
}
