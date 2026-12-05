package ac.trapaholics.predator;

import static ac.trapaholics.predator.Records.T0;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ac.trapaholics.predator.EncounterJournal.ReportResult;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.logging.Logger;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class EncounterJournalTest {
    private static final class MutableClock extends Clock {
        private Instant now = T0;

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    @TempDir
    Path dir;

    private final MutableClock clock = new MutableClock();
    private final List<String> posted = new ArrayList<>();
    private boolean usherUp = true;
    private EncounterJournal journal;

    @BeforeEach
    void open() throws Exception {
        journal = new EncounterJournal(EncounterLog.open(dir.resolve("encounters.db")),
                Executors.newSingleThreadExecutor(),
                content -> {
                    if (usherUp) {
                        posted.add(content);
                    }
                    return usherUp;
                },
                Duration.ofHours(6), clock, Logger.getAnonymousLogger());
    }

    @AfterEach
    void close() {
        journal.close();
    }

    private ReportResult reportAt(int minutes) {
        clock.now = T0.plusSeconds(minutes * 60L);
        return journal.reportIfDue().join();
    }

    @Test
    void firstRunStartsTheClockWithoutPosting() {
        assertEquals(ReportResult.STARTED_CLOCK, reportAt(0));
        assertTrue(posted.isEmpty());
    }

    @Test
    void staysSilentWithoutEncounters() {
        reportAt(0);
        assertEquals(ReportResult.NOT_DUE, reportAt(359));
        assertEquals(ReportResult.NOTHING_TO_REPORT, reportAt(360));
        assertEquals(ReportResult.NOT_DUE, reportAt(700));
        assertTrue(posted.isEmpty());
    }

    @Test
    void postsEncountersFromTheWindowOnce() {
        reportAt(0);
        journal.record(Records.of("haime", Phase.GLIMPSE, Outcome.SEEN, true, 30, 0, 10)).join();
        assertEquals(ReportResult.POSTED, reportAt(360));
        assertEquals(1, posted.size());
        assertTrue(posted.getFirst().contains("1 encounter with 1 player"), posted.getFirst());

        journal.record(Records.of("haime", Phase.WATCH, Outcome.SEEN, true, 400, 30, 42)).join();
        assertEquals(ReportResult.POSTED, reportAt(720));
        assertEquals(2, posted.size());
        assertTrue(posted.get(1).contains("1 encounter with 1 player"), posted.get(1));
        assertTrue(posted.get(1).contains("watch"), posted.get(1));
    }

    @Test
    void retriesTheSameWindowWhenUsherIsDown() {
        reportAt(0);
        journal.record(Records.of("haime", Phase.GLIMPSE, Outcome.SEEN, true, 30, 0, 10)).join();
        usherUp = false;
        assertEquals(ReportResult.FAILED, reportAt(360));
        journal.record(Records.of("haime", Phase.WATCH, Outcome.SEEN, true, 365, 30, 42)).join();
        usherUp = true;
        assertEquals(ReportResult.POSTED, reportAt(370));
        assertEquals(1, posted.size());
        assertTrue(posted.getFirst().contains("2 encounters with 1 player"), posted.getFirst());
    }

    @Test
    void historyIsNewestFirstAndIgnoresNameCase() {
        journal.record(Records.of("haime", Phase.GLIMPSE, Outcome.SEEN, true, 10, 0, 10)).join();
        journal.record(Records.of("Steve", Phase.GLIMPSE, Outcome.TIMEOUT, false, 20, 0, 5)).join();
        journal.record(Records.of("haime", Phase.HUNT, Outcome.STRUCK, true, 30, 84, 40)).join();

        List<EncounterRecord> history = journal.history("HAIME", 10).join();
        assertEquals(List.of(Phase.HUNT, Phase.GLIMPSE), history.stream().map(EncounterRecord::phase).toList());
        assertEquals(Records.of("haime", Phase.HUNT, Outcome.STRUCK, true, 30, 84, 40), history.getFirst());
        assertEquals(1, journal.history("haime", 1).join().size());
    }
}
