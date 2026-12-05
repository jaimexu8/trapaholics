package ac.trapaholics.predator;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.time.ZoneId;
import java.util.List;
import org.junit.jupiter.api.Test;

class HistoryFormatTest {
    private static final ZoneId NEW_YORK = ZoneId.of("America/New_York");

    @Test
    void saysWhenThereIsNoHistory() {
        assertEquals(List.of("No Predator encounters recorded for Nobody."),
                HistoryFormat.lines("Nobody", List.of(), NEW_YORK));
    }

    @Test
    void showsEachEncounterInLocalTime() {
        List<String> lines = HistoryFormat.lines("HAIME",
                List.of(Records.of("haime", Phase.HUNT, Outcome.STRUCK, true, 30, 84, 40)), NEW_YORK);
        assertEquals(List.of(
                "Last 1 Predator encounters for haime (newest first):",
                "Dec 5 7:29 AM EST - hunt, 22 blocks away, noticed, struck them, dread 84 -> 40 at survival 512 64 -301"),
                lines);
    }
}
