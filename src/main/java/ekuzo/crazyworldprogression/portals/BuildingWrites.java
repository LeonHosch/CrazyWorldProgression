package ekuzo.crazyworldprogression.portals;

import ekuzo.crazyworldprogression.cleanup.TickBudget;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.shorts.ShortArrayList;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.SectionPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.resources.Identifier;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.level.lighting.LightEngine;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;

/**
 * Places and removes script buildings straight in the chunk sections instead of one Level.setBlock per block.
 * <ul>
 *   <li>Which block goes where is sorted into 16-block sections off the server thread, once per placement.</li>
 *   <li>In an instance that lines up with its workshop, every section the building touches is also worked out off the
 *       thread as it will look afterwards: the pocket's section with the building on it (or taken off again). Where
 *       the section in the world still holds exactly what that expects (see {@link TrackedSection}), it is swapped in
 *       one step, and its chunk is sent to players again once. Block entities elsewhere in it keep their contents;
 *       light is checked only where a block's light changes; placed fluids start to flow.</li>
 *   <li>Every other section (changed by players or scripts, or outside an instance) is written block by block in the
 *       section: light checks go to the light thread as one task per chunk, heightmaps are rebuilt once per chunk,
 *       each changed block is sent to players on its own, and placed blocks react as with Level.setBlock (fluids
 *       start to flow). Sections that hold only air are skipped when removing.</li>
 * </ul>
 * The progress index callers keep is the number of sections done. Every call finishes its own chunks, so a script that
 * stops halfway leaves nothing half done behind.
 */
public final class BuildingWrites {
    /** Placements whose sections are being worked out or written, by what they place where. */
    private static final Map<MinecraftServer, Map<String, Job>> JOBS = new WeakHashMap<>();
    /** More running placements than this means some were abandoned; the oldest are dropped. */
    private static final int MAX_JOBS = 64;
    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    private BuildingWrites() { }

    /**
     * One section's share of a placement: block positions in it (see {@link PocketSnapshot#index}) and what goes
     * there (states null: air everywhere). data holds block entity data where the building has some, or is null.
     */
    record Patch(int chunkX, int sectionY, int chunkZ, short[] indices, BlockState[] states, CompoundTag[] data) {
        BlockState state(int i) { return states == null ? AIR : states[i]; }

        long sectionKey() { return SectionPos.asLong(chunkX, sectionY, chunkZ); }
    }

    /**
     * A section as it is after a placement or removal, worked out off the server thread from what it held before.
     * removedBlockEntities are positions whose block entity goes, newBlockEntities get created with newData, poi are
     * positions where a point of interest comes or goes; lightChecks and fluidTicks are block positions. pocketOnly:
     * the result is the pocket's own section again.
     */
    record Swap(LevelChunkSection section, short[] removedBlockEntities, short[] newBlockEntities, CompoundTag[] newData,
                short[] poi, long[] lightChecks, long[] fluidTicks, long changed, boolean pocketOnly) { }

    /**
     * What a section holds after a building was swapped onto the pocket's section (see {@link TrackedSection}).
     * blocks is compared by identity: a building saved again is another building.
     */
    record WithBuilding(Object pocket, Identifier building, List<StructureTemplate.StructureBlockInfo> blocks,
                        long origin, boolean replace) {
        @Override public boolean equals(Object other) {
            return other instanceof WithBuilding that && pocket.equals(that.pocket) && building.equals(that.building)
                    && blocks == that.blocks && origin == that.origin && replace == that.replace;
        }

        @Override public int hashCode() {
            return (pocket.hashCode() * 31 + building.hashCode()) * 31 + Long.hashCode(origin) + (replace ? 1 : 0);
        }
    }

    /**
     * The patches and, in an instance, a swap per patch (null entries, or no array, where none could be worked out).
     * expected is what a section must hold for its swap to be used, result what it holds afterwards.
     */
    record Plan(Patch[] patches, Swap[] swaps, Object expected, Object result, Object pocket) { }

