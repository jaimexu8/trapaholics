package ac.trapaholics.grimescalation;

import java.time.Clock;
import java.time.Duration;
import java.util.Collection;

public final class EscalationPolicy {

    private final Clock clock;
    private final int kicksBeforeBan;
    private final long windowMs;

    public EscalationPolicy(Clock clock, int kicksBeforeBan, Duration window) {
        this.clock = clock;
        this.kicksBeforeBan = kicksBeforeBan;
        this.windowMs = window.toMillis();
    }

    public boolean shouldBan(Collection<Long> kickTimesMs) {
        return shouldBan(kickTimesMs, clock.millis());
    }

    public boolean shouldBan(Collection<Long> kickTimesMs, long nowMs) {
        long since = windowStart(nowMs);
        return kickTimesMs.stream().filter(t -> t >= since).count() >= kicksBeforeBan;
    }

    public long windowStart(long nowMs) {
        return nowMs - windowMs;
    }
}
