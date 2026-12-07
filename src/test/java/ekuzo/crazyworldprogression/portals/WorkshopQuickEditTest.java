package ekuzo.crazyworldprogression.portals;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import ekuzo.crazyworldprogression.mobforge.script.MobScriptCode;
import java.util.List;
import org.junit.jupiter.api.Test;

class WorkshopQuickEditTest {
    private static final String SOURCE = String.join("\n",
            "script quick",
            "eventbox(name=\"gate\", min={\"x\":0,\"y\":64,\"z\":0}, max={\"x\":2,\"y\":66,\"z\":2})  # first gate",
            "if players_in(\"gate\") >= 1:",
            "    message(text=\"gate\")",
            "mob_spawn(template=\"zombie\", location={\"x\":1,\"y\":64,\"z\":1}, tag=\"adds\")");

    @Test
    void readsAndReplacesNamesAndTags() {
        String box = "eventbox(name=\"gate\", min={\"x\":0,\"y\":0,\"z\":0})";
        assertEquals("gate", WorkshopQuickEdit.nameOf(box));
        assertEquals("adds", WorkshopQuickEdit.nameOf("mob_spawn(template=\"z\", tag=\"adds\")"));
        assertNull(WorkshopQuickEdit.nameOf("say(text=\"hi\")"));
        assertEquals("eventbox(name=\"gate_2\", min={\"x\":0,\"y\":0,\"z\":0})",
                WorkshopQuickEdit.withName(box, WorkshopQuickEdit.numbered("gate_#", 1)));
        assertEquals("m(tag=\"x\", name=\"b\")", WorkshopQuickEdit.withName("m(tag=\"x\", name=\"a\")", "b"));
        assertEquals("say(text=\"hi\")", WorkshopQuickEdit.withName("say(text=\"hi\")", "b"));
    }

    @Test
    void appliesEditsAndRenamesQuotedUses() {
        MobScriptCode code = new MobScriptCode();
        code.decode(SOURCE);
        assertEquals(1, code.stepLine(SOURCE, 0));
        String original = SOURCE.split("\n")[1];
        String edited = WorkshopQuickEdit.withName(original, "gate_1");
        WorkshopQuickEdit.Applied applied = WorkshopQuickEdit.apply(SOURCE,
                List.of(new WorkshopQuickEdit.Entry("quick #1", "quick", 1, original, edited)), true);
        assertNull(applied.conflict());
        assertEquals(1, applied.changed());
        assertEquals(2, applied.references());
        assertEquals(SOURCE.replace("\"gate\"", "\"gate_1\""), applied.source());
        code.decode(applied.source());
        WorkshopQuickEdit.Applied only = WorkshopQuickEdit.apply(SOURCE,
                List.of(new WorkshopQuickEdit.Entry("quick #1", "quick", 1, original, edited)), false);
        assertEquals(0, only.references());
        assertEquals(SOURCE.replaceFirst("\"gate\"", "\"gate_1\""), only.source());
    }

    @Test
    void refusesStaleLines() {
        WorkshopQuickEdit.Applied applied = WorkshopQuickEdit.apply(SOURCE,
                List.of(new WorkshopQuickEdit.Entry("quick #1", "quick", 1, "eventbox(name=\"old\")", "x()")), true);
        assertNotNull(applied.conflict());
        assertEquals(SOURCE, applied.source());
    }
}
