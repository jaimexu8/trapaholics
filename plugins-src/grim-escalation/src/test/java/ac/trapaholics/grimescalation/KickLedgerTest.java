package ac.trapaholics.grimescalation;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.channels.ClosedByInterruptException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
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

    private static Logger capturingLogger(List<LogRecord> records) {
        return capturingLogger(records, null);
    }

    private static Logger capturingLogger(List<LogRecord> records, CountDownLatch severeLogged) {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord record) {
                synchronized (records) {
                    records.add(record);
                }
                if (severeLogged != null && record.getLevel() == Level.SEVERE) {
                    severeLogged.countDown();
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        return logger;
    }

    @Test
    void storeQuarantinesInvalidUtf8BytesAndStartsEmpty(@TempDir Path dir) throws IOException {
        Path file = dir.resolve("kicks.json");
        byte[] invalidUtf8 = new byte[] {(byte) 0xFF, (byte) 0xFE, (byte) 0x80, (byte) 0xC3, 0x28};
        Files.write(file, invalidUtf8);
        TestClock clock = new TestClock(NOW + 99);
        List<LogRecord> logs = new ArrayList<>();

        try (LedgerStore store = new LedgerStore(file, capturingLogger(logs), clock)) {
            assertTrue(store.load().kicksSince(a, 0).isEmpty());
        }

        assertFalse(Files.exists(file));
        Path backup = dir.resolve("kicks.json.corrupt-" + (NOW + 99));
        assertTrue(Files.exists(backup));
        assertArrayEquals(invalidUtf8, Files.readAllBytes(backup));
        assertTrue(logs.stream().anyMatch(r -> r.getLevel() == Level.SEVERE));
    }

    @Test
    void storeTransientWriteFailureRecoversOnCloseAndCompletesFutureNormally(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("kicks.json");
        KickLedger ledger = new KickLedger();
        ledger.recordKick(a, "A", new KickRecord(NOW, "Misc", "x", "r"));
        String json = ledger.toJson();

        AtomicInteger attempts = new AtomicInteger();
        List<LogRecord> logs = new ArrayList<>();
        CountDownLatch severeLogged = new CountDownLatch(1);
        LedgerStore store = new LedgerStore(file, capturingLogger(logs, severeLogged), new TestClock(NOW),
                (p, content) -> {
                    if (attempts.incrementAndGet() == 1) {
                        throw new IOException("simulated disk full");
                    }
                    LedgerStore.writeAtomic(p, content);
                }, Duration.ofSeconds(5));

        Future<?> future = store.save(json);
        assertTrue(severeLogged.await(5, TimeUnit.SECONDS));
        assertFalse(future.isDone());
        assertFalse(Files.exists(file));

        store.close();
        assertTrue(future.isDone());
        future.get(0, TimeUnit.SECONDS);
        assertEquals(2, attempts.get());
        assertEquals(json, store.load().toJson());
    }

    @Test
    void storeFailingWriteReplacedByNewerSnapshotCompletesBothFutures(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("kicks.json");
        KickLedger first = new KickLedger();
        first.recordKick(a, "A", new KickRecord(NOW, "Misc", "c1", "r"));
        KickLedger second = new KickLedger();
        second.recordKick(a, "A", new KickRecord(NOW, "Misc", "c1", "r"));
        second.recordKick(a, "A", new KickRecord(NOW + 1, "Combat", "c2", "r"));

        AtomicInteger attempts = new AtomicInteger();
        List<LogRecord> logs = new ArrayList<>();
        CountDownLatch severeLogged = new CountDownLatch(1);
        try (LedgerStore store = new LedgerStore(file, capturingLogger(logs, severeLogged), new TestClock(NOW),
                (p, content) -> {
                    if (attempts.incrementAndGet() == 1) {
                        throw new IOException("transient");
                    }
                    LedgerStore.writeAtomic(p, content);
                }, Duration.ofSeconds(5))) {
            Future<?> f1 = store.save(first.toJson());
            assertTrue(severeLogged.await(5, TimeUnit.SECONDS));
            assertFalse(f1.isDone());

            Future<?> f2 = store.save(second.toJson());
            f2.get(5, TimeUnit.SECONDS);
            f1.get(5, TimeUnit.SECONDS);
            assertEquals(second.toJson(), store.load().toJson());
        }
    }

    @Test
    void storeFailingWriteOnUnwritableTargetFailsFutureOnClose(@TempDir Path dir) throws Exception {
        Path blockingFile = dir.resolve("not-a-directory");
        Files.writeString(blockingFile, "blocker");
        Path file = blockingFile.resolve("kicks.json");
        List<LogRecord> logs = new ArrayList<>();
        CountDownLatch severeLogged = new CountDownLatch(1);

        LedgerStore store = new LedgerStore(file, capturingLogger(logs, severeLogged), new TestClock(NOW));
        Future<?> f = store.save("{\"players\":{}}");
        assertTrue(severeLogged.await(5, TimeUnit.SECONDS));
        assertFalse(f.isDone());

        store.close();
        assertTrue(f.isDone());
        ExecutionException ex = assertThrows(ExecutionException.class, () -> f.get(0, TimeUnit.SECONDS));
        assertTrue(ex.getCause() instanceof UncheckedIOException);
        assertTrue(logs.stream().anyMatch(r -> r.getLevel() == Level.SEVERE));
    }

    @Test
    void storeSerializesConcurrentAllocationAndPublication(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("kicks.json");
        KickLedger first = new KickLedger();
        first.recordKick(a, "A", new KickRecord(NOW, "Misc", "c1", "r"));
        KickLedger second = new KickLedger();
        second.recordKick(a, "A", new KickRecord(NOW, "Misc", "c1", "r"));
        second.recordKick(a, "A", new KickRecord(NOW + 1, "Combat", "c2", "r"));

        CountDownLatch threadAAllocated = new CountDownLatch(1);
        CountDownLatch releaseA = new CountDownLatch(1);
        List<String> written = new CopyOnWriteArrayList<>();
        AtomicReference<Thread> threadARef = new AtomicReference<>();

        LedgerStore store = new LedgerStore(file, capturingLogger(new ArrayList<>()), new TestClock(NOW),
                (p, content) -> {
                    written.add(content);
                    LedgerStore.writeAtomic(p, content);
                }, Duration.ofSeconds(5), () -> {
                    if (Thread.currentThread() == threadARef.get()) {
                        threadAAllocated.countDown();
                        try {
                            assertTrue(releaseA.await(5, TimeUnit.SECONDS));
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                        }
                    }
                });

        String firstJson = first.toJson();
        String secondJson = second.toJson();
        AtomicReference<Future<?>> fA = new AtomicReference<>();
        AtomicReference<Future<?>> fB = new AtomicReference<>();
        Thread threadA = new Thread(() -> fA.set(store.save(firstJson)), "saver-A");
        threadARef.set(threadA);
        Thread threadB = new Thread(() -> fB.set(store.save(secondJson)), "saver-B");

        try {
            threadA.start();
            assertTrue(threadAAllocated.await(5, TimeUnit.SECONDS));

            threadB.start();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
            while (threadB.getState() != Thread.State.BLOCKED && System.nanoTime() < deadline) {
                Thread.sleep(1);
            }
            assertEquals(Thread.State.BLOCKED, threadB.getState());
            assertTrue(written.isEmpty());
        } finally {
            releaseA.countDown();
        }
        threadA.join(5000);
        threadB.join(5000);
        assertFalse(threadA.isAlive());
        assertFalse(threadB.isAlive());
        store.close();

        assertTrue(fA.get().isDone());
        assertTrue(fB.get().isDone());
        fA.get().get(0, TimeUnit.SECONDS);
        fB.get().get(0, TimeUnit.SECONDS);
        assertEquals(secondJson, store.load().toJson());
        assertEquals(secondJson, written.get(written.size() - 1));
    }

    @Test
    void storeRejectsSaveAfterClose(@TempDir Path dir) {
        Path file = dir.resolve("kicks.json");
        LedgerStore store = new LedgerStore(file, capturingLogger(new ArrayList<>()), new TestClock(NOW));
        store.close();
        assertThrows(RejectedExecutionException.class, () -> store.save("{\"players\":{}}"));
    }

    @Test
    void storeWritesOffCallingThreadDuringNormalOperation(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("kicks.json");
        String callerThread = Thread.currentThread().getName();
        AtomicReference<String> writerThread = new AtomicReference<>();
        try (LedgerStore store = new LedgerStore(file, capturingLogger(new ArrayList<>()), new TestClock(NOW),
                (p, content) -> {
                    writerThread.set(Thread.currentThread().getName());
                    LedgerStore.writeAtomic(p, content);
                }, Duration.ofSeconds(5))) {
            store.save("{\"players\":{}}").get(5, TimeUnit.SECONDS);
        }
        assertEquals("GrimEscalation-ledger", writerThread.get());
        assertNotEquals(callerThread, writerThread.get());
    }

    @Test
    void storeCloseFlushesFinalSnapshotWhenWriterIsSlow(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("kicks.json");
        KickLedger first = new KickLedger();
        first.recordKick(a, "A", new KickRecord(NOW, "Misc", "c1", "r"));
        KickLedger second = new KickLedger();
        second.recordKick(a, "A", new KickRecord(NOW, "Misc", "c1", "r"));
        second.recordKick(a, "A", new KickRecord(NOW + 1, "Combat", "c2", "r"));

        CountDownLatch firstStarted = new CountDownLatch(1);
        AtomicInteger writes = new AtomicInteger();
        LedgerStore store = new LedgerStore(file, capturingLogger(new ArrayList<>()), new TestClock(NOW),
                (p, content) -> {
                    if (writes.incrementAndGet() == 1) {
                        firstStarted.countDown();
                        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(30);
                        while (!Thread.interrupted() && System.nanoTime() < deadline) {
                            try {
                                Thread.sleep(5);
                            } catch (InterruptedException e) {
                                break;
                            }
                        }
                    }
                    LedgerStore.writeAtomic(p, content);
                }, Duration.ofSeconds(2));

        Future<?> f1 = store.save(first.toJson());
        assertTrue(firstStarted.await(5, TimeUnit.SECONDS));
        Future<?> f2 = store.save(second.toJson());
        store.close();

        assertTrue(f1.isDone());
        assertTrue(f2.isDone());
        f1.get(0, TimeUnit.SECONDS);
        f2.get(0, TimeUnit.SECONDS);
        assertEquals(second.toJson(), store.load().toJson());
    }

    @Test
    void storeCloseFlushesFinalSnapshotWhenWriterIsBlocked(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("kicks.json");
        KickLedger first = new KickLedger();
        first.recordKick(a, "A", new KickRecord(NOW, "Misc", "c1", "r"));
        KickLedger second = new KickLedger();
        second.recordKick(a, "A", new KickRecord(NOW, "Misc", "c1", "r"));
        second.recordKick(a, "A", new KickRecord(NOW + 1, "Combat", "c2", "r"));

        CountDownLatch workerBlocked = new CountDownLatch(1);
        CountDownLatch neverReleased = new CountDownLatch(1);
        LedgerStore store = new LedgerStore(file, capturingLogger(new ArrayList<>()), new TestClock(NOW),
                (p, content) -> {
                    if (Thread.currentThread().getName().equals("GrimEscalation-ledger")) {
                        workerBlocked.countDown();
                        try {
                            neverReleased.await();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new ClosedByInterruptException();
                        }
                    }
                    LedgerStore.writeAtomic(p, content);
                }, Duration.ofSeconds(2));

        Future<?> f1 = store.save(first.toJson());
        assertTrue(workerBlocked.await(5, TimeUnit.SECONDS));
        Future<?> f2 = store.save(second.toJson());
        store.close();

        assertTrue(f1.isDone());
        assertTrue(f2.isDone());
        f1.get(0, TimeUnit.SECONDS);
        f2.get(0, TimeUnit.SECONDS);
        assertEquals(second.toJson(), store.load().toJson());
    }

    @Test
    void storeCloseCompletesAllFuturesExceptionallyWhenFallbackWriteFails(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("kicks.json");
        KickLedger first = new KickLedger();
        first.recordKick(a, "A", new KickRecord(NOW, "Misc", "c1", "r"));
        KickLedger second = new KickLedger();
        second.recordKick(a, "A", new KickRecord(NOW, "Misc", "c1", "r"));
        second.recordKick(a, "A", new KickRecord(NOW + 1, "Combat", "c2", "r"));

        CountDownLatch workerBlocked = new CountDownLatch(1);
        CountDownLatch neverReleased = new CountDownLatch(1);
        List<LogRecord> logs = new ArrayList<>();
        LedgerStore store = new LedgerStore(file, capturingLogger(logs), new TestClock(NOW),
                (p, content) -> {
                    if (Thread.currentThread().getName().equals("GrimEscalation-ledger")) {
                        workerBlocked.countDown();
                        try {
                            neverReleased.await();
                        } catch (InterruptedException e) {
                            Thread.currentThread().interrupt();
                            throw new ClosedByInterruptException();
                        }
                    }
                    throw new IOException("fallback disk full");
                }, Duration.ofSeconds(2));

        Future<?> f1 = store.save(first.toJson());
        assertTrue(workerBlocked.await(5, TimeUnit.SECONDS));
        Future<?> f2 = store.save(second.toJson());
        store.close();

        assertTrue(f1.isDone());
        assertTrue(f2.isDone());
        ExecutionException e1 = assertThrows(ExecutionException.class, () -> f1.get(0, TimeUnit.SECONDS));
        ExecutionException e2 = assertThrows(ExecutionException.class, () -> f2.get(0, TimeUnit.SECONDS));
        assertTrue(e1.getCause() instanceof UncheckedIOException);
        assertEquals("fallback disk full", e1.getCause().getCause().getMessage());
        assertTrue(e2.getCause() instanceof UncheckedIOException);
        assertEquals("fallback disk full", e2.getCause().getCause().getMessage());
        assertTrue(logs.stream().anyMatch(r -> r.getLevel() == Level.SEVERE));
    }

    @Test
    void storeCloseReturnsWithinBoundedTimeWhenWriterIgnoresInterrupts(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("kicks.json");
        KickLedger first = new KickLedger();
        first.recordKick(a, "A", new KickRecord(NOW, "Misc", "c1", "r"));
        KickLedger second = new KickLedger();
        second.recordKick(a, "A", new KickRecord(NOW, "Misc", "c1", "r"));
        second.recordKick(a, "A", new KickRecord(NOW + 1, "Combat", "c2", "r"));

        Duration wait = Duration.ofMillis(80);
        CountDownLatch workerHung = new CountDownLatch(1);
        CountDownLatch releaseWorker = new CountDownLatch(1);
        List<LogRecord> logs = new ArrayList<>();
        LedgerStore store = new LedgerStore(file, capturingLogger(logs), new TestClock(NOW),
                (p, content) -> {
                    workerHung.countDown();
                    while (releaseWorker.getCount() > 0) {
                        try {
                            releaseWorker.await();
                        } catch (InterruptedException ignored) {
                        }
                    }
                    LedgerStore.writeAtomic(p, content);
                }, wait);

        try {
            Future<?> f1 = store.save(first.toJson());
            assertTrue(workerHung.await(5, TimeUnit.SECONDS));
            Future<?> f2 = store.save(second.toJson());

            long startNanos = System.nanoTime();
            store.close();
            long elapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - startNanos);

            assertTrue(elapsedMs <= wait.toMillis() * 2 + 2000,
                    "close() took " + elapsedMs + "ms, expected <= " + (wait.toMillis() * 2 + 2000) + "ms");
            assertTrue(f1.isDone());
            assertTrue(f2.isDone());
            ExecutionException e1 = assertThrows(ExecutionException.class, () -> f1.get(0, TimeUnit.SECONDS));
            ExecutionException e2 = assertThrows(ExecutionException.class, () -> f2.get(0, TimeUnit.SECONDS));
            assertTrue(e1.getCause() instanceof TimeoutException);
            assertTrue(e2.getCause() instanceof TimeoutException);
            assertTrue(logs.stream().anyMatch(r -> r.getLevel() == Level.SEVERE
                    && r.getMessage().contains("final ledger snapshot may be lost")));
        } finally {
            releaseWorker.countDown();
        }
    }
}
