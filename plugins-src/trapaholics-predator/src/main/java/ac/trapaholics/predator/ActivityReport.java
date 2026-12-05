package ac.trapaholics.predator;

import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

final class ActivityReport {
    static final int MAX_CHARS = 2000;

    private ActivityReport() {
    }

    static Optional<String> build(List<EncounterRecord> records, Instant from, Instant to) {
        if (records.isEmpty()) {
            return Optional.empty();
        }
        Map<UUID, List<EncounterRecord>> byPlayer = new LinkedHashMap<>();
        for (EncounterRecord record : records) {
            byPlayer.computeIfAbsent(record.playerId(), id -> new ArrayList<>()).add(record);
        }
        long noticed = records.stream().filter(EncounterRecord::noticed).count();
        long hunts = records.stream().filter(r -> r.phase() == Phase.HUNT).count();
        long struck = records.stream().filter(r -> r.outcome() == Outcome.STRUCK).count();

        StringBuilder out = new StringBuilder();
        out.append("**The Predator report** ").append(stamp(from, "f")).append(" to ").append(stamp(to, "f")).append('\n');
        out.append(plural(records.size(), "encounter")).append(" with ").append(plural(byPlayer.size(), "player"))
                .append(": ").append(noticed).append(" noticed, ").append(plural(hunts, "hunt"))
                .append(hunts > 0 ? " (" + struck + " struck)" : "").append('\n');

        int omitted = 0;
        for (List<EncounterRecord> playerRecords : byPlayer.values()) {
            EncounterRecord last = playerRecords.getLast();
            String heading = "\n**" + escape(last.playerName()) + "** (dread now " + last.dreadAfter() + ")\n";
            if (out.length() + heading.length() + footer(records.size()).length() > MAX_CHARS) {
                omitted += playerRecords.size();
                continue;
            }
            out.append(heading);
            for (EncounterRecord record : playerRecords) {
                String line = line(record);
                if (out.length() + line.length() + footer(records.size()).length() > MAX_CHARS) {
                    omitted++;
                } else {
                    out.append(line);
                }
            }
        }
        if (omitted > 0) {
            out.append(footer(omitted));
        }
        return Optional.of(out.toString().strip());
    }

    private static String line(EncounterRecord r) {
        StringBuilder line = new StringBuilder("- ").append(stamp(r.startedAt(), "t")).append(' ').append(r.phase().id());
        if (r.trigger() == Trigger.ADMIN) {
            line.append(" (summoned)");
        }
        line.append(", ").append(Math.round(r.distance())).append(" blocks: ")
                .append(r.noticed() ? "noticed" : "not noticed").append(", ").append(r.outcome().description());
        if (r.dreadBefore() != r.dreadAfter()) {
            line.append(" (dread ").append(r.dreadBefore()).append(" to ").append(r.dreadAfter()).append(')');
        }
        return line.append('\n').toString();
    }

    private static String footer(int omitted) {
        return "\n_" + plural(omitted, "more encounter") + " not shown. Use /predator history <player>._";
    }

    private static String stamp(Instant at, String style) {
        return "<t:" + at.getEpochSecond() + ":" + style + ">";
    }

    private static String plural(long count, String noun) {
        return count + " " + noun + (count == 1 ? "" : "s");
    }

    static String escape(String text) {
        return text.replaceAll("([\\\\*_~`|>])", "\\\\$1");
    }
}
