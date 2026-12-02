package ac.trapaholics.grimescalation;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.Duration;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ReplayTest {

    private static final ZoneId EST = ZoneId.of("America/New_York");
    private static final long HOUR = Duration.ofHours(1).toMillis();

    private record Kick(String player, String at) {
        long ms() {
            return LocalDateTime.parse(at).atZone(EST).toInstant().toEpochMilli();
        }
    }

    private static final List<Kick> TIMELINE = List.of(
            new Kick("BrapChimp", "2026-11-30T20:27:41"),
            new Kick("XsisT_", "2026-11-30T20:32:30"),
            new Kick("BrapChimp", "2026-11-30T20:38:34"),
            new Kick("BrapChimp", "2026-12-01T09:48:27"),
            new Kick("XsisT_", "2026-12-01T20:03:10"),
            new Kick("BrapChimp", "2026-12-02T05:59:29"));

    @Test
    void section44TimelineProducesThreeBrapChimpBansAndOneXsisTBan() {
        TestClock clock = new TestClock(TIMELINE.get(0).ms());
        FakePlatform platform = new FakePlatform();
        EscalationConfig config = new EscalationConfig("", "tok", 2, 24, 12, 300);
        EscalationService service = new EscalationService(clock, config, new KickLedger(), new FlagContext(300_000), platform);
        UUID brap = platform.join("BrapChimp");
        UUID xsist = platform.join("XsisT_");

        for (Kick k : TIMELINE) {
            clock.set(k.ms());
            service.onJoin(brap);
            service.onJoin(xsist);
            service.handleKick(k.player(), "Group", "Check", "Reason");
        }

        assertEquals(3, platform.bans.stream().filter(b -> b.uuid().equals(brap)).count());
        assertEquals(1, platform.bans.stream().filter(b -> b.uuid().equals(xsist)).count());
        assertEquals(2, platform.kicks.size());
        assertEquals(6, platform.posts.stream().filter(p -> p.startsWith("**Grim kick:**")).count());
        assertEquals(4, platform.posts.stream().filter(p -> p.startsWith("**Grim ban:**")).count());
    }

    @Test
    void banUntilIsTwelveHoursAfterBanningKick() {
        TestClock clock = new TestClock(TIMELINE.get(0).ms());
        FakePlatform platform = new FakePlatform();
        KickLedger ledger = new KickLedger();
        EscalationConfig config = new EscalationConfig("", "tok", 2, 24, 12, 300);
        EscalationService service = new EscalationService(clock, config, ledger, new FlagContext(300_000), platform);
        UUID brap = platform.join("BrapChimp");
        for (Kick k : TIMELINE.stream().filter(k -> k.player().equals("BrapChimp")).limit(2).toList()) {
            clock.set(k.ms());
            service.onJoin(brap);
            service.handleKick("BrapChimp", "Combat", "AimDuplicateLook", "Unfair combat advantage");
        }
        BanRecord ban = ledger.lastBan(brap).orElseThrow();
        assertEquals(LocalDateTime.parse("2026-11-30T20:38:34").atZone(EST).toInstant().toEpochMilli(), ban.at());
        assertEquals(LocalDateTime.parse("2026-12-01T08:38:34").atZone(EST).toInstant().toEpochMilli(), ban.until());
        assertEquals(12 * HOUR, ban.until() - ban.at());
    }
}