    private static final class Job {
        final CompletableFuture<Plan> plan;
        final long createdNanos = System.nanoTime();
        boolean started;
        /** For the log line: server-thread time, ticks worked, sections swapped and written block by block. */
        long workNanos, swapped, written;
        int ticks;

        Job(CompletableFuture<Plan> plan) { this.plan = plan; }
    }

    /** What is written for the saved blocks. */
    enum Mode {
        /** Every saved block, air included. */
        REPLACE,
        /** Saved blocks other than air and structure void; what stands in the building's empty space stays. */
        SKIP_AIR,
        /** Air where the building has blocks other than air and structure void. */
        CLEAR
    }

    static void initialize() {
        ServerLifecycleEvents.SERVER_STOPPED.register(JOBS::remove);
    }

    /**
     * Places saved building blocks with origin as their first corner, within this tick's share of the budget.
     * Returns where to continue next tick, or -1 when done.
     */
    public static long place(ServerLevel level, Identifier building, List<StructureTemplate.StructureBlockInfo> blocks,
                             BlockPos origin, boolean replace, long start, TickBudget.Priority priority) {
        Mode mode = replace ? Mode.REPLACE : Mode.SKIP_AIR;
        return run(level, "place|" + building + "|" + origin.asLong() + "|" + replace, start, priority,
                (pocket, minSectionY, maxSectionY) -> {
                    Patch[] patches = patches(blocks, origin, mode, minSectionY, maxSectionY);
                    if (pocket == null) return new Plan(patches, null, null, null, null);
                    Swap[] swaps = new Swap[patches.length];
                    for (int i = 0; i < patches.length; i++)
                        swaps[i] = swap(pocket.states(patches[i]), patches[i], pocket);
                    return new Plan(patches, swaps, pocket.key,
                            new WithBuilding(pocket.key, building, blocks, origin.asLong(), replace), pocket.key);
                });
    }

    /**
     * Removes a placed building: its whole box when it was placed replacing, otherwise its own blocks (not its air);
     * see {@link #place}. Sections that still hold exactly what placing it made of the pocket are swapped in one step.
     */
    public static long remove(ServerLevel level, Identifier building, List<StructureTemplate.StructureBlockInfo> blocks,
                              BlockPos origin, int sizeX, int sizeY, int sizeZ, boolean replace, long start,
                              TickBudget.Priority priority) {
        return run(level, "remove|" + building + "|" + origin.asLong() + "|" + replace, start, priority,
                (pocket, minSectionY, maxSectionY) -> {
                    Patch[] patches = replace ? boxPatches(origin, sizeX, sizeY, sizeZ, minSectionY, maxSectionY)
                            : patches(blocks, origin, Mode.CLEAR, minSectionY, maxSectionY);
                    if (pocket == null) return new Plan(patches, null, null, null, null);
                    // What each section holds while the building stands on the pocket.
                    Long2ObjectOpenHashMap<Patch> placed = new Long2ObjectOpenHashMap<>();
                    for (Patch patch : patches(blocks, origin, replace ? Mode.REPLACE : Mode.SKIP_AIR, minSectionY,
                            maxSectionY))
                        placed.put(patch.sectionKey(), patch);
                    Swap[] swaps = new Swap[patches.length];
                    for (int i = 0; i < patches.length; i++) {
                        PalettedContainer<BlockState> before = pocket.states(patches[i]);
                        Patch onIt = placed.get(patches[i].sectionKey());
                        if (onIt != null) before = written(before, onIt);
                        swaps[i] = swap(before, patches[i], pocket);
                    }
                    // Anything but the pocket's own section afterwards is not expected by any later swap.
                    return new Plan(patches, swaps,
                            new WithBuilding(pocket.key, building, blocks, origin.asLong(), replace), new Object(),
                            pocket.key);
                });
    }

    @FunctionalInterface
    private interface Planner {
        Plan plan(PocketSections pocket, int minSectionY, int maxSectionY);
    }

