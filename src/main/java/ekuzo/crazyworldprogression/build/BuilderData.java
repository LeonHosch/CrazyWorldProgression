package ekuzo.crazyworldprogression.build;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

/**
 * Who has the builder role, whom each builder trusts, and who created what (pockets, portals, buildings, mobs,
 * scripts, loot pools). Saved with the world, in the overworld's data.
 */
public final class BuilderData extends SavedData {
    static final Codec<BuilderData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            Codec.unboundedMap(Codec.STRING, Codec.STRING).optionalFieldOf("builders", Map.of())
                    .forGetter(data -> data.builders),
            Codec.unboundedMap(Codec.STRING, Codec.STRING.listOf()).optionalFieldOf("trust", Map.of())
                    .forGetter(data -> {
                        Map<String, List<String>> out = new LinkedHashMap<>();
                        data.trust.forEach((owner, trusted) -> out.put(owner, List.copyOf(trusted)));
                        return out;
                    }),
            Codec.unboundedMap(Codec.STRING, Codec.STRING).optionalFieldOf("owners", Map.of())
                    .forGetter(data -> data.owners),
            Codec.STRING.listOf().optionalFieldOf("world_builders", List.of())
                    .forGetter(data -> List.copyOf(data.world))
    ).apply(instance, BuilderData::new));
    static final SavedDataType<BuilderData> TYPE = new SavedDataType<>(CrazyWorldProgression.id("builders"),
            BuilderData::new, CODEC, null);

    /** Builder UUID -> last known name. */
    private final Map<String, String> builders = new LinkedHashMap<>();
    /** Owner UUID -> UUIDs of builders who may edit what the owner created. */
    private final Map<String, Set<String>> trust = new LinkedHashMap<>();
    /** "kind|id" -> owner UUID. */
    private final Map<String, String> owners = new LinkedHashMap<>();
    /** Builders with the world rank: they also build in the main worlds and edit content nobody owns. */
    private final Set<String> world = new LinkedHashSet<>();

    BuilderData() { }

    private BuilderData(Map<String, String> builders, Map<String, List<String>> trust, Map<String, String> owners,
                        List<String> world) {
        this.builders.putAll(builders);
        this.world.addAll(world);
        trust.forEach((owner, trusted) -> this.trust.put(owner, new LinkedHashSet<>(trusted)));
        this.owners.putAll(owners);
    }

    public static BuilderData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    public boolean isBuilder(UUID player) { return builders.containsKey(player.toString()); }

    /** Adds the role (or updates the stored name); false when the player already had it. */
    public boolean addBuilder(UUID player, String name) {
        boolean added = !builders.containsKey(player.toString());
        builders.put(player.toString(), name);
        setDirty();
        return added;
    }

    public boolean removeBuilder(UUID player) {
        world.remove(player.toString());
        boolean removed = builders.remove(player.toString()) != null;
        if (removed) setDirty();
        return removed;
    }

    /** Whether this builder has the world rank (only players with the builder role can have it). */
    public boolean isWorldBuilder(UUID player) {
        return world.contains(player.toString()) && builders.containsKey(player.toString());
    }

    /** Gives or takes the world rank; giving it also gives the builder role. False when nothing changed. */
    public boolean setWorldBuilder(UUID player, String name, boolean on) {
        boolean changed = on ? world.add(player.toString()) : world.remove(player.toString());
        if (on && !builders.containsKey(player.toString())) {
            builders.put(player.toString(), name);
            changed = true;
        }
        if (changed) setDirty();
        return changed;
    }

    /** Builder UUID -> name, in the order they were added. */
    public Map<UUID, String> builders() {
        Map<UUID, String> out = new LinkedHashMap<>();
        builders.forEach((id, name) -> out.put(UUID.fromString(id), name));
        return out;
    }

    public void rememberName(UUID player, String name) {
        if (builders.containsKey(player.toString()) && !name.equals(builders.get(player.toString()))) {
            builders.put(player.toString(), name);
            setDirty();
        }
    }

    public String name(UUID player) { return builders.getOrDefault(player.toString(), player.toString()); }

    public boolean trust(UUID owner, UUID other) {
        boolean added = trust.computeIfAbsent(owner.toString(), ignored -> new LinkedHashSet<>()).add(other.toString());
        if (added) setDirty();
        return added;
    }

    public boolean untrust(UUID owner, UUID other) {
        Set<String> trusted = trust.get(owner.toString());
        boolean removed = trusted != null && trusted.remove(other.toString());
        if (trusted != null && trusted.isEmpty()) trust.remove(owner.toString());
        if (removed) setDirty();
        return removed;
    }

    public List<UUID> trusted(UUID owner) {
        List<UUID> out = new ArrayList<>();
        for (String id : trust.getOrDefault(owner.toString(), Set.of())) out.add(UUID.fromString(id));
        return out;
    }

    public boolean trusts(UUID owner, UUID other) {
        return trust.getOrDefault(owner.toString(), Set.of()).contains(other.toString());
    }

    public UUID owner(String kind, String id) {
        String owner = owners.get(BuildAccess.key(kind, id));
        return owner == null ? null : UUID.fromString(owner);
    }

    public void setOwner(String kind, String id, UUID owner) {
        String key = BuildAccess.key(kind, id);
        if (owner == null ? owners.remove(key) != null : !owner.toString().equals(owners.put(key, owner.toString())))
            setDirty();
    }

    /** "kind|id" keys this player owns, sorted by kind then id. */
    public List<String> owned(UUID owner) {
        return owners.entrySet().stream().filter(entry -> entry.getValue().equals(owner.toString()))
                .map(Map.Entry::getKey).sorted().toList();
    }
}
