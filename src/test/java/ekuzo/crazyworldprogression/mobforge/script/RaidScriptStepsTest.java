package ekuzo.crazyworldprogression.mobforge.script;

import net.minecraft.resources.Identifier;
import org.junit.jupiter.api.Test;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

/** The player list, movement, block, vehicle, script and random steps used by multi-course raid encounters. */
class RaidScriptStepsTest {
    private final MobScriptCode code = new MobScriptCode();

    @Test void newStepsDecodeAndRoundTrip() {
        MobScript script = code.decode("""
                script crystal
                players(list="pool", action="set")
                players(list="hell", action="take", from="pool", count=1)
                players(list="pool", action="remove", from="hell")
                players(list="hell", action="clear")
                players(list="pool", action="keep", from="hell")
                variable(name="copy", operation="copy", value="pick")
                variable(name="pick", operation="random", min=1, max=3)
                shuffle(name="route", count=3)
                sequence(name="gate", length=8, answer="pick")
                teleport(player="hell", location={"x":1,"y":64,"z":2}, yaw=90)
                teleport(location={"x":0,"y":64,"z":0})
                set_block(block="minecraft:sculk", location={"x":3,"y":64,"z":3})
                kill(player="hell")
                boat(player="hell", location={"x":5,"y":64,"z":5}, locked=true)
                boat(player="hell", action="remove")
                run_script(script="ice_hell_1")
                run_script(script="ice_hell_2", wait=true)
                stop_script(script="ice_hell_1")
                revive_point(player="hell", location={"x":0,"y":64,"z":9})
                revive_point(player="hell", action="clear")
                wait(condition="count(\\"hell\\") >= 1 and not running(\\"ice_hell_1\\")", timeout="5m")
                """);
        List<MobScript.Step> steps = script.steps();
        assertEquals(new MobScript.PlayersStep("pool", "set", "", 1), steps.get(0));
        assertEquals(new MobScript.PlayersStep("hell", "take", "pool", 1), steps.get(1));
        assertEquals(new MobScript.PlayersStep("hell", "clear", "", 1), steps.get(3));
        assertEquals(new MobScript.PlayersStep("pool", "keep", "hell", 1), steps.get(4));
        assertEquals(new MobScript.VariableStep("copy", "copy", "pick"), steps.get(5));
        assertEquals(new MobScript.VariableStep("pick", "random", "1..3"), steps.get(6));
        assertEquals(new MobScript.ShuffleStep("route", 3), steps.get(7));
        assertEquals(new MobScript.SequenceStep("gate", 8, 3, "pick", 3), steps.get(8));
        assertEquals(new MobScript.TeleportStep("hell", new MobScript.Position(1, 64, 2), 90.0, null), steps.get(9));
        assertEquals(new MobScript.TeleportStep("", new MobScript.Position(0, 64, 0), null, null), steps.get(10));
        assertEquals(new MobScript.SetBlockStep(Identifier.parse("minecraft:sculk"), new MobScript.Position(3, 64, 3)), steps.get(11));
        assertEquals(new MobScript.KillStep("hell"), steps.get(12));
        assertEquals(new MobScript.BoatStep("hell", "add", new MobScript.Position(5, 64, 5),
                MobScript.BoatStep.DEFAULT_TYPE, null, true), steps.get(13));
        assertEquals("remove", ((MobScript.BoatStep) steps.get(14)).action());
        assertEquals(new MobScript.RunScriptStep("ice_hell_2", true), steps.get(16));
        assertEquals(new MobScript.StopScriptStep("ice_hell_1"), steps.get(17));
        assertEquals(new MobScript.RevivePointStep("hell", new MobScript.Position(0, 64, 9)), steps.get(18));
        assertEquals(new MobScript.RevivePointStep("hell", null), steps.get(19));
        assertEquals(script.steps(), code.decode(code.encode(script)).steps());
    }

    @Test void invalidArgumentsAreRejected() {
        assertThrows(IllegalArgumentException.class, () -> code.decode("script x\nplayers(list=\"a\", action=\"remove\")\n"));
        assertThrows(IllegalArgumentException.class, () -> code.decode("script x\nplayers(list=\"a\", action=\"take\", from=\"a\")\n"));
        assertThrows(IllegalArgumentException.class, () -> code.decode("script x\nvariable(name=\"a\", operation=\"random\", min=4, max=3)\n"));
        assertThrows(IllegalArgumentException.class, () -> code.decode("script x\nboat(player=\"a\", action=\"sink\")\n"));
        assertThrows(IllegalArgumentException.class, () -> code.decode("script x\nrun_script(script=\"Bad Id\")\n"));
        assertThrows(IllegalArgumentException.class, () -> code.decode("script x\nsequence(name=\"g\", length=2, answer=\"a\", hits=3)\n"));
    }

    @Test void listAndRunningConditions() {
        ScriptCondition.validate("count(\"hell\") >= 2");
        ScriptCondition.validate("running(\"ice_hell_1\") == false");
        var context = new ScriptCondition.Context(null, Map.of(), Map.of(), Map.of(), Map.of(), Map.of(), Map.of(),
                Map.of(), 0, list -> list.equals("hell") ? 2L : 0L, script -> script.equals("ice_hell_1"),
                list -> list.equals("hell") ? 1L : 0L);
        assertTrue(ScriptCondition.evaluate("standing(\"hell\") == 1", new HashMap<>(), context));
        assertTrue(ScriptCondition.evaluate("count(\"hell\") == 2", new HashMap<>(), context));
        assertFalse(ScriptCondition.evaluate("count(\"sculk\")", new HashMap<>(), context));
        assertTrue(ScriptCondition.evaluate("running(\"ice_hell_1\")", new HashMap<>(), context));
        assertTrue(ScriptCondition.evaluate("running(\"ice_hell_2\") == false", new HashMap<>(), context));
    }

    @Test void shuffleIsAPermutation() {
        Random random = new Random(7);
        for (int run = 0; run < 100; run++)
            assertEquals(List.of(1L, 2L, 3L, 4L), ScriptRandom.shuffle(4, random).stream().sorted().toList());
    }

    @Test void sequenceMakesTheAnswerFirstToReachHits() {
        Random random = new Random(11);
        for (int run = 0; run < 2000; run++) {
            long answer = 1 + random.nextInt(3);
            List<Long> values = ScriptRandom.sequence(8, 3, answer, 3, random);
            assertEquals(8, values.size());
            Map<Long, Integer> seen = new HashMap<>();
            Long first = null;
            for (long value : values) {
                assertTrue(value >= 1 && value <= 3);
                if (seen.merge(value, 1, Integer::sum) == 3 && first == null) first = value;
            }
            assertEquals(answer, first);
        }
    }
}
