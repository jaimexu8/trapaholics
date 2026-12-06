package ac.trapaholics.rave.show;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class FrameTest {
    @Test
    void facingSouthRightIsWest() {
        Frame frame = new Frame(100, 64, 200, 0);
        assertArrayEquals(new double[] {100, 64, 205}, frame.toWorld(0, 0, 5), 1e-9);
        assertArrayEquals(new double[] {97, 66, 200}, frame.toWorld(3, 2, 0), 1e-9);
    }

    @Test
    void facingWestRightIsNorth() {
        Frame frame = new Frame(0, 0, 0, 90);
        assertArrayEquals(new double[] {-5, 0, 0}, frame.toWorld(0, 0, 5), 1e-9);
        assertArrayEquals(new double[] {0, 0, -3}, frame.toWorld(3, 0, 0), 1e-9);
    }

    @Test
    void yawIsRelativeToTheVenue() {
        assertEquals(120, new Frame(0, 0, 0, 90).worldYaw(30));
    }
}
