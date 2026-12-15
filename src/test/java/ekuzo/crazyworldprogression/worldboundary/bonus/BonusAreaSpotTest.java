package ekuzo.crazyworldprogression.worldboundary.bonus;

import org.junit.jupiter.api.Test;

import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;

class BonusAreaSpotTest {
    @Test
    void radiusGrowsWithTheLevel() {
        BonusAreaData.Spot spot = new BonusAreaData.Spot("minecraft:overworld", 0, 0, 40, "Minas Tirith", Map.of(2, 60.0, 5, 90.0));
        assertEquals(40, spot.radiusAt(0));
        assertEquals(40, spot.radiusAt(1));
        assertEquals(60, spot.radiusAt(2));
        assertEquals(60, spot.radiusAt(4));
        assertEquals(90, spot.radiusAt(5));
        assertEquals(90, spot.radiusAt(12));
    }

    @Test
    void oldSpotsHaveNoNameAndOneSize() {
        BonusAreaData.Spot spot = new BonusAreaData.Spot("minecraft:overworld", 1, 2, 48);
        assertEquals("", spot.title());
        assertEquals(48, spot.radiusAt(7));
    }
}
