package ekuzo.crazyworldprogression.npc;

import org.junit.jupiter.api.Test;

import static ekuzo.crazyworldprogression.npc.NpcSettings.Combat.AGGRESSIVE;
import static ekuzo.crazyworldprogression.npc.NpcSettings.Combat.DEFENSIVE;
import static ekuzo.crazyworldprogression.npc.NpcSettings.Combat.PASSIVE;
import static org.junit.jupiter.api.Assertions.*;

class NpcTargetingTest {
    static NpcTargeting.Candidate zombie(double distance) {
        return new NpcTargeting.Candidate(true, false, false, false, false, distance, true);
    }

    @Test void calmEndermenAreLeftAlone() {
        var calm = new NpcTargeting.Candidate(true, true, false, false, false, 5, true);
        assertFalse(NpcTargeting.eligible(AGGRESSIVE, calm));
        assertFalse(NpcTargeting.eligible(DEFENSIVE, calm));
        var angry = new NpcTargeting.Candidate(true, true, true, true, false, 5, true);
        assertTrue(NpcTargeting.eligible(AGGRESSIVE, angry), "an angry enderman going for the player is fair game");
    }

    @Test void onlyHostiles() {
        var animal = new NpcTargeting.Candidate(false, false, false, true, true, 2, true);
        assertFalse(NpcTargeting.eligible(AGGRESSIVE, animal));
        assertFalse(NpcTargeting.eligible(PASSIVE, zombie(2)));
    }

    @Test void aggressiveFightsVisibleHostilesClose() {
        assertTrue(NpcTargeting.eligible(AGGRESSIVE, zombie(11)));
        assertFalse(NpcTargeting.eligible(AGGRESSIVE, zombie(30)), "not 30 blocks away");
        assertFalse(NpcTargeting.eligible(AGGRESSIVE, new NpcTargeting.Candidate(true, false, false, false, false, 6, false)),
                "not through walls");
    }

    @Test void defensiveOnlyFightsThreats() {
        assertFalse(NpcTargeting.eligible(DEFENSIVE, zombie(4)));
        assertTrue(NpcTargeting.eligible(DEFENSIVE, new NpcTargeting.Candidate(true, false, false, true, false, 9, false)));
        assertTrue(NpcTargeting.eligible(DEFENSIVE, new NpcTargeting.Candidate(true, false, false, false, true, 9, true)));
        assertFalse(NpcTargeting.eligible(DEFENSIVE, new NpcTargeting.Candidate(true, false, false, true, false, 11, true)));
    }

    @Test void attackersAndThreatsFirst() {
        var attacker = new NpcTargeting.Candidate(true, false, false, false, true, 9, true);
        var threat = new NpcTargeting.Candidate(true, false, false, true, false, 6, true);
        assertTrue(NpcTargeting.rank(attacker) < NpcTargeting.rank(threat));
        assertTrue(NpcTargeting.rank(threat) < NpcTargeting.rank(zombie(1)));
        assertTrue(NpcTargeting.rank(zombie(2)) < NpcTargeting.rank(zombie(5)));
    }

    @Test void leash() {
        assertTrue(NpcTargeting.keepChasing(NpcSettings.Movement.FOLLOW, 10, 12));
        assertFalse(NpcTargeting.keepChasing(NpcSettings.Movement.FOLLOW, 30, 12), "target far from the player");
        assertFalse(NpcTargeting.keepChasing(NpcSettings.Movement.FOLLOW, 10, 25), "NPC far from the player");
        assertTrue(NpcTargeting.keepChasing(NpcSettings.Movement.GOTO, 15, 0));
        assertFalse(NpcTargeting.keepChasing(NpcSettings.Movement.GOTO, 17, 0));
        assertFalse(NpcTargeting.keepChasing(NpcSettings.Movement.STAND, 8, 0));
    }
}
