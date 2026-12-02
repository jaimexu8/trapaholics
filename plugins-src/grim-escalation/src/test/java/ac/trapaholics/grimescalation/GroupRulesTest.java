package ac.trapaholics.grimescalation;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.OptionalInt;
import org.junit.jupiter.api.Test;

class GroupRulesTest {

    private static final String YAML = """
            Punishments:
              Timer:
                checks: ["Timer", "!TimerLimit"]
                commands:
                  - "5:5 [alert]"
                  - "10:0 grimescalate kick %player% Timer %check_name% Unfair movement advantage"
              TimerLimit:
                checks: ["TimerLimit"]
                commands:
                  - "100:40 [alert]"
              Combat:
                checks: ["Interact", "Aim"]
                commands:
                  - "10:0 grimescalate kick %player% Combat %check_name% Unfair combat advantage"
              Knockback:
                checks: ["Knockback", "Explosion"]
                commands:
                  - "30:0 grimescalate kick %player% Knockback %check_name% Unfair combat advantage"
            """;

    @Test
    void readsThresholdsFromGrimescalateKickLines() throws Exception {
        GroupRules rules = GroupRules.parse(YAML);
        assertEquals(OptionalInt.of(10), rules.threshold("Timer"));
        assertEquals(OptionalInt.of(10), rules.threshold("Combat"));
        assertEquals(OptionalInt.empty(), rules.threshold("TimerLimit"));
        assertEquals(OptionalInt.empty(), rules.threshold("Nope"));
    }

    @Test
    void countsFlagsBySubstringWithExclusions() throws Exception {
        GroupRules rules = GroupRules.parse(YAML);
        List<FlagCount> flags = List.of(new FlagCount("TickTimer", 3), new FlagCount("Timer", 2),
                new FlagCount("TimerLimit", 9), new FlagCount("AimDuplicateLook", 4));
        assertEquals(OptionalInt.of(5), rules.flagsInGroup("Timer", flags));
        assertEquals(OptionalInt.of(9), rules.flagsInGroup("TimerLimit", flags));
        assertEquals(OptionalInt.of(4), rules.flagsInGroup("Combat", flags));
        assertEquals(OptionalInt.empty(), rules.flagsInGroup("Nope", flags));
    }

    @Test
    void matchesAndExcludesByAlternativeName() throws Exception {
        GroupRules rules = GroupRules.parse(YAML);
        List<FlagCount> flags = List.of(
                new FlagCount("AntiKB", "Knockback", 30),
                new FlagCount("Explosion", "Explosion", 2),
                new FlagCount("TimerAlias", "TimerLimit", 7));
        assertEquals(OptionalInt.of(32), rules.flagsInGroup("Knockback", flags));
        assertEquals(OptionalInt.of(0), rules.flagsInGroup("Timer", flags));
        assertEquals(OptionalInt.of(7), rules.flagsInGroup("TimerLimit", flags));
    }
}
