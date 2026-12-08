package ekuzo.crazyworldprogression.quest;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.config.DefinitionFolder;
import ekuzo.crazyworldprogression.npc.Npcs;
import org.yaml.snakeyaml.Yaml;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.ZonedDateTime;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.TreeMap;

/**
 * Daily quests: every quest with {@code daily: POOL} belongs to that pool, and each quest day every player is offered
 * the same quests of each pool, picked with the day as the seed. The quest day turns at the reset hour (server time
 * zone). Settings come from config/cwp/quest_settings.yml (read with the quests):
 * <pre>
 * daily_reset_hour: 4      # 0-23
 * daily_count: 1           # quests a day for pools not listed below
 * daily_pools:
 *   village: 2
 * </pre>
 */
public final class QuestDaily {
    /** The daily settings: reset hour, quests per pool and for pools not listed. */
    public record Settings(int resetHour, int defaultCount, Map<String, Integer> pools) {
        public static final Settings DEFAULT = new Settings(4, 1, Map.of());

        public Settings {
            pools = Map.copyOf(pools);
        }

        public int count(String pool) { return pools.getOrDefault(pool, defaultCount); }
    }

    private static final String TEMPLATE = """
            # Daily quests (quests with daily: POOL). Each quest day everyone is offered the same quests of each pool.
            daily_reset_hour: 4      # the hour (server time zone, 0-23) the quest day turns
            daily_count: 1           # quests a day for pools not listed below
            daily_pools: {}          # e.g. {village: 2, hunters: 1}
            """;
    private static volatile Settings settings = Settings.DEFAULT;

    private QuestDaily() { }

    public static Settings settings() { return settings; }

    public static Path file() { return Npcs.configDir().resolve("quest_settings.yml"); }

    /** Reads quest_settings.yml (writing the explained default when it is missing). */
    static void reload() {
        Path file = file();
        try {
            if (!Files.exists(file)) {
                Files.createDirectories(file.getParent());
                Files.writeString(file, TEMPLATE, StandardCharsets.UTF_8);
            }
            settings = parse(Files.readString(file, StandardCharsets.UTF_8));
        } catch (IOException | RuntimeException exception) {
            CrazyWorldProgression.LOGGER.warn("Could not read {} (daily quests use the defaults): {}", file, exception.getMessage());
        }
    }

    static Settings parse(String yaml) {
        Map<String, Object> fields = DefinitionFolder.map(new Yaml().load(yaml), "quest_settings.yml");
        int hour = DefinitionFolder.integer(fields, "daily_reset_hour", 4);
        if (hour < 0 || hour > 23) throw new IllegalArgumentException("daily_reset_hour must be 0 to 23");
        int count = DefinitionFolder.integer(fields, "daily_count", 1);
        if (count < 0) throw new IllegalArgumentException("daily_count must be 0 or more");
        Map<String, Integer> pools = new LinkedHashMap<>();
        DefinitionFolder.map(fields.get("daily_pools"), "daily_pools").forEach((pool, value) -> {
            int poolCount = DefinitionFolder.integer(Map.of("count", value), "count", 0);
            if (poolCount < 0) throw new IllegalArgumentException("daily_pools " + pool + " must be 0 or more");
            pools.put(pool.trim().toLowerCase(java.util.Locale.ROOT), poolCount);
        });
        return new Settings(hour, count, pools);
    }

    /** The quest day of {@code now}: the date, moved back by the reset hour, as an epoch day. */
    public static long day(ZonedDateTime now, int resetHour) { return now.minusHours(resetHour).toLocalDate().toEpochDay(); }

    /** Today's quest day. */
    public static long today() { return day(ZonedDateTime.now(), settings.resetHour()); }

    /** The daily quests offered on {@code day}: per pool (sorted by id) a seeded shuffle, the first count of it. */
    public static Set<String> offered(Collection<QuestDefinition> quests, Settings settings, long day) {
        Map<String, List<String>> pools = new TreeMap<>();
        for (QuestDefinition quest : quests)
            if (quest.isDaily()) pools.computeIfAbsent(quest.daily(), ignored -> new ArrayList<>()).add(quest.id());
        Set<String> offered = new LinkedHashSet<>();
        pools.forEach((pool, ids) -> {
            Collections.sort(ids);
            Collections.shuffle(ids, new Random(day * 1_000_003L + pool.hashCode()));
            offered.addAll(ids.subList(0, Math.min(settings.count(pool), ids.size())));
        });
        return offered;
    }

    /** Today's offered dailies of the loaded quests. */
    public static Set<String> offeredToday() { return offered(QuestService.DEFINITIONS.all(), settings, today()); }
}
