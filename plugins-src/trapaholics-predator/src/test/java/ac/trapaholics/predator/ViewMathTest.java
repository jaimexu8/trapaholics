package ac.trapaholics.predator;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.bukkit.util.Vector;
import org.junit.jupiter.api.Test;

class ViewMathTest {
    private static final Vector EYE = new Vector(0, 64, 0);
    private static final Vector SOUTH = new Vector(0, 0, 1);

    @Test
    void seesPointsInsideTheCone() {
        assertTrue(ViewMath.isLookingAt(EYE, SOUTH, new Vector(0, 64, 20), 30));
        assertTrue(ViewMath.isLookingAt(EYE, SOUTH, new Vector(5, 66, 20), 30));
    }

    @Test
    void missesPointsOutsideTheCone() {
        assertFalse(ViewMath.isLookingAt(EYE, SOUTH, new Vector(20, 64, 5), 30));
        assertFalse(ViewMath.isLookingAt(EYE, SOUTH, new Vector(0, 64, -20), 30));
    }

    @Test
    void offsetFollowsMinecraftYaw() {
        assertVector(new Vector(0, 0, 10), ViewMath.horizontalOffset(0f, 0, 10));
        assertVector(new Vector(0, 0, -10), ViewMath.horizontalOffset(0f, 180, 10));
        assertVector(new Vector(-10, 0, 0), ViewMath.horizontalOffset(90f, 0, 10));
        assertVector(new Vector(10, 0, 0), ViewMath.horizontalOffset(0f, -90, 10));
    }

    @Test
    void offsetBehindIsOutOfView() {
        Vector behind = ViewMath.horizontalOffset(37f, 160, 20);
        Vector facing = ViewMath.horizontalOffset(37f, 0, 1);
        assertFalse(ViewMath.isLookingAt(new Vector(), facing, behind, 30));
    }

    private static void assertVector(Vector expected, Vector actual) {
        assertEquals(expected.getX(), actual.getX(), 1e-9);
        assertEquals(expected.getY(), actual.getY(), 1e-9);
        assertEquals(expected.getZ(), actual.getZ(), 1e-9);
    }
}
