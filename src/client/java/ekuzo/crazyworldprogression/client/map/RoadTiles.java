package ekuzo.crazyworldprogression.client.map;

import ekuzo.crazyworldprogression.client.roads.ClientRoads;
import ekuzo.crazyworldprogression.client.roads.RoutePlanner;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;
import it.unimi.dsi.fastutil.longs.LongSet;

import java.util.List;
import java.util.function.IntBinaryOperator;

/**
 * Draws roads and the route into square map tiles of {@link #SIZE} blocks, one pixel per block (no map mod classes
 * here; the map integration turns the pixels into images). Tile keys pack the tile x and z like chunk keys.
 */
public final class RoadTiles {
    public static final int SIZE = 128;
    private static final int CHUNKS = SIZE / 16;

    private RoadTiles() { }

    public static long key(int tileX, int tileZ) { return ((long) tileX << 32) | (tileZ & 0xFFFFFFFFL); }

    public static int tileX(long key) { return (int) (key >> 32); }

    public static int tileZ(long key) { return (int) key; }

    /** The tiles that hold road chunks which differ between the two snapshots (by array identity: chunks are replaced, not changed). */
    public static LongSet changedTiles(Long2ObjectMap<short[]> before, Long2ObjectMap<short[]> after) {
        LongOpenHashSet tiles = new LongOpenHashSet();
        for (Long2ObjectMap.Entry<short[]> entry : after.long2ObjectEntrySet())
            if (before.get(entry.getLongKey()) != entry.getValue()) tiles.add(tileOfChunk(entry.getLongKey()));
        for (Long2ObjectMap.Entry<short[]> entry : before.long2ObjectEntrySet())
            if (!after.containsKey(entry.getLongKey())) tiles.add(tileOfChunk(entry.getLongKey()));
        return tiles;
    }

    public static LongSet allTiles(Long2ObjectMap<short[]> chunks) {
        LongOpenHashSet tiles = new LongOpenHashSet();
        for (long chunk : chunks.keySet()) tiles.add(tileOfChunk(chunk));
        return tiles;
    }

    private static long tileOfChunk(long chunk) {
        int cx = (int) (chunk >> 32), cz = (int) chunk;
        return key(Math.floorDiv(cx, CHUNKS), Math.floorDiv(cz, CHUNKS));
    }

    /**
     * The road pixels of a tile (ARGB, 0 transparent), or null when it has no roads: road blocks in the road color,
     * the blocks just outside a road in the edge color.
     */
    public static int[] roads(ClientRoads.Snapshot roads, long tile) {
        int baseX = tileX(tile) * SIZE, baseZ = tileZ(tile) * SIZE;
        int[] pixels = null;
        for (int px = -1; px <= SIZE; px++)
            for (int pz = -1; pz <= SIZE; pz++) {
                if (roads.speedAt(baseX + px, baseZ + pz) <= 0) continue;
                if (pixels == null) pixels = new int[SIZE * SIZE];
                for (int dx = -1; dx <= 1; dx++)
                    for (int dz = -1; dz <= 1; dz++) {
                        int x = px + dx, z = pz + dz;
                        if (x < 0 || z < 0 || x >= SIZE || z >= SIZE) continue;
                        int index = z * SIZE + x;
                        if (dx == 0 && dz == 0) pixels[index] = MapStyle.roadColor;
                        else if (pixels[index] == 0) pixels[index] = MapStyle.roadEdgeColor;
                    }
            }
        return pixels;
    }

    /**
     * Rasterizes the route from point {@code from} on: a line {@code width} blocks wide in the route color with an outline,
     * handing every touched tile's pixels to {@code plot} (tile key, pixel index, color) via {@code pixel}.
     */
    public static void route(List<RoutePlanner.Point> route, int from, RoutePixels pixels) {
        if (route == null || route.size() < 2) return;
        for (int pass = 0; pass < 2; pass++) {
            int radius = pass == 0 ? 2 : 1;
            int color = pass == 0 ? MapStyle.routeEdgeColor : MapStyle.routeColor;
            for (int i = Math.max(0, from); i < route.size() - 1; i++) {
                RoutePlanner.Point a = route.get(i), b = route.get(i + 1);
                line(a.x(), a.z(), b.x(), b.z(), (x, z) -> {
                    for (int dx = -radius; dx <= radius; dx++)
                        for (int dz = -radius; dz <= radius; dz++) {
                            if (dx * dx + dz * dz > radius * radius + 1) continue;
                            int bx = x + dx, bz = z + dz;
                            int tx = Math.floorDiv(bx, SIZE), tz = Math.floorDiv(bz, SIZE);
                            pixels.set(key(tx, tz), (bz - tz * SIZE) * SIZE + (bx - tx * SIZE), color);
                        }
                    return 0;
                });
            }
        }
    }

