package ekuzo.crazyworldprogression.config;

import org.junit.jupiter.api.Test;

import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class IdsTest {
    @Test
    void namesBecomeLowercaseIdsWithUmlautsSpelledOut() {
        assertEquals("die_hoehle_der_oelmaenner", Ids.slug("Die Höhle der Ölmänner"));
        assertEquals("grosse_strasse", Ids.slug("  Große Straße! "));
        assertEquals("cafe_noel", Ids.slug("Café Noël"));
        assertEquals("tier_1", Ids.slug("Tier #1"));
        assertEquals("unnamed", Ids.slug("!!!"));
    }

    @Test
    void longNamesAreCut() {
        String id = Ids.slug("a ".repeat(60));
        assertEquals(true, id.length() <= Ids.MAX_LENGTH && !id.endsWith("_"));
    }

    @Test
    void takenIdsGetANumber() {
        Set<String> taken = Set.of("gate", "gate_2");
        assertEquals("gate_3", Ids.unique("Gate", taken::contains));
        assertEquals("wall", Ids.unique("Wall", taken::contains));
    }

    @Test
    void aNameIsRequired() {
        assertThrows(IllegalArgumentException.class, () -> Ids.requireName("  "));
        assertEquals("Gate", Ids.requireName(" Gate "));
    }
}
