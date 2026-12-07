package ekuzo.crazyworldprogression.loot;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * World-owned loot pool catalogue.
 * Format 2 stores a pick-one pool's odds in each entry's chance (as relative shares); format 1 used weights.
 */
public final class LootPoolData extends SavedData {
    static final int FORMAT = 2;
    static final Codec<LootPoolData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.unboundedMap(Codec.STRING, Pool.CODEC).optionalFieldOf("pools", Map.of())
                    .forGetter(data -> data.pools),
            Codec.INT.optionalFieldOf("format", 1).forGetter(data -> FORMAT)
    ).apply(instance, LootPoolData::new));
    private static final SavedDataType<LootPoolData> TYPE = new SavedDataType<>(
            CrazyWorldProgression.id("loot_pools"), LootPoolData::new, CODEC, null);
    private final Map<String, Pool> pools = new LinkedHashMap<>();

    LootPoolData() { }
    private LootPoolData(Map<String, Pool> pools, int format) {
        pools.forEach((key, pool) -> this.pools.put(key, format < 2 ? migrateWeights(pool) : pool));
        if (format < FORMAT && !pools.isEmpty()) setDirty();
    }
    /** Old pick-one pools ignored chance and used integer weights; keep their odds by turning weights into shares. */
    static Pool migrateWeights(Pool pool) {
        if (!pool.mode().equals("one")) return pool;
        int total = pool.entries().stream().mapToInt(Entry::weight).sum();
        if (total <= 0) return pool;
        List<Entry> entries = pool.entries().stream().map(entry -> new Entry(entry.kind(), entry.target(),
                (int) Math.max(1, Math.round(entry.weight() * 10000.0 / total)), entry.weight(), entry.min(),
                entry.max(), entry.showInChat(), entry.xpPerItem(), entry.level())).toList();
        return new Pool(pool.id(), pool.name(), pool.mode(), entries);
    }
    public static LootPoolData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(TYPE);
    }
    /** Pools feed the fishing journal, so any change makes cached journals outdated. */
    @Override public void setDirty() {
        super.setDirty();
        FishingLootData.REVISION.incrementAndGet();
    }

    public Map<String, Pool> values() { return Map.copyOf(pools); }
    void put(Pool pool) { pools.put(pool.id().toString(), pool); setDirty(); }
    void remove(Identifier id) { pools.remove(id.toString()); setDirty(); }

    public record Pool(Identifier id, String name, String mode, List<Entry> entries) {
        public static final Codec<Pool> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Identifier.CODEC.fieldOf("id").forGetter(Pool::id),
                Codec.STRING.fieldOf("name").forGetter(Pool::name),
                Codec.STRING.fieldOf("mode").forGetter(Pool::mode),
                Entry.CODEC.listOf().optionalFieldOf("entries", List.of()).forGetter(Pool::entries)
        ).apply(instance, Pool::new));
        public Pool { entries = List.copyOf(entries); }
    }

    /**
     * One reward. {@code liquid}, {@code time} and {@code weather} are fishing conditions ("any" everywhere else):
     * liquid any or lava; time any, day or night; weather any, clear or rain
     * (also in thunderstorms).
     */
    public record Entry(String kind, Identifier target, int chance, int weight, int min, int max,
                        boolean showInChat, int xpPerItem, int level, String liquid, String time, String weather) {
        public static final String ANY = "any";
        public static final List<String> LIQUIDS = List.of(ANY, "lava");
        public static final List<String> TIMES = List.of(ANY, "day", "night");
        public static final List<String> WEATHERS = List.of(ANY, "clear", "rain");

        public Entry {
            if (liquid == null || liquid.isBlank()) liquid = ANY;
            // Water conditions were dropped (everything is water unless lava is set); older data meant any.
            else if (liquid.equals("water") || liquid.equals("still_water") || liquid.equals("flowing_water"))
                liquid = ANY;
            if (time == null || time.isBlank()) time = ANY;
            if (weather == null || weather.isBlank()) weather = ANY;
            // Thunder was dropped as a condition; older data meant rain (which also holds in thunderstorms).
            else if (weather.equals("thunder")) weather = "rain";
        }

        public static final Codec<Entry> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.STRING.fieldOf("kind").forGetter(Entry::kind),
                Identifier.CODEC.fieldOf("target").forGetter(Entry::target),
                Codec.INT.optionalFieldOf("chance", 10000).forGetter(Entry::chance),
                Codec.INT.optionalFieldOf("weight", 1).forGetter(Entry::weight),
                Codec.INT.optionalFieldOf("min", 1).forGetter(Entry::min),
                Codec.INT.optionalFieldOf("max", 1).forGetter(Entry::max),
                Codec.BOOL.optionalFieldOf("show_in_chat", false).forGetter(Entry::showInChat),
                Codec.INT.optionalFieldOf("xp_per_item", 0).forGetter(Entry::xpPerItem),
                Codec.INT.optionalFieldOf("level", 0).forGetter(Entry::level),
                Codec.STRING.optionalFieldOf("liquid", ANY).forGetter(Entry::liquid),
                Codec.STRING.optionalFieldOf("time", ANY).forGetter(Entry::time),
                Codec.STRING.optionalFieldOf("weather", ANY).forGetter(Entry::weather)
        ).apply(instance, Entry::new));

        public Entry(String kind, Identifier target, int chance, int weight, int min, int max,
                     boolean showInChat, int xpPerItem, int level) {
            this(kind, target, chance, weight, min, max, showInChat, xpPerItem, level, ANY, ANY, ANY);
        }

        /** This entry with other fishing conditions. */
        public Entry when(String liquid, String time, String weather) {
            return new Entry(kind, target, chance, weight, min, max, showInChat, xpPerItem, level, liquid, time, weather);
        }

        /** This entry with another chance (or weight, in a pick-one pool), keeping everything else. */
        public Entry withChance(int chance) {
            return new Entry(kind, target, chance, weight, min, max, showInChat, xpPerItem, level, liquid, time, weather);
        }

        /** The fishing conditions that are set, as {kind, value} pairs (kind: liquid, time or weather). */
        public List<String[]> conditions() {
            List<String[]> result = new java.util.ArrayList<>();
            if (!liquid.equals(ANY)) result.add(new String[] {"liquid", liquid});
            if (!time.equals(ANY)) result.add(new String[] {"time", time});
            if (!weather.equals(ANY)) result.add(new String[] {"weather", weather});
            return result;
        }

        /** True when the entry has no fishing condition. */
        public boolean always() {
            return liquid.equals(ANY) && time.equals(ANY) && weather.equals(ANY);
        }

        public Entry(String kind, Identifier target, int chance, int weight, int min, int max,
                     boolean showInChat, int xpPerItem) {
            this(kind, target, chance, weight, min, max, showInChat, xpPerItem, 0);
        }

        public Entry(String kind, Identifier target, int chance, int weight, int min, int max,
                     boolean showInChat) {
            this(kind, target, chance, weight, min, max, showInChat, 0, 0);
        }

        public Entry(String kind, Identifier target, int chance, int weight, int min, int max) {
            this(kind, target, chance, weight, min, max, false, 0, 0);
        }
    }
}
