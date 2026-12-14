package ekuzo.crazyworldprogression.roads;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

class RoadSettingsTest {
    @Test
    void renderReadsBack() {
        RoadSettings.Values values = new RoadSettings.Values(90, Map.of("minecraft:dirt_path", 140, "minecraft:gravel", 110),
                30, 40, 3, 2.5, 16, 300);
        String yaml = RoadSettings.render(values);
        assertEquals(values, RoadSettings.parse(yaml));
        // The explanations stay in the file.
        assertTrue(yaml.contains("# Mount speed in percent"), yaml);
        assertTrue(yaml.contains("# How much worse walking off-road"), yaml);
        assertTrue(yaml.indexOf("minecraft:dirt_path") < yaml.indexOf("minecraft:gravel"), "blocks sorted");
    }

    @Test
    void defaultsReadBackAndNoBlocks() {
        assertEquals(RoadSettings.DEFAULT, RoadSettings.parse(RoadSettings.render(RoadSettings.DEFAULT)));
        RoadSettings.Values none = new RoadSettings.Values(100, Map.of(), 24, 24, 2, 2.0, 12, 256);
        assertEquals(none, RoadSettings.parse(RoadSettings.render(none)));
    }
}
