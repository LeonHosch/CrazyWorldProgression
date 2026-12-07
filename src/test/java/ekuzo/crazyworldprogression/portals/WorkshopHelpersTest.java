package ekuzo.crazyworldprogression.portals;

import ekuzo.crazyworldprogression.mobforge.script.MobScript;
import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class WorkshopHelpersTest {
    @Test void movingShiftsTheHelperButNotItsTarget() {
        var portal = (MobScript.PortalLocationStep) WorkshopHelpers.shifted(new MobScript.PortalLocationStep(
                Identifier.parse("cwp:exit"), "add", "a", new MobScript.Position(1, 2, 3),
                new MobScript.Position(10, 20, 30)), 1, -1, 5);
        assertEquals(new MobScript.Position(2, 1, 8), portal.position());
        assertEquals(new MobScript.Position(10, 20, 30), portal.target());
        var box = (MobScript.EventBoxStep) WorkshopHelpers.shifted(new MobScript.EventBoxStep("gate",
                new MobScript.Position(0, 0, 0), new MobScript.Position(2, 2, 2)), 0, 0, -1);
        assertEquals(new MobScript.Position(0, 0, -1), box.min());
        assertEquals(new MobScript.Position(2, 2, 1), box.max());
        var building = (MobScript.BuildingStep) WorkshopHelpers.shifted(new MobScript.BuildingStep(
                Identifier.parse("cwp:wall"), "add", new MobScript.Position(0, 0, 0), "replace"), 0, 5, 0);
        assertEquals("replace", building.mode());
        assertNull(WorkshopHelpers.shifted(new MobScript.WaitDurationStep(20), 1, 0, 0));
    }

    @Test void stepsBelongToTheEncounterTheyAreIn() {
        var steps = new ekuzo.crazyworldprogression.mobforge.script.MobScriptCode().decode("""
                script raid
                wait(duration="1s")
                encounter_start(name="crystal")
                wait(duration="1s")
                encounter_end()
                encounter_start()
                encounter_start()
                """).steps();
        assertEquals(java.util.List.of("", "crystal", "crystal", "crystal", "encounter 2", "encounter 3"),
                WorkshopHelpers.encounters(steps, ""));
        assertEquals("inherited", WorkshopHelpers.encounters(steps, "inherited").getFirst());
    }

    @Test void scriptAndEncounterFiltersHideOnlyScriptHelpers() {
        var helper = WorkshopHelpers.Helper.point("event_box", "gate", "a #1", 0, 0, 0);
        assertTrue(WorkshopHelpers.visible(helper, java.util.Set.of("a"), java.util.Set.of(WorkshopHelpers.OUTSIDE)));
        var scoped = new WorkshopHelpers.Helper("event_box", "gate", "a #1", "point", 0, 0, 0, 0, 0, 0, 0, 0, false,
                0, 0, 0, "a", "");
        assertFalse(WorkshopHelpers.visible(scoped, java.util.Set.of("a"), java.util.Set.of()));
        assertFalse(WorkshopHelpers.visible(scoped, java.util.Set.of(), java.util.Set.of(WorkshopHelpers.OUTSIDE)));
        assertTrue(WorkshopHelpers.visible(scoped, java.util.Set.of("b"), java.util.Set.of("crystal")));
    }
}
