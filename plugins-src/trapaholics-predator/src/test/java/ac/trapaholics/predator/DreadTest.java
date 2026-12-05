package ac.trapaholics.predator;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class DreadTest {
    private static final int HUNT_DREAD = 80;

    @Test
    void escalatesPhasesWithDread() {
        assertEquals(Phase.GLIMPSE, Dread.phaseFor(0, true, HUNT_DREAD));
        assertEquals(Phase.GLIMPSE, Dread.phaseFor(24, true, HUNT_DREAD));
        assertEquals(Phase.WATCH, Dread.phaseFor(25, true, HUNT_DREAD));
        assertEquals(Phase.STALK, Dread.phaseFor(50, true, HUNT_DREAD));
        assertEquals(Phase.HUNT, Dread.phaseFor(80, true, HUNT_DREAD));
    }

    @Test
    void onlyHuntsInTheDark() {
        assertEquals(Phase.STALK, Dread.phaseFor(100, false, HUNT_DREAD));
        assertEquals(Phase.HUNT, Dread.phaseFor(100, true, HUNT_DREAD));
    }

    @Test
    void encountersRaiseDreadAndTimeoutsRaiseItLess() {
        assertEquals(10, Dread.after(0, Phase.GLIMPSE, Outcome.SEEN));
        assertEquals(5, Dread.after(0, Phase.GLIMPSE, Outcome.TIMEOUT));
        assertEquals(65, Dread.after(50, Phase.STALK, Outcome.CLOSE));
    }

    @Test
    void cancelledEncountersLeaveDreadAlone() {
        assertEquals(42, Dread.after(42, Phase.STALK, Outcome.CANCELLED));
        assertEquals(90, Dread.after(90, Phase.HUNT, Outcome.CANCELLED));
    }

    @Test
    void huntResetsDreadWhetherItLandsOrNot() {
        assertEquals(Dread.AFTER_HUNT, Dread.after(95, Phase.HUNT, Outcome.STRUCK));
        assertEquals(Dread.AFTER_HUNT, Dread.after(95, Phase.HUNT, Outcome.TIMEOUT));
    }

    @Test
    void dreadIsClamped() {
        assertEquals(Dread.MAX, Dread.after(98, Phase.STALK, Outcome.SEEN));
        assertEquals(0, Dread.clamp(-5));
    }
}
