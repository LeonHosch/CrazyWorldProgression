package ekuzo.crazyworldprogression.script.lang;

import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Random;

import static org.junit.jupiter.api.Assertions.*;

class ScriptLanguageTest {
	/** Runs a script to the end (resuming suspended waits right away) and returns its globals. */
	private static Map<String, Object> run(String source) {
		ScriptInstance instance = new ScriptInstance(Program.compile(source), name -> null, new Random(1));
		ScriptRun run = instance.start();
		for (int i = 0; i < 10_000 && !run.done(); i++) run.resume(100_000);
		if (run.error() != null) throw run.error();
		assertEquals(ScriptRun.Status.FINISHED, run.status());
		return instance.globals();
	}

	private static Object eval(String expression) {
		return run("result = " + expression + "\n").get("result");
	}

	@Test void lowercaseTrueFalseNullAsInOlderScripts() {
		assertEquals(Boolean.TRUE, eval("true"));
		assertEquals(Boolean.FALSE, eval("false and True"));
		assertNull(eval("null"));
	}

	@Test void arithmeticFollowsPython() {
		assertEquals(7L, eval("1 + 2 * 3"));
		assertEquals(2.5, eval("5 / 2"));
		assertEquals(2L, eval("5 // 2"));
		assertEquals(-3L, eval("-5 // 2"));
		assertEquals(1L, eval("-5 % 3"));
		assertEquals(1024L, eval("2 ** 10"));
		assertEquals(-8L, eval("-2 ** 3"));
		assertEquals("abab", eval("'ab' * 2"));
		assertEquals(List.of(1L, 2L, 3L), eval("[1] + [2, 3]"));
		assertEquals(true, eval("1 == 1.0"));
		assertEquals(true, eval("1 < 2 < 3"));
		assertEquals(false, eval("3 < 2 < 4"));
		assertEquals(false, eval("1 < 3 < 2"));
		assertEquals("ja", eval("'ja' if 3 > 2 else 'nein'"));
		assertEquals(true, eval("'b' in ['a', 'b']"));
		assertEquals(true, eval("3 not in range(3)"));
		assertEquals(true, eval("None is None"));
		assertEquals(2L, eval("0 or 2"));
		assertEquals(0L, eval("0 and 2"));
	}

	@Test void ifElifElseAndLoops() {
		Map<String, Object> globals = run("""
				script loops
				total = 0
				for i in range(10):
					if i == 3:
						continue
					elif i == 8:
						break
					else:
						total += i
				n = 0
				while True:
					n += 1
					if n >= 5:
						break
				words = []
				for a, b in [[1, 'x'], [2, 'y']]:
					words.append(b * a)
				""");
		assertEquals(0L + 1 + 2 + 4 + 5 + 6 + 7, globals.get("total"));
		assertEquals(5L, globals.get("n"));
		assertEquals(List.of("x", "yy"), globals.get("words"));
	}

	@Test void parametersCanBeAssigned() {
		Map<String, Object> globals = run("""
				def countdown(n):
					steps = []
					while n > 0:
						steps.append(n)
						n -= 1
					return steps

				result = countdown(3)
				""");
		assertEquals(List.of(3L, 2L, 1L), globals.get("result"));
	}

	@Test void functionsWithDefaultsKeywordsRecursionAndGlobals() {
		Map<String, Object> globals = run("""
				calls = 0

				def fib(n):
					global calls
					calls += 1
					if n < 2:
						return n
					return fib(n - 1) + fib(n - 2)

				def greet(name, greeting="Hallo", mark="!"):
					return greeting + " " + name + mark

				a = fib(10)
				b = greet("Mira")
				c = greet("Mira", mark="?")
				d = greet(greeting="Moin", name="Leon")
				""");
		assertEquals(55L, globals.get("a"));
		assertEquals(177L, globals.get("calls"));
		assertEquals("Hallo Mira!", globals.get("b"));
		assertEquals("Hallo Mira?", globals.get("c"));
		assertEquals("Moin Leon!", globals.get("d"));
	}

	@Test void localsDoNotLeakAndComprehensionsWork() {
		Map<String, Object> globals = run("""
				x = 10
				def f():
					x = 1
					return x
				y = f()
				squares = [n * n for n in range(5) if n % 2 == 0]
				n = 'kept'
				again = [n for n in range(2)]
				""");
		assertEquals(10L, globals.get("x"));
		assertEquals(1L, globals.get("y"));
		assertEquals(List.of(0L, 4L, 16L), globals.get("squares"));
		assertEquals("kept", globals.get("n"));
	}

	@Test void dictsAndMethods() {
		Map<String, Object> globals = run("""
				p = pos(1, 64, -2)
				height = p["y"] + p.y
				counts = {}
				for word in "a b a c a".split():
					counts[word] = counts.get(word, 0) + 1
				names = ", ".join(sorted(counts.keys()))
				""");
		assertEquals(128L, globals.get("height"));
		assertEquals(3L, ((Map<?, ?>) globals.get("counts")).get("a"));
		assertEquals("a, b, c", globals.get("names"));
	}

	@Test void tabsSpacesAndMixingRules() {
		assertDoesNotThrow(() -> Program.compile("if True:\n\tx = 1\n\tif x:\n\t\ty = 2\n"));
		assertDoesNotThrow(() -> Program.compile("if True:\n  x = 1\n  if x:\n    y = 2\n"));
		assertDoesNotThrow(() -> Program.compile("if True:\n    x = 1\n"));
		ScriptError mixed = assertThrows(ScriptError.class, () -> Program.compile("if True:\n\tx = 1\nif True:\n    y = 2\n"));
		assertEquals(4, mixed.line());
		assertTrue(mixed.getMessage().contains("tabs"), mixed.getMessage());
		ScriptError dedent = assertThrows(ScriptError.class, () -> Program.compile("if True:\n    x = 1\n  y = 2\n"));
		assertEquals(3, dedent.line());
	}

