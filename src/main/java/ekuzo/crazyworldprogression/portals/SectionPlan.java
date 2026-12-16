package ekuzo.crazyworldprogression.portals;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.shorts.Short2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.shorts.ShortArrayList;
import net.minecraft.core.BlockPos;
import net.minecraft.core.SectionPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.core.Holder;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainerRO;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.lighting.LightEngine;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

/**
 * A pocket snapshot laid out for one destination: the sections to write, chunk column by chunk column, with
 * everything the server thread needs worked out beforehand (off the server thread), so writing a section is a copy.
 * <ul>
 *   <li>When the destination lines up with the workshop (same position modulo 16 on every axis), the snapshot's
 *       sections are used as they are, and its light comes along when {@code copyLight} is set.</li>
 *   <li>Otherwise the blocks are sorted into new sections for the destination, and light is worked out by the light
 *       engine as before (each written block whose light behaves differently from air is checked).</li>
 * </ul>
 */
final class SectionPlan {
    final Column[] columns;
    /** Blocks other than air in all sections, for progress. */
    final long totalBlocks;
    /** True when the light is copied from the workshop instead of being checked block by block. */
    final boolean lightCopied;
    final boolean aligned;

    /** One chunk column: light to queue first (bottom-up), then the sections to write (bottom-up). */
    record Column(int chunkX, int chunkZ, Placed[] sections, LightSection[] light) { }

    /**
     * One section to write. section is the finished chunk section (block counts already worked out, default biomes)
     * when the plan was given biomes, so writing it is a plain copy; otherwise null and the states are used.
     * blockEntities are indices (see {@link PocketSnapshot#index}) of every block that has a
     * block entity, with saved data where the pocket had some (null otherwise). lightChecks are the positions to
     * check when the section replaces one of only air and light is not copied; null when light is copied.
     */
    record Placed(int sectionY, PalettedContainer<BlockState> states, LevelChunkSection section, short[] blockEntities,
                  CompoundTag[] blockEntityData, long[] lightChecks, boolean poi, long blocks) {
        /** A section of the pocket's volume that holds only air (only in plans for restoring). */
        static Placed air(int sectionY) {
            return new Placed(sectionY, null, null, new short[0], new CompoundTag[0], new long[0], false, 0);
        }

        boolean isAir() { return states == null; }
    }

    record LightSection(int sectionY, DataLayer sky, DataLayer block) { }

    private SectionPlan(Column[] columns, long totalBlocks, boolean lightCopied, boolean aligned) {
        this.columns = columns;
        this.totalBlocks = totalBlocks;
        this.lightCopied = lightCopied;
        this.aligned = aligned;
    }

    int sectionCount() {
        int count = 0;
        for (Column column : columns) count += column.sections().length;
        return count;
    }

    /**
     * Lays the snapshot out with its first corner at origin. Sections outside minSectionY..maxSectionY are left out,
     * like blocks outside the world were before.
     */
    static SectionPlan prepare(PocketSnapshot snapshot, BlockPos origin, int minSectionY, int maxSectionY,
                               boolean copyLight) {
        return prepare(snapshot, origin, minSectionY, maxSectionY, copyLight, null);
    }

    /** Like above; with biomes (the destination's default biome container) sections are finished off-thread too. */
    static SectionPlan prepare(PocketSnapshot snapshot, BlockPos origin, int minSectionY, int maxSectionY,
                               boolean copyLight, PalettedContainerRO<Holder<Biome>> biomes) {
        return prepare(snapshot, origin, minSectionY, maxSectionY, copyLight, biomes, false);
    }

