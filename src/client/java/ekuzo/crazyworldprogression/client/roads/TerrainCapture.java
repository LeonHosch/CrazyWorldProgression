package ekuzo.crazyworldprogression.client.roads;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Reads the terrain around the player from the chunks the client has loaded, a few chunks per call, nearest first, and
 * reads chunks again after a while (blocks change). Client thread only; {@link #snapshot()} hands the planner a copy.
 */
final class TerrainCapture {
    /** Chunks around the player that are read. */
    private static final int RADIUS = 12;
    private static final int PER_CALL = 8;
    private static final long MAX_AGE_MS = 3 * 60_000L;

    private static final Long2ObjectOpenHashMap<Terrain.Chunk> CHUNKS = new Long2ObjectOpenHashMap<>();
    private static final Long2LongOpenHashMap READ_AT = new Long2LongOpenHashMap();
    private static String dimension = "";

    private TerrainCapture() { }

    static void initialize() {
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> clear());
    }

    private static void clear() {
        CHUNKS.clear();
        READ_AT.clear();
        dimension = "";
    }

    /** The terrain read so far (the chunks are shared, never changed). */
    static Terrain snapshot() { return new Terrain(new Long2ObjectOpenHashMap<>(CHUNKS)); }

    static void tick(Minecraft client) {
        ClientLevel level = client.level;
        if (level == null || client.player == null) return;
        String current = level.dimension().identifier().toString();
        if (!current.equals(dimension)) {
            clear();
            dimension = current;
        }
        int centerX = client.player.getBlockX() >> 4, centerZ = client.player.getBlockZ() >> 4;
        var iterator = CHUNKS.keySet().iterator();
        while (iterator.hasNext()) {
            long key = iterator.nextLong();
            if (Math.abs((int) (key >> 32) - centerX) > RADIUS + 4 || Math.abs((int) key - centerZ) > RADIUS + 4) {
                iterator.remove();
                READ_AT.remove(key);
            }
        }
        long now = System.currentTimeMillis();
        int read = 0;
        // Rings outward from the player: the nearest chunks that are missing or old come first.
        for (int ring = 0; ring <= RADIUS && read < PER_CALL; ring++)
            for (int dx = -ring; dx <= ring && read < PER_CALL; dx++)
                for (int dz = -ring; dz <= ring && read < PER_CALL; dz++) {
                    if (Math.max(Math.abs(dx), Math.abs(dz)) != ring) continue;
                    int cx = centerX + dx, cz = centerZ + dz;
                    long key = Terrain.chunkKey(cx, cz);
                    if (CHUNKS.containsKey(key) && now - READ_AT.get(key) < MAX_AGE_MS) continue;
                    if (!level.getChunkSource().hasChunk(cx, cz)) continue;
                    CHUNKS.put(key, read(level, cx, cz));
                    READ_AT.put(key, now);
                    read++;
                }
    }

    private static Terrain.Chunk read(ClientLevel level, int chunkX, int chunkZ) {
        short[] heights = new short[256];
        byte[] kinds = new byte[256];
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int lz = 0; lz < 16; lz++)
            for (int lx = 0; lx < 16; lx++) {
                int x = (chunkX << 4) + lx, z = (chunkZ << 4) + lz;
                int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x, z) - 1;
                pos.set(x, top, z);
                BlockState state = level.getBlockState(pos);
                int index = (lz << 4) | lx;
                heights[index] = (short) top;
                kinds[index] = kind(state);
            }
        return new Terrain.Chunk(heights, kinds);
    }

    private static byte kind(BlockState state) {
        if (!state.getFluidState().isEmpty())
            return state.getFluidState().is(FluidTags.LAVA) ? Terrain.BLOCKED : Terrain.WATER;
        if (state.is(Blocks.CACTUS) || state.is(Blocks.MAGMA_BLOCK) || state.is(Blocks.FIRE) || state.is(Blocks.SOUL_FIRE)
                || state.is(Blocks.CAMPFIRE) || state.is(Blocks.SOUL_CAMPFIRE) || state.is(Blocks.SWEET_BERRY_BUSH)
                || state.is(Blocks.POWDER_SNOW) || state.is(Blocks.WITHER_ROSE) || state.is(Blocks.COBWEB))
            return Terrain.BLOCKED;
        return Terrain.GROUND;
    }
}
