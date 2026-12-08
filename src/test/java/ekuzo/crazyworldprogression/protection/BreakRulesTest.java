package ekuzo.crazyworldprogression.protection;

import net.minecraft.core.BlockPos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class BreakRulesTest {
    static final String WORLD = "crazy-world-progression:slot_1";

    @AfterEach void reset() { BreakRules.reset(); }

    private static BreakRules.Rule rule(BreakRules.Kind kind, String name, BreakRules.Shape shape, List<String> blocks) {
        return new BreakRules.Rule(kind, name, shape, BreakRules.normalize(blocks), true);
    }

    @Test void normalizesIdsAndTags() {
        assertEquals(List.of("minecraft:stone", "#minecraft:logs", "mymod:ore"),
                BreakRules.normalize(List.of("Stone", "#logs", "mymod:ore", " ")));
        assertThrows(IllegalArgumentException.class, () -> BreakRules.normalize(List.of("bad block")));
    }

    @Test void boxesAndCylindersContainBlocks() {
        BreakRules.Shape box = BreakRules.Shape.box(new BlockPos(8, 2, 1), new BlockPos(6, 0, -1));
        assertTrue(box.contains(new BlockPos(6, 0, -1)), "corners are inside");
        assertTrue(box.contains(new BlockPos(8, 2, 1)));
        assertFalse(box.contains(new BlockPos(9, 1, 0)));
        assertArrayEquals(new BlockPos[] {new BlockPos(6, 0, -1), new BlockPos(8, 2, 1)}, box.corners());

        BreakRules.Shape cylinder = BreakRules.Shape.cylinder(0.5, 64, 0.5, 3, 2);
        assertTrue(cylinder.contains(new BlockPos(0, 64, 0)));
        assertTrue(cylinder.contains(new BlockPos(3, 65, 0)));
        assertFalse(cylinder.contains(new BlockPos(3, 64, 3)), "outside the circle");
        assertFalse(cylinder.contains(new BlockPos(0, 68, 0)), "above it");
    }

    @Test void rulesMatchAreaAndBlockTypes() {
        BreakRules.Shape mine = BreakRules.Shape.box(new BlockPos(0, 0, 0), new BlockPos(4, 4, 4));
        BreakRules.put(WORLD, "a", rule(BreakRules.Kind.BREAK, "mine", mine, List.of("stone", "#minecraft:iron_ores")));
        BreakRules.put(WORLD, "a", rule(BreakRules.Kind.BREAK, "leaves", null, List.of("#leaves")));
        BreakRules.put(WORLD, "a", rule(BreakRules.Kind.PLACE, "bridge", mine, List.of("#planks")));
        BlockPos inside = new BlockPos(2, 2, 2), outside = new BlockPos(10, 2, 2);

        assertNotNull(BreakRules.find(WORLD, "a", BreakRules.Kind.BREAK, inside, "minecraft:stone", List.of()));
        assertNotNull(BreakRules.find(WORLD, "a", BreakRules.Kind.BREAK, inside, "minecraft:iron_ore", List.of("minecraft:iron_ores")));
        assertNull(BreakRules.find(WORLD, "a", BreakRules.Kind.BREAK, inside, "minecraft:dirt", List.of()), "not one of the types");
        assertNull(BreakRules.find(WORLD, "a", BreakRules.Kind.BREAK, outside, "minecraft:stone", List.of()), "outside the area");
        assertEquals("leaves", BreakRules.find(WORLD, "a", BreakRules.Kind.BREAK, outside, "minecraft:oak_leaves",
                List.of("minecraft:leaves")).name(), "no area: everywhere");

        assertNotNull(BreakRules.find(WORLD, "a", BreakRules.Kind.PLACE, inside, "minecraft:oak_planks", List.of("minecraft:planks")));
        assertNull(BreakRules.find(WORLD, "a", BreakRules.Kind.PLACE, inside, "minecraft:stone", List.of()), "place rules are separate");
        assertNull(BreakRules.find("minecraft:overworld", "", BreakRules.Kind.BREAK, inside, "minecraft:stone", List.of()),
                "other worlds have their own rules");
    }

    @Test void denyRemovesOneOrAllOfAKind() {
        BreakRules.put(WORLD, "a", rule(BreakRules.Kind.BREAK, "one", null, List.of("stone")));
        BreakRules.put(WORLD, "a", rule(BreakRules.Kind.BREAK, "two", null, List.of("dirt")));
        BreakRules.put(WORLD, "a", rule(BreakRules.Kind.PLACE, "one", null, List.of("dirt")));
        assertEquals(1, BreakRules.remove(WORLD, "a", BreakRules.Kind.BREAK, "one"));
        assertEquals(0, BreakRules.remove(WORLD, "a", BreakRules.Kind.BREAK, "missing"));
        assertEquals(2, BreakRules.rules(WORLD, "a").size());
        assertEquals(1, BreakRules.remove(WORLD, "a", BreakRules.Kind.BREAK, null));
        assertEquals(List.of(BreakRules.Kind.PLACE), BreakRules.rules(WORLD, "a").stream().map(BreakRules.Rule::kind).toList());
    }

    @Test void rulesEndWithTheirInstance() {
        BreakRules.put(WORLD, "first", rule(BreakRules.Kind.BREAK, "mine", null, List.of()));
        assertEquals(1, BreakRules.rules(WORLD, "first").size());
        assertEquals(List.of(), BreakRules.rules(WORLD, "second"), "a new instance in the slot starts without rules");
        assertEquals(List.of(), BreakRules.rules(WORLD, "first"), "and the old ones are gone");
        BreakRules.put(WORLD, "second", rule(BreakRules.Kind.BREAK, "mine", null, List.of()));
        BreakRules.put(WORLD, "second", rule(BreakRules.Kind.BREAK, "mine", null, List.of("stone")));
        assertEquals(List.of("minecraft:stone"), BreakRules.rules(WORLD, "second").getFirst().blocks(), "same name replaces");
    }
}
