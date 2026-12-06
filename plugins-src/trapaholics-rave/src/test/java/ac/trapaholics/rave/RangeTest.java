package ac.trapaholics.rave;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class RangeTest {
    private static final double RADIUS = 64;
    private static final double MARGIN = 16;

    @Test
    void startsHearingInsideTheRadius() {
        assertTrue(Range.hears(false, true, 64 * 64, RADIUS, MARGIN));
        assertFalse(Range.hears(false, true, 65 * 65, RADIUS, MARGIN));
    }

    @Test
    void keepsHearingUntilPastTheExitMargin() {
        assertTrue(Range.hears(true, true, 80 * 80, RADIUS, MARGIN));
        assertFalse(Range.hears(true, true, 81 * 81, RADIUS, MARGIN));
    }

    @Test
    void neverHearsWithoutTheVenueChunk() {
        assertFalse(Range.hears(true, false, 0, RADIUS, MARGIN));
        assertFalse(Range.hears(false, false, 0, RADIUS, MARGIN));
    }
}
