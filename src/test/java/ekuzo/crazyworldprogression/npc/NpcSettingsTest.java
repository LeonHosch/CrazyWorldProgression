package ekuzo.crazyworldprogression.npc;

import org.junit.jupiter.api.Test;

import static ekuzo.crazyworldprogression.npc.NpcSettings.Combat.*;
import static ekuzo.crazyworldprogression.npc.NpcSettings.Movement.*;
import static ekuzo.crazyworldprogression.npc.NpcSettings.Vulnerability.*;
import static org.junit.jupiter.api.Assertions.*;

class NpcSettingsTest {
    @Test void modesArePresets() {
        assertEquals(new NpcSettings(STAND, INVULNERABLE, PASSIVE), NpcSettings.preset("normal", null));
        assertEquals(new NpcSettings(GOTO, DOWNABLE, DEFENSIVE), NpcSettings.preset("escort", null));
        assertEquals(new NpcSettings(FOLLOW, DOWNABLE, AGGRESSIVE), NpcSettings.preset("Follow", null));
    }

    @Test void mortalKeepsMovementAndCombat() {
        NpcSettings escort = NpcSettings.preset("escort", null);
        assertEquals(new NpcSettings(GOTO, MORTAL, DEFENSIVE), NpcSettings.preset("mortal", escort));
        assertEquals("mortal", NpcSettings.preset("mortal", escort).modeName());
    }

    @Test void singleSettingsChangeAndNameTheirMode() {
        NpcSettings settings = NpcSettings.NORMAL.with("goto", "downable", "defensive");
        assertEquals("escort", settings.modeName());
        assertEquals("custom", NpcSettings.NORMAL.with(null, null, "aggressive").modeName());
        assertEquals("stand · invulnerable · aggressive", NpcSettings.NORMAL.with(null, null, "aggressive").describe());
        assertThrows(IllegalArgumentException.class, () -> NpcSettings.NORMAL.with("fly", null, null));
        assertThrows(IllegalArgumentException.class, () -> NpcSettings.preset("guard", null));
    }

    @Test void reviveProgress() {
        assertEquals(0, ReviveProgress.percent(0, 100));
        assertEquals(50, ReviveProgress.percent(50, 100));
        assertEquals(100, ReviveProgress.percent(130, 100));
        assertEquals("[■■■■□□□□□□] 40%", ReviveProgress.bar(40));
    }
}
