package ekuzo.crazyworldprogression.portals;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Registry;
import net.minecraft.core.SectionPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.resources.Identifier;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ThreadedLevelLightEngine;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.ProblemReporter;
import net.minecraft.world.RandomizableContainer;
import net.minecraft.world.entity.ai.village.poi.PoiTypes;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LightLayer;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.DataLayer;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.lighting.LightEngine;
import net.minecraft.world.level.storage.TagValueInput;

import java.util.EnumSet;
import java.util.function.Consumer;

/**
 * Writes blocks straight into chunk sections, the way world generation fills chunks, instead of going through
 * Level.setBlock for every block. It skips neighbour updates, per-block heightmap updates and per-block change
 * packets. Lighting is queued for the light thread only where light properties change.
 * <p>
 * Whole sections can be written in one step ({@link #placeSection}), with their light copied from a pocket
 * snapshot instead of checked block by block ({@link #queueLight}).
 * <p>
 * Callers should write chunk by chunk. Every chunk is held loaded by a short ticket while it is being written
 * and marked for saving as soon as it is touched, so no write is lost when a chunk unloads between ticks. When
 * the writer moves on to another chunk, the previous one is completed: heightmaps are rebuilt and players
 * already in it get the finished chunk.
 */
final class FastBlockWriter {
    private static final EnumSet<Heightmap.Types> HEIGHTMAPS = EnumSet.of(Heightmap.Types.WORLD_SURFACE,
            Heightmap.Types.OCEAN_FLOOR, Heightmap.Types.MOTION_BLOCKING, Heightmap.Types.MOTION_BLOCKING_NO_LEAVES);
    /** Keeps chunks being written loaded; refreshed on every touch and expires 5 seconds after the last one. */
    private static TicketType ticket;
    private final ServerLevel level;
    private final ThreadedLevelLightEngine light;
    private final LongOpenHashSet touched = new LongOpenHashSet();
    /** Chunks that got copied light; they are sent to players only once the light thread has taken it in. */
    private final LongOpenHashSet lightCopied = new LongOpenHashSet();
    private final BlockPos.MutableBlockPos cursor = new BlockPos.MutableBlockPos();
    private final Consumer<LevelChunk> chunkDone;
    private LevelChunk chunk;
    private int chunkX = Integer.MIN_VALUE;
    private int chunkZ = Integer.MIN_VALUE;
    private int chunkTick = Integer.MIN_VALUE;
    /** Light checks of the current chunk, sent to the light thread together (one task per block is slow). */
    private final it.unimi.dsi.fastutil.longs.LongArrayList pendingLight = new it.unimi.dsi.fastutil.longs.LongArrayList();
    /** Statistics for the log line written when a build or clear finishes. */
    private final long createdNanos = System.nanoTime();
    private long changed, lightChecks, workNanos, sections, copiedLight, unchanged, patched, blockEntitiesReset, lightSections, poiSections;
    private String firstLightReason;
    /** Where the work goes, for the log: fetching chunks, writing sections, finishing chunks, chunk packets, light. */
    private long fetchNanos, sectionNanos, completeNanos, packetNanos, packets, lightNanos;
    private int pendingSends;
    private boolean writerDone;
    /**
     * Blocks written one by one are sent to players on their own (as Level.setBlock would), instead of the finished
     * chunk being sent again. Whole sections written in one step still send the chunk.
     */
    private final boolean sendBlocks;
    /** Placed blocks get their placement reaction (water starts to flow and the like), as with Level.setBlock. */
    private final boolean reactions;
    /** Chunks whose players need the whole chunk again once it is completed. */
    private final LongOpenHashSet resend = new LongOpenHashSet();
    private final it.unimi.dsi.fastutil.ints.IntOpenHashSet workTicks = new it.unimi.dsi.fastutil.ints.IntOpenHashSet();

    FastBlockWriter(ServerLevel level) {
        this(level, null);
    }

    /** @param chunkDone runs for each chunk once the writer has finished it (may run again if it is revisited) */
    FastBlockWriter(ServerLevel level, Consumer<LevelChunk> chunkDone) {
        this(level, chunkDone, false, false);
    }