    /**
     * Like above. With restore, every section of the pocket's volume is in the plan, those without blocks as
     * {@link Placed#air}, so a wipe can put back the pocket as it was saved, also where players built in its empty
     * space. Light is never copied then: a wipe rewrites only some sections, so their light is checked instead.
     */
    static SectionPlan prepare(PocketSnapshot snapshot, BlockPos origin, int minSectionY, int maxSectionY,
                               boolean copyLight, PalettedContainerRO<Holder<Biome>> biomes, boolean restore) {
        if (restore) copyLight = false;
        int dx = origin.getX() - snapshot.originX, dy = origin.getY() - snapshot.originY,
                dz = origin.getZ() - snapshot.originZ;
        boolean aligned = (dx & 15) == 0 && (dy & 15) == 0 && (dz & 15) == 0;
        Long2ObjectMap<PocketSnapshot.Section> sections = aligned ? shifted(snapshot, dx >> 4, dy >> 4, dz >> 4)
                : resliced(snapshot, dx, dy, dz);
        boolean lightCopied = aligned && copyLight && snapshot.hasLight();

        Long2ObjectMap<List<Placed>> placedByColumn = new Long2ObjectOpenHashMap<>();
        LongOpenHashSet filled = new LongOpenHashSet();
        long total = 0;
        for (Long2ObjectMap.Entry<PocketSnapshot.Section> entry : sections.long2ObjectEntrySet()) {
            long key = entry.getLongKey();
            int sectionX = SectionPos.x(key), sectionY = SectionPos.y(key), sectionZ = SectionPos.z(key);
            if (sectionY < minSectionY || sectionY > maxSectionY) continue;
            Placed placed = place(entry.getValue(), sectionX, sectionY, sectionZ, lightCopied, biomes);
            if (placed.blocks() == 0 && placed.blockEntities().length == 0) continue;
            filled.add(key);
            total += placed.blocks();
            placedByColumn.computeIfAbsent(columnKey(sectionX, sectionZ), ignored -> new ArrayList<>()).add(placed);
        }
        if (restore) {
            int minY = Math.max(minSectionY, origin.getY() >> 4),
                    maxY = Math.min(maxSectionY, (origin.getY() + snapshot.sizeY - 1) >> 4);
            for (int sectionX = origin.getX() >> 4; sectionX <= (origin.getX() + snapshot.sizeX - 1) >> 4; sectionX++)
                for (int sectionZ = origin.getZ() >> 4; sectionZ <= (origin.getZ() + snapshot.sizeZ - 1) >> 4; sectionZ++)
                    for (int sectionY = minY; sectionY <= maxY; sectionY++) {
                        if (filled.contains(SectionPos.asLong(sectionX, sectionY, sectionZ))) continue;
                        placedByColumn.computeIfAbsent(columnKey(sectionX, sectionZ), ignored -> new ArrayList<>())
                                .add(Placed.air(sectionY));
                    }
        }

        // Light goes only where the light engine keeps it once the blocks are in: in sections with blocks and in
        // their neighbours. Anything further out would wait in the engine's queue and could come back stale later.
        Long2ObjectMap<List<LightSection>> lightByColumn = new Long2ObjectOpenHashMap<>();
        if (lightCopied) {
            int sx = dx >> 4, sy = dy >> 4, sz = dz >> 4;
            for (Long2ObjectMap.Entry<PocketSnapshot.Light> entry : snapshot.light.long2ObjectEntrySet()) {
                long source = entry.getLongKey();
                int sectionX = SectionPos.x(source) + sx, sectionY = SectionPos.y(source) + sy,
                        sectionZ = SectionPos.z(source) + sz;
                if (sectionY < minSectionY - 1 || sectionY > maxSectionY + 1) continue;
                if (!nearFilled(filled, sectionX, sectionY, sectionZ)) continue;
                lightByColumn.computeIfAbsent(columnKey(sectionX, sectionZ), ignored -> new ArrayList<>())
                        .add(new LightSection(sectionY, entry.getValue().sky(), entry.getValue().block()));
            }
        }

        LongOpenHashSet columnKeys = new LongOpenHashSet(placedByColumn.keySet());
        columnKeys.addAll(lightByColumn.keySet());
        List<Column> columns = new ArrayList<>(columnKeys.size());
        for (long column : columnKeys) {
            List<Placed> placed = placedByColumn.getOrDefault(column, List.of());
            List<LightSection> light = lightByColumn.getOrDefault(column, List.of());
            Placed[] placedArray = placed.toArray(Placed[]::new);
            java.util.Arrays.sort(placedArray, Comparator.comparingInt(Placed::sectionY));
            LightSection[] lightArray = light.toArray(LightSection[]::new);
            java.util.Arrays.sort(lightArray, Comparator.comparingInt(LightSection::sectionY));
            columns.add(new Column(columnX(column), columnZ(column), placedArray, lightArray));
        }
        // Row by row, so neighbouring columns are written close together in time.
        columns.sort(Comparator.comparingInt(Column::chunkZ).thenComparingInt(Column::chunkX));
        return new SectionPlan(columns.toArray(Column[]::new), total, lightCopied, aligned);
    }

    /** The snapshot's own sections, moved by whole sections. */
    private static Long2ObjectMap<PocketSnapshot.Section> shifted(PocketSnapshot snapshot, int sx, int sy, int sz) {
        Long2ObjectMap<PocketSnapshot.Section> result = new Long2ObjectOpenHashMap<>(snapshot.sections.size());
        for (Long2ObjectMap.Entry<PocketSnapshot.Section> entry : snapshot.sections.long2ObjectEntrySet()) {
            long key = entry.getLongKey();
            result.put(SectionPos.asLong(SectionPos.x(key) + sx, SectionPos.y(key) + sy, SectionPos.z(key) + sz),
                    entry.getValue());
        }
        return result;
    }

