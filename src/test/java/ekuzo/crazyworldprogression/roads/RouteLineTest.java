package ekuzo.crazyworldprogression.roads;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class RouteLineTest {
    @Test
    void staircaseIsStraightened() {
        // A diagonal road walked block by block: x and z step in turns.
        int n = 41;
        double[] xs = new double[n], zs = new double[n];
        for (int i = 0; i < n; i++) {
            xs[i] = (i + 1) / 2 + 0.5;
            zs[i] = i / 2 + 0.5;
        }
        RouteLine line = new RouteLine(xs, zs);
        assertEquals(2, line.size(), "a staircase within the tolerance becomes one straight segment");
    }

    @Test
    void cornersStay() {
        double[] xs = {0, 10, 20, 20, 20}, zs = {0, 0, 0, 10, 20};
        RouteLine line = new RouteLine(xs, zs);
        assertEquals(3, line.size());
        assertEquals(20, line.x(1));
        assertEquals(0, line.z(1));
    }

    @Test
    void lookAheadGlidesAlongTheLine() {
        RouteLine line = new RouteLine(new double[] {0, 20, 20}, new double[] {0, 0, 20});
        double[] a = line.lookAhead(5, 1, 10);
        assertArrayEquals(new double[] {15, 0}, a, 1e-9);
        // A small step forward moves the point by the same small step: no jump.
        double[] b = line.lookAhead(5.3, 1, 10);
        assertEquals(15.3, b[0], 1e-9);
        // Around the corner.
        double[] c = line.lookAhead(15, 0, 10);
        assertArrayEquals(new double[] {20, 5}, c, 1e-9);
        // Close to the end: the end.
        assertArrayEquals(new double[] {20, 20}, line.lookAhead(20, 15, 10), 1e-9);
    }

    @Test
    void singlePoint() {
        RouteLine line = new RouteLine(new double[] {3}, new double[] {4});
        assertArrayEquals(new double[] {3, 4}, line.lookAhead(0, 0, 10), 1e-9);
        assertThrows(IllegalArgumentException.class, () -> new RouteLine(new double[0], new double[0]));
    }
}
