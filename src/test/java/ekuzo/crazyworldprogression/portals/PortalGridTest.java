package ekuzo.crazyworldprogression.portals;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PortalGridTest {
    @BeforeAll static void bootstrap() { SharedConstants.tryDetectVersion(); Bootstrap.bootStrap(); }

    private static PortalDefinition portal(PortalDefinition.Plane plane, double x, double y, double z, double height) {
        return new PortalDefinition(Identifier.parse("test:portal"), Identifier.parse("minecraft:overworld"),
                PortalDefinition.Shape.RECTANGLE, plane, x, y, z, 2, height,
                Identifier.parse("test:template"), 120, PortalDefinition.Schedule.always());
    }

    private static void assertCenter(double x, double y, double z, PortalDefinition portal) {
        assertEquals(x, portal.centerX(), 1.0e-9, "centerX");
        assertEquals(y, portal.centerY(), 1.0e-9, "centerY");
        assertEquals(z, portal.centerZ(), 1.0e-9, "centerZ");
    }

    @Test void uprightPortalSnapsToTheBlockItStandsIn() {
        PortalDefinition snapped = portal(PortalDefinition.Plane.XY, 10.3, 65.9, -4.2, 3);
        assertCenter(10.5, 65.5, -4.5, snapped);
        assertEquals(new BlockPos(10, 64, -5), snapped.anchor());
    }

    @Test void snappingIsIdempotent() {
        PortalDefinition once = portal(PortalDefinition.Plane.XY, 10.3, 65.9, -4.2, 3);
        PortalDefinition twice = portal(PortalDefinition.Plane.XY, once.centerX(), once.centerY(), once.centerZ(), 3);
        assertCenter(once.centerX(), once.centerY(), once.centerZ(), twice);
        assertEquals(once.anchor(), twice.anchor());
    }

    @Test void flatPortalFillsItsBlock() {
        assertCenter(2.5, 70.5, 3.5, portal(PortalDefinition.Plane.XZ, 2.2, 70.9, 3.7, 3));
    }

    @Test void centerOfStandsOnTheBlockFloor() {
        assertEquals(new Vec3(0.5, 66, 0.5),
                PortalDefinition.centerOf(PortalDefinition.Plane.XY, 4, new BlockPos(0, 64, 0)));
    }
}
