package ac.trapaholics.rave.show;

// Where laser i of n in a group points. A sweep is a triangle wave between two yaws, so moving
// linearly from one turning point to the next (what the client's interpolation does) is exact.
public final class LaserMotion {
    public record Aim(double yaw, double pitch) {
    }

    private LaserMotion() {
    }

    public static Aim at(Cue.Laser cue, int index, int count, long elapsedMs) {
        double yaw = cue.yawFrom() + spreadOffset(cue, index, count);
        if (cue.motion() == Cue.Motion.SWEEP) {
            double u = cycle(cue, index, elapsedMs);
            double wave = u < 0.5 ? u * 2 : 2 - u * 2;
            yaw += (cue.yawTo() - cue.yawFrom()) * wave;
        }
        return new Aim(yaw, cue.pitch());
    }

    // The first turning point strictly after elapsedMs, or Long.MAX_VALUE if the laser never moves.
    public static long nextTurn(Cue.Laser cue, int index, long elapsedMs) {
        if (cue.motion() != Cue.Motion.SWEEP) {
            return Long.MAX_VALUE;
        }
        double halfPeriods = 2 * ((double) elapsedMs / cue.periodMs() + cue.phase() * index);
        long k = (long) Math.floor(halfPeriods) + 1;
        long turn = (long) Math.ceil((k / 2.0 - cue.phase() * index) * cue.periodMs());
        return turn > elapsedMs ? turn : turn + cue.periodMs() / 2;
    }

    private static double cycle(Cue.Laser cue, int index, long elapsedMs) {
        double u = (double) elapsedMs / cue.periodMs() + cue.phase() * index;
        return u - Math.floor(u);
    }

    private static double spreadOffset(Cue.Laser cue, int index, int count) {
        return count <= 1 ? 0 : cue.spread() * ((double) index / (count - 1) - 0.5);
    }
}
