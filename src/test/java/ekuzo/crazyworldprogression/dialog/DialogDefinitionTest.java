package ekuzo.crazyworldprogression.dialog;

import ekuzo.crazyworldprogression.config.DefinitionFolder;
import ekuzo.crazyworldprogression.script.lang.Builtin;
import ekuzo.crazyworldprogression.script.lang.ScriptError;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;

import static org.junit.jupiter.api.Assertions.*;

class DialogDefinitionTest {
    static final String GUARD = """
            id: guard_intro
            start: greet
            entries:
              - if: quest_step("rescue_miller") == "report"
                node: report
            nodes:
              greet:
                speaker: Gate Guard
                text: Halt, {player}!
                options:
                  - text: Have you seen the miller?
                    if: not quest_done("rescue_miller")
                    do:
                      - quest_start("rescue_miller")
                      - set_var("asked", 1)
                    next: miller
                  - text: Farewell.
              miller:
                text: He went to the old cave.
                options:
                  - text: I will find him.
                    call: miller_events.wolves
                    run_script: cave_ambience
                    next: end
              report:
                text: You found him?
                options:
                  - text: He is safe.
                    do: quest_progress("rescue_miller", "report")
            """;
    static final DefinitionFolder<DialogDefinition> FOLDER = new DefinitionFolder<>("dialog", Path.of("unused"),
            DialogDefinition::parse, DialogDefinition::id);

    /** quest_step / quest_done answer from a fake log; quest_start, set_var and the rest record what they were asked. */
    static final class Fake {
        String step;
        boolean done;
        final List<String> calls = new ArrayList<>();
        final Map<String, Object> vars = new HashMap<>();

        Function<String, Object> natives() {
            return name -> switch (name) {
                case "quest_step" -> new Builtin(name, (run, args) -> step);
                case "quest_done" -> new Builtin(name, (run, args) -> done);
                case "set_var" -> new Builtin(name, (run, args) -> {
                    vars.put(args.requireString(0, "name"), args.get(1, "value"));
                    return null;
                });
                case "wait" -> new Builtin(name, (run, args) -> {
                    run.suspend("wait");
                    return null;
                });
                case "quest_start", "quest_progress" -> new Builtin(name, (run, args) -> {
                    calls.add(name + " " + args.positional());
                    return 1L;
                });
                default -> null;
            };
        }
    }

    static final Map<String, Object> GLOBALS = Map.of("player", "Steve", "npc", "gate_guard");

    @Test void readsNodesOptionsAndEntries() {
        DialogDefinition dialog = FOLDER.parse(GUARD, "x");
        assertEquals("guard_intro", dialog.id());
        assertEquals("greet", dialog.start());
        assertEquals(3, dialog.nodes().size());
        assertEquals(1, dialog.entries().size());
        assertEquals("report", dialog.entries().getFirst().node());
        DialogDefinition.Node greet = dialog.nodes().get("greet");
        assertEquals("Gate Guard", greet.speaker());
        assertEquals(2, greet.options().size());
        assertEquals("miller", greet.options().get(0).next());
        assertEquals(DialogDefinition.END, greet.options().get(1).next(), "next defaults to end");
        assertNull(greet.options().get(1).condition());
        DialogDefinition.Option go = dialog.nodes().get("miller").options().getFirst();
        assertEquals("miller_events.wolves", go.call());
        assertEquals("cave_ambience", go.runScript());
        assertEquals("", dialog.nodes().get("report").speaker(), "no speaker: the NPC's name is used");
    }

    @Test void conditionsUseTheTalkingPlayersState() {
        DialogDefinition dialog = FOLDER.parse(GUARD, "x");
        Fake fake = new Fake();
        DialogDefinition.Code entry = dialog.entries().getFirst().condition();
        assertFalse(DialogScript.test(entry, fake.natives(), GLOBALS));
        fake.step = "report";
        assertTrue(DialogScript.test(entry, fake.natives(), GLOBALS));
        DialogDefinition.Code ask = dialog.nodes().get("greet").options().getFirst().condition();
        assertTrue(DialogScript.test(ask, fake.natives(), GLOBALS));
        fake.done = true;
        assertFalse(DialogScript.test(ask, fake.natives(), GLOBALS));
        assertTrue(DialogScript.test(null, fake.natives(), GLOBALS), "no condition: always shown");
        assertTrue(DialogScript.test(DialogDefinition.condition("player == \"Steve\" and npc == \"gate_guard\"", "t"),
                fake.natives(), GLOBALS), "player and npc are set");
    }

    @Test void actionsRunInOrder() {
        DialogDefinition dialog = FOLDER.parse(GUARD, "x");
        Fake fake = new Fake();
        DialogScript.run(dialog.nodes().get("greet").options().getFirst().action(), fake.natives(), GLOBALS);
        assertEquals(List.of("quest_start [rescue_miller]"), fake.calls);
        assertEquals(1L, fake.vars.get("asked"));
        DialogScript.run(dialog.nodes().get("report").options().getFirst().action(), fake.natives(), GLOBALS);
        assertEquals("quest_progress [rescue_miller, report]", fake.calls.get(1));
    }

    @Test void dialogCodeCannotWaitOrLoopForever() {
        Fake fake = new Fake();
        ScriptError waits = assertThrows(ScriptError.class,
                () -> DialogScript.run(DialogDefinition.action("wait(\"1s\")", "t"), fake.natives(), GLOBALS));
        assertTrue(waits.reason().contains("cannot wait"), waits.reason());
        ScriptError loops = assertThrows(ScriptError.class,
                () -> DialogScript.run(DialogDefinition.action(List.of("while True:", "    pass"), "t"), fake.natives(), GLOBALS));
        assertTrue(loops.reason().contains("too long"), loops.reason());
        assertThrows(ScriptError.class,
                () -> DialogScript.test(DialogDefinition.condition("unknown_function()", "t"), fake.natives(), GLOBALS));
    }

    @Test void rejectsBrokenDialogs() {
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse("id: a\n", "a"), "no nodes");
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse("start: b\nnodes:\n  a:\n    text: Hi\n", "a"), "start missing");
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse(
                "nodes:\n  a:\n    options:\n      - text: Go\n        next: b\n", "a"), "next missing");
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse(
                "nodes:\n  a:\n    options:\n      - next: end\n", "a"), "option without text");
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse(
                "nodes:\n  a:\n    options:\n      - text: Go\n        call: nodot\n", "a"), "call without function");
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse(
                "nodes:\n  a:\n    options:\n      - text: Go\n        if: quest_done(\n", "a"), "condition does not compile");
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse(
                "entries:\n  - node: a\nnodes:\n  a:\n    text: Hi\n", "a"), "entry without if");
        assertThrows(IllegalArgumentException.class, () -> FOLDER.parse(
                "entries:\n  - if: True\n    node: b\nnodes:\n  a:\n    text: Hi\n", "a"), "entry node missing");
    }

    @Test void fillsPlaceholdersAndReadsVariables() {
        assertEquals("Halt, Steve! I am Guard.", DialogText.fill("Halt, {player}! I am {npc}.", "Steve", "Guard"));
        assertEquals(3L, DialogText.parse("3"));
        assertEquals(2.5, DialogText.parse("2.5"));
        assertEquals(true, DialogText.parse("True"));
        assertEquals("met", DialogText.parse("met"));
    }
}
