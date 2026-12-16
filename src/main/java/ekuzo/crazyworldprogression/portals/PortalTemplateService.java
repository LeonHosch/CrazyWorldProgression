package ekuzo.crazyworldprogression.portals;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.cleanup.TickBudget;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Vec3i;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructurePlaceSettings;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.level.storage.LevelResource;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.ArrayList;
import java.util.List;

/** Captures, persists, queries, places, and clears CWP-owned dimension templates. */
public final class PortalTemplateService {

    // Prevent instantiation of the stateless template facade.
    private PortalTemplateService() {
    }

    /** Capture every built block in this pocket's discovered chunks, without corner selection. */
    public static TemplateInfo captureAll(MinecraftServer server, ServerLevel source, Identifier id,
                                          BlockPos preferredSpawn, String author) {
        // One step; only for server shutdown. Everything else saves over several ticks through PocketCaptures.
        return PocketCaptures.runNow(server, source, id, preferredSpawn, author);
    }

    /** Records a saved pocket's size, entry and origin once its structure file is written. */
    static TemplateInfo storeCaptured(MinecraftServer server, Identifier id, Vec3i size, BlockPos minimum,
                                      BlockPos spawn, String author) {
        PortalTemplateData.PortalTemplate metadata = new PortalTemplateData.PortalTemplate(id,
                size.getX(), size.getY(), size.getZ(), spawn.getX() - minimum.getX(),
                spawn.getY() - minimum.getY(), spawn.getZ() - minimum.getZ(), author);
        PortalTemplateData.get(server).put(metadata);
        PocketEditorService.setEntry(server, id, spawn);
        PocketEditorService.setCaptureOrigin(server, id, minimum);
        PortalService.refreshProjectedPortals(server);
        return view(metadata);
    }

    // Return all CWP-hosted templates in deterministic identifier order.
    public static List<TemplateInfo> templates(MinecraftServer server) {
        return PortalTemplateData.get(server).values().values().stream()
                .sorted(Comparator.comparing(template -> template.id().toString()))
                .map(PortalTemplateService::view).toList();
    }

    // Resolve one CWP-hosted template by identifier.
    public static TemplateInfo template(MinecraftServer server, Identifier id) {
        PortalTemplateData.PortalTemplate metadata = PortalTemplateData.get(server).values().get(id.toString());
        return metadata == null ? null : view(metadata);
    }

    // Remove an unused captured pocket from template metadata and structure storage.
    public static boolean delete(MinecraftServer server, Identifier id) throws IOException {
        if (PortalService.portals(server).stream().anyMatch(portal ->
                !portal.isExit() && portal.templateId().equals(id))
                || PortalService.activeInstances(server).stream().anyMatch(instance -> instance.templateId().equals(id))) {
            throw new IllegalStateException("Remove linked portals and active instances before deleting this pocket");
        }
        if (PortalTemplateData.get(server).values().get(id.toString()) == null) return false;
        Path generated = server.getWorldPath(LevelResource.GENERATED_DIR).toAbsolutePath().normalize();
        Path structure = generated.resolve(id.getNamespace()).resolve("structure")
                .resolve(id.getPath() + ".nbt").normalize();
        if (!structure.startsWith(generated)) throw new IOException("Unsafe pocket structure path");
        Files.deleteIfExists(structure);
        Files.deleteIfExists(generated.resolve(id.getNamespace()).resolve("structure")
                .resolve(id.getPath() + ".snbt").normalize());
        server.getStructureManager().remove(id);
        PocketSnapshots.forget(server, id);
        PortalTemplateData.get(server).remove(id);
        return true;
    }

    /**
     * Places a captured pocket into an instance slot over several ticks (shared InstanceBuilds budget) and runs
     * done once every block is in place.
     */
    static void reconstructThen(MinecraftServer server, ServerLevel destination, Identifier id, BlockPos origin,
                                Runnable done) {
        reconstructThen(server, destination, id, origin, done, exception -> CrazyWorldProgression.LOGGER.error(
                "Could not build portal template {} in {}", id, destination.dimension().identifier(), exception));
    }

    /** Like {@link #reconstructThen(MinecraftServer, ServerLevel, Identifier, BlockPos, Runnable)}, reporting failures. */
    static void reconstructThen(MinecraftServer server, ServerLevel destination, Identifier id, BlockPos origin,
                                Runnable done, java.util.function.Consumer<RuntimeException> failed) {
        reconstructThen(server, destination, id, origin, done, failed, false);
    }

