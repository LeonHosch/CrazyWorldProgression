package ekuzo.crazyworldprogression.loot;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import ekuzo.crazyworldprogression.config.ConfigData;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * Fishing locations and their rules (config/cwp/data/fishing.json). Each location has one rule, whose pick-one pool
 * holds the location's catches; fishing conditions sit on nested pools, one per nested pool.
 */
public final class FishingLootData extends ConfigData {
    static final Codec<FishingLootData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Rule.CODEC.listOf().optionalFieldOf("rules", List.of()).forGetter(data -> data.rules),
            Codec.STRING.listOf().optionalFieldOf("locations", List.of()).forGetter(data -> data.locations())
    ).apply(instance, FishingLootData::new));
    private static final Type<FishingLootData> TYPE = new Type<>("fishing", CODEC, FishingLootData::new);
    private final List<Rule> rules = new ArrayList<>();
    private final Set<String> locations = new LinkedHashSet<>();

    private FishingLootData() { }
    private FishingLootData(List<Rule> rules, List<String> locations) {
        this.rules.addAll(rules);
        this.locations.addAll(locations);
        REVISION.incrementAndGet();
    }

    public static FishingLootData get(MinecraftServer server) {
        return ConfigData.get(TYPE);
    }

    /** Any change to fishing places or rules makes cached fishing journals outdated. */
    @Override public void setDirty() {
        super.setDirty();
        REVISION.incrementAndGet();
    }

    /** Bumped on every change here or in LootPoolData; the fishing journal compares it to what a client cached. */
    static final java.util.concurrent.atomic.AtomicInteger REVISION = new java.util.concurrent.atomic.AtomicInteger();

    public List<Rule> rules() { return List.copyOf(rules); }
    public List<String> locations() { return List.copyOf(locations); }

    void addLocation(String location) {
        if (locations.add(location)) setDirty();
    }

    void removeLocation(String location) {
        if (locations.remove(location)) setDirty();
        if (rules.removeIf(rule -> rule.biome().equals(location))) setDirty();
    }

    void put(Rule rule) {
        locations.add(rule.biome());
        rules.removeIf(existing -> existing.id().equals(rule.id()));
        rules.add(rule);
        setDirty();
    }

    void remove(Identifier id) {
        if (rules.removeIf(rule -> rule.id().equals(id))) setDirty();
    }

    /** {@code biome}: the location, a biome or pocket ID (or a # biome tag). */
    public record Rule(Identifier id, Identifier pool, String biome, String liquid, String weather, String time,
                       int weight) {
        public Rule(Identifier id, Identifier pool, String biome, String liquid, String weather, String time) {
            this(id, pool, biome, liquid, weather, time, 100);
        }

        public static final Codec<Rule> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Identifier.CODEC.fieldOf("id").forGetter(Rule::id),
                Identifier.CODEC.fieldOf("pool").forGetter(Rule::pool),
                Codec.STRING.optionalFieldOf("biome", "").forGetter(Rule::biome),
                Codec.STRING.optionalFieldOf("liquid", "").forGetter(Rule::liquid),
                Codec.STRING.optionalFieldOf("weather", "any").forGetter(Rule::weather),
                Codec.STRING.optionalFieldOf("time", "any").forGetter(Rule::time),
                Codec.INT.optionalFieldOf("weight", 100).forGetter(Rule::weight)
        ).apply(instance, Rule::new));
    }
}
