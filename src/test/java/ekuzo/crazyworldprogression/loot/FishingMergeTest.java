package ekuzo.crazyworldprogression.loot;

import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FishingMergeTest {
    private static Identifier id(String value) { return Identifier.parse(value); }

    private static LootPoolData.Entry item(String target, int chance) {
        return new LootPoolData.Entry("item", id(target), chance, 1, 1, 1);
    }

    @Test
    void severalRulesBecomeOnePoolWithConditionsAndTheSameOdds() {
        LootPoolData.Pool common = new LootPoolData.Pool(id("cwp:common"), "Common", "one",
                List.of(item("minecraft:cod", 300), item("minecraft:salmon", 100)));
        LootPoolData.Pool night = new LootPoolData.Pool(id("cwp:night"), "Night", "all",
                List.of(item("minecraft:pufferfish", 2500)));
        List<FishingLootData.Rule> rules = List.of(
                new FishingLootData.Rule(id("cwp:a"), common.id(), "minecraft:river", "", "any", "any", 90),
                new FishingLootData.Rule(id("cwp:b"), night.id(), "minecraft:river", "minecraft:lava", "rain", "night", 10));
        FishingLootService.Merge merge = FishingLootService.merge(rules,
                Map.of(common.id().toString(), common, night.id().toString(), night));
        assertEquals(1, merge.rules().size());
        FishingLootData.Rule rule = merge.rules().getFirst();
        assertEquals("minecraft:river", rule.biome());
        LootPoolData.Pool pool = merge.pools().getFirst();
        assertEquals(rule.pool(), pool.id());
        assertEquals("one", pool.mode());
        // 90 × 3/4, 90 × 1/4 and 10 × 1 (in hundredths).
        assertEquals(List.of(6750, 2250, 1000), pool.entries().stream().map(LootPoolData.Entry::chance).toList());
        LootPoolData.Entry puffer = pool.entries().get(2);
        assertEquals("lava", puffer.liquid());
        assertEquals("night", puffer.time());
        assertEquals("rain", puffer.weather());
        assertTrue(pool.entries().getFirst().always());
        assertFalse(merge.notes().isEmpty());
    }

    @Test
    void aSingleRuleKeepsItsWeightsAndPercentagesBecomeWeights() {
        LootPoolData.Pool all = new LootPoolData.Pool(id("cwp:all"), "All", "all",
                List.of(item("minecraft:cod", 2500), item("minecraft:salmon", 7500)));
        FishingLootService.Merge merge = FishingLootService.merge(List.of(
                        new FishingLootData.Rule(id("cwp:a"), all.id(), "minecraft:ocean", "", "any", "any", 100)),
                Map.of(all.id().toString(), all));
        assertEquals(List.of(2500, 7500), merge.pools().getFirst().entries().stream()
                .map(LootPoolData.Entry::chance).toList());
        assertEquals(id("crazy-world-progression:fishing/minecraft/ocean"), merge.pools().getFirst().id());
    }

    private static LootPoolData.Entry nested(String pool, int chance, String liquid, String time, String weather) {
        return new LootPoolData.Entry("pool", id(pool), chance, 1, 1, 1).when(liquid, time, weather);
    }

    private static Map<String, LootPoolData.Pool> pools(LootPoolData.Pool... pools) {
        Map<String, LootPoolData.Pool> map = new java.util.LinkedHashMap<>();
        for (LootPoolData.Pool pool : pools) map.put(pool.id().toString(), pool);
        return map;
    }

    private static List<String> caught(List<FishingLootData.Rule> rules, Map<String, LootPoolData.Pool> pools,
                                       String liquid, String weather, String time, int roll) {
        return FishingLootService.catchRewards(rules, pools, new FishingLootService.Liquid(liquid, true), weather, time,
                entry -> true, bound -> Math.min(roll, bound - 1)).stream().map(entry -> entry.target().toString()).toList();
    }

    @Test
    void everythingIsWaterFishingUnlessALavaPoolIsAroundIt() {
        LootPoolData.Pool night = new LootPoolData.Pool(id("cwp:night"), "Night", "one",
                List.of(item("minecraft:ink_sac", 100)));
        LootPoolData.Pool lava = new LootPoolData.Pool(id("cwp:lava"), "Lava", "one", List.of(
                item("minecraft:magma_cream", 100), nested("cwp:night", 100, "any", "night", "any")));
        LootPoolData.Pool fish = new LootPoolData.Pool(id("cwp:fish"), "Fish", "one", List.of(
                item("minecraft:cod", 100), nested("cwp:lava", 100, "lava", "any", "any")));
        List<FishingLootData.Rule> rules = List.of(
                new FishingLootData.Rule(id("cwp:r"), fish.id(), "minecraft:river", "", "any", "any", 100));
        Map<String, LootPoolData.Pool> pools = pools(fish, lava, night);
        // Water: only the cod, whatever the roll; the lava group stays closed.
        assertEquals(List.of("minecraft:cod"), caught(rules, pools, "water", "clear", "night", 1_000_000));
        // Lava by day: the cod is a water catch, the night pool is closed: only the magma cream.
        assertEquals(List.of("minecraft:magma_cream"), caught(rules, pools, "lava", "clear", "day", 1_000_000));
        // Lava at night: the pool inside the lava pool is lava fishing too, so the ink sac can be caught.
        assertEquals(List.of("minecraft:ink_sac"), caught(rules, pools, "lava", "clear", "night", 1_000_000));
        // Nothing can bite (not water, not lava), or the player's rank allows nothing.
        assertEquals(List.of(), caught(rules, pools, "", "clear", "day", 0));
        assertEquals(List.of(), FishingLootService.catchRewards(rules, pools,
                new FishingLootService.Liquid("water", true), "clear", "day", entry -> false, bound -> 0));
    }

    @Test
    void conditionsOnItemsAndSeveralConditionsAreSplitIntoNestedPools() {
        LootPoolData.Pool fish = new LootPoolData.Pool(id("cwp:fish"), "Fish", "one", List.of(
                item("minecraft:cod", 100),
                item("minecraft:magma_cream", 50).when("lava", "any", "any"),
                nested("cwp:inner", 25, "lava", "night", "any")));
        LootPoolData.Pool inner = new LootPoolData.Pool(id("cwp:inner"), "Inner", "one", List.of(item("minecraft:ink_sac", 1)));
        List<LootPoolData.Pool> changed = LootPoolService.splitConditions(pools(fish, inner));
        Map<String, LootPoolData.Pool> after = pools(changed.toArray(LootPoolData.Pool[]::new));
        after.putIfAbsent(inner.id().toString(), inner);
        LootPoolData.Pool top = after.get("cwp:fish");
        // The cod stays, the magma cream and the two-condition pool each sit behind one nested pool with their old weight.
        assertEquals(3, top.entries().size());
        assertTrue(top.entries().getFirst().always());
        for (LootPoolData.Entry entry : top.entries().subList(1, 3)) {
            assertEquals("pool", entry.kind());
            assertEquals(1, entry.conditions().size());
        }
        assertEquals(List.of(100, 50, 25), top.entries().stream().map(LootPoolData.Entry::chance).toList());
        after.values().forEach(pool -> pool.entries().forEach(entry -> {
            assertTrue(entry.conditions().size() <= 1);
            if (!entry.kind().equals("pool")) assertTrue(entry.always());
        }));
        List<FishingLootData.Rule> rules = List.of(
                new FishingLootData.Rule(id("cwp:r"), fish.id(), "minecraft:river", "", "any", "any", 100));
        // Lava by day: the magma cream bites, the lava/night chain does not.
        assertEquals(List.of("minecraft:magma_cream"), caught(rules, after, "lava", "clear", "day", 1_000_000));
        assertEquals(List.of("minecraft:ink_sac"), caught(rules, after, "lava", "clear", "night", 1_000_000));
        // Splitting again changes nothing.
        assertTrue(LootPoolService.splitConditions(after).isEmpty());
    }

    @Test
    void oldWaterConditionsMeanAnyLiquidNow() {
        assertTrue(item("minecraft:cod", 1).when("flowing_water", "any", "any").always());
        assertTrue(item("minecraft:cod", 1).when("water", "any", "any").always());
        assertTrue(item("minecraft:cod", 1).when("still_water", "any", "any").always());
    }
}