    private static long run(ServerLevel level, String key, long start, TickBudget.Priority priority, Planner planner) {
        Map<String, Job> jobs = JOBS.computeIfAbsent(level.getServer(), ignored -> new LinkedHashMap<>());
        String fullKey = level.dimension().identifier() + "|" + key;
        Job job = jobs.get(fullKey);
        if (job == null || (start == 0 && job.started)) {
            int minSectionY = level.getMinSectionY(), maxSectionY = level.getMaxSectionY();
            PalettedContainerRO<Holder<Biome>> biomes = level.palettedContainerFactory().createForBiomes();
            job = new Job(PocketSections.load(level, biomes)
                    .thenApplyAsync(pocket -> planner.plan(pocket, minSectionY, maxSectionY)));
            jobs.remove(fullKey);
            jobs.put(fullKey, job);
            while (jobs.size() > MAX_JOBS) jobs.remove(jobs.keySet().iterator().next());
        }
        if (!job.plan.isDone()) return start;
        Plan plan;
        try {
            plan = job.plan.join();
        } catch (RuntimeException exception) {
            jobs.remove(fullKey);
            throw exception;
        }
        job.started = true;
        Patch[] patches = plan.patches();
        FastBlockWriter writer = new FastBlockWriter(level, null, true, true);
        int index = (int) start;
        long sliceStart = System.nanoTime();
        try (TickBudget.Slice slice = TickBudget.start(level.getServer(), priority)) {
            while (index < patches.length && slice.hasTime()) {
                Patch patch = patches[index];
                if (!writer.ready(patch.chunkX(), patch.chunkZ())) {
                    prefetch(writer, patches, index);
                    break;
                }
                Swap swap = plan.swaps() == null ? null : plan.swaps()[index];
                if (swap != null && swapIfUntouched(level, writer, patch, swap, plan)) job.swapped++;
                else {
                    write(level, writer, patch);
                    job.written++;
                }
                index++;
            }
        } finally {
            writer.finish();
            job.workNanos += System.nanoTime() - sliceStart;
            job.ticks++;
        }
        if (index < patches.length) return index;
        jobs.remove(fullKey);
        long blocks = 0;
        for (Patch patch : patches) blocks += patch.indices().length;
        ekuzo.crazyworldprogression.CrazyWorldProgression.LOGGER.info(
                "Building {} in {}: {} blocks, {} sections swapped whole, {} written block by block, {} ms of work in {} ticks, {} s in all",
                key, level.dimension().identifier(), String.format("%,d", blocks), job.swapped, job.written,
                String.format(java.util.Locale.ROOT, "%.2f", job.workNanos / 1e6), job.ticks,
                String.format(java.util.Locale.ROOT, "%.2f", (System.nanoTime() - job.createdNanos) / 1e9));
        if (patches.length > 0) recomputePaths(level, area(patches));
        return -1L;
    }

    /** Swaps a section in one step when it still holds what the plan expects; false when it does not. */
    private static boolean swapIfUntouched(ServerLevel level, FastBlockWriter writer, Patch patch, Swap swap, Plan plan) {
        LevelChunk loaded = level.getChunkSource().getChunkNow(patch.chunkX(), patch.chunkZ());
        if (loaded == null) return false;
        int sectionIndex = loaded.getSectionIndexFromSectionY(patch.sectionY());
        if (sectionIndex < 0 || sectionIndex >= loaded.getSections().length) return false;
        if (!TrackedSection.holds(loaded.getSection(sectionIndex), plan.expected())) return false;
        LevelChunk chunk = writer.chunk(patch.chunkX(), patch.chunkZ());
        writer.swapSection(chunk, sectionIndex, swap);
        // Back to the pocket's own section: later wipes and buildings can trust it as the pocket again.
        TrackedSection.track(chunk.getSection(sectionIndex), swap.pocketOnly() ? plan.pocket() : plan.result());
        return true;
    }

