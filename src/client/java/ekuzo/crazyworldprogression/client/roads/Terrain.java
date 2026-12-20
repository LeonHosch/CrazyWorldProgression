package ekuzo.crazyworldprogression.client.roads;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;

/**
 * What a player can walk on around them, as the client knows it from the chunks it has loaded: per block column the
 * height of the surface and what it is. Planning a route off-road uses it, so a route does not lead into a ravine,
 * over a cliff or into lava. Everything stays on the client (nothing is asked of the server). Chunks that are not
 * loaded are unknown: the planner may cross them, at a small extra cost.
 */
public final class Terrain {
    public static final byte UNKNOWN = 0, GROUND = 1, WATER = 2, BLOCKED = 3;
    /** The highest step up (blocks) one move may make; stairs and slabs are steps of one block. */
    public static final int MAX_STEP_UP = 1;
    /** The deepest drop (blocks) one move may make. */
    public static final int MAX_DROP = 3;
    public static final Terrain EMPTY = new Terrain(new Long2ObjectOpenHashMap<>());

    /** One chunk: surface height and kind per column, index (z &amp; 15) * 16 + (x &amp; 15). */
    public record Chunk(short[] y, byte[] kind) { }

    private final Long2ObjectMap<Chunk> chunks;

    public Terrain(Long2ObjectMap<Chunk> chunks) { this.chunks = chunks; }

    public boolean isEmpty() { return chunks.isEmpty(); }

    public static long chunkKey(int chunkX, int chunkZ) { return ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL); }

    public byte kind(int x, int z) {
        Chunk chunk = chunks.get(chunkKey(x >> 4, z >> 4));
        return chunk == null ? UNKNOWN : chunk.kind()[((z & 15) << 4) | (x & 15)];
    }

    public int y(int x, int z) {
        Chunk chunk = chunks.get(chunkKey(x >> 4, z >> 4));
        return chunk == null ? 0 : chunk.y()[((z & 15) << 4) | (x & 15)];
    }

    /**
     * The cost factor of walking from block (ax, az) to the neighbouring block (bx, bz) off-road, or -1 when it cannot
     * be walked: the target is blocked (lava, cactus...), the step up is too high (a cliff or a ravine's wall), the drop
     * is too deep, or a diagonal move cuts a blocked corner. Water is slow, unknown ground a little slower, and every
     * block climbed adds a little, so stairs beat scrambling.
     */
    public double step(int ax, int az, int bx, int bz) {
        byte target = kind(bx, bz);
        if (target == BLOCKED) return -1;
        if (ax != bx && az != bz && (kind(ax, bz) == BLOCKED || kind(bx, az) == BLOCKED)) return -1;
        byte source = kind(ax, az);
        if (source == UNKNOWN || target == UNKNOWN) return 1.25;
        int dy = y(bx, bz) - y(ax, az);
        if (dy > MAX_STEP_UP || dy < -MAX_DROP) return -1;
        return (target == WATER ? 3.0 : 1.0) + (dy > 0 ? 0.4 * dy : 0.0) + (dy < -1 ? 0.2 * -dy : 0.0);
    }

    /**
     * The cost factor sum of walking the straight line between two blocks (cost per block times length, with the factors
     * of {@link #step}), or -1 when any part of it cannot be walked.
     */
    public double line(int ax, int az, int bx, int bz) {
        int steps = Math.max(Math.abs(bx - ax), Math.abs(bz - az));
        if (steps == 0) return 0;
        double total = 0;
        int px = ax, pz = az;
        for (int i = 1; i <= steps; i++) {
            int x = ax + (int) Math.round((double) (bx - ax) * i / steps);
            int z = az + (int) Math.round((double) (bz - az) * i / steps);
            double factor = step(px, pz, x, z);
            if (factor < 0) return -1;
            total += factor * ((x != px && z != pz) ? Math.sqrt(2) : 1.0);
            px = x;
            pz = z;
        }
        return total;
    }
}
