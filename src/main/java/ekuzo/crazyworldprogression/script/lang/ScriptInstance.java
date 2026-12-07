package ekuzo.crazyworldprogression.script.lang;

import java.util.HashMap;
import java.util.Map;
import java.util.Random;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * One loaded script with its own global variables. Runs started from it (the main body, event handlers, dialog
 * actions) share these globals. {@code natives} resolves the game's functions by name (null when unknown); they are
 * looked up after the script's own globals and before the language's built-ins.
 */
public final class ScriptInstance {
	private final Program program;
	private final Map<String, Object> globals = new HashMap<>();
	private final Function<String, Object> natives;
	private final Random random;
	private Consumer<String> output = text -> { };

	public ScriptInstance(Program program, Function<String, Object> natives) {
		this(program, natives, new Random());
	}

	public ScriptInstance(Program program, Function<String, Object> natives, Random random) {
		this.program = program;
		this.natives = natives == null ? name -> null : natives;
		this.random = random;
	}

	public Program program() { return program; }
	public Map<String, Object> globals() { return globals; }
	public Random random() { return random; }

	/** Where {@code print(...)} writes, for example the server log. */
	public void output(Consumer<String> output) { this.output = output; }
	void print(String text) { output.accept(text); }

	/** A run of the script's top-level code. */
	public ScriptRun start() { return ScriptRun.module(this); }

	/** A run that calls one of the script's functions, for example an event handler. */
	public ScriptRun call(String function, Object... args) {
		Object value = globals.get(function);
		if (!(value instanceof ScriptFunction fn)) throw new ScriptError(0, "Script " + program.id() + " has no function " + function);
		return ScriptRun.function(this, fn, java.util.List.of(args), Map.of());
	}

	public ScriptRun call(ScriptFunction function, java.util.List<Object> args, Map<String, Object> named) {
		return ScriptRun.function(this, function, args, named);
	}

	Object resolve(String name) {
		if (globals.containsKey(name)) return globals.get(name);
		Object nativeValue = natives.apply(name);
		if (nativeValue != null) return nativeValue;
		Builtin builtin = Builtins.get(name);
		if (builtin != null) return builtin;
		throw new ScriptError(0, "Unknown name " + name);
	}
}
