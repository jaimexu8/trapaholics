package ac.trapaholics.grimescalation;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.util.logging.Logger;

public final class LedgerStore implements AutoCloseable {

    private final Path file;
    private final Logger logger;
    private final ExecutorService writer = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "GrimEscalation-ledger");
        t.setDaemon(true);
        return t;
    });

    public LedgerStore(Path file, Logger logger) {
        this.file = file;
        this.logger = logger;
    }

    public KickLedger load() throws IOException {
        if (!Files.exists(file)) {
            return new KickLedger();
        }
        return KickLedger.fromJson(Files.readString(file, StandardCharsets.UTF_8));
    }

    public Future<?> save(String json) {
        return writer.submit(() -> write(json));
    }

    private void write(String json) {
        Path tmp = file.resolveSibling(file.getFileName() + ".tmp");
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Files.writeString(tmp, json, StandardCharsets.UTF_8);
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
