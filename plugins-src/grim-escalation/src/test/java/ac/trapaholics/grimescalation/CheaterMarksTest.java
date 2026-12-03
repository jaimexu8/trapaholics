package ac.trapaholics.grimescalation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CheaterMarksTest {

    private static final Map<String, Integer> LIMITS = Map.of("fastbreak", 15, "simulation", 300);

    @TempDir
    Path dir;

    private CheaterMarks marks() {
        return new CheaterMarks(dir.resolve("marks.json"), LIMITS);
    }

    @Test
    void unmarkedPlayerNeverBreaches() {
        List<FlagCount> flags = List.of(new FlagCount("FastBreak", "FastBreak", 500));
        assertTrue(marks().breach(UUID.randomUUID(), flags).isEmpty());
    }

    @Test
    void markedPlayerBreachesAtLimitButNotBelow() throws IOException {
        CheaterMarks marks = marks();
        UUID uuid = UUID.randomUUID();
        marks.mark(uuid, "Cheater");
        assertTrue(marks.breach(uuid, List.of(new FlagCount("FastBreak", "FastBreak", 14))).isEmpty());
        var breach = marks.breach(uuid, List.of(new FlagCount("fastbreak", "FastBreak", 15))).orElseThrow();
        assertEquals(15, breach.limit());
    }

    @Test
    void checkWithoutLimitIsIgnored() throws IOException {
        CheaterMarks marks = marks();
        UUID uuid = UUID.randomUUID();
        marks.mark(uuid, "Cheater");
        assertTrue(marks.breach(uuid, List.of(new FlagCount("Reach", "Reach", 9999))).isEmpty());
    }

    @Test
    void marksPersistAndUnmarkRemoves() throws IOException {
        UUID uuid = UUID.randomUUID();
        marks().mark(uuid, "Cheater");
        CheaterMarks reloaded = marks();
        reloaded.load();
        assertTrue(reloaded.isMarked(uuid));
        assertTrue(reloaded.unmark(uuid));
        CheaterMarks again = marks();
        again.load();
        assertFalse(again.isMarked(uuid));
    }
}
