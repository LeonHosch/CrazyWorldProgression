package ekuzo.crazyworldprogression.encounter;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import ekuzo.crazyworldprogression.config.ConfigData;
import ekuzo.crazyworldprogression.worldboundary.restriction.Restriction;
import net.minecraft.resources.Identifier;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Boss encounter definitions, in config/cwp/data/boss_encounters.json: each encounter's name, area, bosses, loot
 * pools, aggro radius, protection radius and respawn time. What an encounter is doing right now (fighting, cleared,
 * which entities it spawned) belongs to the world: see {@link BossEncounterRuns}.
 */
public final class BossEncounterData extends ConfigData {
    /** One boss of an encounter: what spawns (an entity type), and where it stands while nobody fights it. */
    public record Boss(Identifier type, double x, double y, double z, float yaw) {
        public static final Codec<Boss> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Identifier.CODEC.fieldOf("type").forGetter(Boss::type),
                Codec.DOUBLE.fieldOf("x").forGetter(Boss::x),
                Codec.DOUBLE.fieldOf("y").forGetter(Boss::y),
                Codec.DOUBLE.fieldOf("z").forGetter(Boss::z),
                Codec.FLOAT.optionalFieldOf("yaw", 0.0F).forGetter(Boss::yaw)
        ).apply(instance, Boss::new));
    }

    /** Where the fight is: a shape around a center (sphere and cylinder use {@code sizeX} as their radius). */
    public record Area(Identifier dimension, Restriction.Shape shape, double x, double y, double z, double sizeX,
                       double sizeY, double sizeZ) {
        private static final Codec<Restriction.Shape> SHAPE = Codec.STRING.xmap(Restriction.Shape::parse,
                Restriction.Shape::serializedName);
        public static final Codec<Area> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Identifier.CODEC.fieldOf("dimension").forGetter(Area::dimension),
                SHAPE.fieldOf("shape").forGetter(Area::shape),
                Codec.DOUBLE.fieldOf("x").forGetter(Area::x),
                Codec.DOUBLE.fieldOf("y").forGetter(Area::y),
                Codec.DOUBLE.fieldOf("z").forGetter(Area::z),
                Codec.DOUBLE.fieldOf("size_x").forGetter(Area::sizeX),
                Codec.DOUBLE.fieldOf("size_y").forGetter(Area::sizeY),
                Codec.DOUBLE.fieldOf("size_z").forGetter(Area::sizeZ)
        ).apply(instance, Area::new));

        /** Round shapes: their depth is their radius. */
        public Area {
            if (shape == Restriction.Shape.SPHERE || shape == Restriction.Shape.CYLINDER) sizeZ = sizeX;
            if (shape == Restriction.Shape.SPHERE) sizeY = sizeX;
        }

        public boolean round() { return shape == Restriction.Shape.SPHERE || shape == Restriction.Shape.CYLINDER; }
    }

    /** One encounter's definition. */
    public static final class Encounter {
        public static final int DEFAULT_RESPAWN_SECONDS = 1800;
        /** Blocks from a boss within which a player starts the fight. */
        public static final double DEFAULT_AGGRO_RADIUS = 12.0;
        /** Extra blocks around the area that are protected too and where no mob spawns by itself. */
        public static final double DEFAULT_PROTECTION_MARGIN = 8.0;
        public static final Codec<Encounter> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Identifier.CODEC.fieldOf("id").forGetter(e -> e.id),
                Codec.STRING.optionalFieldOf("name", "").forGetter(e -> e.name),
                Area.CODEC.fieldOf("area").forGetter(e -> e.area),
                Boss.CODEC.listOf().optionalFieldOf("bosses", List.of()).forGetter(e -> e.bosses),
                Identifier.CODEC.listOf().optionalFieldOf("loot_pools", List.of()).forGetter(e -> e.lootPools),
                Codec.INT.optionalFieldOf("respawn_seconds", DEFAULT_RESPAWN_SECONDS).forGetter(e -> e.respawnSeconds),
                Codec.DOUBLE.optionalFieldOf("aggro_radius", DEFAULT_AGGRO_RADIUS).forGetter(e -> e.aggroRadius),
                Codec.DOUBLE.optionalFieldOf("protection_radius", DEFAULT_PROTECTION_MARGIN).forGetter(e -> e.protectionMargin)
        ).apply(instance, Encounter::new));

        final Identifier id;
        /** Shown when a player enters the area. */
        String name;
        Area area;
        final List<Boss> bosses;
        /** Rolled for every player inside when the last boss dies. */
        final List<Identifier> lootPools;
        int respawnSeconds;
        double aggroRadius;
        /** Blocks beyond the area that stay protected and free of natural mob spawns. */
        double protectionMargin;

        public Encounter(Identifier id, String name, Area area) {
            this(id, name, area, List.of(), List.of(), DEFAULT_RESPAWN_SECONDS, DEFAULT_AGGRO_RADIUS,
                    DEFAULT_PROTECTION_MARGIN);
        }

        public Encounter(Identifier id, String name, Area area, List<Boss> bosses, List<Identifier> lootPools,
                         int respawnSeconds, double aggroRadius, double protectionMargin) {
            this.id = id;
            this.name = name;
            this.area = area;
            this.bosses = new ArrayList<>(bosses);
            this.lootPools = new ArrayList<>(lootPools);
            this.respawnSeconds = respawnSeconds;
            this.aggroRadius = aggroRadius;
            this.protectionMargin = protectionMargin;
        }

        public Identifier id() { return id; }

        public String name() { return name; }

        /** The name players see: the display name, or the ID when none is set. */
        public String displayName() { return name.isBlank() ? id.getPath() : name; }

        public Area area() { return area; }

        public List<Boss> bosses() { return Collections.unmodifiableList(bosses); }

        public List<Identifier> lootPools() { return Collections.unmodifiableList(lootPools); }

        public int respawnSeconds() { return respawnSeconds; }

        public double aggroRadius() { return aggroRadius; }

        public double protectionMargin() { return protectionMargin; }
    }

    static final Codec<BossEncounterData> CODEC = Encounter.CODEC.listOf().optionalFieldOf("encounters", List.of())
            .xmap(BossEncounterData::new, data -> List.copyOf(data.encounters.values())).codec();
    static final Type<BossEncounterData> TYPE = new Type<>("boss_encounters", CODEC, BossEncounterData::new);

    private final Map<Identifier, Encounter> encounters = new LinkedHashMap<>();

    BossEncounterData() { }

    BossEncounterData(List<Encounter> loaded) {
        loaded.forEach(encounter -> encounters.put(encounter.id, encounter));
    }

    static BossEncounterData get() { return ConfigData.get(TYPE); }

    Map<Identifier, Encounter> all() { return Collections.unmodifiableMap(encounters); }

    Encounter get(Identifier id) { return encounters.get(id); }

    void put(Encounter encounter) {
        encounters.put(encounter.id, encounter);
        setDirty();
    }

    Encounter remove(Identifier id) {
        Encounter removed = encounters.remove(id);
        if (removed != null) setDirty();
        return removed;
    }
}
