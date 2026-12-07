package ekuzo.crazyworldprogression.portals;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import ekuzo.crazyworldprogression.CrazyWorldProgression;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.List;
import java.util.Optional;

/** Persistent placed portal definitions and temporary instance-slot leases. */
final class PortalData extends SavedData {
    private static final Codec<Map<String, PortalDefinition>> PORTALS_CODEC =
            Codec.unboundedMap(Codec.STRING, PortalDefinition.CODEC);
    private static final Codec<Map<String, StoredInstance>> INSTANCES_CODEC =
            Codec.unboundedMap(Codec.STRING, StoredInstance.CODEC);
    private static final Codec<Map<String, List<String>>> ENTRIES_CODEC =
            Codec.unboundedMap(Codec.STRING, Codec.STRING.listOf());
    private static final Codec<Map<String, Map<String, StoredLocation>>> LOCATIONS_CODEC =
            Codec.unboundedMap(Codec.STRING, Codec.unboundedMap(Codec.STRING, StoredLocation.CODEC));
    static final Codec<PortalData> CODEC = RecordCodecBuilder.create(instance -> instance.group(
            PORTALS_CODEC.optionalFieldOf("portals", Map.of()).forGetter(data -> data.portals),
            INSTANCES_CODEC.optionalFieldOf("instances", Map.of()).forGetter(data -> data.instances),
            ENTRIES_CODEC.optionalFieldOf("player_entries", Map.of()).forGetter(data -> data.playerEntries),
            LOCATIONS_CODEC.optionalFieldOf("locations").forGetter(data -> Optional.of(data.storedLocations()))
    ).apply(instance, PortalData::new));
    static final SavedDataType<PortalData> TYPE = new SavedDataType<>(
            CrazyWorldProgression.id("portals"), PortalData::new, CODEC, null);

    private final Map<String, PortalDefinition> portals = new LinkedHashMap<>();
    private final Map<String, StoredInstance> instances = new LinkedHashMap<>();
    private final Map<String, List<String>> playerEntries = new LinkedHashMap<>();
    private final Map<String, Map<String, PortalLocation>> locations = new LinkedHashMap<>();

    // Create empty portal and instance state for a new world.
    PortalData() {
    }

    // Copy decoded maps into deterministic mutable storage.
    private PortalData(Map<String, PortalDefinition> portals, Map<String, StoredInstance> instances,
                       Map<String, List<String>> playerEntries,
                       Optional<Map<String, Map<String, StoredLocation>>> locations) {
        this.portals.putAll(portals);
        if (locations.isPresent()) {
            boolean[] migrated = {false};
            locations.get().forEach((id, placements) -> {
                Map<String, PortalLocation> converted = new LinkedHashMap<>();
                placements.forEach((name, stored) -> {
                    converted.put(name, stored.toLocation(portals.get(id)));
                    migrated[0] |= stored.legacy();
                });
                this.locations.put(id, converted);
            });
            // Saves from before the block grid held hitbox centers; write the converted blocks back.
            if (migrated[0]) setDirty();
        } else {
            // Old worlds stored the sole placement inside each definition.
            portals.forEach((id, portal) -> this.locations.put(id, new LinkedHashMap<>(Map.of(
                    "original", new PortalLocation(portal.dimension(), portal.anchor(), "")))));
            if (!portals.isEmpty()) setDirty();
        }
        // Older saves keyed leases by portal ID. Normalize to the unique slot key.
        instances.values().forEach(instance -> this.instances.put(instance.slotDimension().toString(), instance));
        playerEntries.forEach((portal, players) -> this.playerEntries.put(portal, new java.util.ArrayList<>(players)));
    }

    // Load the server-wide data from overworld storage.
    static PortalData get(MinecraftServer server) {
        return server.overworld().getDataStorage().computeIfAbsent(TYPE);
    }