    /**
     * @param sendBlocks send blocks written one by one to players on their own, see the field
     * @param reactions let placed blocks react to being placed, see the field
     */
    FastBlockWriter(ServerLevel level, Consumer<LevelChunk> chunkDone, boolean sendBlocks, boolean reactions) {
        this.level = level;
        this.light = level.getChunkSource().getLightEngine();
        this.chunkDone = chunkDone;
        this.sendBlocks = sendBlocks;
        this.reactions = reactions;
    }

    static void initialize() {
        if (ticket == null) ticket = Registry.register(BuiltInRegistries.TICKET_TYPE,
                Identifier.fromNamespaceAndPath(CrazyWorldProgression.MOD_ID, "block_work"),
                new TicketType(100L, TicketType.FLAG_LOADING));
    }

    /** Asks the chunk system to load a chunk in the background (off the server thread) and keep it loaded. */
    void prefetch(int cx, int cz) {
        prefetch(level, cx, cz);
    }

    /** True when the chunk is loaded, so working on it does not load it from disk on the server thread. */
    boolean ready(int cx, int cz) {
        return ready(level, cx, cz);
    }

    static void prefetch(ServerLevel level, int cx, int cz) {
        if (ticket != null) level.getChunkSource().addTicketWithRadius(ticket, new ChunkPos(cx, cz), 0);
    }

    static boolean ready(ServerLevel level, int cx, int cz) {
        return ticket == null || level.getChunkSource().getChunkNow(cx, cz) != null;
    }

    /** The chunk at these chunk coordinates, loaded, held by a ticket and marked for saving. */
    LevelChunk chunk(int cx, int cz) {
        int tick = level.getServer().getTickCount();
        if (chunk != null && cx == chunkX && cz == chunkZ && tick == chunkTick) return chunk;
        flushLight();
        boolean sameChunk = chunk != null && cx == chunkX && cz == chunkZ;
        if (chunk != null && !sameChunk) complete(tick == chunkTick ? chunk : level.getChunk(chunkX, chunkZ));
        ChunkPos pos = new ChunkPos(cx, cz);
        if (ticket != null) level.getChunkSource().addTicketWithRadius(ticket, pos, 0);
        // A chunk can unload between ticks, so it is fetched again in every tick instead of kept.
        long fetchStart = System.nanoTime();
        chunk = level.getChunk(cx, cz);
        fetchNanos += System.nanoTime() - fetchStart;
        chunk.markUnsaved();
        chunkX = cx;
        chunkZ = cz;
        chunkTick = tick;
        touched.add(ChunkPos.pack(cx, cz));
        return chunk;
    }

    void place(int x, int y, int z, BlockState state, CompoundTag nbt) {
        LevelChunk chunk = chunk(x >> 4, z >> 4);
        int sectionIndex = chunk.getSectionIndex(y);
        if (sectionIndex < 0 || sectionIndex >= chunk.getSections().length) return;
        place(chunk, chunk.getSection(sectionIndex), x, y, z, state, nbt);
    }

