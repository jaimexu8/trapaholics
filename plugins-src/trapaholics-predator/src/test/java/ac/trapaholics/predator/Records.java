package ac.trapaholics.predator;

import java.time.Instant;
import java.util.UUID;

final class Records {
    static final Instant T0 = Instant.parse("2026-12-05T12:00:00Z");

    private Records() {
    }

    static EncounterRecord of(String name, Phase phase, Outcome outcome, boolean noticed, int endMinute,
                              int dreadBefore, int dreadAfter) {
        return new EncounterRecord(UUID.nameUUIDFromBytes(name.getBytes()), name, Trigger.AUTO, phase,
                T0.plusSeconds(endMinute * 60L - 30), T0.plusSeconds(endMinute * 60L), "survival",
                512.4, 64, -300.6, 22.3, outcome, noticed, dreadBefore, dreadAfter);
    }
}
