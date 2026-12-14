package ekuzo.crazyworldprogression.roads;

import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.longs.LongArrayList;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

/**
 * Finds the real roads among road blocks: road blocks that touch (or are at most {@code bridgeGap} blocks apart) form
 * one piece; a piece is a road when its longer side spans at least {@code minLength} blocks and it has at least
 * {@code minBlocks} road blocks. Single blocks, short stubs and small squares are dropped.
 * <p>
 * Works on chunk columns: per chunk (key {@link #chunkKey}) 256 speeds in percent, index {@code (z & 15) * 16 + (x & 15)},
 * 0 where there is no road. Pure Java, so it can run off the server thread.
 */
public final class RoadDetection {
    private RoadDetection() { }

    public static long chunkKey(int chunkX, int chunkZ) { return ((long) chunkX << 32) | (chunkZ & 0xFFFFFFFFL); }

    public static int chunkX(long key) { return (int) (key >> 32); }

    public static int chunkZ(long key) { return (int) key; }

    public static long cellKey(int x, int z) { return ((long) x << 32) | (z & 0xFFFFFFFFL); }

    public static int cellX(long key) { return (int) (key >> 32); }

    public static int cellZ(long key) { return (int) key; }

    public static int index(int x, int z) { return ((z & 15) << 4) | (x & 15); }

    /** The speed at a block of these chunks, 0 when it is no road. */
    public static int speedAt(Long2ObjectMap<short[]> chunks, int x, int z) {
        short[] speeds = chunks.get(chunkKey(x >> 4, z >> 4));
        return speeds == null ? 0 : speeds[index(x, z)];
    }

    /** The road blocks that belong to real roads, in the same form as the input. */
    public static Long2ObjectOpenHashMap<short[]> roads(Long2ObjectMap<short[]> raw, int minLength, int minBlocks, int bridgeGap) {
        LongOpenHashSet cells = new LongOpenHashSet();
        for (Long2ObjectMap.Entry<short[]> entry : raw.long2ObjectEntrySet()) {
            int baseX = chunkX(entry.getLongKey()) << 4, baseZ = chunkZ(entry.getLongKey()) << 4;
            short[] speeds = entry.getValue();
            for (int i = 0; i < 256; i++) if (speeds[i] > 0) cells.add(cellKey(baseX + (i & 15), baseZ + (i >> 4)));
        }
        int reach = bridgeGap + 1;
        Long2ObjectOpenHashMap<short[]> out = new Long2ObjectOpenHashMap<>();
        LongOpenHashSet seen = new LongOpenHashSet(cells.size());
        LongArrayList piece = new LongArrayList();
        LongArrayList queue = new LongArrayList();
        var iterator = cells.iterator();
        while (iterator.hasNext()) {
            long start = iterator.nextLong();
            if (!seen.add(start)) continue;
            piece.clear();
            queue.clear();
            queue.add(start);
            int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
            for (int head = 0; head < queue.size(); head++) {
                long cell = queue.getLong(head);
                piece.add(cell);
                int x = cellX(cell), z = cellZ(cell);
                minX = Math.min(minX, x);
                maxX = Math.max(maxX, x);
                minZ = Math.min(minZ, z);
                maxZ = Math.max(maxZ, z);
                for (int dx = -reach; dx <= reach; dx++)
                    for (int dz = -reach; dz <= reach; dz++) {
                        if (dx == 0 && dz == 0) continue;
                        long next = cellKey(x + dx, z + dz);
                        if (cells.contains(next) && seen.add(next)) queue.add(next);
                    }
            }
            int length = Math.max(maxX - minX, maxZ - minZ) + 1;
            if (length < minLength || piece.size() < minBlocks) continue;
            for (int i = 0; i < piece.size(); i++) {
                long cell = piece.getLong(i);
                int x = cellX(cell), z = cellZ(cell);
                long chunk = chunkKey(x >> 4, z >> 4);
                short[] speeds = out.get(chunk);
                if (speeds == null) out.put(chunk, speeds = new short[256]);
                speeds[index(x, z)] = (short) speedAt(raw, x, z);
            }
        }
        return out;
    }
}