    /** Empties a box (origin is its lowest corner), block by block in the sections; see {@link #place}. */
    public static long clearBox(ServerLevel level, BlockPos origin, int sizeX, int sizeY, int sizeZ, long start,
                                TickBudget.Priority priority) {
        if (sizeX <= 0 || sizeY <= 0 || sizeZ <= 0) return -1L;
        int minX = origin.getX(), minY = origin.getY(), minZ = origin.getZ();
        int maxX = minX + sizeX - 1, maxY = minY + sizeY - 1, maxZ = minZ + sizeZ - 1;
        int firstSectionY = Math.max(minY >> 4, level.getMinSectionY());
        int lastSectionY = Math.min(maxY >> 4, level.getMaxSectionY());
        if (lastSectionY < firstSectionY) return -1L;
        int columnsX = (maxX >> 4) - (minX >> 4) + 1, sectionsY = lastSectionY - firstSectionY + 1;
        long units = (long) columnsX * ((maxZ >> 4) - (minZ >> 4) + 1) * sectionsY;
        FastBlockWriter writer = new FastBlockWriter(level, null, true, true);
        long index = start;
        boolean changed = false;
        try (TickBudget.Slice slice = TickBudget.start(level.getServer(), priority)) {
            while (index < units && slice.hasTime()) {
                int sectionY = firstSectionY + (int) (index % sectionsY);
                long column = index / sectionsY;
                int chunkX = (minX >> 4) + (int) (column % columnsX), chunkZ = (minZ >> 4) + (int) (column / columnsX);
                if (!writer.ready(chunkX, chunkZ)) {
                    writer.prefetch(chunkX, chunkZ);
                    break;
                }
                LevelChunk loaded = level.getChunkSource().getChunkNow(chunkX, chunkZ);
                int sectionIndex = loaded.getSectionIndexFromSectionY(sectionY);
                if (!loaded.getSection(sectionIndex).hasOnlyAir()) {
                    changed = true;
                    LevelChunk chunk = writer.chunk(chunkX, chunkZ);
                    int fromX = Math.max(minX, chunkX << 4), toX = Math.min(maxX, (chunkX << 4) + 15);
                    int fromY = Math.max(minY, sectionY << 4), toY = Math.min(maxY, (sectionY << 4) + 15);
                    int fromZ = Math.max(minZ, chunkZ << 4), toZ = Math.min(maxZ, (chunkZ << 4) + 15);
                    boolean whole = toX - fromX == 15 && toY - fromY == 15 && toZ - fromZ == 15;
                    if (!whole || !writer.clearSection(chunk, sectionIndex, true)) {
                        LevelChunkSection section = chunk.getSection(sectionIndex);
                        for (int y = fromY; y <= toY; y++)
                            for (int z = fromZ; z <= toZ; z++)
                                for (int x = fromX; x <= toX; x++)
                                    if (!section.getBlockState(x & 15, y & 15, z & 15).isAir())
                                        writer.place(chunk, section, x, y, z, AIR, null);
                    }
                }
                index++;
            }
        } finally {
            writer.finish();
        }
        if (changed) recomputePaths(level, new AABB(minX, minY, minZ, maxX + 1, maxY + 1, maxZ + 1));
        return index >= units ? -1L : index;
    }

