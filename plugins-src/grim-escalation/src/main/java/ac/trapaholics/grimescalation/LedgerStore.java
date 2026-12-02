package ac.trapaholics.grimescalation;

import com.google.gson.JsonParseException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.time.Clock;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class LedgerStore implements AutoCloseable {

    private final Path file;
    private final Logger logger;
    private final Clock clock;
    private final AtomicReference<String> pending = new AtomicReference<>();
    private final ExecutorService writer = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "GrimEscalation-ledger");
        t.setDaemon(true);
        return t;
    });

    public LedgerStore(Path file, Logger logger) {
        this(file, logger, Clock.systemUTC());
    }

    LedgerStore(Path file, Logger logger, Clock clock) {
        this.file = file;
        this.logger = logger;
        this.clock = clock;
    }

    public KickLedger load() throws IOException {
        if (!Files.exists(file)) {
            return new KickLedger();
        }
        String raw = Files.readString(file, StandardCharsets.UTF_8);
        try {
            return KickLedger.fromJson(raw, logger);
        } catch (JsonParseException e) {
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
        pending.set(json);
        return writer.submit(this::flushPending);
    }

    private void flushPending() {
        String latest = pending.getAndSet(null);
        if (latest != null) {
            write(latest);
        }
    }

    private void write(String json) {
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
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
        } catch (IOException | RuntimeException e) {
            logger.log(Level.SEVERE, "Could not write " + file, e);
        }
    }

    @Override
    public void close() {
        writer.shutdown();
        try {
            if (!writer.awaitTermination(5, TimeUnit.SECONDS)) {
                logger.warning("Ledger writer did not finish within 5s");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }
}
