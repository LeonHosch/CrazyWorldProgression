package ekuzo.crazyworldprogression.script.lang;

/**
 * A function the game provides to scripts, such as {@code mob_spawn} or {@code wait}. It runs on the server thread
 * inside a script run. To pause the run (for {@code wait}, or a dialog waiting for the player), call
 * {@link ScriptRun#suspend(Object)}; the run stops after this call returns and the host resumes it later.
 */
@FunctionalInterface
public interface NativeFunction {
	Object call(ScriptRun run, Arguments args);
}
