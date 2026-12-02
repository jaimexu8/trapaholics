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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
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
    private final Object writeLock = new Object();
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
        Snapshot next = new Snapshot(sequence.incrementAndGet(), json);
        pending.accumulateAndGet(next, (prev, cand) -> prev != null && prev.seq() > cand.seq() ? prev : cand);
        return executor.submit(this::flushPending);
    }

    private void flushPending() {
        synchronized (writeLock) {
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
            } catch (ClosedByInterruptException e) {
                if (executor.isShutdown()) {
                    logger.warning("Ledger write interrupted during shutdown; flushing synchronously");
                } else {
                    logger.log(Level.SEVERE, "Could not write " + file, e);
                }
                throw new UncheckedIOException(e);
            } catch (IOException e) {
                logger.log(Level.SEVERE, "Could not write " + file, e);
                throw new UncheckedIOException(e);
            } catch (RuntimeException e) {
                logger.log(Level.SEVERE, "Could not write " + file, e);
                throw e;
            }
        }
    }

    private void flushPendingOnClose() {
        synchronized (writeLock) {
            Snapshot snapshot;
            while ((snapshot = pending.get()) != null) {
                try {
                    fileWriter.write(file, snapshot.json());
                    pending.compareAndSet(snapshot, null);
                } catch (IOException | RuntimeException e) {
                    logger.log(Level.SEVERE, "Could not write " + file + " during shutdown", e);
                    return;
                }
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
            flushPendingOnClose();
        } finally {
            if (interrupted) {
                Thread.currentThread().interrupt();
            }
        }
    }
}
