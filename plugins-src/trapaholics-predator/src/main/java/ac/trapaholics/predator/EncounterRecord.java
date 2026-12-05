package ac.trapaholics.predator;

import java.time.Instant;
import java.util.UUID;

public record EncounterRecord(
        UUID playerId,
        String playerName,
        Trigger trigger,
        Phase phase,
        Instant startedAt,
        Instant endedAt,
        String world,
        double x,
        double y,
        double z,
        double distance,
        Outcome outcome,
        boolean noticed,
        int dreadBefore,
        int dreadAfter
) {
}
