package ac.trapaholics.predator;

import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

final class HistoryFormat {
    private static final DateTimeFormatter TIME = DateTimeFormatter.ofPattern("MMM d h:mm a z", Locale.US);

    private HistoryFormat() {
    }

    static List<String> lines(String playerName, List<EncounterRecord> newestFirst, ZoneId zone) {
        if (newestFirst.isEmpty()) {
            return List.of("No Predator encounters recorded for " + playerName + ".");
        }
        List<String> lines = new ArrayList<>();
        lines.add("Last " + newestFirst.size() + " Predator encounters for " + newestFirst.getFirst().playerName()
                + " (newest first):");
        for (EncounterRecord r : newestFirst) {
            StringBuilder line = new StringBuilder(TIME.format(r.startedAt().atZone(zone)))
                    .append(" - ").append(r.phase().id());
            if (r.trigger() == Trigger.ADMIN) {
                line.append(" (summoned)");
            }
            line.append(", ").append(Math.round(r.distance())).append(" blocks away, ")
                    .append(r.noticed() ? "noticed" : "not noticed").append(", ").append(r.outcome().description())
                    .append(", dread ").append(r.dreadBefore()).append(" -> ").append(r.dreadAfter())
                    .append(" at ").append(r.world()).append(' ')
                    .append(Math.round(r.x())).append(' ').append(Math.round(r.y())).append(' ').append(Math.round(r.z()));
            lines.add(line.toString());
        }
        return lines;
    }
}
