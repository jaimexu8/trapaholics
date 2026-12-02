package ac.trapaholics.grimescalation;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import org.junit.jupiter.api.Test;

class EscalationPolicyTest {

    private static final long NOW = 1_800_000_000_000L;
    private static final long HOUR = Duration.ofHours(1).toMillis();
    private final TestClock clock = new TestClock(NOW);
    private final EscalationPolicy policy = new EscalationPolicy(clock, 2, Duration.ofHours(24));

    @Test
    void noKicksNoBan() {
        assertFalse(policy.shouldBan(List.of()));
    }

    @Test
    void singleKickDoesNotBan() {
        assertFalse(policy.shouldBan(List.of(NOW)));
    }

    @Test
    void twoKicks23h59mApartBan() {
        long first = NOW - Duration.ofHours(23).plusMinutes(59).toMillis();
        assertTrue(policy.shouldBan(List.of(first, NOW)));
    }

    @Test
    void twoKicksExactly24hApartBan() {
        assertTrue(policy.shouldBan(List.of(NOW - 24 * HOUR, NOW)));
    }

    @Test
    void twoKicks24hPlus1msApartDoNotBan() {
        assertFalse(policy.shouldBan(List.of(NOW - 24 * HOUR - 1, NOW)));
    }

    @Test
    void usesInjectedClockForNow() {
        long first = NOW;
        clock.advance(Duration.ofHours(23));
        assertTrue(policy.shouldBan(List.of(first, clock.millis())));
        clock.advance(Duration.ofHours(2));
        assertFalse(policy.shouldBan(List.of(first, clock.millis())));
    }

    @Test
    void threeKicksWithOnlyOneInsideWindowDoNotBan() {
        assertFalse(policy.shouldBan(List.of(NOW - 50 * HOUR, NOW - 30 * HOUR, NOW)));
    }

    @Test
    void thresholdIsConfigurable() {
        EscalationPolicy three = new EscalationPolicy(clock, 3, Duration.ofHours(24));
        assertFalse(three.shouldBan(List.of(NOW - HOUR, NOW)));
        assertTrue(three.shouldBan(List.of(NOW - 2 * HOUR, NOW - HOUR, NOW)));
    }
}
