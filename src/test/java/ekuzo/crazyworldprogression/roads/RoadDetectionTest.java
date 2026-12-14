package ekuzo.crazyworldprogression.roads;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RoadDetectionTest {
    private static void put(Long2ObjectOpenHashMap<short[]> chunks, int x, int z, int speed) {
        long key = RoadDetection.chunkKey(x >> 4, z >> 4);
        short[] speeds = chunks.get(key);
        if (speeds == null) chunks.put(key, speeds = new short[256]);
        speeds[RoadDetection.index(x, z)] = (short) speed;
    }

    @Test
    void longRoadCountsAndPatchesDoNot() {
        Long2ObjectOpenHashMap<short[]> raw = new Long2ObjectOpenHashMap<>();
        for (int x = -20; x < 20; x++) put(raw, x, 5, 130);           // 40 blocks long, crosses chunks
        for (int x = 100; x < 104; x++) for (int z = 100; z < 104; z++) put(raw, x, z, 130); // a 4x4 square
        put(raw, 300, 300, 130);                                          // a single block
        var roads = RoadDetection.roads(raw, 24, 24, 2);
        assertEquals(130, RoadDetection.speedAt(roads, 0, 5));
        assertEquals(130, RoadDetection.speedAt(roads, -20, 5));
        assertEquals(0, RoadDetection.speedAt(roads, 101, 101));
        assertEquals(0, RoadDetection.speedAt(roads, 300, 300));
    }

    @Test
    void smallGapsAreBridged() {
        Long2ObjectOpenHashMap<short[]> raw = new Long2ObjectOpenHashMap<>();
        for (int x = 0; x < 15; x++) put(raw, x, 0, 120);
        for (int x = 17; x < 30; x++) put(raw, x, 0, 120);             // a gap of 2 at x = 15, 16
        assertTrue(RoadDetection.speedAt(RoadDetection.roads(raw, 24, 24, 2), 0, 0) > 0);
        assertFalse(RoadDetection.speedAt(RoadDetection.roads(raw, 24, 24, 1), 0, 0) > 0);
    }

    @Test
    void settingsParse() {
        RoadSettings.Values values = RoadSettings.parse("""
                default_speed: 90
                blocks:
                  dirt_path: 140
                  minecraft:gravel: 110
                detection: {min_length: 30}
                """);
        assertEquals(90, values.speed("minecraft:stone"));
        assertEquals(140, values.speed("minecraft:dirt_path"));
        assertTrue(values.road("minecraft:gravel"));
        assertEquals(30, values.minLength());
        assertEquals(24, values.minBlocks());
        assertEquals(RoadSettings.DEFAULT.road("minecraft:dirt_path"), true);
    }
}
