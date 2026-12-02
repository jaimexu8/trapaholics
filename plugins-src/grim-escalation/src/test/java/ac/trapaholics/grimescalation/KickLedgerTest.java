package ac.trapaholics.grimescalation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ExecutionException;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class KickLedgerTest {

    private static final long NOW = 1_800_000_000_000L;
    private static final long DAY = Duration.ofDays(1).toMillis();
    private final UUID a = UUID.fromString("00000000-0000-0000-0000-00000000000a");
    private final UUID b = UUID.fromString("00000000-0000-0000-0000-00000000000b");

    @Test
    void roundTripPreservesEverything() {
        KickLedger ledger = new KickLedger();
        ledger.recordKick(a, "BrapChimp", new KickRecord(NOW - 5, "Misc", "FastBreak", "Suspicious activity \"quoted\" \u00e9"));
        ledger.recordKick(a, "BrapChimp", new KickRecord(NOW, "Combat", "AimDuplicateLook", "Unfair combat advantage"));
        ledger.recordBan(a, new BanRecord(NOW, NOW + 1000));
        ledger.recordKick(b, "XsisT_", new KickRecord(NOW - 1, "Simulation", "Simulation", "Unfair movement advantage"));

        KickLedger copy = KickLedger.fromJson(ledger.toJson());

        assertEquals(ledger.kicksSince(a, 0), copy.kicksSince(a, 0));
        assertEquals(ledger.kicksSince(b, 0), copy.kicksSince(b, 0));
        assertEquals(new BanRecord(NOW, NOW + 1000), copy.lastBan(a).orElseThrow());
        assertTrue(copy.lastBan(b).isEmpty());
        assertEquals("BrapChimp", copy.lastKnownName(a).orElseThrow());
        assertEquals(ledger.toJson(), copy.toJson());
    }

    @Test
    void pruneDropsKicksOlderThanSevenDays() {
        KickLedger ledger = new KickLedger();
        ledger.recordKick(a, "A", new KickRecord(NOW - 7 * DAY - 1, "Misc", "x", "r"));
        ledger.recordKick(a, "A", new KickRecord(NOW - 7 * DAY, "Misc", "y", "r"));
        ledger.recordKick(a, "A", new KickRecord(NOW - DAY, "Misc", "z", "r"));
        ledger.prune(NOW);
        List<KickRecord> kept = ledger.kicksSince(a, 0);
        assertEquals(List.of("y", "z"), kept.stream().map(KickRecord::check).toList());
    }

    @Test
    void pruneRemovesPlayersWithNothingLeftAndOldBans() {
        KickLedger ledger = new KickLedger();
        ledger.recordKick(a, "A", new KickRecord(NOW - 8 * DAY, "Misc", "x", "r"));
        ledger.recordBan(a, new BanRecord(NOW - 8 * DAY, NOW - 8 * DAY + 1000));
        ledger.recordKick(b, "B", new KickRecord(NOW - 8 * DAY, "Misc", "x", "r"));
        ledger.recordBan(b, new BanRecord(NOW - DAY, NOW));
        ledger.prune(NOW);
        assertTrue(ledger.lastKnownName(a).isEmpty());
        assertTrue(ledger.kicksSince(b, 0).isEmpty());
        assertEquals(new BanRecord(NOW - DAY, NOW), ledger.lastBan(b).orElseThrow());
        assertFalse(KickLedger.fromJson(ledger.toJson()).lastBan(a).isPresent());
    }

    @Test
    void kicksSinceFiltersByWindow() {
        KickLedger ledger = new KickLedger();
        ledger.recordKick(a, "A", new KickRecord(NOW - 2 * DAY, "Misc", "old", "r"));
        ledger.recordKick(a, "A", new KickRecord(NOW, "Misc", "new", "r"));
        assertEquals(1, ledger.kicksSince(a, NOW - DAY).size());
        assertTrue(ledger.kicksSince(b, 0).isEmpty());
    }

    @Test
    void storeWritesAndLoadsFromDisk(@TempDir Path dir) throws IOException, ExecutionException, InterruptedException {
        Path file = dir.resolve("sub").resolve("kicks.json");
        KickLedger ledger = new KickLedger();
        ledger.recordKick(a, "A", new KickRecord(NOW, "Misc", "x", "r"));
        try (LedgerStore store = new LedgerStore(file, Logger.getAnonymousLogger())) {
            assertTrue(store.load().kicksSince(a, 0).isEmpty());
            store.save(ledger.toJson()).get();
            assertEquals(ledger.toJson(), store.load().toJson());
        }
        try (var files = Files.list(file.getParent())) {
            assertEquals(List.of("kicks.json"), files.map(p -> p.getFileName().toString()).toList());
        }
    }

    @Test
    void storeSerializesWritesInSubmissionOrder(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("kicks.json");
        try (LedgerStore store = new LedgerStore(file, Logger.getAnonymousLogger())) {
            KickLedger ledger = new KickLedger();
            for (int i = 0; i < 50; i++) {
                ledger.recordKick(a, "A", new KickRecord(NOW + i, "Misc", "c" + i, "r"));
                store.save(ledger.toJson());
            }
            store.close();
            assertEquals(50, store.load().kicksSince(a, 0).size());
        }
    }

    @Test
    void storeQuarantinesCorruptJsonAndStartsEmpty(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("kicks.json");
        String corrupt = "{not valid json";
        Files.writeString(file, corrupt);
        TestClock clock = new TestClock(NOW);
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);

        try (LedgerStore store = new LedgerStore(file, logger, clock)) {
            KickLedger loaded = store.load();
            assertTrue(loaded.kicksSince(a, 0).isEmpty());
        }

        assertFalse(Files.exists(file));
        Path backup = dir.resolve("kicks.json.corrupt-" + NOW);
        assertTrue(Files.exists(backup));
        assertEquals(corrupt, Files.readString(backup));
    }

    @Test
    void storeQuarantinesNonObjectRoot(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("kicks.json");
        Files.writeString(file, "[1, 2, 3]");
        TestClock clock = new TestClock(NOW + 42);
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);

        try (LedgerStore store = new LedgerStore(file, logger, clock)) {
            assertTrue(store.load().kicksSince(a, 0).isEmpty());
        }

        assertFalse(Files.exists(file));
        assertEquals("[1, 2, 3]", Files.readString(dir.resolve("kicks.json.corrupt-" + (NOW + 42))));
    }

    @Test
    void fromJsonSkipsOnlyMalformedEntriesAndPreservesValidOnes() {
        String mixed = """
                {
                  "players": {
                    "not-a-uuid": { "name": "BadKey", "kicks": [] },
                    "00000000-0000-0000-0000-00000000000c": "not-an-object",
                    "00000000-0000-0000-0000-00000000000a": {
                      "name": "BrapChimp",
                      "kicks": [
                        { "at": 1800000000000, "group": "Misc", "check": "FastBreak", "reason": "r1" },
                        { "at": "oops", "group": "Misc", "check": "Broken", "reason": "r2" },
                        { "group": "MissingAt", "check": "x", "reason": "r3" },
                        "not-an-object",
                        { "at": 1800000001000, "group": "Combat", "check": "Aim", "reason": "r4" }
                      ],
                      "lastBan": { "at": "bad", "until": 1800000005000 }
                    },
                    "00000000-0000-0000-0000-00000000000b": {
                      "name": "XsisT_",
                      "kicks": [
                        { "at": 1800000002000, "group": "Simulation", "check": "Simulation", "reason": "r5" }
                      ],
                      "lastBan": { "at": 1800000002000, "until": 1800043202000 }
                    }
                  }
                }
                """;
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);

        KickLedger ledger = KickLedger.fromJson(mixed, logger);

        assertEquals(List.of("FastBreak", "Aim"),
                ledger.kicksSince(a, 0).stream().map(KickRecord::check).toList());
        assertTrue(ledger.lastBan(a).isEmpty());
        assertEquals("BrapChimp", ledger.lastKnownName(a).orElseThrow());

        assertEquals(List.of("Simulation"),
                ledger.kicksSince(b, 0).stream().map(KickRecord::check).toList());
        assertEquals(new BanRecord(1800000002000L, 1800043202000L), ledger.lastBan(b).orElseThrow());
    }
}
