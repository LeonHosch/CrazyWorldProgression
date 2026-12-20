package ekuzo.crazyworldprogression.client.roads;

import ekuzo.crazyworldprogression.CrazyWorldProgression;
import ekuzo.crazyworldprogression.client.WaypointClient;
import ekuzo.crazyworldprogression.roads.RoadNetworking;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayConnectionEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec3;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The route to the coordinate guide's goal (WaypointClient), planned over roads ({@link RoutePlanner}) and kept up
 * to date: planned again when the goal or the roads change, when the player strays more than reroute_distance blocks
 * from it, and every {@link #REFRESH_TICKS} ticks. The guide arrow points along the route a few blocks ahead of the
 * player instead of straight at the goal (along a straightened copy of it, RouteLine, so it glides; the arrow itself
 * turns smoothly, see WaypointClient). Maps read {@link #route()} and {@link #progress()} (the part already
 * walked is behind the progress index).
 */
public final class RouteClient {
    private static final int REFRESH_TICKS = 20 * 20;
    private static final double LOOK_AHEAD = 10.0;
    /** Points around the last progress the closest point is looked for in. */
    private static final int WINDOW = 1200;
    private static final ExecutorService WORKER = Executors.newSingleThreadExecutor(runnable -> {
        Thread thread = new Thread(runnable, "CWP route planner");
        thread.setDaemon(true);
        return thread;
    });
    private static final AtomicInteger REQUEST = new AtomicInteger();

    private static volatile List<RoutePlanner.Point> route;
    /** The route straightened for the arrow (see RouteLine), made with each new route. */
    private static ekuzo.crazyworldprogression.roads.RouteLine line;
    private static WaypointClient.Waypoint routedTo;
    private static int roadsVersion = -1;
    private static int progress;
    private static int plannedAt;
    private static boolean planning;
    private static int version;
    private static int ticks;

    private RouteClient() { }

    public static void initialize() {
        ClientRoads.initialize();
        TerrainCapture.initialize();
        WaypointClient.setSteering(RouteClient::steer);
        ClientTickEvents.END_CLIENT_TICK.register(RouteClient::tick);
        ClientPlayConnectionEvents.DISCONNECT.register((handler, client) -> clear());
    }

    /** The current route (start, road blocks, goal), or null. */
    public static List<RoutePlanner.Point> route() { return route; }

    /** Index of the route point the player is nearest to: everything before it is walked. */
    public static int progress() { return progress; }

    /** Changes whenever the route or the walked part changes, so a map can redraw. */
    public static int version() { return version; }

    private static void clear() {
        if (route != null) version++;
        route = null;
        line = null;
        routedTo = null;
        progress = 0;
        REQUEST.incrementAndGet();
        planning = false;
    }

    private static void tick(Minecraft client) {
        ticks++;
        if (WaypointClient.active() != null) TerrainCapture.tick(client);
        if (client.level == null || client.player == null) return;
        WaypointClient.Waypoint goal = WaypointClient.active();
        if (goal == null || !client.level.dimension().identifier().equals(goal.dimension())) {
            if (route != null || routedTo != null) clear();
            return;
        }
        if (ticks % 5 != 0) return;
        ClientRoads.Snapshot roads = ClientRoads.snapshot();
        double px = client.player.getX(), pz = client.player.getZ();
        boolean replan = !goal.equals(routedTo) || roads.version() != roadsVersion || ticks - plannedAt >= REFRESH_TICKS;
        List<RoutePlanner.Point> current = route;
        if (current != null && goal.equals(routedTo)) {
            int before = progress;
            double off = follow(current, px, pz);
            if (off > ClientRoads.settings().rerouteDistance()) replan = true;
            if (progress != before) version++;
        }
        if (replan && !planning) plan(goal, roads, (int) Math.floor(px), (int) Math.floor(pz));
    }

    private static void plan(WaypointClient.Waypoint goal, ClientRoads.Snapshot roads, int startX, int startZ) {
        planning = true;
        plannedAt = ticks;
        int request = REQUEST.incrementAndGet();
        RoadNetworking.SettingsPayload settings = ClientRoads.settings();
        RoutePlanner.Costs costs = RoutePlanner.costs(settings.defaultSpeed(), settings.offroadPenalty(),
                settings.entryRange(), settings.bridgeGap());
        Terrain terrain = TerrainCapture.snapshot();
        int goalX = (int) Math.floor(goal.x()), goalZ = (int) Math.floor(goal.z());
        WORKER.execute(() -> {
            List<RoutePlanner.Point> planned;
            try {
                planned = List.copyOf(RoutePlanner.plan(roads, costs, terrain, startX, startZ, goalX, goalZ));
            } catch (RuntimeException exception) {
                CrazyWorldProgression.LOGGER.warn("Could not plan a route: {}", exception.toString());
                planned = null;
            }
            List<RoutePlanner.Point> result = planned;
            Minecraft.getInstance().execute(() -> {
                if (request != REQUEST.get()) return;
                planning = false;
                route = result;
                line = result == null || result.isEmpty() ? null : line(result, goal);
                routedTo = goal;
                roadsVersion = roads.version();
                progress = 0;
                version++;
            });
        });
    }

    /** Moves the progress to the route point nearest the player; returns how far the player is from the route. */
    private static double follow(List<RoutePlanner.Point> points, double x, double z) {
        int from = Math.max(0, progress - 20), to = Math.min(points.size() - 1, progress + WINDOW);
        double best = Double.MAX_VALUE;
        int bestIndex = progress;
        for (int i = from; i < to; i++) {
            double distance = segmentDistance(points.get(i), points.get(i + 1), x, z);
            if (distance < best) {
                best = distance;
                bestIndex = i;
            }
        }
        if (points.size() == 1) best = RoutePlanner.distance(points.get(0).x() + 0.5, points.get(0).z() + 0.5, x, z);
        progress = Math.max(progress, bestIndex);
        return best;
    }

    private static double segmentDistance(RoutePlanner.Point a, RoutePlanner.Point b, double x, double z) {
        double ax = a.x() + 0.5, az = a.z() + 0.5, bx = b.x() + 0.5, bz = b.z() + 0.5;
        double dx = bx - ax, dz = bz - az;
        double lengthSquared = dx * dx + dz * dz;
        double t = lengthSquared == 0 ? 0 : Math.max(0, Math.min(1, ((x - ax) * dx + (z - az) * dz) / lengthSquared));
        return RoutePlanner.distance(ax + dx * t, az + dz * t, x, z);
    }

    /** The route's points (block centres, the goal last) as a straightened line for the arrow. */
    private static ekuzo.crazyworldprogression.roads.RouteLine line(List<RoutePlanner.Point> points, WaypointClient.Waypoint goal) {
        double[] xs = new double[points.size()], zs = new double[points.size()];
        for (int i = 0; i < points.size(); i++) {
            xs[i] = points.get(i).x() + 0.5;
            zs[i] = points.get(i).z() + 0.5;
        }
        xs[xs.length - 1] = goal.x();
        zs[zs.length - 1] = goal.z();
        return new ekuzo.crazyworldprogression.roads.RouteLine(xs, zs);
    }

    /**
     * Where the guide arrow points: {@link #LOOK_AHEAD} blocks along the straightened route from the player's
     * projection onto it (continuous, so the point glides instead of jumping from block to block), or the goal.
     */
    private static Vec3 steer(WaypointClient.Waypoint goal) {
        Minecraft client = Minecraft.getInstance();
        ekuzo.crazyworldprogression.roads.RouteLine current = line;
        Vec3 target = new Vec3(goal.x(), goal.y(), goal.z());
        if (current == null || client.player == null || !goal.equals(routedTo) || current.size() < 2) return target;
        double[] ahead = current.lookAhead(client.player.getX(), client.player.getZ(), LOOK_AHEAD);
        if (Math.abs(ahead[0] - goal.x()) < 1.0e-6 && Math.abs(ahead[1] - goal.z()) < 1.0e-6) return target;
        return new Vec3(ahead[0], client.player.getEyeY(), ahead[1]);
    }
}
