package ekuzo.crazyworldprogression.config;

import org.junit.jupiter.api.Test;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class NamedTest {
    private static List<String> pools() {
        Map<String, String> names = new LinkedHashMap<>();
        names.put("cwp:raid_rewards", "Raid rewards");
        names.put("cwp:boss_chest", "Chest");
        names.put("echeloncore:chest", "Chest");
        names.put("cwp:plain", "");
        return Named.list(names);
    }

    @Test
    void sameNamesShowTheirId() {
        List<String> list = pools();
        assertEquals("Raid rewards", Named.name(list.get(0)));
        assertEquals("Chest (cwp:boss_chest)", Named.name(list.get(1)));
        assertEquals("cwp:plain", list.get(3));
    }

    @Test
    void namesAndIdsBothFindTheId() {
        List<String> list = pools();
        assertEquals("cwp:raid_rewards", Named.idOf(list, "raid REWARDS"));
        assertEquals("cwp:raid_rewards", Named.idOf(list, "raid_rewards"));
        assertEquals("echeloncore:chest", Named.idOf(list, "Chest (echeloncore:chest)"));
        assertEquals("something else", Named.idOf(list, "something else"));
        assertEquals("Raid rewards", Named.nameOf(list, "cwp:raid_rewards"));
        assertEquals("cwp:unknown", Named.nameOf(list, "cwp:unknown"));
        assertTrue(Named.exact(list, "Raid rewards"));
    }
}
