package ac.trapaholics.rave.show;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class LaserMotionTest {
    private static Cue.Laser sweep(double spread, double phase) {
        return new Cue.Laser(0, "lasers", "red", Cue.Motion.SWEEP, -40, 40, -30, spread, 4_000, phase,
                Cue.Laser.FOREVER, 40, 0.15, false);
    }

    private static Cue.Laser aim(double spread) {
        return new Cue.Laser(0, "lasers", "red", Cue.Motion.AIM, 10, 10, -60, spread, 0, 0,
                Cue.Laser.FOREVER, 40, 0.15, false);
    }

    @Test
    void sweepIsATriangleWave() {
        Cue.Laser cue = sweep(0, 0);
        assertEquals(-40, LaserMotion.at(cue, 0, 1, 0).yaw(), 1e-9);
        assertEquals(0, LaserMotion.at(cue, 0, 1, 1_000).yaw(), 1e-9);
        assertEquals(40, LaserMotion.at(cue, 0, 1, 2_000).yaw(), 1e-9);
        assertEquals(0, LaserMotion.at(cue, 0, 1, 3_000).yaw(), 1e-9);
        assertEquals(-40, LaserMotion.at(cue, 0, 1, 4_000).yaw(), 1e-9);
        assertEquals(-30, LaserMotion.at(cue, 0, 1, 1_234).pitch(), 1e-9);
    }

    @Test
    void turnsEveryHalfPeriod() {
        Cue.Laser cue = sweep(0, 0);
        assertEquals(2_000, LaserMotion.nextTurn(cue, 0, 0));
        assertEquals(2_000, LaserMotion.nextTurn(cue, 0, 1_999));
        assertEquals(4_000, LaserMotion.nextTurn(cue, 0, 2_000));
        assertEquals(6_000, LaserMotion.nextTurn(cue, 0, 5_000));
    }

    @Test
    void phaseShiftsEachFixture() {
        Cue.Laser cue = sweep(0, 0.25);
        assertEquals(0, LaserMotion.at(cue, 1, 4, 0).yaw(), 1e-9);
        assertEquals(40, LaserMotion.at(cue, 2, 4, 0).yaw(), 1e-9);
        assertEquals(1_000, LaserMotion.nextTurn(cue, 1, 0));
        assertEquals(2_000, LaserMotion.nextTurn(cue, 2, 0));
        assertEquals(40, LaserMotion.at(cue, 1, 4, LaserMotion.nextTurn(cue, 1, 0)).yaw(), 1e-9);
    }

    @Test
    void linearMovesBetweenTurnsMatchTheWave() {
        Cue.Laser cue = sweep(10, 0.3);
        for (int fixture = 0; fixture < 4; fixture++) {
            long t = 0;
            for (int step = 0; step < 6; step++) {
                long turn = LaserMotion.nextTurn(cue, fixture, t);
                double from = LaserMotion.at(cue, fixture, 4, t).yaw();
                double to = LaserMotion.at(cue, fixture, 4, turn).yaw();
                long mid = (t + turn) / 2;
                double expected = from + (to - from) * (mid - t) / (double) (turn - t);
                assertEquals(expected, LaserMotion.at(cue, fixture, 4, mid).yaw(), 0.05);
                t = turn;
            }
        }
    }

    @Test
    void spreadFansTheGroup() {
        Cue.Laser cue = aim(30);
        assertEquals(-5, LaserMotion.at(cue, 0, 3, 0).yaw(), 1e-9);
        assertEquals(10, LaserMotion.at(cue, 1, 3, 0).yaw(), 1e-9);
        assertEquals(25, LaserMotion.at(cue, 2, 3, 0).yaw(), 1e-9);
        assertEquals(10, LaserMotion.at(cue, 0, 1, 0).yaw(), 1e-9);
        assertEquals(Long.MAX_VALUE, LaserMotion.nextTurn(cue, 0, 0));
    }
}
