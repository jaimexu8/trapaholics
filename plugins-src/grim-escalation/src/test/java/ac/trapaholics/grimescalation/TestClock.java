package ac.trapaholics.grimescalation;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;

final class TestClock extends Clock {

    private Instant now;

    TestClock(long epochMs) {
        this.now = Instant.ofEpochMilli(epochMs);
    }

    void set(long epochMs) {
        now = Instant.ofEpochMilli(epochMs);
    }

    void advance(Duration d) {
        now = now.plus(d);
    }

    @Override
    public ZoneId getZone() {
        return ZoneOffset.UTC;
    }

    @Override
    public Clock withZone(ZoneId zone) {
        return this;
    }

    @Override
    public Instant instant() {
        return now;
    }
}
