package ekuzo.crazyworldprogression.mobforge.script;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

class ScriptConverterTest {
	private final MobScriptCode code = new MobScriptCode();

	/** The commands an older script runs, without its if/else/while markers. */
	private static List<MobScript.Step> commands(MobScript script) {
		return script.steps().stream().filter(step -> !(step instanceof MobScript.IfStep || step instanceof MobScript.ElseStep
				|| step instanceof MobScript.EndIfStep || step instanceof MobScript.LoopStep
				|| step instanceof MobScript.EndLoopStep)).toList();
	}

	@Test void convertsIndentationElseIfConditionsAndFirstInputs() {
		String source = """
				script t
				# start
				if ${boss.dead}:
				    wait(duration="1s")  # short
				else:
				    if var("a") == 1:
				        message(text="a")
				    else:
				        message(text="b")
				while running("other") == true:
				    wait(duration="1s")
				""";
		String converted = code.toLanguage(source);
		assertEquals("""
				script t
				# start
				if dead("boss"):
				\twait("1s")  # short
				elif var("a") == 1:
				\tmessage("a")
				else:
				\tmessage("b")
				while running("other"), max_iterations=1000:
				\twait("1s")
				""", converted);
		MobScript after = code.decode(converted);
		assertTrue(after.usesLanguage());
		assertEquals(commands(code.decode(source)), after.steps());
	}

	@Test void raidEncountersAreSkippedAfterACheckpoint() {
		String converted = code.toLanguage("""
				script raid
				encounter_start()
				wait(duration="1s")
				encounter_end()
				loot(lootpool_id="cwp:testpool")
				""");
		assertEquals("""
				script raid
				if checkpoint < 1:
				\tencounter_start()
				\twait("1s")
				\tencounter_end()
				loot(lootpool_id="cwp:testpool")
				""", converted);
	}

	@Test void encounterEndInsideABlockIsNotConverted() {
		var error = assertThrows(IllegalArgumentException.class, () -> code.toLanguage("""
				script raid
				if var("a") == 1:
				    encounter_end()
				"""));
		assertTrue(error.getMessage().contains("encounter_end"), error.getMessage());
	}

	@Test void newScriptsAreNotConvertedAgain() {
		assertThrows(IllegalArgumentException.class, () -> code.toLanguage("script t\nfor i in range(2):\n\twait(\"1s\")\n"));
	}

	@Test void writtenOutCommandsCanBeReplacedInPlace() {
		String source = "script t\nfor i in range(2):\n\tset_block(block=\"minecraft:stone\", location={\"x\":1,\"y\":64,\"z\":1})  # mark\n";
		MobScript script = code.decode(source);
		assertEquals(1, script.steps().size());
		String replaced = code.replaceSteps(source, Map.of(0, new MobScript.SetBlockStep(
				net.minecraft.resources.Identifier.parse("minecraft:stone"), new MobScript.Position(2, 64, 1))));
		String line = replaced.split("\n")[2];
		assertTrue(line.startsWith("\tset_block("), line);
		assertTrue(line.contains("\"x\":2") && line.endsWith("# mark"), line);
		assertTrue(code.decode(replaced).usesLanguage());
	}

	@Test void editorShowsTabsAsSpacesAndSavesThemBack() {
		String tabbed = "script t\nfor i in range(2):\n\tif i == 1:\n\t\twait(\"1s\")\n\n";
		String shown = ScriptEditorText.tabsToSpaces(tabbed);
		assertEquals("script t\nfor i in range(2):\n    if i == 1:\n        wait(\"1s\")\n\n", shown);
		assertEquals(tabbed, ScriptEditorText.spacesToTabs(shown));
		assertEquals("script t\nif x:\n  y()\n", ScriptEditorText.spacesToTabs("script t\nif x:\n  y()\n"));
	}

	/** Every script on the dev server converts, and runs the same written-out commands in the same order. */
	@Test void existingScriptsConvert() throws IOException {
		Path dir = Path.of(System.getProperty("scripts.dir", "../EchelonCore/run/config/mobforge/scripts"));
		Assumptions.assumeTrue(Files.isDirectory(dir), "No script folder at " + dir.toAbsolutePath());
		List<String> failures = new ArrayList<>();
		try (Stream<Path> files = Files.list(dir)) {
			for (Path file : files.filter(path -> path.toString().endsWith(".mfs")).sorted().toList()) {
				String source = Files.readString(file);
				MobScript before = code.decode(source);
				if (before.usesLanguage()) continue;
				try {
					MobScript after = code.decode(code.toLanguage(source));
					if (!commands(after).equals(commands(before))) failures.add(file.getFileName() + ": commands differ");
				} catch (IllegalArgumentException exception) {
					failures.add(file.getFileName() + ": " + exception.getMessage());
				}
			}
		}
		assertEquals(List.of(), failures);
	}
}
