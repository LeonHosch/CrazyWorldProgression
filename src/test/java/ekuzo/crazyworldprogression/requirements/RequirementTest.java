package ekuzo.crazyworldprogression.requirements;

import org.junit.jupiter.api.Test;
import org.yaml.snakeyaml.Yaml;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class RequirementTest {
    private static List<Requirement> parse(String yaml) { return Requirement.parseList(new Yaml().load(yaml), "test"); }

    @Test void readsEveryKind() {
        List<Requirement> requirements = parse("""
                - quest: Rescue_Miller
                - skill: Farming
                  level: 3
                - achievement: story/mine_stone
                - reputation: mira
                - reputation: ella
                  min: 5
                  max: 20
                - clan: true
                  level: 2
                  members: 3
                - stat: season_week
                  min: 3
                - old_quest
                """);
        double inf = Double.POSITIVE_INFINITY;
        assertEquals(List.of(Requirement.quest("rescue_miller"),
                new Requirement(Requirement.Kind.SKILL, "farming", 3, inf),
                new Requirement(Requirement.Kind.ADVANCEMENT, "minecraft:story/mine_stone", -inf, inf),
                new Requirement(Requirement.Kind.REPUTATION, "mira", 1, inf),
                new Requirement(Requirement.Kind.REPUTATION, "ella", 5, 20),
                new Requirement(Requirement.Kind.CLAN, "", -inf, inf),
                new Requirement(Requirement.Kind.CLAN_LEVEL, "", 2, inf),
                new Requirement(Requirement.Kind.CLAN_MEMBERS, "", 3, inf),
                new Requirement(Requirement.Kind.STAT, "season_week", 3, inf),
                Requirement.quest("old_quest")), requirements);
        assertEquals("Farming level 3+", requirements.get(1).describe());
        assertEquals("reputation with ella 5 to 20", requirements.get(4).describe());
        assertEquals("season_week 3+", requirements.get(8).describe());
        assertEquals(List.of(), parse("[]"));
    }

    @Test void rejectsBrokenRequirements() {
        assertThrows(IllegalArgumentException.class, () -> parse("- skill: juggling\n  level: 2\n"), "unknown skill");
        assertThrows(IllegalArgumentException.class, () -> parse("- skill: farming\n"), "skill without level");
        assertThrows(IllegalArgumentException.class, () -> parse("- stat: week\n"), "stat without bounds");
        assertThrows(IllegalArgumentException.class, () -> parse("- stat: Week Two\n  min: 1\n"), "bad stat name");
        assertThrows(IllegalArgumentException.class, () -> parse("- quest: a\n  skill: farming\n"), "two kinds in one entry");
        assertThrows(IllegalArgumentException.class, () -> parse("- level: 3\n"), "no kind");
        assertThrows(IllegalArgumentException.class, () -> parse("- stat: week\n  min: 5\n  max: 2\n"), "min above max");
    }

    @Test void boundsAreInclusiveAndOpenWhenLeftOut() {
        List<Requirement> range = parse("- stat: season_week\n  min: 3\n  max: 5\n");
        Requirement week = range.getFirst();
        for (long value = 0; value < 8; value++) {
            long current = value;
            Facts facts = new Facts() { @Override public long stat(String name) { return current; } };
            assertEquals(value >= 3 && value <= 5, week.met(facts), "week " + value);
        }
        Requirement capped = parse("- stat: deaths\n  max: 2\n").getFirst();
        assertTrue(capped.met(Facts.NONE), "0 is at most 2");
        assertEquals("deaths at most 2", capped.describe());
        Facts withQuest = Facts.NONE.withQuests(quest -> quest.equals("a"));
        assertTrue(Requirement.quest("a").met(withQuest));
        assertFalse(Requirement.quest("b").met(withQuest));
        assertEquals(List.of(Requirement.quest("b")), Requirement.missing(List.of(Requirement.quest("a"), Requirement.quest("b")), withQuest));
    }

    @Test void builtInStatsCountTheSeason() {
        assertEquals(1L, ServerStats.builtIn("season_day", 100, 100, 0));
        assertEquals(1L, ServerStats.builtIn("season_week", 100, 106, 0), "days 0-6 are week 1");
        assertEquals(3L, ServerStats.builtIn("season_week", 100, 114, 0), "day 14 starts week 3");
        assertEquals(1L, ServerStats.builtIn("season_week", 100, 90, 0), "before the start counts as the first day");
        assertEquals(42L, ServerStats.builtIn("world_day", 0, 0, 42));
        assertNull(ServerStats.builtIn("bridge_repaired", 0, 0, 0));
        assertTrue(ServerStats.validName("season_week"));
        assertFalse(ServerStats.validName("Season Week"));
    }
}
