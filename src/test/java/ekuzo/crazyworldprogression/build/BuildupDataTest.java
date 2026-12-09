package ekuzo.crazyworldprogression.build;

import com.mojang.serialization.JsonOps;
import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class BuildupDataTest {
    @Test void offRestoresTheRulesFromBeforeOn() {
        BuildupData data = new BuildupData();
        data.begin(Map.of("minecraft:advance_time", "true", "minecraft:random_tick_speed", "3"));
        assertTrue(data.active());
        assertEquals(Map.of("minecraft:advance_time", "true", "minecraft:random_tick_speed", "3"), data.end());
        assertFalse(data.active());
        assertEquals(Map.of(), data.savedRules());
    }

    @Test void applyingAgainAfterARestartKeepsTheFirstValues() {
        BuildupData data = new BuildupData();
        data.begin(Map.of("minecraft:advance_time", "true"));
        // After a restart the rules already hold buildup values; those must not replace the saved ones.
        data.begin(Map.of("minecraft:advance_time", "false", "minecraft:keep_inventory", "false"));
        assertEquals(Map.of("minecraft:advance_time", "true", "minecraft:keep_inventory", "false"), data.end());
    }

    @Test void stateSurvivesTheFile() {
        BuildupData data = new BuildupData();
        data.begin(Map.of("minecraft:spawn_mobs", "true"));
        var json = BuildupData.CODEC.encodeStart(JsonOps.INSTANCE, data).getOrThrow();
        BuildupData read = BuildupData.CODEC.parse(JsonOps.INSTANCE, json).getOrThrow();
        assertTrue(read.active());
        assertEquals(Map.of("minecraft:spawn_mobs", "true"), read.savedRules());
        BuildupData empty = BuildupData.CODEC.parse(JsonOps.INSTANCE, new com.google.gson.JsonObject()).getOrThrow();
        assertFalse(empty.active());
    }
}
