package ac.trapaholics.grimescalation;

import com.google.gson.JsonParseException;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.channels.ClosedByInterruptException;
import java.nio.channels.FileChannel;
import java.nio.charset.CharacterCodingException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentSkipListMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.ReentrantLock;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class LedgerStore implements AutoCloseable {

    private static final Duration DEFAULT_SHUTDOWN_WAIT = Duration.ofSeconds(5);

    @FunctionalInterface
    interface FileWriter {
        void write(Path file, String json) throws IOException;
    }

    private record Snapshot(long seq, String json) {
    }

    private final Path file;
    private final Logger logger;
    private final Clock clock;
    private final FileWriter fileWriter;
    private final Duration shutdownWait;
    private final AtomicLong sequence = new AtomicLong();
    private final AtomicReference<Snapshot> pending = new AtomicReference<>();
    private final ConcurrentSkipListMap<Long, CompletableFuture<Void>> inFlight = new ConcurrentSkipListMap<>();
    private final ReentrantLock writeLock = new ReentrantLock();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "GrimEscalation-ledger");
        t.setDaemon(true);
        return t;
    });

    public LedgerStore(Path file, Logger logger) {
        this(file, logger, Clock.systemUTC(), LedgerStore::writeAtomic, DEFAULT_SHUTDOWN_WAIT);
    }

    LedgerStore(Path file, Logger logger, Clock clock) {
        this(file, logger, clock, LedgerStore::writeAtomic, DEFAULT_SHUTDOWN_WAIT);
    }

    LedgerStore(Path file, Logger logger, Clock clock, FileWriter fileWriter, Duration shutdownWait) {
        this.file = file;
        this.logger = logger;
        this.clock = clock;
        this.fileWriter = fileWriter;
        this.shutdownWait = shutdownWait;
    }

    public KickLedger load() throws IOException {
        if (!Files.exists(file)) {
            return new KickLedger();
        }
        try {
            String raw = Files.readString(file, StandardCharsets.UTF_8);
            return KickLedger.fromJson(raw, logger);
        } catch (JsonParseException | CharacterCodingException e) {
            Path corrupt = file.resolveSibling(file.getFileName() + ".corrupt-" + clock.millis());
            try {
                Files.move(file, corrupt, StandardCopyOption.REPLACE_EXISTING);
                logger.log(Level.SEVERE, "Corrupt ledger moved to " + corrupt + ", starting with an empty ledger", e);
            } catch (IOException moveError) {
                logger.log(Level.SEVERE, "Corrupt ledger at " + file + " could not be moved to " + corrupt, moveError);
            }
            return new KickLedger();
        }
    }

    public Future<?> save(String json) {
        long seq = sequence.incrementAndGet();
        CompletableFuture<Void> future = new CompletableFuture<>();
        inFlight.put(seq, future);
        Snapshot next = new Snapshot(seq, json);
        pending.accumulateAndGet(next, (prev, cand) -> prev != null && prev.seq() > cand.seq() ? prev : cand);
        try {
            executor.execute(this::flushPending);
        } catch (RejectedExecutionException e) {
            pending.compareAndSet(next, null);
            inFlight.remove(seq, future);
            future.completeExceptionally(e);
            throw e;
        }
        return future;
    }

    private void flushPending() {
        writeLock.lock();
        try {
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
            Snapshot snapshot = pending.get();
            if (snapshot == null) {
                return;
            }
            try {
                fileWriter.write(file, snapshot.json());
                pending.compareAndSet(snapshot, null);
                completeUpTo(snapshot.seq());
            } catch (ClosedByInterruptException e) {
                if (executor.isShutdown()) {
                    logger.warning("Ledger write interrupted during shutdown; flushing synchronously");
                } else {
                    logger.log(Level.SEVERE, "Could not write " + file, e);
                    failUpTo(snapshot.seq(), new UncheckedIOException(e));
                }
            } catch (IOException e) {
                logger.log(Level.SEVERE, "Could not write " + file, e);
                if (!executor.isShutdown()) {
                    failUpTo(snapshot.seq(), new UncheckedIOException(e));
                }
            } catch (RuntimeException e) {
                logger.log(Level.SEVERE, "Could not write " + file, e);
                if (!executor.isShutdown()) {
                    failUpTo(snapshot.seq(), e);
                }
            }
        } finally {
            writeLock.unlock();
        }
    }

    private boolean flushPendingOnClose() {
        boolean interrupted = false;
        boolean locked = writeLock.tryLock();
        if (!locked && !shutdownWait.isZero() && !shutdownWait.isNegative()) {
            long deadlineNanos = System.nanoTime() + shutdownWait.toNanos();
            while (!locked) {
                long remainingNanos = deadlineNanos - System.nanoTime();
                if (remainingNanos <= 0L) {
                    break;
                }
                try {
                    locked = writeLock.tryLock(remainingNanos, TimeUnit.NANOSECONDS);
                    if (!locked) {
                        break;
                    }
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
        }
        if (!locked) {
            TimeoutException timeout = new TimeoutException(
                    "Could not acquire ledger write lock within " + shutdownWait.toMillis()
                            + "ms during shutdown; final ledger snapshot may be lost");
            logger.log(Level.SEVERE, timeout.getMessage());
            failAll(timeout);
            return interrupted;
        }
        try {
            Snapshot snapshot;
            while ((snapshot = pending.get()) != null) {
                try {
                    fileWriter.write(file, snapshot.json());
                    pending.compareAndSet(snapshot, null);
                    completeUpTo(snapshot.seq());
                } catch (IOException e) {
                    logger.log(Level.SEVERE, "Could not write " + file + " during shutdown", e);
                    failAll(new UncheckedIOException(e));
                    return interrupted;
                } catch (RuntimeException e) {
                    logger.log(Level.SEVERE, "Could not write " + file + " during shutdown", e);
                    failAll(e);
                    return interrupted;
                }
            }
        } finally {
            writeLock.unlock();
        }
        return interrupted;
    }

    private void completeUpTo(long seq) {
        var head = inFlight.headMap(seq, true);
        for (var entry : head.entrySet()) {
            if (inFlight.remove(entry.getKey(), entry.getValue())) {
                entry.getValue().complete(null);
            }
        }
    }

    private void failUpTo(long seq, Throwable error) {
        var head = inFlight.headMap(seq, true);
        for (var entry : head.entrySet()) {
            if (inFlight.remove(entry.getKey(), entry.getValue())) {
                entry.getValue().completeExceptionally(error);
            }
        }
    }

    private void failAll(Throwable error) {
        for (var entry : inFlight.entrySet()) {
            if (inFlight.remove(entry.getKey(), entry.getValue())) {
                entry.getValue().completeExceptionally(error);
            }
        }
    }

    static void writeAtomic(Path file, String json) throws IOException {
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        Files.createDirectories(file.toAbsolutePath().getParent());
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        try (FileChannel channel = FileChannel.open(tmp,
                StandardOpenOption.CREATE, StandardOpenOption.WRITE, StandardOpenOption.TRUNCATE_EXISTING)) {
            ByteBuffer buf = ByteBuffer.wrap(bytes);
            while (buf.hasRemaining()) {
                channel.write(buf);
            }
            channel.force(true);
        }
        Files.move(tmp, file, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
    }

    @Override
    public void close() {
        executor.shutdown();
        boolean interrupted = false;
        try {
            if (!executor.awaitTermination(shutdownWait.toMillis(), TimeUnit.MILLISECONDS)) {
                logger.warning("Ledger writer did not finish within " + shutdownWait.toMillis()
                        + "ms; flushing pending snapshot synchronously");
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            interrupted = true;
            executor.shutdownNow();
        }
        try {
            interrupted |= flushPendingOnClose();
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
