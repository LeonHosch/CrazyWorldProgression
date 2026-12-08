package ekuzo.crazyworldprogression.script.lang;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.*;

/**
 * Every existing MobForge script must compile, and run with stand-in game functions without a language error, so the
 * new language stays compatible with the scripts already written. The scripts are read from the system property
 * {@code scripts.dir}, else from the sibling EchelonCore checkout's dev server config; the test is skipped when
 * neither exists.
 */
class ExistingScriptsTest {
	private static List<Path> scripts() throws IOException {
		Path dir = Path.of(System.getProperty("scripts.dir", "../EchelonCore/run/config/mobforge/scripts"));
		org.junit.jupiter.api.Assumptions.assumeTrue(Files.isDirectory(dir), "No script folder at " + dir.toAbsolutePath());
		try (Stream<Path> files = Files.list(dir)) {
			return files.filter(path -> path.toString().endsWith(".mfs")).sorted().toList();
		}
	}

	@Test void allCompile() throws IOException {
		List<String> failures = new ArrayList<>();
		List<Path> files = scripts();
		assertFalse(files.isEmpty());
		for (Path file : files) {
			try {
				Program program = Program.compile(Files.readString(file));
				String expected = file.getFileName().toString().replace(".mfs", "");
				if (!program.id().equals(expected)) failures.add(file.getFileName() + ": id " + program.id());
			} catch (ScriptError e) {
				failures.add(file.getFileName() + ": " + e.getMessage());
			}
		}
		assertEquals(List.of(), failures);
	}

	@Test void allRunWithStandInFunctions() throws IOException {
		List<String> failures = new ArrayList<>();
		for (Path file : scripts()) {
			List<String> called = new ArrayList<>();
			// Every game function returns 0 and wait() suspends; the run must never hit a language error.
			ScriptInstance instance = new ScriptInstance(Program.compile(Files.readString(file)), name -> {
				if (Builtins.names().contains(name)) return null; // str(), len(), ... stay the language's own
				if (name.equals("wait")) return new Builtin(name, (run, args) -> { run.suspend("wait"); return null; });
				if (name.equals("origin") || name.equals("npc_pos")) return new Builtin(name, (run, args) -> new java.util.LinkedHashMap<>(Map.of("x", 0L, "y", 64L, "z", 0L)));
				return new Builtin(name, (run, args) -> { called.add(name); return 0L; });
			});
			ScriptRun run = instance.start();
			for (int tick = 0; tick < 2000 && !run.done(); tick++) run.resume(10_000);
			if (run.status() == ScriptRun.Status.FAILED && !run.error().getMessage().contains("max_iterations"))
				failures.add(file.getFileName() + ": " + run.error().getMessage());
			if (called.isEmpty()) failures.add(file.getFileName() + ": called no game function");
		}
		assertEquals(List.of(), failures);
	}
}
