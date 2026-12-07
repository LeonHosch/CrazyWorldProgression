package ekuzo.crazyworldprogression.mobforge.script;

import ekuzo.crazyworldprogression.script.lang.Arguments;

import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Game functions other parts of CWP give Python-style scripts (npc_spawn, quest_progress, ...). Their names must be
 * listed in {@link ScriptCommands#GAME} so scripts that use them load even while that part is off; calling one that
 * is not registered then fails with a clear message.
 */
public final class ScriptNatives {
    /** One function; it runs on the server thread inside the script's tick. */
    @FunctionalInterface
    public interface Native {
        Object call(ScriptHost host, Arguments args);
    }

    private static final Map<String, Native> NATIVES = new ConcurrentHashMap<>();

    private ScriptNatives() { }

    public static void register(String name, Native function) {
        if (!ScriptCommands.GAME.contains(name))
            throw new IllegalArgumentException("Add " + name + " to ScriptCommands.GAME so scripts using it load");
        NATIVES.put(name, function);
    }

    public static Native get(String name) { return NATIVES.get(name); }

    public static Set<String> names() { return Set.copyOf(NATIVES.keySet()); }
}
