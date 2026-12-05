package ac.trapaholics.predator;

import java.util.Locale;
import java.util.Optional;

public enum Phase {
    GLIMPSE(28, 40, 35, 60, 30 * 20, 10),
    WATCH(16, 24, 120, 180, 45 * 20, 12),
    STALK(18, 24, 140, 180, 60 * 20, 15),
    HUNT(12, 16, 150, 180, 15 * 20, 0);

    private final double minDistance;
    private final double maxDistance;
    private final double minBearing;
    private final double maxBearing;
    private final int timeoutTicks;
    private final int dreadGain;

    Phase(double minDistance, double maxDistance, double minBearing, double maxBearing, int timeoutTicks, int dreadGain) {
        this.minDistance = minDistance;
        this.maxDistance = maxDistance;
        this.minBearing = minBearing;
        this.maxBearing = maxBearing;
        this.timeoutTicks = timeoutTicks;
        this.dreadGain = dreadGain;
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