    /**
     * Puts a running instance's pocket back as it was saved (a wipe): only sections that changed since the instance
     * was built are written again, and sections of its volume that should be empty are emptied; everywhere else just
     * the block entities get their saved data back.
     */
    static void restoreThen(MinecraftServer server, ServerLevel destination, Identifier id, BlockPos origin,
                            Runnable done) {
        reconstructThen(server, destination, id, origin, done, exception -> CrazyWorldProgression.LOGGER.error(
                "Could not restore portal template {} in {}", id, destination.dimension().identifier(), exception), true);
    }

    /**
     * The blocks a restore of this pocket at origin puts back: every 16-block section its volume touches, as lowest
     * and highest block. Null when the pocket is unknown.
     */
    static BlockPos[] restoredArea(MinecraftServer server, Identifier id, BlockPos origin) {
        PortalTemplateData.PortalTemplate metadata = PortalTemplateData.get(server).values().get(id.toString());
        if (metadata == null) return null;
        return new BlockPos[] {
                new BlockPos(origin.getX() & ~15, origin.getY() & ~15, origin.getZ() & ~15),
                new BlockPos((origin.getX() + metadata.sizeX() - 1) | 15, (origin.getY() + metadata.sizeY() - 1) | 15,
                        (origin.getZ() + metadata.sizeZ() - 1) | 15)};
    }

