package ac.trapaholics.rave.show;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class ShowRunnerTest {
    private static final Cue LASER = new Cue.Laser(1_000, "lasers", "red", Cue.Motion.AIM, 0, 0, -45, 0, 0, 0,
            Cue.Laser.FOREVER, 40, 0.15, false);
    private static final Cue FIREWORK = new Cue.Firework(2_000, "mortars", Cue.Shape.BALL, List.of(1), List.of(),
            20, false, false);
    private static final Cue BEACON = new Cue.Beacon(3_000, "beacons", "blue");
    private static final Show SHOW = new Show(List.of(BEACON, FIREWORK, LASER));

    private final ShowRunner runner = new ShowRunner();

    @Test
    void firesCuesAsTheirTimeArrives() {
        assertEquals(new ShowRunner.Step(true, List.of()), runner.advance(SHOW, 0, 0, false, 0));
        assertEquals(List.of(), runner.advance(SHOW, 0, 0, false, 999).cues());
        assertEquals(List.of(LASER), runner.advance(SHOW, 0, 0, false, 1_000).cues());
        assertEquals(List.of(FIREWORK, BEACON), runner.advance(SHOW, 0, 0, false, 3_500).cues());
        assertEquals(List.of(), runner.advance(SHOW, 0, 0, false, 9_000).cues());
    }

    @Test
    void joiningMidTrackReplaysOnlyStateCues() {
        ShowRunner.Step step = runner.advance(SHOW, 0, 0, false, 2_500);
        assertTrue(step.reset());
        assertEquals(List.of(LASER), step.cues());
        assertEquals(List.of(BEACON), runner.advance(SHOW, 0, 0, false, 3_000).cues());
    }

    @Test
    void newTrackResets() {
        runner.advance(SHOW, 0, 0, false, 5_000);
        ShowRunner.Step step = runner.advance(Show.EMPTY, 1, 0, false, 0);
        assertTrue(step.reset());
        assertEquals(List.of(), step.cues());
    }

    @Test
    void jumpResetsAndReplays() {
        runner.advance(SHOW, 0, 0, false, 500);
        ShowRunner.Step step = runner.advance(SHOW, 0, 1, false, 3_200);
        assertTrue(step.reset());
        assertEquals(List.of(LASER, BEACON), step.cues());
    }

    @Test
    void pauseResetsWithNothingAndStaysQuiet() {
        runner.advance(SHOW, 0, 0, false, 500);
        assertEquals(new ShowRunner.Step(true, List.of()), runner.advance(SHOW, 0, 0, true, 2_500));
        assertEquals(List.of(), runner.advance(SHOW, 0, 0, true, 2_500).cues());
    }

    @Test
    void forgetMakesTheNextStepAReset() {
        runner.advance(SHOW, 0, 0, false, 500);
        assertFalse(runner.advance(SHOW, 0, 0, false, 600).reset());
        runner.forget();
        assertTrue(runner.advance(SHOW, 0, 0, false, 700).reset());
    }
}
