package ekuzo.crazyworldprogression.mobforge.script;

import ekuzo.crazyworldprogression.script.lang.Arguments;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.*;

/** Python-style scripts load as programs whose MobForge commands are checked like old steps. */
class PythonScriptBridgeTest {
	private final MobScriptCode code = new MobScriptCode();

	@Test void tabIndentedScriptLoadsAsProgram() {
		MobScript script = code.decode("""
				script waves
				def wave(size):
				\tfor i in range(size):
				\t\tmessage("Welle " + str(i + 1))
				\t\twait("2s")

				count = 0
				while count < 3:
				\tcount += 1
				\tif count == 1:
				\t\twave(2)
				\telif var("hard") > 0:
				\t\twave(4)
				\telse:
				\t\tlog("leicht", count)
				""");
		assertTrue(script.usesLanguage());
		assertEquals("waves", script.id());
		// Only commands written out in full are listed (for previews and the workshop helpers).
		assertEquals(List.of(new MobScript.WaitDurationStep(40)), script.steps());
	}

	@Test void oldStepScriptsStayOnTheStepExecutor() {
		MobScript script = code.decode("script x\nwait(duration=\"1s\")\n");
		assertFalse(script.usesLanguage());
		assertEquals(1, script.steps().size());
	}

	@Test void unknownCommandInNewScriptNamesItsLine() {
		var error = assertThrows(IllegalArgumentException.class, () -> code.decode("""
				script x
				def go():
				\tdespawn(tag="adds")
				go()
				"""));
		assertEquals("Line 3: unknown command despawn", error.getMessage());
	}

	@Test void writtenOutInputsAreCheckedWhenLoading() {
		var error = assertThrows(IllegalArgumentException.class, () -> code.decode("""
				script x
				for i in range(2):
				\twait(duration="soon")
				"""));
		assertTrue(error.getMessage().startsWith("Line 3: wait()"), error.getMessage());
	}

	@Test void firstInputCanBeWrittenWithoutItsName() {
		Map<String, Object> inputs = ScriptCommands.inputs("wait", new Arguments("wait", List.of("2s"), Map.of(), 1));
		assertEquals(Map.of("duration", "2s"), inputs);
		assertThrows(RuntimeException.class, () -> ScriptCommands.inputs("mob_spawn",
				new Arguments("mob_spawn", List.of("raid_zombie"), Map.of(), 1)));
	}

	@Test void commandsBecomeTheSameStepsAsBefore() {
		MobScript.Step step = new MobScriptYaml().command("wait", Map.of("duration", "2s"));
		assertEquals(new MobScript.WaitDurationStep(40), step);
		assertThrows(IllegalArgumentException.class, () -> new MobScriptYaml().command("if", Map.of()));
	}
}
