package ekuzo.crazyworldprogression.roads;

import java.util.ArrayList;
import java.util.List;

/**
 * A route as a smooth line for the guide arrow: the route's block steps straightened (Ramer-Douglas-Peucker within
 * {@link #TOLERANCE} blocks), the player's position projected onto it continuously, and the point a fixed distance
 * further along. Pure math (no game classes), so the arrow moves without jumps from block to block.
 */
public final class RouteLine {
    /** How far (blocks) the straightened line may leave the route's block centres. */
    public static final double TOLERANCE = 1.25;

    private final double[] xs, zs;
    private int segment;

    /** {@code xs, zs}: the route's points (block centres; the last one the goal). */
    public RouteLine(double[] xs, double[] zs) {
        if (xs.length != zs.length || xs.length == 0) throw new IllegalArgumentException("a route line needs points");
        List<Integer> kept = new ArrayList<>();
        kept.add(0);
        simplify(xs, zs, 0, xs.length - 1, kept);
        kept.add(xs.length - 1);
        kept.sort(Integer::compare);
        this.xs = new double[kept.size()];
        this.zs = new double[kept.size()];
        for (int i = 0; i < kept.size(); i++) {
            this.xs[i] = xs[kept.get(i)];
            this.zs[i] = zs[kept.get(i)];
        }
    }

    public int size() { return xs.length; }

    public double x(int index) { return xs[index]; }

    public double z(int index) { return zs[index]; }

    private static void simplify(double[] xs, double[] zs, int from, int to, List<Integer> kept) {
        if (to <= from + 1) return;
        double worst = -1;
        int at = -1;
        for (int i = from + 1; i < to; i++) {
            double distance = segmentDistance(xs[from], zs[from], xs[to], zs[to], xs[i], zs[i]);
            if (distance > worst) {
                worst = distance;
                at = i;
            }
        }
        if (worst <= TOLERANCE) return;
        simplify(xs, zs, from, at, kept);
        kept.add(at);
        simplify(xs, zs, at, to, kept);
    }

    /**
     * The point {@code ahead} blocks further along the line than the player's projection onto it, as {x, z}; the
     * line's end when that is closer. The projection only moves forward (or a little back), from the last call on.
     */
    public double[] lookAhead(double px, double pz, double ahead) {
        if (xs.length == 1) return new double[] {xs[0], zs[0]};
        int from = Math.max(0, segment - 2), to = Math.min(xs.length - 2, segment + 40);
        double best = Double.MAX_VALUE, bestT = 0;
        int bestSegment = segment;
        for (int i = from; i <= to; i++) {
            double t = projection(xs[i], zs[i], xs[i + 1], zs[i + 1], px, pz);
            double x = xs[i] + (xs[i + 1] - xs[i]) * t, z = zs[i] + (zs[i + 1] - zs[i]) * t;
            double distance = Math.hypot(px - x, pz - z);
            if (distance < best - 1.0e-9) {
                best = distance;
                bestSegment = i;
                bestT = t;
            }
        }
        segment = bestSegment;
        double left = ahead;
        double fromX = xs[segment] + (xs[segment + 1] - xs[segment]) * bestT;
        double fromZ = zs[segment] + (zs[segment + 1] - zs[segment]) * bestT;
        for (int i = segment + 1; i < xs.length; i++) {
            double length = Math.hypot(xs[i] - fromX, zs[i] - fromZ);
            if (length >= left && length > 0) {
                double t = left / length;
                return new double[] {fromX + (xs[i] - fromX) * t, fromZ + (zs[i] - fromZ) * t};
            }
            left -= length;
            fromX = xs[i];
            fromZ = zs[i];
        }
        return new double[] {xs[xs.length - 1], zs[zs.length - 1]};
    }

    /** Where along segment a-b (0..1) the point p is closest. */
    static double projection(double ax, double az, double bx, double bz, double px, double pz) {
        double dx = bx - ax, dz = bz - az;
        double lengthSquared = dx * dx + dz * dz;
        return lengthSquared == 0 ? 0 : Math.max(0, Math.min(1, ((px - ax) * dx + (pz - az) * dz) / lengthSquared));
    }

    static double segmentDistance(double ax, double az, double bx, double bz, double px, double pz) {
        double t = projection(ax, az, bx, bz, px, pz);
        return Math.hypot(ax + (bx - ax) * t - px, az + (bz - az) * t - pz);
    }
}