	@Test void errorsNameTheirLine() {
		ScriptError parse = assertThrows(ScriptError.class, () -> Program.compile("script x\nx = (1 +\n\ny = 2\n"));
		assertTrue(parse.line() >= 2, parse.getMessage());
		ScriptError unknown = assertThrows(ScriptError.class, () -> run("script x\n\na = 1\nb = nope + 1\n"));
		assertEquals("Line 4: Unknown name nope", unknown.getMessage());
		ScriptError deep = assertThrows(ScriptError.class, () -> run("def f(n):\n\treturn f(n + 1)\nf(0)\n"));
		assertTrue(deep.getMessage().contains("nested"), deep.getMessage());
		ScriptError imports = assertThrows(ScriptError.class, () -> Program.compile("import os\n"));
		assertEquals("Line 1: 'import' is not supported in scripts", imports.getMessage());
		ScriptError badId = assertThrows(ScriptError.class, () -> Program.compile("script Big\n"));
		assertEquals(1, badId.line());
	}

	@Test void scriptHeaderIsOptionalAndNamesTheProgram() {
		assertEquals("mira_eskorte", Program.compile("# comment\nscript mira_eskorte\nx = 1\n").id());
		assertEquals("", Program.compile("x = 1\n").id());
	}

	@Test void nativeCanSuspendInsideFunctionsAndLoops() {
		List<String> log = new ArrayList<>();
		Builtin wait = new Builtin("wait", (run, args) -> { run.suspend(args.get(0, "duration")); return null; });
		Builtin say = new Builtin("say", (run, args) -> { log.add(args.requireString(0, "text")); return null; });
		ScriptInstance instance = new ScriptInstance(Program.compile("""
				def welle(n):
					for i in range(n):
						say("spawn " + str(i))
						wait("2s")
					return n * 10
				result = welle(3)
				say("done")
				"""), name -> switch (name) { case "wait" -> wait; case "say" -> say; default -> null; });
		ScriptRun run = instance.start();
		List<Object> waits = new ArrayList<>();
		while (run.resume(1000) == ScriptRun.Status.SUSPENDED) waits.add(run.suspendReason());
		assertNull(run.error());
		assertEquals(List.of("2s", "2s", "2s"), waits);
		assertEquals(List.of("spawn 0", "spawn 1", "spawn 2", "done"), log);
		assertEquals(30L, instance.globals().get("result"));
	}

	@Test void suspendedCallReturnsTheResumeValue() {
		Builtin ask = new Builtin("ask", (run, args) -> { run.suspend("ask"); return null; });
		ScriptInstance instance = new ScriptInstance(Program.compile("choice = ask(['Gern', 'Später'])\n"),
				name -> name.equals("ask") ? ask : null);
		ScriptRun run = instance.start();
		assertEquals(ScriptRun.Status.SUSPENDED, run.resume(1000));
		run.resumeWith(1L);
		assertEquals(ScriptRun.Status.FINISHED, run.resume(1000));
		assertEquals(1L, instance.globals().get("choice"));
	}

	@Test void endlessLoopsOnlySpendTheirBudget() {
		ScriptInstance instance = new ScriptInstance(Program.compile("x = 0\nwhile True:\n\tx += 1\n"), name -> null);
		ScriptRun run = instance.start();
		assertEquals(ScriptRun.Status.RUNNING, run.resume(5000));
		long first = (Long) instance.globals().get("x");
		assertTrue(first > 100 && first < 5000);
		assertEquals(ScriptRun.Status.RUNNING, run.resume(5000));
		assertTrue((Long) instance.globals().get("x") > first);
		run.cancel();
		assertEquals(ScriptRun.Status.CANCELED, run.status());
	}

	@Test void olderMaxIterationLoopsYieldEveryIterationAndStopAtTheCap() {
		ScriptInstance instance = new ScriptInstance(Program.compile("""
				script legacy
				n = 0
				while n < 3, max_iterations=10:
				    n += 1
				"""), name -> null);
		ScriptRun run = instance.start();
		int ticks = 0;
		while (!run.done()) { run.resume(1000); ticks++; }
		assertEquals(ScriptRun.Status.FINISHED, run.status());
		assertEquals(4, ticks); // three iterations, each ending its tick, then the final check
		ScriptInstance capped = new ScriptInstance(Program.compile("while True, max_iterations=2:\n    pass\n"), name -> null);
		ScriptRun loop = capped.start();
		while (!loop.done()) loop.resume(1000);
		assertEquals(ScriptRun.Status.FAILED, loop.status());
		assertTrue(loop.error().getMessage().contains("max_iterations"), loop.error().getMessage());
	}

	@Test void eventHandlersShareTheScriptsGlobals() {
		List<Object> registered = new ArrayList<>();
		Builtin on = new Builtin("on", (run, args) -> new Builtin("on.register", (r, a) -> {
			registered.add(a.require(0, null));
			return a.require(0, null);
		}));
		ScriptInstance instance = new ScriptInstance(Program.compile("""
				downs = 0
				@on("npc_downed", npc="mira")
				def mira_down(event):
					global downs
					downs += 1
					return event
				"""), name -> name.equals("on") ? on : null);
		ScriptRun main = instance.start();
		main.resume(1000);
		assertEquals(ScriptRun.Status.FINISHED, main.status());
		assertEquals(1, registered.size());
		ScriptRun handler = instance.call((ScriptFunction) registered.get(0), List.of("ev"), Map.of());
		handler.resume(1000);
		assertEquals("ev", handler.result());
		assertEquals(1L, instance.globals().get("downs"));
	}
}