    /** Writes one section's share of a placement block by block. */
    private static void write(ServerLevel level, FastBlockWriter writer, Patch patch) {
        boolean removing = patch.states() == null;
        LevelChunk loaded = level.getChunkSource().getChunkNow(patch.chunkX(), patch.chunkZ());
        int loadedIndex = loaded == null ? -1 : loaded.getSectionIndexFromSectionY(patch.sectionY());
        // Removing from a section of only air changes nothing, so its chunk is not even touched.
        if (removing && loadedIndex >= 0 && loadedIndex < loaded.getSections().length
                && loaded.getSection(loadedIndex).hasOnlyAir()) return;
        LevelChunk chunk = writer.chunk(patch.chunkX(), patch.chunkZ());
        int sectionIndex = chunk.getSectionIndexFromSectionY(patch.sectionY());
        if (sectionIndex < 0 || sectionIndex >= chunk.getSections().length) return;
        // A removal covering the whole section empties it in one step.
        if (removing && patch.indices().length == 4096 && writer.clearSection(chunk, sectionIndex, true)) return;
        int baseX = patch.chunkX() << 4, baseY = patch.sectionY() << 4, baseZ = patch.chunkZ() << 4;
        for (int i = 0; i < patch.indices().length; i++) {
            int index = patch.indices()[i];
            int x = PocketSnapshot.indexX(index), y = PocketSnapshot.indexY(index), z = PocketSnapshot.indexZ(index);
            // Fetched for every block: a block's placement reaction can change what the chunk holds.
            LevelChunkSection section = chunk.getSection(sectionIndex);
            if (removing && section.getBlockState(x, y, z).isAir()) continue;
            writer.place(chunk, section, baseX + x, baseY + y, baseZ + z, patch.state(i),
                    patch.data() == null ? null : patch.data()[i]);
        }
    }

    /** A section's blocks with a patch written on them (off the server thread). */
    static PalettedContainer<BlockState> written(PalettedContainer<BlockState> before, Patch patch) {
        PalettedContainer<BlockState> after = before.copy();
        for (int i = 0; i < patch.indices().length; i++) {
            int index = patch.indices()[i];
            after.getAndSetUnchecked(PocketSnapshot.indexX(index), PocketSnapshot.indexY(index),
                    PocketSnapshot.indexZ(index), patch.state(i));
        }
        return after;
    }

    /** Works out the section a patch makes of before, and what changes with it (off the server thread). */
    static Swap swap(PalettedContainer<BlockState> before, Patch patch, PocketSections pocket) {
        PalettedContainer<BlockState> after = before.copy();
        ShortArrayList removed = new ShortArrayList(), created = new ShortArrayList(), poi = new ShortArrayList();
        List<CompoundTag> data = new ArrayList<>();
        LongArrayList light = new LongArrayList(), fluids = new LongArrayList();
        int baseX = patch.chunkX() << 4, baseY = patch.sectionY() << 4, baseZ = patch.chunkZ() << 4;
        long changed = 0;
        for (int i = 0; i < patch.indices().length; i++) {
            short index = patch.indices()[i];
            int x = PocketSnapshot.indexX(index), y = PocketSnapshot.indexY(index), z = PocketSnapshot.indexZ(index);
            BlockState state = patch.state(i);
            CompoundTag nbt = patch.data() == null ? null : patch.data()[i];
            BlockState old = after.getAndSetUnchecked(x, y, z, state);
            if (old == state && nbt == null) continue;
            changed++;
            // As with a block written on its own: the building's data replaces whatever stood there.
            if (old.hasBlockEntity()) removed.add(index);
            if (state.hasBlockEntity()) {
                created.add(index);
                data.add(nbt);
            }
            if (old != state && (PoiTypes.hasPoi(old) || PoiTypes.hasPoi(state))) poi.add(index);
            long pos = BlockPos.asLong(baseX + x, baseY + y, baseZ + z);
            if (LightEngine.hasDifferentLightProperties(old, state)) light.add(pos);
            if (old != state && !state.getFluidState().isEmpty()) fluids.add(pos);
        }
        boolean pocketOnly = sameBlocks(after, pocket.states(patch));
        return new Swap(new LevelChunkSection(after, pocket.biomes), removed.toShortArray(), created.toShortArray(),
                data.toArray(CompoundTag[]::new), poi.toShortArray(), light.toLongArray(), fluids.toLongArray(), changed,
                pocketOnly);
    }

    private static boolean sameBlocks(PalettedContainer<BlockState> a, PalettedContainer<BlockState> b) {
        for (int y = 0; y < 16; y++)
            for (int z = 0; z < 16; z++)
                for (int x = 0; x < 16; x++)
                    if (a.get(x, y, z) != b.get(x, y, z)) return false;
        return true;
    }

