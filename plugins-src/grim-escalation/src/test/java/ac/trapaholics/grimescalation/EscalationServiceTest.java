package ac.trapaholics.grimescalation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class EscalationServiceTest {

    private static final long T0 = 1_800_000_000_000L;
    private static final String REASON = "Unfair combat advantage";

    private final EscalationConfig config = new EscalationConfig("", "tok", 2, 24, 12, 300);
    private final TestClock clock = new TestClock(T0);
    private final FakePlatform platform = new FakePlatform();
    private final KickLedger ledger = new KickLedger();
    private final FlagContext flags = new FlagContext(300_000);
    private EscalationService service;
    private UUID uuid;

    @BeforeEach
    void setUp() {
        service = new EscalationService(clock, config, ledger, flags, platform);
        uuid = platform.join("Cheater");
    }

    private EscalationService.Outcome kick() {
        return service.handleKick("Cheater", "Combat", "AimDuplicateLook", REASON);
    }

    private void rejoin() {
        service.onJoin(uuid);
        platform.join("Cheater");
    }

    @Test
    void firstKickKicksWithReasonAndPostsOnce() {
        assertEquals(EscalationService.Outcome.KICKED, kick());
        assertEquals(List.of(new FakePlatform.Kick(uuid, REASON)), platform.kicks);
        assertTrue(platform.bans.isEmpty());
        assertEquals(1, platform.posts.size());
        assertTrue(platform.posts.get(0).startsWith("**Grim kick:** Cheater"));
        assertEquals(1, platform.persisted.size());
    }

    @Test
    void secondKickWithinWindowBansInsteadOfKicking() {
        kick();
        clock.advance(Duration.ofHours(1));
        rejoin();
        assertEquals(EscalationService.Outcome.BANNED, kick());
        assertEquals(1, platform.kicks.size());
        assertEquals(List.of(new FakePlatform.Ban(uuid,
                "Cheating detected (2 anticheat kicks in 24h). Ban expires in 12 hours.", Duration.ofHours(12))),
                platform.bans);
        assertEquals(List.of("post", "kick", "post", "ban", "post"), platform.events);
        assertTrue(platform.posts.get(2).startsWith("**Grim ban:** Cheater"));
    }

    @Test
    void secondKick24hPlus1msLaterDoesNotBan() {
        kick();
        clock.advance(Duration.ofHours(24).plusMillis(1));
        rejoin();
        assertEquals(EscalationService.Outcome.KICKED, kick());
        assertTrue(platform.bans.isEmpty());
    }

    @Test
    void secondKick23h59mLaterBans() {
        kick();
        clock.advance(Duration.ofHours(23).plusMinutes(59));
        rejoin();
        assertEquals(EscalationService.Outcome.BANNED, kick());
    }

    @Test
    void kickAfterBanExpiryWithin24hOfPreviousKickBansAgain() {
        kick();
        clock.advance(Duration.ofMinutes(10));
        rejoin();
        assertEquals(EscalationService.Outcome.BANNED, kick());
        clock.advance(Duration.ofHours(12).plusMinutes(1));
        rejoin();
        assertEquals(EscalationService.Outcome.BANNED, kick());
        assertEquals(2, platform.bans.size());
    }

    @Test
    void kickAfterBanExpiryOutside24hOfAllKicksDoesNotBan() {
        kick();
        clock.advance(Duration.ofMinutes(10));
        rejoin();
        kick();
        clock.advance(Duration.ofHours(24).plusMinutes(11));
        rejoin();
        assertEquals(EscalationService.Outcome.KICKED, kick());
        assertEquals(1, platform.bans.size());
    }

    @Test
    void duplicateKickInSameSessionIsIgnored() {
        assertEquals(EscalationService.Outcome.KICKED, kick());
        assertEquals(EscalationService.Outcome.IGNORED_DUPLICATE,
                service.handleKick("Cheater", "Misc", "FastBreak", "Suspicious activity"));
        assertEquals(1, platform.kicks.size());
        assertEquals(1, platform.posts.size());
        assertEquals(1, ledger.kicksSince(uuid, 0).size());
        assertTrue(platform.bans.isEmpty());
    }

    @Test
    void joinClearsDuplicateSuppression() {
        kick();
        service.onJoin(uuid);
        assertEquals(EscalationService.Outcome.BANNED, kick());
    }

    @Test
    void offlinePlayerIsIgnoredAndNotRecorded() {
        platform.leave("Cheater");
        assertEquals(EscalationService.Outcome.IGNORED_OFFLINE, kick());
        assertTrue(platform.kicks.isEmpty());
        assertTrue(platform.posts.isEmpty());
        assertTrue(ledger.kicksSince(uuid, 0).isEmpty());
        platform.join("Cheater");
        assertEquals(EscalationService.Outcome.KICKED, kick());
    }

    @Test
    void unknownPlayerIsIgnored() {
        assertEquals(EscalationService.Outcome.IGNORED_OFFLINE, service.handleKick("Nobody", "Misc", "x", "y"));
    }

    @Test
    void banIsRecordedInLedger() {
        kick();
        rejoin();
        kick();
        BanRecord ban = ledger.lastBan(uuid).orElseThrow();
        assertEquals(clock.millis(), ban.at());
        assertEquals(clock.millis() + Duration.ofHours(12).toMillis(), ban.until());
    }

    @Test
    void kickMessageIncludesFlagContextAndGroupThreshold() throws Exception {
        platform.rules = GroupRules.parse("""
                Punishments:
                  Combat:
                    checks: ["Interact", "Aim"]
                    commands:
                      - "10:0 grimescalate kick %player% Combat %check_name% Unfair combat advantage"
                """);
        for (int i = 0; i < 10; i++) {
            flags.record(uuid, "AimDuplicateLook", T0 - 1000);
        }
        kick();
        String msg = platform.posts.get(0);
        assertTrue(msg.contains("Triggered by: Combat group, AimDuplicateLook (10 Combat flags in 5 min, kick threshold 10)"), msg);
        assertTrue(msg.contains("Flags in last 5 min: AimDuplicateLook 10"), msg);
    }

    @Test
    void kickMessageCountsAlternativeCheckNamesInGroup() throws Exception {
        platform.rules = GroupRules.parse("""
                Punishments:
                  Knockback:
                    checks: ["Knockback", "Explosion"]
                    commands:
                      - "30:0 grimescalate kick %player% Knockback %check_name% Unfair combat advantage"
                """);
        for (int i = 0; i < 30; i++) {
            flags.record(uuid, "AntiKB", "Knockback", T0 - 1000);
        }
        service.handleKick("Cheater", "Knockback", "AntiKB", REASON);
        String msg = platform.posts.get(0);
        assertTrue(msg.contains("Triggered by: Knockback group, AntiKB (30 Knockback flags in 5 min, kick threshold 30)"), msg);
        assertTrue(msg.contains("Flags in last 5 min: AntiKB 30"), msg);
    }

    @Test
    void joinClearsLateFlagsRecordedAfterQuit() {
        flags.record(uuid, "FastBreak", T0 - 2000);
        service.onQuit(uuid);
        flags.record(uuid, "Simulation", T0 - 1000);
        service.onJoin(uuid);
        kick();
        assertTrue(platform.posts.get(0).contains("Flags in last 5 min: none\n"), platform.posts.get(0));
    }

    @Test
    void quitClearsDuplicateSuppressionAndFlags() {
        flags.record(uuid, "FastBreak", T0 - 1000);
        assertEquals(EscalationService.Outcome.KICKED, kick());
        service.onQuit(uuid);
        assertTrue(flags.snapshot(uuid, T0).isEmpty());
        assertEquals(EscalationService.Outcome.BANNED, kick());
    }
}