    // Return an immutable snapshot of placed portals.
    Map<String, PortalDefinition> portals() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(portals));
    }

    Map<String, PortalLocation> locations(Identifier portalId) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(
                locations.getOrDefault(portalId.toString(), Map.of())));
    }

    void putLocation(Identifier portalId, String name, PortalLocation location) {
        locations.computeIfAbsent(portalId.toString(), ignored -> new LinkedHashMap<>()).put(name, location);
        setDirty();
    }

    boolean removeLocation(Identifier portalId, String name) {
        Map<String, PortalLocation> placements = locations.get(portalId.toString());
        if (placements == null || placements.remove(name) == null) return false;
        setDirty();
        return true;
    }

    // Return an immutable snapshot of active instance leases.
    Map<String, StoredInstance> instances() {
        return Collections.unmodifiableMap(new LinkedHashMap<>(instances));
    }

    // Create or replace one placed portal.
    void putPortal(PortalDefinition portal) {
        portals.put(portal.id().toString(), portal);
        setDirty();
    }

    // Remove one portal definition.
    boolean removePortal(Identifier id) {
        if (portals.remove(id.toString()) == null) return false;
        locations.remove(id.toString());
        playerEntries.remove(id.toString());
        setDirty();
        return true;
    }

    private Map<String, Map<String, StoredLocation>> storedLocations() {
        Map<String, Map<String, StoredLocation>> result = new LinkedHashMap<>();
        locations.forEach((id, placements) -> {
            Map<String, StoredLocation> stored = new LinkedHashMap<>();
            placements.forEach((name, location) -> stored.put(name, StoredLocation.of(location)));
            result.put(id, stored);
        });
        return result;
    }

    /**
     * One placed copy of a portal: the whole block it stands in (see {@link PortalDefinition#anchorOf});
     * {@code plane} turns this copy on its own ("" = the portal's orientation).
     */
    record PortalLocation(Identifier dimension, int x, int y, int z, String plane) {
        PortalLocation(Identifier dimension, BlockPos block, String plane) {
            this(dimension, block.getX(), block.getY(), block.getZ(), plane);
        }

        PortalLocation {
            if (dimension == null) throw new IllegalArgumentException("Invalid portal location");
            if (plane == null) plane = "";
            if (!plane.isEmpty()) PortalDefinition.Plane.parse(plane);
        }

        BlockPos block() { return new BlockPos(x, y, z); }

        /** This copy's orientation, falling back to the portal's own. */
        PortalDefinition.Plane effectivePlane(PortalDefinition.Plane portalPlane) {
            return plane.isEmpty() ? portalPlane : PortalDefinition.Plane.parse(plane);
        }
    }

    /** Saved form of a location: block_x/y/z, or x/y/z hitbox centers in saves from before the block grid. */
    private record StoredLocation(Identifier dimension, Optional<Integer> blockX, Optional<Integer> blockY,
                                  Optional<Integer> blockZ, Optional<Double> x, Optional<Double> y,
                                  Optional<Double> z, String plane) {
        static final Codec<StoredLocation> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Identifier.CODEC.fieldOf("dimension").forGetter(StoredLocation::dimension),
                Codec.INT.optionalFieldOf("block_x").forGetter(StoredLocation::blockX),
                Codec.INT.optionalFieldOf("block_y").forGetter(StoredLocation::blockY),
                Codec.INT.optionalFieldOf("block_z").forGetter(StoredLocation::blockZ),
                Codec.DOUBLE.optionalFieldOf("x").forGetter(StoredLocation::x),
                Codec.DOUBLE.optionalFieldOf("y").forGetter(StoredLocation::y),
                Codec.DOUBLE.optionalFieldOf("z").forGetter(StoredLocation::z),
                Codec.STRING.optionalFieldOf("plane", "").forGetter(StoredLocation::plane)
        ).apply(instance, StoredLocation::new));

        static StoredLocation of(PortalLocation location) {
            return new StoredLocation(location.dimension(), Optional.of(location.x()), Optional.of(location.y()),
                    Optional.of(location.z()), Optional.empty(), Optional.empty(), Optional.empty(), location.plane());
        }

        boolean legacy() { return blockX.isEmpty() || blockY.isEmpty() || blockZ.isEmpty(); }

        /** Old centers move to the nearest block, so existing portals shift by at most half a block. */
        PortalLocation toLocation(PortalDefinition portal) {
            if (!legacy()) return new PortalLocation(dimension, blockX.get(), blockY.get(), blockZ.get(), plane);
            if (x.isEmpty() || y.isEmpty() || z.isEmpty()) throw new IllegalArgumentException("Invalid portal location");
            PortalDefinition.Plane portalPlane = portal == null ? PortalDefinition.Plane.XY : portal.plane();
            PortalDefinition.Plane effective = plane == null || plane.isEmpty() ? portalPlane
                    : PortalDefinition.Plane.parse(plane);
            double height = portal == null ? 0.0 : portal.height();
            return new PortalLocation(dimension,
                    PortalDefinition.anchorOf(effective, height, x.get(), y.get(), z.get()), plane);
        }
    }

    // Return whether one player already consumed this portal's configured entry allowance.
    boolean hasPlayerEntry(Identifier portalId, java.util.UUID playerId) {
        return playerEntries.getOrDefault(portalId.toString(), List.of()).contains(playerId.toString());
    }

    // Persist one successful player entry without duplicating an existing record.
    void recordPlayerEntry(Identifier portalId, java.util.UUID playerId) {
        List<String> players = playerEntries.computeIfAbsent(portalId.toString(), ignored -> new java.util.ArrayList<>());
        if (!players.contains(playerId.toString())) {
            players.add(playerId.toString());
            setDirty();
        }
    }

    // Clear instance-scoped player entry records when that portal's pocket is fully reset.
    void clearPlayerEntries(Identifier portalId) {
        if (playerEntries.remove(portalId.toString()) != null) setDirty();
    }

    // Persist a newly allocated or restored instance lease under its source portal.
    void putInstance(StoredInstance instance) {
        instances.put(instance.slotDimension().toString(), instance);
        setDirty();
    }

    // Release the instance leased by one source portal.
    StoredInstance removeInstance(Identifier slotDimension) {
        StoredInstance removed = instances.remove(slotDimension.toString());
        if (removed != null) setDirty();
        return removed;
    }

    /** One temporary reconstructed template occupying a reusable registered dimension slot. */
    record StoredInstance(Identifier portalId, Identifier templateId, Identifier slotDimension,
                          long createdEpochMillis, long expiresEpochMillis,
                          int originX, int originY, int originZ, int sizeX, int sizeY, int sizeZ,
                          List<String> admittedPlayers, List<String> visitors, boolean finished) {
        static final Codec<StoredInstance> CODEC = RecordCodecBuilder.create(instance -> instance.group(
                Identifier.CODEC.fieldOf("portal").forGetter(StoredInstance::portalId),
                Identifier.CODEC.fieldOf("template").forGetter(StoredInstance::templateId),
                Identifier.CODEC.fieldOf("slot_dimension").forGetter(StoredInstance::slotDimension),
                Codec.LONG.fieldOf("created_epoch_millis").forGetter(StoredInstance::createdEpochMillis),
                Codec.LONG.fieldOf("expires_epoch_millis").forGetter(StoredInstance::expiresEpochMillis),
                Codec.INT.fieldOf("origin_x").forGetter(StoredInstance::originX),
                Codec.INT.fieldOf("origin_y").forGetter(StoredInstance::originY),
                Codec.INT.fieldOf("origin_z").forGetter(StoredInstance::originZ),
                Codec.INT.fieldOf("size_x").forGetter(StoredInstance::sizeX),
                Codec.INT.fieldOf("size_y").forGetter(StoredInstance::sizeY),
                Codec.INT.fieldOf("size_z").forGetter(StoredInstance::sizeZ),
                Codec.STRING.listOf().optionalFieldOf("admitted_players", List.of())
                        .forGetter(StoredInstance::admittedPlayers),
                Codec.STRING.listOf().optionalFieldOf("visitors", List.of()).forGetter(StoredInstance::visitors),
                Codec.BOOL.optionalFieldOf("finished", false).forGetter(StoredInstance::finished)
        ).apply(instance, StoredInstance::new));

        // Reject incomplete leases that cannot be safely cleaned later.
        StoredInstance {
            if (portalId == null || templateId == null || slotDimension == null
                    || admittedPlayers == null || visitors == null || expiresEpochMillis <= createdEpochMillis
                    || sizeX < 1 || sizeY < 1 || sizeZ < 1) {
                throw new IllegalArgumentException("Invalid temporary portal instance");
            }
            admittedPlayers = List.copyOf(admittedPlayers);
            visitors = List.copyOf(visitors);
        }

        StoredInstance(Identifier portalId, Identifier templateId, Identifier slotDimension,
                       long createdEpochMillis, long expiresEpochMillis,
                       int originX, int originY, int originZ, int sizeX, int sizeY, int sizeZ,
                       List<String> admittedPlayers) {
            this(portalId, templateId, slotDimension, createdEpochMillis, expiresEpochMillis,
                    originX, originY, originZ, sizeX, sizeY, sizeZ, admittedPlayers, List.of(), false);
        }

        StoredInstance(Identifier portalId, Identifier templateId, Identifier slotDimension,
                       long createdEpochMillis, long expiresEpochMillis,
                       int originX, int originY, int originZ, int sizeX, int sizeY, int sizeZ,
                       List<String> admittedPlayers, List<String> visitors) {
            this(portalId, templateId, slotDimension, createdEpochMillis, expiresEpochMillis,
                    originX, originY, originZ, sizeX, sizeY, sizeZ, admittedPlayers, visitors, false);
        }

        StoredInstance withAdmitted(java.util.UUID playerId) {
            if (admittedPlayers.contains(playerId.toString())) return this;
            var updated = new java.util.ArrayList<>(admittedPlayers);
            updated.add(playerId.toString());
            return new StoredInstance(portalId, templateId, slotDimension, createdEpochMillis,
                    expiresEpochMillis, originX, originY, originZ, sizeX, sizeY, sizeZ, updated, visitors, finished);
        }

        StoredInstance withVisitor(java.util.UUID playerId) {
            if (visitors.contains(playerId.toString())) return this;
            var updated = new java.util.ArrayList<>(visitors);
            updated.add(playerId.toString());
            return new StoredInstance(portalId, templateId, slotDimension, createdEpochMillis,
                    expiresEpochMillis, originX, originY, originZ, sizeX, sizeY, sizeZ, admittedPlayers, updated, finished);
        }

        StoredInstance withFinished() {
            return new StoredInstance(portalId, templateId, slotDimension, createdEpochMillis,
                    expiresEpochMillis, originX, originY, originZ, sizeX, sizeY, sizeZ, admittedPlayers, visitors, true);
        }

        // Return a copy whose shortened deadline survives a restart during forced batched cleanup.
        StoredInstance expiringAt(long epochMillis) {
            return new StoredInstance(portalId, templateId, slotDimension, createdEpochMillis,
                    Math.max(createdEpochMillis + 1L, epochMillis), originX, originY, originZ,
                    sizeX, sizeY, sizeZ, admittedPlayers, visitors, finished);
        }
    }
}
