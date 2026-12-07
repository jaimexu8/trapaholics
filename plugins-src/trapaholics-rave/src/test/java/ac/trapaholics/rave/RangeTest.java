package ac.trapaholics.rave;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class RangeTest {
    private static final double RADIUS = 76;
    private static final double MARGIN = 4;

    @Test
    void startsHearingInsideTheRadius() {
        assertTrue(Range.hears(false, true, 76 * 76, RADIUS, MARGIN));
        assertFalse(Range.hears(false, true, 77 * 77, RADIUS, MARGIN));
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
