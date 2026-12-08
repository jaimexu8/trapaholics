package ac.trapaholics.grimescalation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.Duration;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

class EscalationConfigTest {

    private static EscalationConfig parse(String yaml) throws InvalidConfigurationException {
        YamlConfiguration c = new YamlConfiguration();
        c.loadFromString(yaml);
        return EscalationConfig.from(c);
    }

    @Test
    void parsesTheTemplateKeys() throws Exception {
        EscalationConfig c = parse("""
                usher-alert-url: http://usher:1790/alert
                usher-alert-token: abc123
                kicks-before-ban: 2
                kick-window-hours: 24
                ban-hours: 12
                flag-context-seconds: 300
                """);
        assertEquals("http://usher:1790/alert", c.usherAlertUrl());
        assertEquals("abc123", c.usherAlertToken());
        assertTrue(c.hasToken());
        assertEquals(2, c.kicksBeforeBan());
        assertEquals(Duration.ofHours(24), c.kickWindow());
        assertEquals(Duration.ofHours(12), c.banDuration());
        assertEquals(Duration.ofSeconds(300), c.flagContext());
    }

    @Test
    void emptyTokenDisablesPosting() throws Exception {
        assertFalse(parse("usher-alert-token: \"\"\n").hasToken());
        assertFalse(parse("usher-alert-token:\n").hasToken());
        assertFalse(parse("usher-alert-token: \"   \"\n").hasToken());
    }

    @Test
    void unresolvedPlaceholderCountsAsEmptyToken() throws Exception {
        assertFalse(parse("usher-alert-token: ${CFG_USHER_ALERT_TOKEN}\n").hasToken());
        assertFalse(parse("usher-alert-token: \"${CFG_USHER_ALERT_TOKEN}\"\n").hasToken());
    }

    @Test
    void quotedSpecialTokensStayExactStrings() throws Exception {
        assertEquals("012345", parse("usher-alert-token: \"012345\"\n").usherAlertToken());
        assertEquals("true", parse("usher-alert-token: \"true\"\n").usherAlertToken());
    }

    @Test
    void bundledConfigQuotesTokenPlaceholderAndLoadsMarkedLimits() throws Exception {
        try (var in = EscalationConfig.class.getResourceAsStream("/config.yml")) {
            assertTrue(in != null);
            String raw = new String(in.readAllBytes(), java.nio.charset.StandardCharsets.UTF_8);
            assertTrue(raw.contains("usher-alert-token: \"${CFG_USHER_ALERT_TOKEN}\""), raw);
            EscalationConfig parsed = parse(raw);
            assertFalse(parsed.hasToken());
            assertEquals(3, parsed.kicksBeforeBan());
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.loadFromString(raw);
            var limits = CheaterMarks.limitsFrom(yaml);
            assertEquals(5, limits.get("ticktimer"));
            assertEquals(18, limits.get("timer"));
            assertEquals(20, limits.get("fastbreak"));
        }
    }

    @Test
    void defaultsApplyWhenKeysAreMissing() throws Exception {
        EscalationConfig c = parse("{}");
        assertEquals("http://usher:1790/alert", c.usherAlertUrl());
        assertEquals(3, c.kicksBeforeBan());
        assertEquals(24, c.kickWindowHours());
        assertEquals(12, c.banHours());
        assertEquals(300, c.flagContextSeconds());
    }

    @Test
    void rejectsNonPositiveValues() {
        assertThrows(IllegalArgumentException.class, () -> new EscalationConfig("", "t", 0, 24, 12, 300));
        assertThrows(IllegalArgumentException.class, () -> new EscalationConfig("", "t", 2, 0, 12, 300));
        assertThrows(IllegalArgumentException.class, () -> new EscalationConfig("", "t", 2, 24, 0, 300));
        assertThrows(IllegalArgumentException.class, () -> new EscalationConfig("", "t", 2, 24, 12, 0));
    }

    @Test
    void banReasonIsTheExactSpecText() {
        assertEquals("Cheating detected (2 anticheat kicks in 24h). Ban expires in 12 hours.",
                new EscalationConfig("", "t", 2, 24, 12, 300).banReason());
    }
}