    /** Places into a section the caller already has from {@link #chunk(int, int)}. */
    void place(LevelChunk chunk, LevelChunkSection section, int x, int y, int z, BlockState state, CompoundTag nbt) {
        boolean wasEmpty = section.hasOnlyAir();
        BlockState old = section.setBlockState(x & 15, y & 15, z & 15, state, false);
        if (old == state && nbt == null) return;
        changed++;
        cursor.set(x, y, z);
        if (wasEmpty != section.hasOnlyAir()) light.updateSectionStatus(SectionPos.of(cursor), section.hasOnlyAir());
        if (LightEngine.hasDifferentLightProperties(old, state)) {
            pendingLight.add(cursor.asLong());
            lightChecks++;
        }
        if (old.hasBlockEntity() && old != state) chunk.removeBlockEntity(cursor);
        // What Level.setBlock does for a block placed without neighbour updates: its own reaction (fluids schedule
        // their flow), the change sent to players, and mobs no longer trusting the old path costs.
        if (reactions && old != state) state.onPlace(level, cursor.immutable(), old, false);
        if (sendBlocks) {
            level.getChunkSource().blockChanged(cursor);
            if (old != state) level.getPathTypeCache().invalidate(cursor);
        } else resend.add(chunk.getPos().pack());
        if (state.hasBlockEntity()) {
            BlockEntity blockEntity = chunk.getBlockEntity(cursor.immutable(), LevelChunk.EntityCreationType.IMMEDIATE);
            if (blockEntity != null && nbt != null) {
                CompoundTag data = nbt.copy();
                if (blockEntity instanceof RandomizableContainer) data.putLong("LootTableSeed", level.getRandom().nextLong());
                blockEntity.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), data));
            }
        }
        if (old != state && (PoiTypes.forState(old).isPresent() || PoiTypes.forState(state).isPresent()))
            level.updatePOIOnBlockStateChange(cursor.immutable(), old, state);
    }

    /**
     * Writes a whole planned section in one step: the section is replaced by a copy of the planned one. Block
     * entities of the old section go, those of the new one are created and get their saved data.
     * Points of interest are updated block by block, only where a section holds some. Light: when the plan copies
     * light nothing is checked here (see {@link #queueLight}); otherwise blocks whose light behaves differently from
     * before are checked, like {@link #place}.
     */
    void placeSection(LevelChunk chunk, int sectionIndex, SectionPlan.Placed planned) {
        long started = System.nanoTime();
        placeSectionTimed(chunk, sectionIndex, planned);
        sectionNanos += System.nanoTime() - started;
    }

    private void placeSectionTimed(LevelChunk chunk, int sectionIndex, SectionPlan.Placed planned) {
        if (sectionIndex < 0 || sectionIndex >= chunk.getSections().length) return;
        LevelChunkSection old = chunk.getSection(sectionIndex);
        boolean oldEmpty = old.hasOnlyAir();
        int sectionY = chunk.getSectionYFromSectionIndex(sectionIndex);
        int baseX = chunk.getPos().getMinBlockX(), baseY = sectionY << 4, baseZ = chunk.getPos().getMinBlockZ();
        // copy() copies blocks, biomes and the block counts worked out off-thread; the biomes are painted per chunk.
        LevelChunkSection fresh = planned.section() != null ? planned.section().copy()
                : new LevelChunkSection(planned.states().copy(), old.getBiomes());
        if (!oldEmpty && old.maybeHas(BlockState::hasBlockEntity)) {
            for (BlockPos pos : java.util.List.copyOf(chunk.getBlockEntitiesPos()))
                if (SectionPos.blockToSectionCoord(pos.getY()) == sectionY) chunk.removeBlockEntity(pos);
        }
        if (planned.lightChecks() != null) {
            if (oldEmpty) {
                pendingLight.addElements(pendingLight.size(), planned.lightChecks());
                lightChecks += planned.lightChecks().length;
            } else {
                for (int y = 0; y < 16; y++)
                    for (int z = 0; z < 16; z++)
                        for (int x = 0; x < 16; x++)
                            if (LightEngine.hasDifferentLightProperties(old.getBlockState(x, y, z), fresh.getBlockState(x, y, z))) {
                                pendingLight.add(BlockPos.asLong(baseX + x, baseY + y, baseZ + z));
                                lightChecks++;
                            }
            }
        }
        if (planned.poi() || (!oldEmpty && old.maybeHas(PoiTypes::hasPoi))) {
            for (int y = 0; y < 16; y++)
                for (int z = 0; z < 16; z++)
                    for (int x = 0; x < 16; x++) {
                        BlockState before = old.getBlockState(x, y, z), after = fresh.getBlockState(x, y, z);
                        if (before != after && (PoiTypes.hasPoi(before) || PoiTypes.hasPoi(after)))
                            level.updatePOIOnBlockStateChange(cursor.set(baseX + x, baseY + y, baseZ + z).immutable(), before, after);
                    }
        }
        chunk.getSections()[sectionIndex] = fresh;
        resend.add(chunk.getPos().pack());
        if (oldEmpty != fresh.hasOnlyAir()) light.updateSectionStatus(SectionPos.of(chunk.getPos(), sectionY), fresh.hasOnlyAir());
        for (int i = 0; i < planned.blockEntities().length; i++) {
            int index = planned.blockEntities()[i];
            cursor.set(baseX + PocketSnapshot.indexX(index), baseY + PocketSnapshot.indexY(index), baseZ + PocketSnapshot.indexZ(index));
            BlockEntity blockEntity = chunk.getBlockEntity(cursor.immutable(), LevelChunk.EntityCreationType.IMMEDIATE);
            CompoundTag nbt = planned.blockEntityData()[i];
            if (blockEntity == null || nbt == null) continue;
            CompoundTag data = nbt.copy();
            if (blockEntity instanceof RandomizableContainer) data.putLong("LootTableSeed", level.getRandom().nextLong());
            blockEntity.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), data));
        }
        changed += planned.blocks();
        sections++;
    }

    /**
     * Swaps in a section worked out off the server thread from what the current one holds (a script building put on
     * or taken off a tracked section; see {@link BuildingWrites}). Only the given positions changed, so block
     * entities, points of interest, light and fluid ticks are handled there only; block entities elsewhere stay as
     * they are (with their contents). The chunk is sent to players again once it is completed.
     */
    void swapSection(LevelChunk chunk, int sectionIndex, BuildingWrites.Swap swap) {
        long started = System.nanoTime();
        swapSectionTimed(chunk, sectionIndex, swap);
        sectionNanos += System.nanoTime() - started;
    }

    private void swapSectionTimed(LevelChunk chunk, int sectionIndex, BuildingWrites.Swap swap) {
        LevelChunkSection old = chunk.getSection(sectionIndex);
        boolean oldEmpty = old.hasOnlyAir();
        int sectionY = chunk.getSectionYFromSectionIndex(sectionIndex);
        int baseX = chunk.getPos().getMinBlockX(), baseY = sectionY << 4, baseZ = chunk.getPos().getMinBlockZ();
        LevelChunkSection fresh = swap.section().copy();
        for (short index : swap.removedBlockEntities())
            chunk.removeBlockEntity(cursor.set(baseX + PocketSnapshot.indexX(index), baseY + PocketSnapshot.indexY(index),
                    baseZ + PocketSnapshot.indexZ(index)));
        for (short index : swap.poi()) {
            int x = PocketSnapshot.indexX(index), y = PocketSnapshot.indexY(index), z = PocketSnapshot.indexZ(index);
            level.updatePOIOnBlockStateChange(new BlockPos(baseX + x, baseY + y, baseZ + z), old.getBlockState(x, y, z),
                    fresh.getBlockState(x, y, z));
        }
        pendingLight.addElements(pendingLight.size(), swap.lightChecks());
        lightChecks += swap.lightChecks().length;
        chunk.getSections()[sectionIndex] = fresh;
        resend.add(chunk.getPos().pack());
        if (oldEmpty != fresh.hasOnlyAir()) light.updateSectionStatus(SectionPos.of(chunk.getPos(), sectionY), fresh.hasOnlyAir());
        for (int i = 0; i < swap.newBlockEntities().length; i++) {
            int index = swap.newBlockEntities()[i];
            BlockPos pos = new BlockPos(baseX + PocketSnapshot.indexX(index), baseY + PocketSnapshot.indexY(index),
                    baseZ + PocketSnapshot.indexZ(index));
            BlockEntity blockEntity = chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.IMMEDIATE);
            CompoundTag nbt = swap.newData()[i];
            if (blockEntity == null || nbt == null) continue;
            CompoundTag data = nbt.copy();
            if (blockEntity instanceof RandomizableContainer) data.putLong("LootTableSeed", level.getRandom().nextLong());
            blockEntity.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), data));
        }
        // Placed fluids start to flow, as they would after Level.setBlock.
        for (long packed : swap.fluidTicks()) {
            BlockPos pos = BlockPos.of(packed);
            var fluid = fresh.getFluidState(pos.getX() & 15, pos.getY() & 15, pos.getZ() & 15);
            if (!fluid.isEmpty()) level.scheduleTick(pos, fluid.getType(), fluid.getType().getTickDelay(level));
        }
        changed += swap.changed();
        sections++;
    }

    /**
     * On a wipe, for a section whose blocks are as planned again: its block entities are put back to their saved data
     * (chests refilled and the like). The chunk is not sent again; players get the block entities on their own.
     */
    void resetBlockEntities(LevelChunk chunk, int sectionIndex, SectionPlan.Placed planned) {
        unchanged++;
        if (planned.blockEntities().length == 0) return;
        int sectionY = chunk.getSectionYFromSectionIndex(sectionIndex);
        int baseX = chunk.getPos().getMinBlockX(), baseY = sectionY << 4, baseZ = chunk.getPos().getMinBlockZ();
        for (int i = 0; i < planned.blockEntities().length; i++) {
            int index = planned.blockEntities()[i];
            BlockPos pos = new BlockPos(baseX + PocketSnapshot.indexX(index), baseY + PocketSnapshot.indexY(index),
                    baseZ + PocketSnapshot.indexZ(index));
            chunk.removeBlockEntity(pos);
            BlockEntity blockEntity = chunk.getBlockEntity(pos, LevelChunk.EntityCreationType.IMMEDIATE);
            CompoundTag nbt = planned.blockEntityData()[i];
            if (blockEntity != null && nbt != null) {
                CompoundTag data = nbt.copy();
                if (blockEntity instanceof RandomizableContainer) data.putLong("LootTableSeed", level.getRandom().nextLong());
                blockEntity.loadWithComponents(TagValueInput.create(ProblemReporter.DISCARDING, level.registryAccess(), data));
            }
            level.getChunkSource().blockChanged(pos);
            blockEntitiesReset++;
        }
        chunk.markUnsaved();
    }

    /** Counts a section that was left as it was, for the log line. */
    void skipped() {
        unchanged++;
    }

    /** Counts a section that was put back block by block where it had changed, for the log line. */
    void patched() {
        patched++;
    }

    /**
     * Hands a section's light, as the workshop had it, to the light engine: the way Minecraft takes in the light of
     * a chunk loaded from disk, without working it out again. Queue it before writing the chunk's sections.
     */
    void queueLight(int chunkX, int sectionY, int chunkZ, DataLayer sky, DataLayer block) {
        SectionPos pos = SectionPos.of(chunkX, sectionY, chunkZ);
        // The engine keeps the layer it is given, so every instance gets its own copy.
        if (sky != null) light.queueSectionData(LightLayer.SKY, pos, sky.copy());
        if (block != null) light.queueSectionData(LightLayer.BLOCK, pos, block.copy());
        lightCopied.add(ChunkPos.pack(chunkX, chunkZ));
        copiedLight++;
    }

    /**
     * True when a section next to this one, outside the area being cleared, still holds blocks or is not loaded.
     * Only then does clearing have to recheck light block by block: once a section and all its neighbours are empty,
     * the light engine drops its light data, and empty space reads as full sky light and no block light anyway.
     */
    boolean lightNeededAround(int chunkX, int sectionY, int chunkZ, SectionTest cleared) {
        for (int ox = -1; ox <= 1; ox++)
            for (int oz = -1; oz <= 1; oz++) {
                LevelChunk neighbour = null;
                boolean fetched = false;
                for (int oy = -1; oy <= 1; oy++) {
                    if (ox == 0 && oy == 0 && oz == 0) continue;
                    int x = chunkX + ox, y = sectionY + oy, z = chunkZ + oz;
                    if (y < level.getMinSectionY() || y > level.getMaxSectionY() || cleared.test(x, y, z)) continue;
                    if (!fetched) {
                        neighbour = level.getChunkSource().getChunkNow(x, z);
                        fetched = true;
                    }
                    if (neighbour == null) return lightReason("chunk " + x + ", " + z + " next to section " + chunkX + ", "
                            + sectionY + ", " + chunkZ + " is not loaded");
                    LevelChunkSection held = neighbour.getSection(neighbour.getSectionIndexFromSectionY(y));
                    if (!held.hasOnlyAir()) return lightReason("section " + x + ", " + y + ", " + z + " next to section "
                            + chunkX + ", " + sectionY + ", " + chunkZ + " holds " + sample(held));
                }
            }
        return false;
    }

    private static String sample(LevelChunkSection section) {
        int count = ((ekuzo.crazyworldprogression.mixin.LevelChunkSectionAccessor) section).cwp$nonEmptyBlockCount();
        for (int i = 0; i < 4096; i++) {
            BlockState state = section.getBlockState(i & 15, i >> 8, i >> 4 & 15);
            if (!state.isAir()) return String.format("%,d blocks, such as %s at %d, %d, %d in it", count, state,
                    i & 15, i >> 8, i >> 4 & 15);
        }
        return String.format("%,d blocks", count);
    }

    /** Counts a section that is cleared block by block (it holds points of interest). */
    void clearedBlockByBlock() { poiSections++; }

    /** Counts a section whose light is checked block by block, and keeps the first reason for the log. */
    private boolean lightReason(String reason) {
        lightSections++;
        if (firstLightReason == null) firstLightReason = reason;
        return true;
    }

    @FunctionalInterface
    interface SectionTest {
        boolean test(int chunkX, int sectionY, int chunkZ);
    }

    /**
     * Empties a whole section in one step by swapping in a new empty one (keeping its biomes), instead of
     * removing its blocks one by one. Block entities in it are removed. Light is rechecked where a block's light
     * differed from air, on the light thread together with the rest of the chunk. Returns false, without
     * changing anything, when the section holds points of interest (beds, job blocks…); those are cleared
     * block by block so the POI records stay right.
     */
    boolean clearSection(LevelChunk chunk, int sectionIndex) {
        return clearSection(chunk, sectionIndex, true);
    }

    /** Like {@link #clearSection(LevelChunk, int)}; without checkLight no light is rechecked (see lightNeededAround). */
    boolean clearSection(LevelChunk chunk, int sectionIndex, boolean checkLight) {
        long started = System.nanoTime();
        boolean cleared = clearSectionTimed(chunk, sectionIndex, checkLight);
        sectionNanos += System.nanoTime() - started;
        return cleared;
    }

    private boolean clearSectionTimed(LevelChunk chunk, int sectionIndex, boolean checkLight) {
        LevelChunkSection section = chunk.getSection(sectionIndex);
        if (section.hasOnlyAir()) return true;
        if (section.maybeHas(PoiTypes::hasPoi)) return false;
        int sectionY = chunk.getSectionYFromSectionIndex(sectionIndex);
        int baseX = chunk.getPos().getMinBlockX(), baseY = sectionY << 4, baseZ = chunk.getPos().getMinBlockZ();
        BlockState air = Blocks.AIR.defaultBlockState();
        sections++;
        if (!sendBlocks) resend.add(chunk.getPos().pack());
        if (!checkLight && !sendBlocks) {
            changed += ((ekuzo.crazyworldprogression.mixin.LevelChunkSectionAccessor) section).cwp$nonEmptyBlockCount();
        } else for (int y = 0; y < 16; y++)
            for (int z = 0; z < 16; z++)
                for (int x = 0; x < 16; x++) {
                    BlockState old = section.getBlockState(x, y, z);
                    if (old.isAir()) continue;
                    changed++;
                    if (sendBlocks) {
                        cursor.set(baseX + x, baseY + y, baseZ + z);
                        level.getChunkSource().blockChanged(cursor);
                        level.getPathTypeCache().invalidate(cursor);
                    }
                    if (checkLight && LightEngine.hasDifferentLightProperties(old, air)) {
                        pendingLight.add(BlockPos.asLong(baseX + x, baseY + y, baseZ + z));
                        lightChecks++;
                    }
                }
        if (section.maybeHas(BlockState::hasBlockEntity)) {
            for (BlockPos pos : java.util.List.copyOf(chunk.getBlockEntitiesPos()))
                if (SectionPos.blockToSectionCoord(pos.getY()) == sectionY) chunk.removeBlockEntity(pos);
        }
        chunk.getSections()[sectionIndex] = new LevelChunkSection(level.palettedContainerFactory().createForBlockStates(),
                section.getBiomes());
        light.updateSectionStatus(SectionPos.of(chunk.getPos(), sectionY), true);
        return true;
    }

    private void flushLight() {
        if (pendingLight.isEmpty()) return;
        long started = System.nanoTime();
        // Sky light spreads down from each column's highest light-blocking block, which the chunk keeps track of.
        // Level.setBlock updates that per block; blocks written here bypass it, so it is worked out again before the
        // light thread uses it for these checks.
        LevelChunk current = level.getChunkSource().getChunkNow(chunkX, chunkZ);
        if (current != null) current.initializeLightSources();
        light.checkBlock(new LightBatch(chunkX, chunkZ, pendingLight.toLongArray()));
        pendingLight.clear();
        lightNanos += System.nanoTime() - started;
    }

    /** Heightmaps, the chunk callback, and the finished chunk for anyone already in it. */
    private void complete(LevelChunk finished) {
        long started = System.nanoTime();
        try {
            completeTimed(finished);
        } finally {
            completeNanos += System.nanoTime() - started;
        }
    }

    private void completeTimed(LevelChunk finished) {
        long key = finished.getPos().pack();
        touched.remove(key);
        Heightmap.primeHeightmaps(finished, HEIGHTMAPS);
        boolean copied = lightCopied.remove(key);
        // Copied light was never checked block by block, so the column's sky light sources are set up here.
        if (copied) finished.initializeLightSources();
        finished.markUnsaved();
        if (chunkDone != null) chunkDone.accept(finished);
        // Otherwise players got every change on its own already.
        if (!resend.remove(key) && !copied) return;
        if (level.getChunkSource().chunkMap.getPlayers(finished.getPos(), false).isEmpty()) return;
        if (!copied) {
            send(finished);
            return;
        }
        // Players already here get the chunk once the light thread has taken in its copied light.
        int x = finished.getPos().x(), z = finished.getPos().z();
        pendingSends++;
        light.waitForPendingTasks(x, z).thenRunAsync(() -> {
            LevelChunk now = level.getChunkSource().getChunkNow(x, z);
            if (now != null) send(now);
            if (--pendingSends == 0 && writerDone)
                ekuzo.crazyworldprogression.CrazyWorldProgression.LOGGER.info(
                        "Chunk packets in {} done: {} chunks, {} ms on the server thread", level.dimension().identifier(),
                        packets, String.format("%.1f", packetNanos / 1e6));
        }, level.getServer());
    }

    private void send(LevelChunk chunk) {
        var players = level.getChunkSource().chunkMap.getPlayers(chunk.getPos(), false);
        if (players.isEmpty()) return;
        long started = System.nanoTime();
        ClientboundLevelChunkWithLightPacket packet = new ClientboundLevelChunkWithLightPacket(chunk, light, null, null);
        for (ServerPlayer player : players) player.connection.send(packet);
        packetNanos += System.nanoTime() - started;
        packets++;
    }

    /** Adds the time of one slice of work to the statistics. */
    void worked(long nanos) {
        workNanos += nanos;
        workTicks.add(level.getServer().getTickCount());
    }

    /**
     * For example "120,000 blocks changed in 900 whole sections (80,000 light checks, 0 sections of copied light),
     * 40 ms of work in 3 ticks, 0.4 s in all".
     */
    String stats() {
        String kept = unchanged == 0 && patched == 0 ? "" : String.format(
                ", %,d sections put back block by block, %,d unchanged, %,d block entities reset",
                patched, unchanged - patched, blockEntitiesReset);
        return String.format("%,d blocks changed in %,d whole sections (%,d light checks, %,d sections of copied light)%s, "
                        + "%,d ms of work in %d ticks, %.1f s in all", changed, sections, lightChecks, copiedLight, kept,
                workNanos / 1_000_000L, workTicks.size(), (System.nanoTime() - createdNanos) / 1e9)
                + (firstLightReason == null ? "" : String.format("; light checked in %,d sections next to blocks, first: %s",
                lightSections, firstLightReason))
                + String.format("; split: chunks %.1f ms, sections %.1f ms, finishing chunks %.1f ms, packets %.1f ms "
                        + "for %,d chunks so far, light %.1f ms", fetchNanos / 1e6, sectionNanos / 1e6,
                completeNanos / 1e6, packetNanos / 1e6, packets, lightNanos / 1e6)
                + (poiSections == 0 ? "" : String.format("; %,d sections cleared block by block for points of interest",
                poiSections));
    }

    /** Completes every chunk that is not completed yet. */
    void finish() {
        flushLight();
        long[] remaining = touched.toLongArray();
        for (long key : remaining) complete(level.getChunk(ChunkPos.getX(key), ChunkPos.getZ(key)));
        touched.clear();
        chunk = null;
        writerDone = true;
    }
}
