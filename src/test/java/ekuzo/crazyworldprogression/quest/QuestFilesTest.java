package ekuzo.crazyworldprogression.quest;

import com.google.gson.Gson;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** The quest editor rewrites quest files: what it writes must load as the same quest. */
class QuestFilesTest {
    private static final String BRANCHED = """
            id: branched
            title: Two ways
            start: {npc: guard, by_dialog: true}
            outcomes:
              kept:
                text: You kept it.
                rewards:
                  - reputation: guard
                    amount: -5
            steps:
              - id: ask
                text: Ask the guard
                type: talk
                npc: guard
                complete: action
              - id: walk
                text: Go to the well
                type: reach
                location: {x: 10, y: 64, z: -3.5, radius: 4}
                next: done
              - id: keep
                text: Keep it
                type: script
                next: end
                outcome: kept
              - id: done
                text: Report back
                type: deliver
                npc: guard
                item: minecraft:bread
                count: 5
            rewards:
              - currency: crazy-world-progression:gold
                amount: 50
              - clan_xp: 20
            editor:
              nodes: {ask: [0, 0], walk: [240, 0]}
            """;

    @Test
    void writtenFilesLoadAsTheSameQuest() {
        Map<String, Object> fields = QuestFiles.load(BRANCHED);
        Object throughJson = QuestFiles.fromJson(JsonParser.parseString(new Gson().toJson(QuestFiles.toJson(fields))));
        @SuppressWarnings("unchecked")
        String written = QuestFiles.dump((Map<String, Object>) throughJson);
        assertEquals(QuestDefinition.parse(QuestFiles.load(BRANCHED)), QuestDefinition.parse(QuestFiles.load(written)));
        assertTrue(written.contains("location: {x: 10, y: 64, z: -3.5, radius: 4}"), written);
        assertTrue(written.contains("editor:"), written);
    }

    @Test
    void wholeNumbersStayIntegers() {
        Object value = QuestFiles.fromJson(JsonParser.parseString("{\"a\": 3.0, \"b\": 2.5, \"c\": [1, true, \"x\"]}"));
        assertEquals(Map.of("a", 3, "b", 2.5, "c", List.of(1, true, "x")), value);
    }

    @Test
    void starterQuestLoads() {
        QuestDefinition quest = QuestDefinition.parse(QuestFiles.load(QuestFiles.starter("new_one")));
        assertEquals("new_one", quest.id());
        assertEquals(1, quest.steps().size());
    }

    @Test
    void idsAreChecked() {
        assertTrue(QuestFiles.validId("fluch_des_waldes"));
        assertFalse(QuestFiles.validId("../evil"));
        assertFalse(QuestFiles.validId("Upper"));
        assertFalse(QuestFiles.validId(""));
    }
}