    /**
     * The pocket sections of the instance in a slot, laid out where the instance was built. Only for instances that
     * line up with their workshop.
     */
    static final class PocketSections {
        final PocketSnapshot snapshot;
        /** What a section holds when it is the pocket's own (see {@link InstanceBuilds.Built}). */
        final Object key;
        final int shiftX, shiftY, shiftZ;
        final PalettedContainerRO<Holder<Biome>> biomes;

        PocketSections(PocketSnapshot snapshot, Object key, int shiftX, int shiftY, int shiftZ,
                       PalettedContainerRO<Holder<Biome>> biomes) {
            this.snapshot = snapshot; this.key = key; this.biomes = biomes;
            this.shiftX = shiftX; this.shiftY = shiftY; this.shiftZ = shiftZ;
        }

        /** The pocket's blocks in a patch's world section (all air where the pocket has none). Never changed. */
        PalettedContainer<BlockState> states(Patch patch) {
            PocketSnapshot.Section section = snapshot.sections.get(SectionPos.asLong(patch.chunkX() - shiftX,
                    patch.sectionY() - shiftY, patch.chunkZ() - shiftZ));
            return section != null ? section.states() : PocketSnapshot.emptyContainer();
        }

        /**
         * The pocket of the instance in this level; null (not failed) when the level holds no instance, the instance
         * does not line up with its workshop, or its pocket cannot be read. Call on the server thread.
         */
        static CompletableFuture<PocketSections> load(ServerLevel level, PalettedContainerRO<Holder<Biome>> biomes) {
            MinecraftServer server = level.getServer();
            PortalData.StoredInstance instance = PortalData.get(server).instances()
                    .get(level.dimension().identifier().toString());
            if (instance == null) return CompletableFuture.completedFuture(null);
            Identifier pocket = instance.templateId();
            BlockPos origin = new BlockPos(instance.originX(), instance.originY(), instance.originZ());
            Object key = new InstanceBuilds.Built(pocket, PocketSnapshots.generation(pocket), origin.asLong());
            CompletableFuture<PocketSnapshot> snapshot;
            try {
                snapshot = PocketSnapshots.load(server, pocket, instance.sizeX(), instance.sizeY(), instance.sizeZ());
            } catch (RuntimeException exception) {
                return CompletableFuture.completedFuture(null);
            }
            return snapshot.handle((loaded, failure) -> {
                if (loaded == null) return null;
                int dx = origin.getX() - loaded.originX, dy = origin.getY() - loaded.originY,
                        dz = origin.getZ() - loaded.originZ;
                if ((dx & 15) != 0 || (dy & 15) != 0 || (dz & 15) != 0) return null;
                return new PocketSections(loaded, key, dx >> 4, dy >> 4, dz >> 4, biomes);
            });
        }
    }

    /**
     * Sorts a placement's blocks into sections, chunk column by chunk column (bottom-up in each), keeping the saved
     * order inside each section. Sections outside the world's height are left out. Runs off the server thread.
     */
    static Patch[] patches(List<StructureTemplate.StructureBlockInfo> blocks, BlockPos origin, Mode mode,
                           int minSectionY, int maxSectionY) {
        final class Builder {
            final ShortArrayList indices = new ShortArrayList();
            final List<BlockState> states = new ArrayList<>();
            final List<CompoundTag> data = new ArrayList<>();
            boolean anyData;
        }
        Long2ObjectLinkedOpenHashMap<Builder> sections = new Long2ObjectLinkedOpenHashMap<>();
        for (StructureTemplate.StructureBlockInfo block : blocks) {
            boolean empty = block.state().isAir() || block.state().is(Blocks.STRUCTURE_VOID);
            if (mode != Mode.REPLACE && empty) continue;
            int x = origin.getX() + block.pos().getX(), y = origin.getY() + block.pos().getY(),
                    z = origin.getZ() + block.pos().getZ();
            int sectionY = y >> 4;
            if (sectionY < minSectionY || sectionY > maxSectionY) continue;
            Builder builder = sections.computeIfAbsent(SectionPos.asLong(x >> 4, sectionY, z >> 4), ignored -> new Builder());
            builder.indices.add(PocketSnapshot.index(x, y, z));
            builder.states.add(block.state());
            CompoundTag data = mode == Mode.CLEAR ? null : block.nbt();
            builder.data.add(data);
            if (data != null) builder.anyData = true;
        }
        List<Patch> patches = new ArrayList<>(sections.size());
        for (var entry : sections.long2ObjectEntrySet()) {
            long key = entry.getLongKey();
            Builder builder = entry.getValue();
            patches.add(new Patch(SectionPos.x(key), SectionPos.y(key), SectionPos.z(key), builder.indices.toShortArray(),
                    mode == Mode.CLEAR ? null : builder.states.toArray(BlockState[]::new),
                    builder.anyData ? builder.data.toArray(CompoundTag[]::new) : null));
        }
        return sorted(patches);
    }

