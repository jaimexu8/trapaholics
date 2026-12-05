package ac.trapaholics.predator;

import java.time.Duration;
import java.time.ZoneId;
import org.bukkit.configuration.ConfigurationSection;

public record ReportSettings(String usherAlertUrl, String usherAlertToken, Duration interval, ZoneId timeZone) {
    public static final String DEFAULT_URL = "http://usher:1790/alert";

    public static ReportSettings from(ConfigurationSection config) {
        return new ReportSettings(
                config.getString("report.usher-alert-url", DEFAULT_URL),
                normalizeToken(config.getString("report.usher-alert-token", "")),
                Duration.ofHours(Math.max(1, config.getLong("report.interval-hours", 6))),
                ZoneId.of(config.getString("history-time-zone", "America/New_York")));
    }

    static String normalizeToken(String raw) {
        if (raw == null) {
            return "";
        }
        String token = raw.trim();
        return token.startsWith("${") && token.endsWith("}") ? "" : token;
    }
}
