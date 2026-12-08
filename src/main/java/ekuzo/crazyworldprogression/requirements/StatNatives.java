package ekuzo.crazyworldprogression.requirements;

import ekuzo.crazyworldprogression.mobforge.script.ScriptNatives;

/**
 * The server stat functions of Python-style scripts and dialog code:
 * <pre>
 * if stat("season_week") >= 3: ...
 * set_stat("bridge_repaired", 1)
 * </pre>
 */
public final class StatNatives {
    private StatNatives() { }

    public static void register() {
        ScriptNatives.register("stat", (host, args) -> {
            args.allowOnly(1, "name");
            return ServerStats.value(host.level().getServer(), args.requireString(0, "name"));
        });
        ScriptNatives.register("set_stat", (host, args) -> {
            args.allowOnly(2, "name", "value");
            String name = args.requireString(0, "name");
            long value = args.requireLong(1, "value");
            ServerStats.get(host.level().getServer()).set(name, value);
            return value;
        });
    }
}
