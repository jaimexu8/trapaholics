package ac.trapaholics.predator;

final class Gaze {
    private final int noticeTicks;
    private final int maxSeenTicks;
    private final int lookAwayTicks;

    private int seenTicks;
    private int awayTicks;

    Gaze(int noticeTicks, int maxSeenTicks, int lookAwayTicks) {
        this.noticeTicks = noticeTicks;
        this.maxSeenTicks = maxSeenTicks;
        this.lookAwayTicks = lookAwayTicks;
    }

    static Gaze forPhase(Phase phase) {
        return switch (phase) {
            case GLIMPSE -> new Gaze(10, 40, 4);
            case WATCH -> new Gaze(10, 80, 6);
            case STALK -> new Gaze(20, 100, 4);
            case HUNT -> new Gaze(Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE);
        };
    }

    boolean noticed() {
        return seenTicks >= noticeTicks;
    }

    boolean tick(boolean seen) {
        if (seen) {
            seenTicks++;
            awayTicks = 0;
            return seenTicks >= maxSeenTicks;
        }
        return noticed() && ++awayTicks >= lookAwayTicks;
    }
}
