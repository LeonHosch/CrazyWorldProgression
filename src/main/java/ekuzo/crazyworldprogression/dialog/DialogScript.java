package ekuzo.crazyworldprogression.dialog;

import ekuzo.crazyworldprogression.script.lang.ScriptError;
import ekuzo.crazyworldprogression.script.lang.ScriptInstance;
import ekuzo.crazyworldprogression.script.lang.ScriptRun;
import ekuzo.crazyworldprogression.script.lang.Values;

import java.util.Map;
import java.util.function.Function;

/**
 * Runs a dialog's conditions and actions right away (dialog code cannot wait; for waits use call: or run_script:).
 * {@code natives} resolves the game functions for the talking player; {@code globals} (player, npc) are set first.
 */
public final class DialogScript {
    /** More than any condition or short action needs, so a runaway loop cannot stall the server. */
    static final int BUDGET = 50_000;

    private DialogScript() { }

    /** True when there is no condition or it holds. */
    public static boolean test(DialogDefinition.Code condition, Function<String, Object> natives, Map<String, Object> globals) {
        if (condition == null) return true;
        ScriptInstance instance = execute(condition, natives, globals);
        return Values.truthy(instance.globals().get(DialogDefinition.RESULT));
    }

    public static void run(DialogDefinition.Code action, Function<String, Object> natives, Map<String, Object> globals) {
        if (action != null) execute(action, natives, globals);
    }

    private static ScriptInstance execute(DialogDefinition.Code code, Function<String, Object> natives, Map<String, Object> globals) {
        ScriptInstance instance = new ScriptInstance(code.program(), natives);
        instance.globals().putAll(globals);
        ScriptRun run = instance.start();
        ScriptRun.Status status = run.resume(BUDGET);
        if (status == ScriptRun.Status.FAILED) throw run.error();
        if (status == ScriptRun.Status.SUSPENDED)
            throw new ScriptError(run.line(), "dialog code cannot wait; use call: or run_script: for that");
        if (!run.done()) {
            run.cancel();
            throw new ScriptError(run.line(), "dialog code ran too long");
        }
        return instance;
    }
}