    /** Receives route pixels. */
    public interface RoutePixels { void set(long tile, int index, int color); }

    /** Bresenham from (x0, z0) to (x1, z1). */
    private static void line(int x0, int z0, int x1, int z1, IntBinaryOperator plot) {
        int dx = Math.abs(x1 - x0), dz = -Math.abs(z1 - z0);
        int sx = x0 < x1 ? 1 : -1, sz = z0 < z1 ? 1 : -1;
        int error = dx + dz;
        int guard = 0;
        while (guard++ < 100_000) {
            plot.applyAsInt(x0, z0);
            if (x0 == x1 && z0 == z1) return;
            int twice = 2 * error;
            if (twice >= dz) { error += dz; x0 += sx; }
            if (twice <= dx) { error += dx; z0 += sz; }
        }
    }

    /**
     * The pixels of one color as rectangles {x, z, width, height} (in pixels of the tile): runs along each row, joined
     * with the same run of the rows below.
     */
    public static java.util.List<int[]> rectangles(int[] pixels, int color) {
        java.util.List<int[]> done = new java.util.ArrayList<>();
        java.util.Map<Long, int[]> open = new java.util.HashMap<>();
        for (int z = 0; z <= SIZE; z++) {
            java.util.Map<Long, int[]> next = new java.util.HashMap<>();
            int x = 0;
            while (z < SIZE && x < SIZE) {
                if (pixels[z * SIZE + x] != color) { x++; continue; }
                int start = x;
                while (x < SIZE && pixels[z * SIZE + x] == color) x++;
                long run = ((long) start << 32) | x;
                int[] rect = open.remove(run);
                if (rect != null) rect[3]++;
                else rect = new int[] {start, z, x - start, 1};
                next.put(run, rect);
            }
            done.addAll(open.values());
            open = next;
        }
        return done;
    }

    /** The route from point {@code from} on, with points that lie within {@code tolerance} blocks of a straight line dropped. */
    public static java.util.List<RoutePlanner.Point> simplify(java.util.List<RoutePlanner.Point> route, int from, double tolerance) {
        java.util.List<RoutePlanner.Point> points = route.subList(Math.min(from, route.size()), route.size());
        if (points.size() < 3) return new java.util.ArrayList<>(points);
        boolean[] keep = new boolean[points.size()];
        keep[0] = keep[points.size() - 1] = true;
        java.util.ArrayDeque<int[]> spans = new java.util.ArrayDeque<>();
        spans.push(new int[] {0, points.size() - 1});
        while (!spans.isEmpty()) {
            int[] span = spans.pop();
            RoutePlanner.Point a = points.get(span[0]), b = points.get(span[1]);
            double dx = b.x() - a.x(), dz = b.z() - a.z(), length = Math.max(1.0E-9, Math.sqrt(dx * dx + dz * dz));
            int farthest = -1;
            double most = tolerance;
            for (int i = span[0] + 1; i < span[1]; i++) {
                RoutePlanner.Point p = points.get(i);
                double distance = Math.abs(dx * (a.z() - p.z()) - dz * (a.x() - p.x())) / length;
                if (distance > most) { most = distance; farthest = i; }
            }
            if (farthest < 0) continue;
            keep[farthest] = true;
            spans.push(new int[] {span[0], farthest});
            spans.push(new int[] {farthest, span[1]});
        }
        java.util.List<RoutePlanner.Point> result = new java.util.ArrayList<>();
        for (int i = 0; i < points.size(); i++) if (keep[i]) result.add(points.get(i));
        return result;
    }
}
