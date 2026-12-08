package ekuzo.crazyworldprogression.portals;

import ekuzo.crazyworldprogression.requirements.Requirement;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PortalRequirementsTest {
    @Test void readsRequirementsPerPortal() {
        var parsed = PortalRequirements.parse("""
                # comment
                miller_cave:
                  - stat: season_week
                    min: 3
                crazy-world-progression:raid:
                  - clan: true
                """);
        assertEquals(new Requirement(Requirement.Kind.STAT, "season_week", 3, Double.POSITIVE_INFINITY),
                parsed.get("miller_cave").getFirst());
        assertEquals(Requirement.Kind.CLAN, parsed.get("crazy-world-progression:raid").getFirst().kind());
        assertTrue(PortalRequirements.parse("# nothing yet\n").isEmpty());
        assertThrows(IllegalArgumentException.class, () -> PortalRequirements.parse("cave:\n  - skill: juggling\n    level: 1\n"));
    }
}