    private static void reconstructThen(MinecraftServer server, ServerLevel destination, Identifier id, BlockPos origin,
                                        Runnable done, java.util.function.Consumer<RuntimeException> failed,
                                        boolean restore) {
        PortalTemplateData.PortalTemplate metadata = requireMetadata(server, id);
        InstanceBuilds.Built built = new InstanceBuilds.Built(id, PocketSnapshots.generation(id), origin.asLong());
        String key = destination.dimension().identifier().toString();
        int minSectionY = destination.getMinSectionY(), maxSectionY = destination.getMaxSectionY();
        boolean copyLight = ekuzo.crazyworldprogression.config.CwpConfig.get().copyPocketLight();
        // Default biomes for the finished sections; each chunk is painted plains once it is complete anyway.
        var biomes = destination.palettedContainerFactory().createForBiomes();
        // Reading the pocket and laying it out for this origin happen off the server thread; the build counts as
        // building from the start, also while that runs.
        java.util.concurrent.CompletableFuture<SectionPlan> plan = PocketSnapshots.load(server, id,
                        metadata.sizeX(), metadata.sizeY(), metadata.sizeZ())
                .thenApplyAsync(snapshot -> SectionPlan.prepare(snapshot, origin, minSectionY, maxSectionY, copyLight,
                        biomes, restore));
        // Biomes are recoloured chunk by chunk as the build completes them, instead of all at the end.
        var plains = server.registryAccess().lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.PLAINS);
        var sampler = destination.getChunkSource().randomState().sampler();
        it.unimi.dsi.fastutil.longs.LongOpenHashSet coloured = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();
        InstanceBuilds.start(server, key, destination, plan,
                chunk -> {
                    if (coloured.add(chunk.getPos().pack())) chunk.fillBiomesFromNoise((x, y, z, climate) -> plains, sampler);
                }, () -> {
                    finishReconstruct(server, destination, metadata, origin, coloured);
                    done.run();
                }, failed, built, restore);
    }

    /** Biome recolouring and pickup cleanup once the blocks of a template are in place. */
    private static void finishReconstruct(MinecraftServer server, ServerLevel destination,
                                          PortalTemplateData.PortalTemplate metadata, BlockPos origin,
                                          it.unimi.dsi.fastutil.longs.LongSet coloured) {
        var plains = server.registryAccess().lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.PLAINS);
        var sampler = destination.getChunkSource().randomState().sampler();
        for (int chunkX = origin.getX() >> 4; chunkX <= (origin.getX() + metadata.sizeX() - 1) >> 4; chunkX++) {
            for (int chunkZ = origin.getZ() >> 4; chunkZ <= (origin.getZ() + metadata.sizeZ() - 1) >> 4; chunkZ++) {
                if (coloured.contains(ChunkPos.pack(chunkX, chunkZ))) continue;
                var chunk = destination.getChunk(chunkX, chunkZ);
                chunk.fillBiomesFromNoise((x, y, z, climate) -> plains, sampler);
                chunk.markUnsaved();
            }
        }
        AABB bounds = new AABB(origin.getX(), origin.getY(), origin.getZ(),
                origin.getX() + metadata.sizeX(), origin.getY() + metadata.sizeY(),
                origin.getZ() + metadata.sizeZ());
        destination.getEntities((Entity) null, bounds, entity -> entity instanceof ItemEntity)
                .forEach(Entity::discard);
    }

    // Remove non-player entities belonging to an expired instance before block cleanup begins.
    static void discardEntities(ServerLevel level, PortalData.StoredInstance instance) {
        BlockPos minimum = new BlockPos(instance.originX(), instance.originY(), instance.originZ());
        BlockPos maximum = minimum.offset(instance.sizeX() - 1, instance.sizeY() - 1, instance.sizeZ() - 1);
        // The whole slot dimension belongs to the instance, so boats that drifted outside the build go too.
        discardAllEntities(level);
        BoundingBox tickBounds = BoundingBox.fromCorners(minimum, maximum);
        level.getBlockTicks().clearArea(tickBounds);
        level.getFluidTicks().clearArea(tickBounds);
    }

    /**
     * Discard every loaded non-player entity in an instance slot. Entities in unloaded chunks are caught by
     * InstanceEntityLeases when their chunk loads again. Templates are placed without entities, so nothing
     * the build needs is lost.
     */
    public static void discardAllEntities(ServerLevel level) {
        discardEntities(level, false);
    }

    /** Like discardAllEntities, but keeps dropped items and experience so players can pick up their death drops. */
    public static void discardEntitiesExceptDrops(ServerLevel level) {
        discardEntities(level, true);
    }

    private static void discardEntities(ServerLevel level, boolean keepDrops) {
        List<Entity> entities = new ArrayList<>();
        for (Entity entity : level.getAllEntities()) {
            if (entity instanceof Player) continue;
            if (keepDrops && (entity instanceof ItemEntity
                    || entity instanceof net.minecraft.world.entity.ExperienceOrb
                    || RaidSnapshots.isOrb(entity))) continue;
            entities.add(entity);
        }
        entities.forEach(Entity::discard);
    }

    /** Chunk columns loaded ahead of clearing. */
    private static final int PREFETCH = 16;
    private static final java.util.Map<String, FastBlockWriter> CLEAR_WRITERS = new java.util.HashMap<>();

    /**
     * Clears the next part of an instance slot and returns where to continue, or minus one when done. The slot
     * belongs to the instance, so every 16-block section the volume touches is emptied whole, chunk by chunk:
     * sections that hold only air are skipped and the rest are swapped for empty ones in one step (sections with
     * points of interest, such as beds, are cleared block by block). Light is only rechecked block by block next to
     * sections outside the cleared area that still hold blocks; elsewhere the light engine drops the light of the
     * emptied space, which then reads as open sky.
     */
    static long clearBatch(ServerLevel level, PortalData.StoredInstance instance, long startIndex) {
        if (instance.sizeX() <= 0 || instance.sizeY() <= 0 || instance.sizeZ() <= 0) return -1L;
        int minX = instance.originX(), minY = instance.originY(), minZ = instance.originZ();
        int maxX = minX + instance.sizeX() - 1, maxY = minY + instance.sizeY() - 1, maxZ = minZ + instance.sizeZ() - 1;
        int firstChunkX = minX >> 4, firstChunkZ = minZ >> 4;
        int firstSectionY = Math.max(minY >> 4, level.getMinSectionY());
        int lastSectionY = Math.min(maxY >> 4, level.getMaxSectionY());
        if (lastSectionY < firstSectionY) return -1L;
        int columnsX = (maxX >> 4) - firstChunkX + 1, columnsZ = (maxZ >> 4) - firstChunkZ + 1;
        int sectionsY = lastSectionY - firstSectionY + 1;
        long units = (long) columnsX * columnsZ * sectionsY;
        // Nobody is inside an instance being deleted, so it is cleared straight in the chunk sections.
        String key = instance.slotDimension() + "|" + instance.createdEpochMillis();
        if (startIndex == 0) InstanceBuilds.forget(level.getServer(), instance.slotDimension().toString());
        FastBlockWriter writer = CLEAR_WRITERS.computeIfAbsent(key, ignored -> new FastBlockWriter(level));
        FastBlockWriter.SectionTest cleared = (x, y, z) -> x >= firstChunkX && x < firstChunkX + columnsX
                && z >= firstChunkZ && z < firstChunkZ + columnsZ && y >= firstSectionY && y <= lastSectionY;
        // The columns around are loaded too, so the light decision can look at them instead of assuming blocks.
        if (startIndex == 0) prefetchRing(writer, firstChunkX, firstChunkZ, columnsX, columnsZ);
        net.minecraft.world.level.block.state.BlockState air = Blocks.AIR.defaultBlockState();
        long index = startIndex;
        // Instance deletion has the lowest priority of all block work.
        long sliceStart = System.nanoTime();
        try (TickBudget.Slice slice = TickBudget.start(level.getServer(), TickBudget.Priority.CLEANUP)) {
            boolean first = true;
            while (index < units && slice.hasTime()) {
                long column = index / sectionsY;
                int sectionY = firstSectionY + (int) (index % sectionsY);
                int chunkX = firstChunkX + (int) (column % columnsX);
                int chunkZ = firstChunkZ + (int) (column / columnsX);
                // Chunks ahead are loaded in the background; loading them here would stall the tick.
                if (first || index % sectionsY == 0) {
                    for (long ahead = column; ahead < Math.min((long) columnsX * columnsZ, column + PREFETCH); ahead++)
                        writer.prefetch(firstChunkX + (int) (ahead % columnsX), firstChunkZ + (int) (ahead / columnsX));
                    first = false;
                }
                if (!writer.ready(chunkX, chunkZ)
                        || !neighboursReady(writer, chunkX, chunkZ, (x, z) -> cleared.test(x, firstSectionY, z))) break;
                index++;
                LevelChunk chunk = writer.chunk(chunkX, chunkZ);
                int sectionIndex = chunk.getSectionIndexFromSectionY(sectionY);
                if (sectionIndex < 0 || sectionIndex >= chunk.getSections().length) continue;
                LevelChunkSection section = chunk.getSection(sectionIndex);
                if (section.hasOnlyAir()) continue;
                if (writer.clearSection(chunk, sectionIndex, writer.lightNeededAround(chunkX, sectionY, chunkZ, cleared)))
                    continue;
                writer.clearedBlockByBlock();
                clearBlockByBlock(writer, chunk, section, chunkX, sectionY, chunkZ, air);
            }
        }
        writer.worked(System.nanoTime() - sliceStart);
        if (index < units) return index;
        CLEAR_WRITERS.remove(key);
        writer.finish();
        ekuzo.crazyworldprogression.CrazyWorldProgression.LOGGER.info("Cleared instance {} (sections {}, {}, {} to {}, {}, {}): {}",
                instance.slotDimension(), firstChunkX, firstSectionY, firstChunkZ, firstChunkX + columnsX - 1,
                lastSectionY, firstChunkZ + columnsZ - 1, writer.stats());
        return -1L;
    }

    /**
     * Empties whole chunk columns (every section, full height) a slice at a time, the same way as instance
     * deletion. Returns where to continue, or minus one when done. Used to reset pocket workshops.
     */
    static long clearColumns(ServerLevel level, String key, long[] columns, long startIndex) {
        int sections = level.getSectionsCount();
        long units = (long) columns.length * sections;
        FastBlockWriter writer = CLEAR_WRITERS.computeIfAbsent(key, ignored -> new FastBlockWriter(level));
        it.unimi.dsi.fastutil.longs.LongOpenHashSet set = new it.unimi.dsi.fastutil.longs.LongOpenHashSet(columns);
        FastBlockWriter.SectionTest cleared = (x, y, z) -> set.contains(ChunkPos.pack(x, z));
        if (startIndex == 0) {
            for (long packed : columns)
                for (int ox = -1; ox <= 1; ox++)
                    for (int oz = -1; oz <= 1; oz++) {
                        int x = ChunkPos.getX(packed) + ox, z = ChunkPos.getZ(packed) + oz;
                        if (!set.contains(ChunkPos.pack(x, z))) writer.prefetch(x, z);
                    }
        }
        net.minecraft.world.level.block.state.BlockState air = Blocks.AIR.defaultBlockState();
        long index = startIndex;
        long sliceStart = System.nanoTime();
        try (TickBudget.Slice slice = TickBudget.start(level.getServer(), TickBudget.Priority.CLEANUP)) {
            boolean first = true;
            while (index < units && slice.hasTime()) {
                int column = (int) (index / sections);
                long packed = columns[column];
                int sectionIndex = (int) (index % sections);
                if (first || sectionIndex == 0) {
                    for (int ahead = column; ahead < Math.min(columns.length, column + PREFETCH); ahead++)
                        writer.prefetch(ChunkPos.getX(columns[ahead]), ChunkPos.getZ(columns[ahead]));
                    first = false;
                }
                if (!writer.ready(ChunkPos.getX(packed), ChunkPos.getZ(packed)) || !neighboursReady(writer,
                        ChunkPos.getX(packed), ChunkPos.getZ(packed), (x, z) -> set.contains(ChunkPos.pack(x, z)))) break;
                index++;
                LevelChunk chunk = writer.chunk(ChunkPos.getX(packed), ChunkPos.getZ(packed));
                LevelChunkSection section = chunk.getSection(sectionIndex);
                if (section.hasOnlyAir()) continue;
                int sectionY = chunk.getSectionYFromSectionIndex(sectionIndex);
                if (writer.clearSection(chunk, sectionIndex,
                        writer.lightNeededAround(ChunkPos.getX(packed), sectionY, ChunkPos.getZ(packed), cleared))) continue;
                clearBlockByBlock(writer, chunk, section, ChunkPos.getX(packed), sectionY, ChunkPos.getZ(packed), air);
            }
        }
        writer.worked(System.nanoTime() - sliceStart);
        if (index < units) return index;
        CLEAR_WRITERS.remove(key);
        writer.finish();
        ekuzo.crazyworldprogression.CrazyWorldProgression.LOGGER.info("Cleared {}: {}", key, writer.stats());
        return -1L;
    }

    /** Sections with points of interest are emptied block by block, so the POI records stay right. */
    private static void clearBlockByBlock(FastBlockWriter writer, LevelChunk chunk, LevelChunkSection section,
                                          int chunkX, int sectionY, int chunkZ,
                                          net.minecraft.world.level.block.state.BlockState air) {
        int baseX = chunkX << 4, baseY = sectionY << 4, baseZ = chunkZ << 4;
        for (int y = 0; y < 16; y++)
            for (int z = 0; z < 16; z++)
                for (int x = 0; x < 16; x++)
                    // Reading is much cheaper than writing, and most of a section is usually air already.
                    if (!section.getBlockState(x, y, z).isAir())
                        writer.place(chunk, section, baseX + x, baseY + y, baseZ + z, air, null);
    }

    /** Loads the ring of chunk columns around a rectangle in the background. */
    /**
     * True when the chunks around a column that are not being cleared themselves are loaded. Until then the column
     * waits (they are asked for in the background): the light decision has to look at them, and an unloaded neighbour
     * counts as holding blocks, which would make clearing check light block by block for nothing.
     */
    private static boolean neighboursReady(FastBlockWriter writer, int chunkX, int chunkZ,
                                           java.util.function.BiPredicate<Integer, Integer> cleared) {
        boolean ready = true;
        for (int x = chunkX - 1; x <= chunkX + 1; x++)
            for (int z = chunkZ - 1; z <= chunkZ + 1; z++) {
                if (cleared.test(x, z) || writer.ready(x, z)) continue;
                writer.prefetch(x, z);
                ready = false;
            }
        return ready;
    }

    private static void prefetchRing(FastBlockWriter writer, int firstChunkX, int firstChunkZ, int columnsX, int columnsZ) {
        for (int x = firstChunkX - 1; x <= firstChunkX + columnsX; x++) {
            writer.prefetch(x, firstChunkZ - 1);
            writer.prefetch(x, firstChunkZ + columnsZ);
        }
        for (int z = firstChunkZ; z < firstChunkZ + columnsZ; z++) {
            writer.prefetch(firstChunkX - 1, z);
            writer.prefetch(firstChunkX + columnsX, z);
        }
    }

    // Resolve internal metadata or fail before any instance mutation begins.
    private static PortalTemplateData.PortalTemplate requireMetadata(MinecraftServer server, Identifier id) {
        PortalTemplateData.PortalTemplate metadata = PortalTemplateData.get(server).values().get(id.toString());
        if (metadata == null) throw new IllegalArgumentException("Unknown CWP portal template: " + id);
        return metadata;
    }

    // Convert internal SavedData state into a stable public API view.
    private static TemplateInfo view(PortalTemplateData.PortalTemplate metadata) {
        return new TemplateInfo(metadata.id(), metadata.sizeX(), metadata.sizeY(), metadata.sizeZ(),
                metadata.spawnX(), metadata.spawnY(), metadata.spawnZ(), metadata.author(), metadata.volume());
    }

    /** Public immutable metadata returned to integrations and diagnostics. */
    public record TemplateInfo(Identifier id, int sizeX, int sizeY, int sizeZ,
                               int spawnX, int spawnY, int spawnZ, String author, long volume) {
    }
}
