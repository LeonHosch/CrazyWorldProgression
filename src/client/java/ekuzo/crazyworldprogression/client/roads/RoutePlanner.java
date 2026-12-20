package ekuzo.crazyworldprogression.client.roads;

import it.unimi.dsi.fastutil.longs.Long2DoubleOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectMap;
import it.unimi.dsi.fastutil.longs.LongOpenHashSet;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * A* over the road network, on the client. The nodes are road blocks; from the start the planner may walk off-road to
 * any road block within reach, along roads it moves to the road blocks around (gaps of a few blocks are crossed at
 * off-road cost), and from road blocks near the goal it walks off-road to the goal. Walking straight to the goal is
 * always possible too, so a route exists even where there are no roads.
 * <p>
 * A block costs {@code 100 / speed} on a road (faster roads are cheaper) and
 * {@code offroadPenalty * 100 / defaultSpeed} off-road, so routes keep to roads unless a road is a long detour.
 * Pure Java on a snapshot: runs off the client thread.
 */
public final class RoutePlanner {
    private static final long START = Long.MIN_VALUE, GOAL = Long.MAX_VALUE;
    private static final int MAX_EXPANSIONS = 400_000;
    /** How far around the start and the goal (blocks) the route may wander. */
    private static final int SEARCH_MARGIN = 64;
    /** Above 1 the search leans toward the goal: much faster, the route is a little less than perfect. */
    private static final double HEURISTIC_WEIGHT = 1.3;
    /** Of the road blocks near the start or the goal only this many (the nearest) are linked directly. */
    private static final int NEAREST_ROADS = 300;

    private RoutePlanner() { }

    /** A point of a route; {@code road}: on a road block (the parts in between are walked off-road). */
    public record Point(int x, int z, boolean road) { }

    /** Settings: off-road cost per block, how far around start and goal roads are looked for, the gaps roads bridge. */
    public record Costs(double offroad, int entryRange, int bridgeGap) { }

    public static Costs costs(int defaultSpeed, double offroadPenalty, int entryRange, int bridgeGap) {
        return new Costs(offroadPenalty * 100.0 / Math.max(1, defaultSpeed), entryRange, bridgeGap);
    }

    /** The cheapest route from (startX, startZ) to (goalX, goalZ): start, the road blocks walked, goal. */
    public static List<Point> plan(ClientRoads.Snapshot roads, Costs costs, int startX, int startZ, int goalX, int goalZ) {
        return plan(roads, costs, Terrain.EMPTY, startX, startZ, goalX, goalZ);
    }