    /** New sections for a destination that does not line up with the workshop's sections. */
    private static Long2ObjectMap<PocketSnapshot.Section> resliced(PocketSnapshot snapshot, int dx, int dy, int dz) {
        Long2ObjectMap<PocketSnapshot.Section> result = new Long2ObjectOpenHashMap<>();
        for (Long2ObjectMap.Entry<PocketSnapshot.Section> entry : snapshot.sections.long2ObjectEntrySet()) {
            long key = entry.getLongKey();
            PocketSnapshot.Section source = entry.getValue();
            int baseX = (SectionPos.x(key) << 4) + dx, baseY = (SectionPos.y(key) << 4) + dy,
                    baseZ = (SectionPos.z(key) << 4) + dz;
            for (int y = 0; y < 16; y++)
                for (int z = 0; z < 16; z++)
                    for (int x = 0; x < 16; x++) {
                        BlockState state = source.states().get(x, y, z);
                        if (state.isAir()) continue;
                        int worldX = baseX + x, worldY = baseY + y, worldZ = baseZ + z;
                        PocketSnapshot.Section target = result.computeIfAbsent(
                                SectionPos.asLong(worldX >> 4, worldY >> 4, worldZ >> 4),
                                ignored -> new PocketSnapshot.Section(PocketSnapshot.emptyContainer(),
                                        new Short2ObjectOpenHashMap<>()));
                        target.states().getAndSetUnchecked(worldX & 15, worldY & 15, worldZ & 15, state);
                        CompoundTag data = source.blockEntities().get(PocketSnapshot.index(x, y, z));
                        if (data != null) target.blockEntities().put(PocketSnapshot.index(worldX, worldY, worldZ), data);
                    }
        }
        return result;
    }

    /** Works out block count, block entities, points of interest and light checks of one section. */
    private static Placed place(PocketSnapshot.Section section, int sectionX, int sectionY, int sectionZ,
                                boolean lightCopied, PalettedContainerRO<Holder<Biome>> biomes) {
        PalettedContainer<BlockState> states = section.states();
        long[] blocks = new long[1];
        states.count((state, amount) -> { if (!state.isAir()) blocks[0] += amount; });
        ShortArrayList blockEntities = new ShortArrayList();
        List<CompoundTag> blockEntityData = new ArrayList<>();
        boolean hasBlockEntities = states.maybeHas(BlockState::hasBlockEntity);
        LongArrayList lightChecks = lightCopied ? null : new LongArrayList();
        boolean differentLight = !lightCopied && states.maybeHas(state -> LightEngine.hasDifferentLightProperties(PocketSnapshot.AIR, state));
        if (hasBlockEntities || differentLight) {
            int baseX = sectionX << 4, baseY = sectionY << 4, baseZ = sectionZ << 4;
            for (int y = 0; y < 16; y++)
                for (int z = 0; z < 16; z++)
                    for (int x = 0; x < 16; x++) {
                        BlockState state = states.get(x, y, z);
                        if (state.isAir()) continue;
                        if (hasBlockEntities && state.hasBlockEntity()) {
                            short index = PocketSnapshot.index(x, y, z);
                            blockEntities.add(index);
                            blockEntityData.add(section.blockEntities().get(index));
                        }
                        if (differentLight && LightEngine.hasDifferentLightProperties(PocketSnapshot.AIR, state))
                            lightChecks.add(BlockPos.asLong(baseX + x, baseY + y, baseZ + z));
                    }
        }
        // Counting a section's blocks reads all 4096 of them; done here, writing only copies the counts.
        LevelChunkSection finished = biomes == null ? null : new LevelChunkSection(states, biomes);
        return new Placed(sectionY, states, finished, blockEntities.toShortArray(), blockEntityData.toArray(CompoundTag[]::new),
                lightChecks == null ? null : lightChecks.toLongArray(), states.maybeHas(PoiTypes::hasPoi), blocks[0]);
    }

    private static boolean nearFilled(LongOpenHashSet filled, int x, int y, int z) {
        for (int ox = -1; ox <= 1; ox++)
            for (int oy = -1; oy <= 1; oy++)
                for (int oz = -1; oz <= 1; oz++)
                    if (filled.contains(SectionPos.asLong(x + ox, y + oy, z + oz))) return true;
        return false;
    }

    private static long columnKey(int x, int z) {
        return (long) x & 0xFFFFFFFFL | ((long) z & 0xFFFFFFFFL) << 32;
    }

    private static int columnX(long key) { return (int) key; }

    private static int columnZ(long key) { return (int) (key >>> 32); }
}
