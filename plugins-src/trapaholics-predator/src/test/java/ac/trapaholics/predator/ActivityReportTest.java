package ac.trapaholics.predator;

import static ac.trapaholics.predator.Records.T0;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ActivityReportTest {
    private static final Instant TO = T0.plusSeconds(6 * 3600);

    @Test
    void silentWhenNothingHappened() {
        assertTrue(ActivityReport.build(List.of(), T0, TO).isEmpty());
    }

    @Test
    void summarizesEachPlayer() {
        String report = ActivityReport.build(List.of(
                Records.of("haime", Phase.GLIMPSE, Outcome.SEEN, true, 10, 0, 10),
                Records.of("Steve", Phase.WATCH, Outcome.TIMEOUT, false, 20, 30, 36),
                Records.of("haime", Phase.HUNT, Outcome.STRUCK, true, 30, 84, 40)), T0, TO).orElseThrow();

        assertTrue(report.startsWith("**The Predator report** <t:" + T0.getEpochSecond() + ":f> to <t:"
                + TO.getEpochSecond() + ":f>"), report);
        assertTrue(report.contains("3 encounters with 2 players: 2 noticed, 1 hunt (1 struck)"), report);
        assertTrue(report.contains("**haime** (dread now 40)"), report);
        assertTrue(report.contains("hunt, 22 blocks: noticed, struck them (dread 84 to 40)"), report);
        assertTrue(report.contains("**Steve** (dread now 36)"), report);
        assertTrue(report.contains("watch, 22 blocks: not noticed, left on its own (dread 30 to 36)"), report);
        assertTrue(report.indexOf("**haime**") < report.indexOf("**Steve**"), report);
    }

    @Test
    void escapesDiscordMarkdownInNames() {
        String report = ActivityReport.build(List.of(
                Records.of("cool_guy", Phase.GLIMPSE, Outcome.SEEN, true, 10, 0, 10)), T0, TO).orElseThrow();
        assertTrue(report.contains("**cool\\_guy**"), report);
    }

    @Test
    void staysWithinDiscordLimitAndSaysWhatWasLeftOut() {
        List<EncounterRecord> many = new ArrayList<>();
        for (int i = 0; i < 120; i++) {
            many.add(Records.of("player" + (i % 7), Phase.STALK, Outcome.SEEN, true, i, 50, 65));
        }
        String report = ActivityReport.build(many, T0, TO).orElseThrow();
        assertTrue(report.length() <= ActivityReport.MAX_CHARS, () -> "length " + report.length());
        assertTrue(report.contains("120 encounters with 7 players"), report);
        assertTrue(report.endsWith("not shown. Use /predator history <player>._"), report);
        long shown = report.lines().filter(l -> l.startsWith("- ")).count();
        int omitted = Integer.parseInt(report.substring(report.lastIndexOf("\n_") + 2).split(" ")[0]);
        assertEquals(120, shown + omitted);
    }
}
