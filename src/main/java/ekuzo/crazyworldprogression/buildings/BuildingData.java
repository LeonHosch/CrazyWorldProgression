package ekuzo.crazyworldprogression.buildings;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.LinkedHashMap;
import java.util.Map;

/** World-owned catalogue of independent, saved building snapshots. */
final class BuildingData extends SavedData {
    static final Codec<BuildingData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.unboundedMap(Codec.STRING, Building.CODEC).optionalFieldOf("buildings", Map.of())
                    .forGetter(data -> data.buildings),
            Codec.unboundedMap(Codec.STRING, Placement.CODEC.listOf()).optionalFieldOf("placements", Map.of())
                    .forGetter(data -> data.placements),
            Codec.unboundedMap(Codec.STRING, Placement.CODEC.listOf()).optionalFieldOf("script_edits", Map.of())
                    .forGetter(data -> data.scriptEdits)
    ).apply(instance, BuildingData::new));
    private static final SavedDataType<BuildingData> TYPE = new SavedDataType<>(
            CrazyWorldProgression.id("buildings"), BuildingData::new, CODEC, null);
    private final Map<String, Building> buildings = new LinkedHashMap<>();
    private final Map<String, java.util.List<Placement>> placements = new LinkedHashMap<>();
    /** Boxes in instance slots whose blocks a script changed (replace_blocks, set_block); emptied when the instance closes. */
    private final Map<String, java.util.List<Placement>> scriptEdits = new LinkedHashMap<>();

    BuildingData() { }
    private BuildingData(Map<String, Building> buildings, Map<String, java.util.List<Placement>> placements,
                         Map<String, java.util.List<Placement>> scriptEdits) {
        this.buildings.putAll(buildings);
        placements.forEach((key, value) -> this.placements.put(key, java.util.List.copyOf(value)));
        scriptEdits.forEach((key, value) -> this.scriptEdits.put(key, java.util.List.copyOf(value)));
    }
    static BuildingData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(TYPE);
    }
    Map<String, Building> values() { return Map.copyOf(buildings); }
    void put(Building building) { buildings.put(building.id().toString(), building); setDirty(); }
    boolean remove(Identifier id) {
        if (buildings.remove(id.toString()) == null) return false;
        setDirty(); return true;
    }

    java.util.List<Placement> placements(Identifier dimension) {
        return placements.getOrDefault(dimension.toString(), java.util.List.of());
    }
    void addPlacement(Identifier dimension, Placement placement) {
        var updated = new java.util.ArrayList<>(placements(dimension));
        updated.removeIf(value -> value.origin() == placement.origin());
        updated.add(placement);
        placements.put(dimension.toString(), java.util.List.copyOf(updated));
        setDirty();
    }
    void removePlacement(Identifier dimension, long origin) {
        var updated = new java.util.ArrayList<>(placements(dimension));
        if (updated.removeIf(value -> value.origin() == origin)) {
            if (updated.isEmpty()) placements.remove(dimension.toString());
            else placements.put(dimension.toString(), java.util.List.copyOf(updated));
            setDirty();
        }
    }

    /** Moves the records of one world to another (a pocket's workshop world changes). */
    void move(Identifier from, Identifier to) {
        boolean changed = false;
        for (Map<String, java.util.List<Placement>> records : java.util.List.of(placements, scriptEdits)) {
            java.util.List<Placement> moved = records.remove(from.toString());
            if (moved == null) continue;
            var merged = new java.util.ArrayList<>(records.getOrDefault(to.toString(), java.util.List.of()));
            merged.addAll(moved);
            records.put(to.toString(), java.util.List.copyOf(merged));
            changed = true;
        }
        if (changed) setDirty();
    }

    void forget(Identifier dimension) {
        boolean changed = placements.remove(dimension.toString()) != null;
        changed |= scriptEdits.remove(dimension.toString()) != null;
        if (changed) setDirty();
    }

    java.util.List<Placement> scriptEdits(Identifier dimension) {
        return scriptEdits.getOrDefault(dimension.toString(), java.util.List.of());
    }
    void addScriptEdit(Identifier dimension, Placement edit) {
        var updated = new java.util.ArrayList<>(scriptEdits(dimension));
        if (updated.contains(edit)) return;
        updated.add(edit);
        scriptEdits.put(dimension.toString(), java.util.List.copyOf(updated));
        setDirty();
    }
    void removeFirstScriptEdit(Identifier dimension) {
        var updated = new java.util.ArrayList<>(scriptEdits(dimension));
        if (updated.isEmpty()) return;
        updated.remove(0);
        if (updated.isEmpty()) scriptEdits.remove(dimension.toString());
        else scriptEdits.put(dimension.toString(), java.util.List.copyOf(updated));
        setDirty();
    }

    /** {@code replace}: placed over its whole box, so removal clears the box; placements saved before 0.6.0 did. */
    record Placement(Identifier id, long origin, int sizeX, int sizeY, int sizeZ, boolean replace) {
        static final Codec<Placement> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Identifier.CODEC.fieldOf("id").forGetter(Placement::id),
                Codec.LONG.fieldOf("origin").forGetter(Placement::origin),
                Codec.INT.fieldOf("size_x").forGetter(Placement::sizeX),
                Codec.INT.fieldOf("size_y").forGetter(Placement::sizeY),
                Codec.INT.fieldOf("size_z").forGetter(Placement::sizeZ),
                Codec.BOOL.optionalFieldOf("replace", true).forGetter(Placement::replace)
        ).apply(instance, Placement::new));
    }

    record Building(Identifier id, int sizeX, int sizeY, int sizeZ, String author) {
        static final Codec<Building> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Identifier.CODEC.fieldOf("id").forGetter(Building::id),
                Codec.INT.fieldOf("size_x").forGetter(Building::sizeX),
                Codec.INT.fieldOf("size_y").forGetter(Building::sizeY),
                Codec.INT.fieldOf("size_z").forGetter(Building::sizeZ),
                Codec.STRING.optionalFieldOf("author", "unknown").forGetter(Building::author)
        ).apply(instance, Building::new));
        Building {
            // 0 × 0 × 0 is a building created by name that has no blocks yet.
            boolean empty = sizeX == 0 && sizeY == 0 && sizeZ == 0;
            if (id == null || author == null || !empty && (sizeX < 1 || sizeY < 1 || sizeZ < 1)
                    || (long) sizeX * sizeY * sizeZ > BuildingService.MAX_VOLUME)
                throw new IllegalArgumentException("Invalid saved building");
        }
        long volume() { return (long) sizeX * sizeY * sizeZ; }
    }
}
