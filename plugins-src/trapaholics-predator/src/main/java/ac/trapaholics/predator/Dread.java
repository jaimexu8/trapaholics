package ac.trapaholics.predator;

public final class Dread {
    public static final int MAX = 100;
    public static final int AFTER_HUNT = 40;

    private static final int WATCH_FROM = 25;
    private static final int STALK_FROM = 50;

    private Dread() {
    }

    public static Phase phaseFor(int dread, boolean inDark, int huntDread) {
        if (dread >= huntDread && inDark) {
            return Phase.HUNT;
        }
        if (dread >= STALK_FROM) {
            return Phase.STALK;
        }
        if (dread >= WATCH_FROM) {
            return Phase.WATCH;
        }
        return Phase.GLIMPSE;
    }

    public static int after(int dread, Phase phase, Outcome outcome) {
        if (outcome == Outcome.CANCELLED) {
            return dread;
        }
        if (phase == Phase.HUNT) {
            return AFTER_HUNT;
        }
        int gain = outcome == Outcome.TIMEOUT ? phase.dreadGain() / 2 : phase.dreadGain();
        return clamp(dread + gain);
    }

    public static int clamp(int dread) {
        return Math.max(0, Math.min(MAX, dread));
    }
}
