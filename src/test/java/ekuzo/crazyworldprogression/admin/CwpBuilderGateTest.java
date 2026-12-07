package ekuzo.crazyworldprogression.admin;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ekuzo.crazyworldprogression.build.BuildAccess;
import java.util.List;
import org.junit.jupiter.api.Test;

class CwpBuilderGateTest {
    @Test
    void buildersOnlyOpenBuildPages() {
        for (String page : List.of("pockets", "pockets/new", "pockets/edit/cwp:a", "pockets/edit/cwp:a/scripts/s",
                "portals", "portals/edit/cwp:p", "buildings/edit/cwp:b", "mobforge/mobs", "mobforge/mobs/edit/@new",
                "mobforge/script-list", "mobforge/scripts/boss/source", "loot_pools", "loot_pools/edit/cwp:l",
                "loot_pools/entry/cwp:l/2", "category|pocket|cwp:a|pockets"))
            assertTrue(CwpBuilderGate.allowedPage(page), page);
        for (String page : List.of("overview", "players", "logs", "pockets/instances", "events", "currencies",
                "skill_trees", "loot_pools/mobs", "fishing", "reforge", "category|currency|cwp:gold|currencies",
                "mobforge/registered", ""))
            assertFalse(CwpBuilderGate.allowedPage(page), page);
    }

    @Test
    void pagesNameTheObjectsTheyEdit() {
        assertEquals(List.of(new CwpBuilderGate.Target(BuildAccess.POCKET, "cwp:a"),
                        new CwpBuilderGate.Target(BuildAccess.SCRIPT, "boss")),
                CwpBuilderGate.pageTargets("pockets/edit/cwp:a/scripts/boss/source"));
        assertEquals(List.of(new CwpBuilderGate.Target(BuildAccess.POCKET, "cwp:a")),
                CwpBuilderGate.pageTargets("pockets/edit/cwp:a/scripts/@new"));
        assertEquals(List.of(new CwpBuilderGate.Target(BuildAccess.LOOT, "cwp:l")),
                CwpBuilderGate.pageTargets("loot_pools/entry/cwp:l/3"));
        assertEquals(List.of(new CwpBuilderGate.Target(BuildAccess.LOOT, "cwp:l")),
                CwpBuilderGate.pageTargets("category|loot_pool|cwp:l|loot_pools"));
        assertEquals(List.of(), CwpBuilderGate.pageTargets("mobforge/mobs/edit/@new"));
        assertEquals(List.of(), CwpBuilderGate.pageTargets("pockets"));
    }

    @Test
    void actionsNameTheirObjects() {
        assertEquals(List.of(new CwpBuilderGate.Target(BuildAccess.POCKET, "cwp:a")),
                CwpBuilderGate.actionTargets("pocket.delete|cwp:a"));
        assertEquals(List.of(new CwpBuilderGate.Target(BuildAccess.PORTAL, "cwp:p")),
                CwpBuilderGate.actionTargets("portal.location.teleport|cwp:p|original"));
        assertEquals(List.of(new CwpBuilderGate.Target(BuildAccess.LOOT, "cwp:l")),
                CwpBuilderGate.actionTargets("loot.entry.save|cwp:l|0"));
        assertEquals(List.of(new CwpBuilderGate.Target(BuildAccess.SCRIPT, "boss")),
                CwpBuilderGate.actionTargets("mob.script.run|boss"));
        assertEquals(List.of(), CwpBuilderGate.actionTargets("pocket.script.remove|boss"));
        assertEquals(List.of(), CwpBuilderGate.actionTargets("loot.mob_reset|minecraft:zombie"));
        assertEquals(List.of(), CwpBuilderGate.actionTargets("pocket.create"));
    }
}
