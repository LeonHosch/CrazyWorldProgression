package ekuzo.crazyworldprogression.portals;

import ekuzo.crazyworldprogression.cleanup.TickBudget;
import it.unimi.dsi.fastutil.longs.Long2ObjectLinkedOpenHashMap;
import it.unimi.dsi.fastutil.shorts.ShortArrayList;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.structure.templatesystem.StructureTemplate;
import net.minecraft.world.phys.AABB;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CompletableFuture;

/**
 * Places and removes script buildings straight in the chunk sections, like instance builds, instead of one
 * Level.setBlock per block.
 * <ul>
 *   <li>Which block goes where is sorted into 16-block sections off the server thread, once per placement.</li>
 *   <li>The server thread then works section by section: no per-block light task (light checks go to the light
 *       thread together, per chunk), no per-block heightmap updates, and sections that hold only air are skipped
 *       without being touched. A box that covers a whole section empties it in one step.</li>
 *   <li>What players see and what blocks do stays as before: each changed block is sent to players on its own, and
 *       placed blocks react as with Level.setBlock without neighbour updates (fluids start to flow).</li>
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

    /** One section's share of a placement: block positions in it (see {@link PocketSnapshot#index}) and what goes there. */
    record Patch(int chunkX, int sectionY, int chunkZ, short[] indices, BlockState[] states, CompoundTag[] data) { }

    private static final class Job {
        final CompletableFuture<Patch[]> patches;
        boolean started;

        Job(CompletableFuture<Patch[]> patches) { this.patches = patches; }
    }

    /** What a placement does with the saved blocks. */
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
    public static long place(ServerLevel level, String key, List<StructureTemplate.StructureBlockInfo> blocks,
                             BlockPos origin, boolean replace, long start, TickBudget.Priority priority) {
        return run(level, "place|" + key + "|" + origin.asLong() + "|" + replace, blocks, origin,
                replace ? Mode.REPLACE : Mode.SKIP_AIR, start, priority);
    }

    /** Removes a building's own blocks (not its air); see {@link #place}. */
    public static long clearBlocks(ServerLevel level, String key, List<StructureTemplate.StructureBlockInfo> blocks,
                                   BlockPos origin, long start, TickBudget.Priority priority) {
        return run(level, "clear|" + key + "|" + origin.asLong(), blocks, origin, Mode.CLEAR, start, priority);
    }

    private static long run(ServerLevel level, String key, List<StructureTemplate.StructureBlockInfo> blocks,
                            BlockPos origin, Mode mode, long start, TickBudget.Priority priority) {
        Map<String, Job> jobs = JOBS.computeIfAbsent(level.getServer(), ignored -> new LinkedHashMap<>());
        String fullKey = level.dimension().identifier() + "|" + key;
        Job job = jobs.get(fullKey);
        if (job == null || (start == 0 && job.started)) {
            int minSectionY = level.getMinSectionY(), maxSectionY = level.getMaxSectionY();
            job = new Job(CompletableFuture.supplyAsync(() -> patches(blocks, origin, mode, minSectionY, maxSectionY)));
            jobs.remove(fullKey);
            jobs.put(fullKey, job);
            while (jobs.size() > MAX_JOBS) jobs.remove(jobs.keySet().iterator().next());
        }
        if (!job.patches.isDone()) return start;
        Patch[] patches;
        try {
            patches = job.patches.join();
        } catch (RuntimeException exception) {
            jobs.remove(fullKey);
            throw exception;
        }
        job.started = true;
        FastBlockWriter writer = new FastBlockWriter(level, null, true, true);
        int index = (int) start;
        try (TickBudget.Slice slice = TickBudget.start(level.getServer(), priority)) {
            while (index < patches.length && slice.hasTime()) {
                Patch patch = patches[index];
                if (!writer.ready(patch.chunkX(), patch.chunkZ())) {
                    prefetch(writer, patches, index);
                    break;
                }
                apply(level, writer, patch, mode);
                index++;
            }
        } finally {
            writer.finish();
        }
        if (index < patches.length) return index;
        jobs.remove(fullKey);
        if (patches.length > 0) recomputePaths(level, area(patches));
        return -1L;
    }

    /** Empties a box (origin is its lowest corner); see {@link #place}. */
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

    /** Writes one section's share of a placement. */
    private static void apply(ServerLevel level, FastBlockWriter writer, Patch patch, Mode mode) {
        // Removing from a section of only air changes nothing, so its chunk is not even touched.
        LevelChunk loaded = level.getChunkSource().getChunkNow(patch.chunkX(), patch.chunkZ());
        if (mode == Mode.CLEAR && loaded != null
                && loaded.getSection(loaded.getSectionIndexFromSectionY(patch.sectionY())).hasOnlyAir()) return;
        LevelChunk chunk = writer.chunk(patch.chunkX(), patch.chunkZ());
        int sectionIndex = chunk.getSectionIndexFromSectionY(patch.sectionY());
        if (sectionIndex < 0 || sectionIndex >= chunk.getSections().length) return;
        int baseX = patch.chunkX() << 4, baseY = patch.sectionY() << 4, baseZ = patch.chunkZ() << 4;
        for (int i = 0; i < patch.indices().length; i++) {
            int index = patch.indices()[i];
            int x = PocketSnapshot.indexX(index), y = PocketSnapshot.indexY(index), z = PocketSnapshot.indexZ(index);
            // Fetched for every block: a block's placement reaction can change what the chunk holds.
            LevelChunkSection section = chunk.getSection(sectionIndex);
            if (mode == Mode.CLEAR && section.getBlockState(x, y, z).isAir()) continue;
            writer.place(chunk, section, baseX + x, baseY + y, baseZ + z, patch.states()[i],
                    patch.data() == null ? null : patch.data()[i]);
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
            builder.states.add(mode == Mode.CLEAR ? AIR : block.state());
            CompoundTag data = mode == Mode.CLEAR ? null : block.nbt();
            builder.data.add(data);
            if (data != null) builder.anyData = true;
        }
        List<Patch> patches = new ArrayList<>(sections.size());
        for (var entry : sections.long2ObjectEntrySet()) {
            long key = entry.getLongKey();
            Builder builder = entry.getValue();
            patches.add(new Patch(SectionPos.x(key), SectionPos.y(key), SectionPos.z(key), builder.indices.toShortArray(),
                    builder.states.toArray(BlockState[]::new),
                    builder.anyData ? builder.data.toArray(CompoundTag[]::new) : null));
        }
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
