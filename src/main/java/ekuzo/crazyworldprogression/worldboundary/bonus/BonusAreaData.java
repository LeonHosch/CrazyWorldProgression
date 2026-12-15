package ekuzo.crazyworldprogression.worldboundary.bonus;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.TreeMap;

/** World-persistent bonus areas and their spawn radius per area level. */
public final class BonusAreaData extends SavedData {
    /**
     * An extra bonus area: a circle around (x, z) in one dimension. {@code radius} is its size at the lowest level;
     * {@code levelRadii} its size from a Bonus area level on (the highest one at or below the current level applies).
     * {@code title} is the name shown when a player enters it (empty: made from the spot's id).
     */
    public record Spot(String dimension, double x, double z, double radius, String title, Map<Integer, Double> levelRadii) {
        public Spot {
            title = title == null ? "" : title.trim();
            levelRadii = java.util.Collections.unmodifiableSortedMap(new TreeMap<>(levelRadii == null ? Map.of() : levelRadii));
        }

        public Spot(String dimension, double x, double z, double radius) { this(dimension, x, z, radius, "", Map.of()); }

        /** The radius at a Bonus area level. */
        public double radiusAt(int level) {
            var entry = ((java.util.SortedMap<Integer, Double>) levelRadii).headMap(level + 1);
            return entry.isEmpty() ? radius : entry.get(entry.lastKey());
        }

        static final Codec<Spot> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Codec.STRING.fieldOf("dimension").forGetter(Spot::dimension),
                Codec.DOUBLE.fieldOf("x").forGetter(Spot::x),
                Codec.DOUBLE.fieldOf("z").forGetter(Spot::z),
                Codec.DOUBLE.fieldOf("radius").forGetter(Spot::radius),
                Codec.STRING.optionalFieldOf("title", "").forGetter(Spot::title),
                Codec.unboundedMap(Codec.STRING, Codec.DOUBLE).optionalFieldOf("level_radii", Map.of())
                        .forGetter(spot -> levelsOut(spot.levelRadii()))
        ).apply(instance, (dimension, x, z, radius, title, radii) -> new Spot(dimension, x, z, radius, title, levelsIn(radii))));
    }

    static Map<String, Double> levelsOut(Map<Integer, Double> radii) {
        Map<String, Double> out = new LinkedHashMap<>();
        radii.forEach((level, radius) -> out.put(Integer.toString(level), radius));
        return out;
    }

    static Map<Integer, Double> levelsIn(Map<String, Double> radii) {
        Map<Integer, Double> out = new TreeMap<>();
        radii.forEach((level, radius) -> {
            try { out.put(Integer.parseInt(level), radius); } catch (NumberFormatException ignored) { }
        });
        return out;
    }

    static final Codec<BonusAreaData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.unboundedMap(Codec.STRING, Codec.DOUBLE).optionalFieldOf("level_radii", Map.of()).forGetter(data -> {
                Map<String, Double> out = new LinkedHashMap<>();
                data.levelRadii.forEach((level, radius) -> out.put(Integer.toString(level), radius));
                return out;
            }),
            Codec.unboundedMap(Codec.STRING, Spot.CODEC).optionalFieldOf("spots", Map.of()).forGetter(data -> data.spots),
            Codec.STRING.optionalFieldOf("spawn_title", "").forGetter(data -> data.spawnTitle)
    ).apply(instance, BonusAreaData::new));
    private static final SavedDataType<BonusAreaData> TYPE = new SavedDataType<>(CrazyWorldProgression.id("bonus_areas"),
            BonusAreaData::new, CODEC, null);

    final TreeMap<Integer, Double> levelRadii = new TreeMap<>();
    final Map<String, Spot> spots = new LinkedHashMap<>();
    /** The spawn field's name shown when a player enters it (empty: the areas' display name). */
    String spawnTitle = "";

    private BonusAreaData() { }

    private BonusAreaData(Map<String, Double> radii, Map<String, Spot> spots, String spawnTitle) {
        radii.forEach((level, radius) -> levelRadii.put(Integer.parseInt(level), radius));
        this.spots.putAll(spots);
        this.spawnTitle = spawnTitle;
    }

    static BonusAreaData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    void changed() { setDirty(); }
}
