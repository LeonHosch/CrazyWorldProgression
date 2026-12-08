package ekuzo.crazyworldprogression.requirements;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.time.LocalDate;
import java.time.ZoneId;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

/**
 * Hidden server stats: named whole numbers the server owner sets (/cwp stat, the admin panel, scripts with set_stat)
 * and quests, portals and scripts read, saved with the world. Players never see them. A few are built in and read
 * only: {@code season_day} and {@code season_week} (1 on the season's first day or week, counted from the season
 * start in the server's time zone; /cwp stat season DATE moves it) and {@code world_day} (in-game days the world has run, by game time).
 */
public final class ServerStats extends SavedData {
    public static final List<String> BUILT_IN = List.of("season_day", "season_week", "world_day");
    private static final Pattern NAME = Pattern.compile("[a-z0-9_.\\-]{1,48}");

    static final Codec<ServerStats> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.unboundedMap(Codec.STRING, Codec.LONG).optionalFieldOf("values", Map.of()).forGetter(stats -> stats.values),
            Codec.LONG.optionalFieldOf("season_start", -1L).forGetter(stats -> stats.seasonStart)
    ).apply(instance, ServerStats::new));
    private static final SavedDataType<ServerStats> TYPE = new SavedDataType<>(CrazyWorldProgression.id("server_stats"),
            ServerStats::new, CODEC, null);

    private final Map<String, Long> values = new TreeMap<>();
    /** Epoch day the season started; -1 until first asked, then today. */
    private long seasonStart = -1;

    private ServerStats() { }

    private ServerStats(Map<String, Long> values, long seasonStart) {
        this.values.putAll(values);
        this.seasonStart = seasonStart;
    }

    public static ServerStats get(MinecraftServer server) { return server.overworld().getDataStorage().computeIfAbsent(TYPE); }

    /** A stat's value (0 when it was never set). */
    public static long value(MinecraftServer server, String name) {
        ServerStats stats = get(server);
        Long builtIn = builtIn(name, stats.seasonStart(), today(), server.overworld().getGameTime() / 24000L);
        return builtIn != null ? builtIn : stats.values.getOrDefault(name, 0L);
    }

    /** Today in the server's time zone, as an epoch day. */
    public static long today() { return LocalDate.now(ZoneId.systemDefault()).toEpochDay(); }

    /** A built-in stat's value, or null when {@code name} is not built in. */
    public static Long builtIn(String name, long seasonStart, long today, long worldDay) {
        long days = Math.max(0, today - seasonStart);
        return switch (name) {
            case "season_day" -> days + 1;
            case "season_week" -> days / 7 + 1;
            case "world_day" -> worldDay;
            default -> null;
        };
    }

    public static boolean validName(String name) { return name != null && NAME.matcher(name).matches(); }

    /** The stats the owner set, by name. */
    public Map<String, Long> values() { return Map.copyOf(values); }

    public long seasonStart() {
        if (seasonStart < 0) {
            seasonStart = today();
            setDirty();
        }
        return seasonStart;
    }

    public void seasonStart(long epochDay) {
        seasonStart = epochDay;
        setDirty();
    }

    public void set(String name, long value) {
        check(name);
        values.put(name, value);
        setDirty();
    }

    public long add(String name, long amount) {
        check(name);
        long value = values.getOrDefault(name, 0L) + amount;
        values.put(name, value);
        setDirty();
        return value;
    }

    public boolean remove(String name) {
        boolean removed = values.remove(name) != null;
        if (removed) setDirty();
        return removed;
    }

    private static void check(String name) {
        if (!validName(name)) throw new IllegalArgumentException("Stat names use a-z, 0-9, _ . - (up to 48): " + name);
        if (BUILT_IN.contains(name)) throw new IllegalArgumentException(name + " is built in and cannot be set"
                + (name.startsWith("season") ? " (move the season start with /cwp stat season DATE)" : ""));
    }
}
