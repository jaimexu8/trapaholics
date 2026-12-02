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
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.RejectedExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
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

    private record PendingSave(long seq, CompletableFuture<Void> future) {
    }

    private final Path file;
    private final Logger logger;
    private final Clock clock;
    private final FileWriter fileWriter;
    private final Duration shutdownWait;
    private final Runnable afterAllocateHook;
    private final Object stateLock = new Object();
    private long sequence;
    private Snapshot pending;
    private boolean closed;
    private final Deque<PendingSave> inFlight = new ArrayDeque<>();
    private final ReentrantLock writeLock = new ReentrantLock();
    private final ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "GrimEscalation-ledger");
        t.setDaemon(true);
        return t;
    });

    public LedgerStore(Path file, Logger logger) {
        this(file, logger, Clock.systemUTC(), LedgerStore::writeAtomic, DEFAULT_SHUTDOWN_WAIT, null);
    }

    LedgerStore(Path file, Logger logger, Clock clock) {
        this(file, logger, clock, LedgerStore::writeAtomic, DEFAULT_SHUTDOWN_WAIT, null);
    }

    LedgerStore(Path file, Logger logger, Clock clock, FileWriter fileWriter, Duration shutdownWait) {
        this(file, logger, clock, fileWriter, shutdownWait, null);
    }

    LedgerStore(Path file, Logger logger, Clock clock, FileWriter fileWriter, Duration shutdownWait,
            Runnable afterAllocateHook) {
        this.file = file;
        this.logger = logger;
        this.clock = clock;
        this.fileWriter = fileWriter;
        this.shutdownWait = shutdownWait;
        this.afterAllocateHook = afterAllocateHook;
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
        synchronized (stateLock) {
            if (closed) {
                throw new RejectedExecutionException("LedgerStore is closed");
            }
            CompletableFuture<Void> future = new CompletableFuture<>();
            long seq = ++sequence;
            if (afterAllocateHook != null) {
                afterAllocateHook.run();
            }
            pending = new Snapshot(seq, json);
            inFlight.addLast(new PendingSave(seq, future));
            executor.execute(this::flushPending);
            return future;
        }
    }

    private Snapshot peekPending() {
        synchronized (stateLock) {
            return pending;
        }
    }

    private boolean isClosed() {
        synchronized (stateLock) {
            return closed;
        }
    }

    private List<CompletableFuture<Void>> markWritten(Snapshot written) {
        List<CompletableFuture<Void>> completed = new ArrayList<>();
        synchronized (stateLock) {
            if (pending == written) {
                pending = null;
            }
            while (!inFlight.isEmpty() && inFlight.peekFirst().seq() <= written.seq()) {
                completed.add(inFlight.removeFirst().future());
            }
        }
        return completed;
    }

    private void failAll(Throwable error) {
        List<CompletableFuture<Void>> remaining = new ArrayList<>();
        synchronized (stateLock) {
            while (!inFlight.isEmpty()) {
                remaining.add(inFlight.removeFirst().future());
            }
        }
        for (CompletableFuture<Void> f : remaining) {
            f.completeExceptionally(error);
        }
    }

    private void flushPending() {
        writeLock.lock();
        try {
            if (Thread.currentThread().isInterrupted()) {
                return;
            }
            Snapshot snapshot = peekPending();
            if (snapshot == null) {
                return;
            }
            try {
                fileWriter.write(file, snapshot.json());
                for (CompletableFuture<Void> f : markWritten(snapshot)) {
                    f.complete(null);
                }
            } catch (ClosedByInterruptException e) {
                if (isClosed()) {
                    logger.warning("Ledger write interrupted during shutdown; flushing synchronously");
                } else {
                    logger.log(Level.SEVERE, "Could not write " + file, e);
                }
            } catch (IOException | RuntimeException e) {
                logger.log(Level.SEVERE, "Could not write " + file, e);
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
            while ((snapshot = peekPending()) != null) {
                try {
                    fileWriter.write(file, snapshot.json());
                    for (CompletableFuture<Void> f : markWritten(snapshot)) {
                        f.complete(null);
                    }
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
        synchronized (stateLock) {
            closed = true;
            executor.shutdown();
        }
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