    /**
     * As above, and off-road the route only goes where {@link Terrain} says a player can walk: it steps along the
     * ground block by block, so it goes around cliffs, ravines, lava and water and follows stairs and slopes (steps of
     * one block). Where the terrain is not known (chunks not loaded) the planner crosses it at a small extra cost.
     */
    public static List<Point> plan(ClientRoads.Snapshot roads, Costs costs, Terrain terrain, int startX, int startZ,
                                   int goalX, int goalZ) {
        double direct = distance(startX, startZ, goalX, goalZ);
        double perBlockMin = Math.min(100.0 / Math.max(1, roads.maxSpeed()), costs.offroad());
        double reach = Math.min(costs.entryRange(), direct);
        int minX = Math.min(startX, goalX) - SEARCH_MARGIN, maxX = Math.max(startX, goalX) + SEARCH_MARGIN;
        int minZ = Math.min(startZ, goalZ) - SEARCH_MARGIN, maxZ = Math.max(startZ, goalZ) + SEARCH_MARGIN;
        long startCell = cell(startX, startZ);
        Long2DoubleOpenHashMap g = new Long2DoubleOpenHashMap();
        g.defaultReturnValue(Double.POSITIVE_INFINITY);
        Long2LongOpenHashMap parent = new Long2LongOpenHashMap();
        parent.defaultReturnValue(START);
        Heap open = new Heap();
        // Straight to the goal, where that can be walked (the terrain is unknown: always).
        double best = Double.POSITIVE_INFINITY;
        double straight = terrain.line(startX, startZ, goalX, goalZ);
        if (straight >= 0) {
            best = (terrain.isEmpty() ? direct : straight) * costs.offroad();
            parent.put(GOAL, START);
        }
        // The start itself: from there the route walks block by block, and to roads around it.
        g.put(startCell, 0.0);
        open.push(direct * perBlockMin * HEURISTIC_WEIGHT, startCell);
        Long2DoubleOpenHashMap exits = new Long2DoubleOpenHashMap();
        forRoadsNear(roads, goalX, goalZ, reach, NEAREST_ROADS, (x, z) -> {
            double walk = terrain.line(x, z, goalX, goalZ);
            if (walk >= 0) exits.put(cell(x, z), (terrain.isEmpty() ? distance(x, z, goalX, goalZ) : walk) * costs.offroad());
        });
        forRoadsNear(roads, startX, startZ, reach, NEAREST_ROADS, (x, z) -> {
            long cell = cell(x, z);
            double walk = terrain.line(startX, startZ, x, z);
            if (walk < 0) return;
            double cost = (terrain.isEmpty() ? distance(startX, startZ, x, z) : walk) * costs.offroad();
            if (cost < g.get(cell)) {
                g.put(cell, cost);
                parent.put(cell, START);
                open.push(cost + distance(x, z, goalX, goalZ) * perBlockMin * HEURISTIC_WEIGHT, cell);
            }
        });
        int reachStep = costs.bridgeGap() + 1;
        LongOpenHashSet closed = new LongOpenHashSet();
        int expansions = 0;
        while (!open.isEmpty() && expansions++ < MAX_EXPANSIONS) {
            double f = open.peekKey();
            if (f >= best) break;
            long cell = open.pop();
            if (!closed.add(cell)) continue;
            double gCell = g.get(cell);
            int x = cellX(cell), z = cellZ(cell);
            int speed = roads.speedAt(x, z);
            boolean onRoad = speed > 0;
            double here = onRoad ? 100.0 / speed : costs.offroad();
            double exit = exits.getOrDefault(cell, Double.NaN);
            if (!Double.isNaN(exit) && gCell + exit < best) {
                best = gCell + exit;
                parent.put(GOAL, cell);
            }
            // Along the road, and across gaps of a few blocks between road blocks (a bridge or a break in the road).
            if (onRoad) {
                for (int dx = -reachStep; dx <= reachStep; dx++)
                    for (int dz = -reachStep; dz <= reachStep; dz++) {
                        if (dx == 0 && dz == 0) continue;
                        int nx = x + dx, nz = z + dz;
                        int nextSpeed = roads.speedAt(nx, nz);
                        if (nextSpeed <= 0) continue;
                        long next = cell(nx, nz);
                        if (closed.contains(next)) continue;
                        double length = Math.sqrt(dx * dx + dz * dz);
                        boolean touching = Math.abs(dx) <= 1 && Math.abs(dz) <= 1;
                        double step = touching ? length * (here + 100.0 / nextSpeed) / 2 : length * costs.offroad();
                        double cost = gCell + step;
                        if (cost >= g.get(next)) continue;
                        g.put(next, cost);
                        parent.put(next, cell);
                        open.push(cost + distance(nx, nz, goalX, goalZ) * perBlockMin * HEURISTIC_WEIGHT, next);
                    }
            }
            // Block by block along the ground: onto and off the road, and wherever there is none.
            for (int dx = -1; dx <= 1; dx++)
                for (int dz = -1; dz <= 1; dz++) {
                    if (dx == 0 && dz == 0) continue;
                    int nx = x + dx, nz = z + dz;
                    if (nx < minX || nx > maxX || nz < minZ || nz > maxZ) continue;
                    int nextSpeed = roads.speedAt(nx, nz);
                    if (onRoad && nextSpeed > 0) continue; // road to road is handled above
                    double factor = terrain.step(x, z, nx, nz);
                    if (factor < 0) continue;
                    double length = (dx != 0 && dz != 0) ? Math.sqrt(2) : 1.0;
                    double there = nextSpeed > 0 ? 100.0 / nextSpeed : costs.offroad() * factor;
                    double step = length * (here + there) / 2;
                    double cost = gCell + step;
                    if (nx == goalX && nz == goalZ) {
                        if (cost < best) {
                            best = cost;
                            parent.put(GOAL, cell);
                        }
                        continue;
                    }
                    long next = cell(nx, nz);
                    if (closed.contains(next) || cost >= g.get(next)) continue;
                    g.put(next, cost);
                    parent.put(next, cell);
                    open.push(cost + distance(nx, nz, goalX, goalZ) * perBlockMin * HEURISTIC_WEIGHT, next);
                }
        }
        List<Point> route = new ArrayList<>();
        route.add(new Point(goalX, goalZ, false));
        long at = parent.get(GOAL);
        int guard = 0;
        while (at != START && guard++ < 1_000_000) {
            if (at != startCell) route.add(new Point(cellX(at), cellZ(at), roads.speedAt(cellX(at), cellZ(at)) > 0));
            at = parent.get(at);
        }
        route.add(new Point(startX, startZ, false));
        Collections.reverse(route);
        return route;
    }

