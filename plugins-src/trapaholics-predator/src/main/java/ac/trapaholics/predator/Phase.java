package ac.trapaholics.predator;

import java.util.Locale;
import java.util.Optional;

public enum Phase {
    GLIMPSE(18, 26, 32, 48, 30 * 20, 10, true),
    WATCH(12, 18, 130, 180, 45 * 20, 12, true),
    STALK(16, 22, 140, 180, 60 * 20, 15, false),
    HUNT(16, 22, 0, 25, 15 * 20, 0, true);

    private final double minDistance;
    private final double maxDistance;
    private final double minBearing;
    private final double maxBearing;
    private final int timeoutTicks;
    private final int dreadGain;
    private final boolean needsSight;

    Phase(double minDistance, double maxDistance, double minBearing, double maxBearing,
          int timeoutTicks, int dreadGain, boolean needsSight) {
        this.minDistance = minDistance;
        this.maxDistance = maxDistance;
        this.minBearing = minBearing;
        this.maxBearing = maxBearing;
        this.timeoutTicks = timeoutTicks;
        this.dreadGain = dreadGain;
        this.needsSight = needsSight;
    }

    public double minDistance() {
        return minDistance;
    }

    public double maxDistance() {
        return maxDistance;
    }

    public double minBearing() {
        return minBearing;
    }

    public double maxBearing() {
        return maxBearing;
    }

    public int timeoutTicks() {
        return timeoutTicks;
    }

    public int dreadGain() {
        return dreadGain;
    }

    public boolean needsSight() {
        return needsSight;
    }

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }

    public static Optional<Phase> parse(String id) {
        for (Phase phase : values()) {
            if (phase.id().equalsIgnoreCase(id)) {
                return Optional.of(phase);
            }
        }
        return Optional.empty();
    }
}
