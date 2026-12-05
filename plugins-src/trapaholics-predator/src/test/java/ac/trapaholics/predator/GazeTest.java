package ac.trapaholics.predator;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class GazeTest {
    private static boolean run(Gaze gaze, boolean seen, int ticks) {
        boolean vanish = false;
        for (int i = 0; i < ticks && !vanish; i++) {
            vanish = gaze.tick(seen);
        }
        return vanish;
    }

    @Test
    void staysWhileUnnoticed() {
        Gaze gaze = new Gaze(10, 40, 4);
        assertFalse(run(gaze, false, 1000));
        assertFalse(gaze.noticed());
    }

    @Test
    void glancingAwayBeforeNoticingDoesNotEndIt() {
        Gaze gaze = new Gaze(10, 40, 4);
        assertFalse(run(gaze, true, 5));
        assertFalse(run(gaze, false, 100));
    }

    @Test
    void vanishesWhenYouLookAwayAfterNoticing() {
        Gaze gaze = new Gaze(10, 40, 4);
        assertFalse(run(gaze, true, 10));
        assertTrue(gaze.noticed());
        assertFalse(run(gaze, false, 3));
        assertTrue(gaze.tick(false));
    }

    @Test
    void lookingBackResetsTheLookAwayCount() {
        Gaze gaze = new Gaze(10, 40, 4);
        run(gaze, true, 10);
        run(gaze, false, 3);
        assertFalse(gaze.tick(true));
        assertFalse(run(gaze, false, 3));
    }

    @Test
    void vanishesAfterBeingStaredAtTooLong() {
        Gaze gaze = new Gaze(10, 40, 4);
        assertFalse(run(gaze, true, 39));
        assertTrue(gaze.tick(true));
    }

    @Test
    void huntIgnoresTheGaze() {
        Gaze gaze = Gaze.forPhase(Phase.HUNT);
        assertFalse(run(gaze, true, 10_000));
        assertFalse(run(gaze, false, 10_000));
    }
}