    private interface CellVisitor { void visit(int x, int z); }

    private static void forRoadsNear(ClientRoads.Snapshot roads, int x, int z, double range, int limit, CellVisitor visitor) {
        if (range <= 0) return;
        int minCx = (int) Math.floor((x - range) / 16), maxCx = (int) Math.floor((x + range) / 16);
        int minCz = (int) Math.floor((z - range) / 16), maxCz = (int) Math.floor((z + range) / 16);
        double rangeSquared = range * range;
        List<int[]> found = new ArrayList<>();
        for (int cx = minCx; cx <= maxCx; cx++)
            for (int cz = minCz; cz <= maxCz; cz++) {
                short[] speeds = roads.chunks().get(((long) cx << 32) | (cz & 0xFFFFFFFFL));
                if (speeds == null) continue;
                for (int i = 0; i < 256; i++) {
                    if (speeds[i] <= 0) continue;
                    int bx = (cx << 4) + (i & 15), bz = (cz << 4) + (i >> 4);
                    double dx = bx - x, dz = bz - z;
                    double squared = dx * dx + dz * dz;
                    if (squared <= rangeSquared) found.add(new int[] {bx, bz, (int) Math.min(Integer.MAX_VALUE, squared)});
                }
            }
        if (found.size() > limit) {
            found.sort((a, b) -> Integer.compare(a[2], b[2]));
            found = found.subList(0, limit);
        }
        for (int[] block : found) visitor.visit(block[0], block[1]);
    }

    static double distance(double ax, double az, double bx, double bz) {
        double dx = ax - bx, dz = az - bz;
        return Math.sqrt(dx * dx + dz * dz);
    }

    private static long cell(int x, int z) { return ((long) x << 32) | (z & 0xFFFFFFFFL); }

    private static int cellX(long cell) { return (int) (cell >> 32); }

    private static int cellZ(long cell) { return (int) cell; }

    /** A binary min-heap of (key, node). */
    private static final class Heap {
        private double[] keys = new double[1024];
        private long[] nodes = new long[1024];
        private int size;

        boolean isEmpty() { return size == 0; }

        double peekKey() { return keys[0]; }

        void push(double key, long node) {
            if (size == keys.length) {
                keys = java.util.Arrays.copyOf(keys, size * 2);
                nodes = java.util.Arrays.copyOf(nodes, size * 2);
            }
            int i = size++;
            while (i > 0) {
                int up = (i - 1) >> 1;
                if (keys[up] <= key) break;
                keys[i] = keys[up];
                nodes[i] = nodes[up];
                i = up;
            }
            keys[i] = key;
            nodes[i] = node;
        }

        long pop() {
            long top = nodes[0];
            size--;
            double key = keys[size];
            long node = nodes[size];
            int i = 0;
            while (true) {
                int child = 2 * i + 1;
                if (child >= size) break;
                if (child + 1 < size && keys[child + 1] < keys[child]) child++;
                if (keys[child] >= key) break;
                keys[i] = keys[child];
                nodes[i] = nodes[child];
                i = child;
            }
            keys[i] = key;
            nodes[i] = node;
            return top;
        }
    }
}
