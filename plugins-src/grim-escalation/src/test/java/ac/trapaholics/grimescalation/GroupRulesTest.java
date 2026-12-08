package ac.trapaholics.grimescalation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.logging.Handler;
import java.util.logging.Level;
import java.util.logging.LogRecord;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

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

    private static Logger warningLogger(List<String> warnings) {
        Logger logger = Logger.getAnonymousLogger();
        logger.setUseParentHandlers(false);
        logger.addHandler(new Handler() {
            @Override
            public void publish(LogRecord r) {
                if (r.getLevel().intValue() >= Level.WARNING.intValue()) {
                    warnings.add(r.getMessage());
                }
            }

            @Override
            public void flush() {
            }

            @Override
            public void close() {
            }
        });
        return logger;
    }

    @Test
    void cacheKeepsPreviousRulesWhenRefreshFails(@TempDir Path dir) throws Exception {
        Path file = dir.resolve("punishments.yml");
        Files.writeString(file, YAML);
        List<String> warnings = new ArrayList<>();
        GroupRulesCache cache = new GroupRulesCache(file, warningLogger(warnings));

        assertTrue(cache.refresh());
        assertEquals(OptionalInt.of(10), cache.get().threshold("Combat"));
        assertTrue(warnings.isEmpty());

        Files.writeString(file, "Punishments: [\n");
        assertFalse(cache.refresh());
        assertEquals(OptionalInt.of(10), cache.get().threshold("Combat"));
        assertEquals(1, warnings.size());

        Files.delete(file);
        assertFalse(cache.refresh());
        assertEquals(OptionalInt.of(10), cache.get().threshold("Combat"));
        assertEquals(2, warnings.size());

        Files.writeString(file, """
                Punishments:
                  Combat:
                    checks: ["Interact", "Aim"]
                    commands:
                      - "25:0 grimescalate kick %player% Combat %check_name% Unfair combat advantage"
                """);
        assertTrue(cache.refresh());
        assertEquals(OptionalInt.of(25), cache.get().threshold("Combat"));
    }

    @Test
    void cacheDefaultsToEmptyWhenInitialReadFails(@TempDir Path dir) {
        List<String> warnings = new ArrayList<>();
        GroupRulesCache cache = new GroupRulesCache(dir.resolve("missing.yml"), warningLogger(warnings));
        assertFalse(cache.refresh());
        assertEquals(OptionalInt.empty(), cache.get().threshold("Combat"));
        assertEquals(1, warnings.size());
    }

    @Test
    void excludesSplitOutLagChecksFromParentGroups() throws Exception {
        GroupRules rules = GroupRules.parse("""
                Punishments:
                  TickTimer:
                    checks: ["TickTimer"]
                    commands:
                      - "10:0 grimescalate kick %player% TickTimer %check_name% Unfair movement advantage"
                  Timer:
                    checks: ["Timer", "!TimerLimit", "!TickTimer"]
                    commands:
                      - "25:0 grimescalate kick %player% Timer %check_name% Unfair movement advantage"
                  NoSlow:
                    checks: ["NoSlow"]
                    commands:
                      - "20:20 [alert]"
                  Misc:
                    checks: ["Break", "Place", "!NoSlow"]
                    commands:
                      - "40:0 grimescalate kick %player% Misc %check_name% Suspicious activity"
                  BadPackets:
                    checks: ["BadPackets", "PacketOrder", "Crash", "!BadPacketsN"]
                    commands:
                      - "40:0 grimescalate kick %player% BadPackets %check_name% Invalid packets"
                  TeleportDesync:
                    checks: ["BadPacketsN"]
                    commands:
                      - "20:20 [alert]"
                """);
        List<FlagCount> flags = List.of(
                new FlagCount("TickTimer", 10),
                new FlagCount("Timer", 7),
                new FlagCount("TimerLimit", 50),
                new FlagCount("NoSlow", 40),
                new FlagCount("FastBreak", 16),
                new FlagCount("BadPacketsN", 19),
                new FlagCount("BadPacketsJ", 4));
        assertEquals(OptionalInt.of(10), rules.flagsInGroup("TickTimer", flags));
        assertEquals(OptionalInt.of(7), rules.flagsInGroup("Timer", flags));
        assertEquals(OptionalInt.of(40), rules.flagsInGroup("NoSlow", flags));
        assertEquals(OptionalInt.of(16), rules.flagsInGroup("Misc", flags));
        assertEquals(OptionalInt.of(4), rules.flagsInGroup("BadPackets", flags));
        assertEquals(OptionalInt.of(19), rules.flagsInGroup("TeleportDesync", flags));
        assertEquals(OptionalInt.empty(), rules.threshold("NoSlow"));
        assertEquals(OptionalInt.empty(), rules.threshold("TeleportDesync"));
    }
}
