package ac.trapaholics.predator;

import java.sql.SQLException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.function.Predicate;
import java.util.logging.Level;
import java.util.logging.Logger;

final class EncounterJournal implements AutoCloseable {
    enum ReportResult {
        STARTED_CLOCK,
        NOT_DUE,
        NOTHING_TO_REPORT,
        POSTED,
        FAILED
    }

    private final EncounterLog log;
    private final ExecutorService executor;
    private final Predicate<String> send;
    private final Duration interval;
    private final Clock clock;
    private final Logger logger;

    EncounterJournal(EncounterLog log, ExecutorService executor, Predicate<String> send, Duration interval,
                     Clock clock, Logger logger) {
        this.log = log;
        this.executor = executor;
        this.send = send;
        this.interval = interval;
        this.clock = clock;
        this.logger = logger;
    }

    CompletableFuture<Void> record(EncounterRecord record) {
        return CompletableFuture.runAsync(() -> {
            try {
                log.insert(record);
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Could not record encounter for " + record.playerName(), e);
            }
        }, executor);
    }

    CompletableFuture<List<EncounterRecord>> history(String playerName, int limit) {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return log.recent(playerName, limit);
            } catch (SQLException e) {
                throw new IllegalStateException("Could not read encounter history", e);
            }
        }, executor);
    }

    CompletableFuture<ReportResult> reportIfDue() {
        return CompletableFuture.supplyAsync(() -> {
            try {
                return report();
            } catch (SQLException e) {
                logger.log(Level.WARNING, "Could not build the Predator report", e);
                return ReportResult.FAILED;
            }
        }, executor);
    }

    private ReportResult report() throws SQLException {
        Instant now = clock.instant();
        Optional<Instant> last = log.lastReport();
        if (last.isEmpty()) {
            log.setLastReport(now);
            return ReportResult.STARTED_CLOCK;
        }
        if (Duration.between(last.get(), now).compareTo(interval) < 0) {
            return ReportResult.NOT_DUE;
        }
        Optional<String> report = ActivityReport.build(log.endedBetween(last.get(), now), last.get(), now);
        if (report.isEmpty()) {
            log.setLastReport(now);
            return ReportResult.NOTHING_TO_REPORT;
        }
        if (!send.test(report.get())) {
            return ReportResult.FAILED;
        }
        log.setLastReport(now);
        return ReportResult.POSTED;
    }

    @Override
    public void close() {
        executor.shutdown();
        try {
            if (!executor.awaitTermination(10, TimeUnit.SECONDS)) {
                executor.shutdownNow();
            }
        } catch (InterruptedException e) {
            executor.shutdownNow();
            Thread.currentThread().interrupt();
        }
        try {
            log.close();
        } catch (SQLException e) {
            logger.log(Level.WARNING, "Could not close the encounter log", e);
        }
    }
}
