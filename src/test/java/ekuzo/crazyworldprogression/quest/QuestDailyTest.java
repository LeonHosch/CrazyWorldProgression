package ekuzo.crazyworldprogression.quest;

import org.junit.jupiter.api.Test;

import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class QuestDailyTest {
    private static List<QuestDefinition> quests() {
        List<QuestDefinition> quests = new ArrayList<>();
        for (int i = 0; i < 6; i++) quests.add(QuestLogicTest.parse("daily: village\nsteps:\n  - id: go\n", "village_" + i));
        for (int i = 0; i < 3; i++) quests.add(QuestLogicTest.parse("daily: true\nsteps:\n  - id: go\n", "odd_job_" + i));
        quests.add(QuestLogicTest.parse("steps:\n  - id: go\n", "story"));
        return quests;
    }

    @Test void everyoneGetsTheSameQuestsOnTheSameDay() {
        QuestDaily.Settings settings = new QuestDaily.Settings(4, 1, Map.of("village", 3));
        Set<String> today = QuestDaily.offered(quests(), settings, 20_000);
        assertEquals(today, QuestDaily.offered(quests(), settings, 20_000), "same day, same quests");
        List<QuestDefinition> shuffled = new ArrayList<>(quests());
        java.util.Collections.reverse(shuffled);
        assertEquals(today, QuestDaily.offered(shuffled, settings, 20_000), "the order quests were loaded in does not matter");
        assertEquals(3, today.stream().filter(id -> id.startsWith("village_")).count(), "village offers 3");
        assertEquals(1, today.stream().filter(id -> id.startsWith("odd_job_")).count(), "the daily pool offers the default 1");
        assertFalse(today.contains("story"), "only dailies");
        Set<Set<String>> seen = new HashSet<>();
        for (long day = 20_000; day < 20_030; day++) seen.add(QuestDaily.offered(quests(), settings, day));
        assertTrue(seen.size() > 5, "the selection changes from day to day");
        assertEquals(Set.of(), QuestDaily.offered(quests(), new QuestDaily.Settings(4, 0, Map.of()), 20_000), "count 0 offers none");
    }

    @Test void theQuestDayTurnsAtTheResetHour() {
        ZoneId zone = ZoneId.of("Europe/Berlin");
        ZonedDateTime beforeReset = ZonedDateTime.of(2026, 12, 8, 3, 59, 0, 0, zone);
        ZonedDateTime afterReset = ZonedDateTime.of(2026, 12, 8, 4, 0, 0, 0, zone);
        assertEquals(QuestDaily.day(afterReset, 4) - 1, QuestDaily.day(beforeReset, 4));
        assertEquals(java.time.LocalDate.of(2026, 12, 8).toEpochDay(), QuestDaily.day(afterReset, 4));
        assertEquals(QuestDaily.day(beforeReset, 0), QuestDaily.day(afterReset, 0), "reset at midnight: the same day");
    }

    @Test void readsTheSettings() {
        QuestDaily.Settings settings = QuestDaily.parse("daily_reset_hour: 6\ndaily_count: 2\ndaily_pools:\n  Village: 3\n");
        assertEquals(6, settings.resetHour());
        assertEquals(3, settings.count("village"));
        assertEquals(2, settings.count("other"));
        assertThrows(IllegalArgumentException.class, () -> QuestDaily.parse("daily_reset_hour: 24\n"));
    }
}
