package ekuzo.crazyworldprogression.npc;

/**
 * Whom an NPC may fight and how far it chases, without a server (NpcEntity fills in the facts):
 * <ul>
 * <li>only hostile mobs; neutral ones (endermen, piglins, ...) only while they are angry or go for someone;</li>
 * <li>defensive: mobs that hurt the NPC or the player it guards, or go for them, within {@link #DEFENSIVE_RANGE};</li>
 * <li>aggressive: also any hostile it can see within {@link #AGGRESSIVE_RANGE}, threats first;</li>
 * <li>leash: a follower lets go when the target is far from its player or it got far from them; other NPCs when the
 * target is far from where the fight started (standing NPCs hardly chase at all).</li>
 * </ul>
 */
public final class NpcTargeting {
    public static final double DEFENSIVE_RANGE = 10;
    public static final double AGGRESSIVE_RANGE = 12;
    /** Follow: let go when the target is this far from the player ... */
    public static final double FOLLOW_TARGET_LEASH = 16;
    /** ... or the NPC is this far from the player. */
    public static final double FOLLOW_SELF_LEASH = 20;
    /** Goto: let go when the target is this far from where the fight started. */
    public static final double ROUTE_LEASH = 16;
    /** Stand: only fight what is right next to its post. */
    public static final double STAND_LEASH = 6;

    private NpcTargeting() { }

    /**
     * One mob around the NPC. {@code threat}: it goes for the NPC, the guarded player or another player close by;
     * {@code attacked}: it hurt the NPC or the guarded player a moment ago.
     */
    public record Candidate(boolean hostile, boolean neutral, boolean angry, boolean threat, boolean attacked,
                            double distance, boolean visible) { }

    /** Whether the NPC may pick this mob as its target. */
    public static boolean eligible(NpcSettings.Combat combat, Candidate mob) {
        if (combat == NpcSettings.Combat.PASSIVE || !mob.hostile()) return false;
        if (mob.neutral() && !mob.angry() && !mob.threat() && !mob.attacked()) return false;
        if (mob.attacked() || mob.threat()) return mob.distance() <= DEFENSIVE_RANGE
                || combat == NpcSettings.Combat.AGGRESSIVE && mob.distance() <= AGGRESSIVE_RANGE;
        return combat == NpcSettings.Combat.AGGRESSIVE && mob.visible() && mob.distance() <= AGGRESSIVE_RANGE;
    }

    /** Lower is picked first: mobs that attacked, then threats, then the rest; nearer first within each. */
    public static double rank(Candidate mob) {
        return (mob.attacked() ? 0 : mob.threat() ? 1000 : 2000) + mob.distance();
    }

    /**
     * Whether the NPC keeps chasing. {@code targetFromAnchor}: the target's distance from the followed player
     * (follow) or from where the fight started (goto, stand); {@code selfFromPlayer}: the NPC's distance from the
     * followed player (follow only, else 0).
     */
    public static boolean keepChasing(NpcSettings.Movement movement, double targetFromAnchor, double selfFromPlayer) {
        return switch (movement) {
            case FOLLOW -> targetFromAnchor <= FOLLOW_TARGET_LEASH && selfFromPlayer <= FOLLOW_SELF_LEASH;
            case GOTO -> targetFromAnchor <= ROUTE_LEASH;
            case STAND -> targetFromAnchor <= STAND_LEASH;
        };
    }
}
