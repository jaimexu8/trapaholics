package ac.trapaholics.predator;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.Set;
import org.junit.jupiter.api.Test;

class EligibilityTest {
    private static final PredatorSettings SETTINGS = new PredatorSettings(
            Set.of("survival"), 600, 0.05, Duration.ofMinutes(6),
            64, 160, 7, 80, 10.0, true, "", "");

    private static Eligibility.Conditions loneAtNight() {
        return new Eligibility.Conditions(true, true, true, 15, 15, 200, 500,
                Duration.ofMinutes(10).toMillis(), false, true);
    }

    private static Eligibility.Conditions with(boolean survival, boolean world, boolean night, int sky, int light,
                                               double others, double spawn, long since, boolean active, boolean render) {
        return new Eligibility.Conditions(survival, world, night, sky, light, others, spawn, since, active, render);
    }

    @Test
    void lonePlayerAtNightIsEligible() {
        assertTrue(Eligibility.eligible(loneAtNight(), SETTINGS));
    }

    @Test
    void darkCaveCountsDuringTheDay() {
        assertTrue(Eligibility.eligible(with(true, true, false, 0, 4, 200, 500, Long.MAX_VALUE, false, true), SETTINGS));
        assertFalse(Eligibility.eligible(with(true, true, false, 0, 12, 200, 500, Long.MAX_VALUE, false, true), SETTINGS));
        assertFalse(Eligibility.eligible(with(true, true, false, 15, 4, 200, 500, Long.MAX_VALUE, false, true), SETTINGS));
    }

    @Test
    void rejectsEachDisqualifyingCondition() {
        long ok = Long.MAX_VALUE;
        assertFalse(Eligibility.eligible(with(false, true, true, 15, 15, 200, 500, ok, false, true), SETTINGS));
        assertFalse(Eligibility.eligible(with(true, false, true, 15, 15, 200, 500, ok, false, true), SETTINGS));
        assertFalse(Eligibility.eligible(with(true, true, true, 15, 15, 30, 500, ok, false, true), SETTINGS));
        assertFalse(Eligibility.eligible(with(true, true, true, 15, 15, 200, 100, ok, false, true), SETTINGS));
        assertFalse(Eligibility.eligible(with(true, true, true, 15, 15, 200, 500, 60_000, false, true), SETTINGS));
        assertFalse(Eligibility.eligible(with(true, true, true, 15, 15, 200, 500, ok, true, true), SETTINGS));
        assertFalse(Eligibility.eligible(with(true, true, true, 15, 15, 200, 500, ok, false, false), SETTINGS));
    }

    @Test
    void nightIsDuskToDawn() {
        assertFalse(Eligibility.isNight(6000));
        assertFalse(Eligibility.isNight(12999));
        assertTrue(Eligibility.isNight(13000));
        assertTrue(Eligibility.isNight(18000));
        assertFalse(Eligibility.isNight(23000));
        assertTrue(Eligibility.isNight(24000 * 5 + 14000));
    }
}