    /** Air for every position of a box, section by section (off the server thread). */
    static Patch[] boxPatches(BlockPos origin, int sizeX, int sizeY, int sizeZ, int minSectionY, int maxSectionY) {
        int minX = origin.getX(), minY = origin.getY(), minZ = origin.getZ();
        int maxX = minX + sizeX - 1, maxY = minY + sizeY - 1, maxZ = minZ + sizeZ - 1;
        List<Patch> patches = new ArrayList<>();
        for (int chunkZ = minZ >> 4; chunkZ <= maxZ >> 4; chunkZ++)
            for (int chunkX = minX >> 4; chunkX <= maxX >> 4; chunkX++)
                for (int sectionY = Math.max(minY >> 4, minSectionY); sectionY <= Math.min(maxY >> 4, maxSectionY); sectionY++) {
                    ShortArrayList indices = new ShortArrayList();
                    for (int y = Math.max(minY, sectionY << 4); y <= Math.min(maxY, (sectionY << 4) + 15); y++)
                        for (int z = Math.max(minZ, chunkZ << 4); z <= Math.min(maxZ, (chunkZ << 4) + 15); z++)
                            for (int x = Math.max(minX, chunkX << 4); x <= Math.min(maxX, (chunkX << 4) + 15); x++)
                                indices.add(PocketSnapshot.index(x, y, z));
                    patches.add(new Patch(chunkX, sectionY, chunkZ, indices.toShortArray(), null, null));
                }
        return sorted(patches);
    }

    private static Patch[] sorted(List<Patch> patches) {
        patches.sort(Comparator.comparingInt(Patch::chunkZ).thenComparingInt(Patch::chunkX)
                .thenComparingInt(Patch::sectionY));
        return patches.toArray(Patch[]::new);
    }

    /** Loads the next few chunks of a placement in the background. */
    private static void prefetch(FastBlockWriter writer, Patch[] patches, int from) {
        for (int i = from; i < Math.min(patches.length, from + 32); i++)
            writer.prefetch(patches[i].chunkX(), patches[i].chunkZ());
    }

    private static AABB area(Patch[] patches) {
        int minX = Integer.MAX_VALUE, minY = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxY = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (Patch patch : patches) {
            minX = Math.min(minX, patch.chunkX() << 4); maxX = Math.max(maxX, (patch.chunkX() << 4) + 16);
            minY = Math.min(minY, patch.sectionY() << 4); maxY = Math.max(maxY, (patch.sectionY() << 4) + 16);
            minZ = Math.min(minZ, patch.chunkZ() << 4); maxZ = Math.max(maxZ, (patch.chunkZ() << 4) + 16);
        }
        return new AABB(minX, minY, minZ, maxX, maxY, maxZ);
    }

    /**
     * Level.setBlock makes walking mobs whose path crosses a changed block look for a new one. That check per block
     * is costly, so it is done once per placement for the mobs near it.
     */
    private static void recomputePaths(ServerLevel level, AABB area) {
        for (Mob mob : level.getEntitiesOfClass(Mob.class, area.inflate(32.0), mob -> !mob.getNavigation().isDone()))
            mob.getNavigation().recomputePath();
    }
}
