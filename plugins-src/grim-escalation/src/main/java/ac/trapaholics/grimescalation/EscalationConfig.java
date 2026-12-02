package ac.trapaholics.grimescalation;

import java.time.Duration;
import org.bukkit.configuration.ConfigurationSection;

public record EscalationConfig(
        String usherAlertUrl,
        String usherAlertToken,
        int kicksBeforeBan,
        int kickWindowHours,
        int banHours,
        int flagContextSeconds) {

    public static final String DEFAULT_URL = "http://usher:1790/alert";

    public EscalationConfig {
        usherAlertUrl = usherAlertUrl == null || usherAlertUrl.isBlank() ? DEFAULT_URL : usherAlertUrl.trim();
        usherAlertToken = normalizeToken(usherAlertToken);
        if (kicksBeforeBan < 1 || kickWindowHours < 1 || banHours < 1 || flagContextSeconds < 1) {
            throw new IllegalArgumentException("kicks-before-ban, kick-window-hours, ban-hours and flag-context-seconds must be positive");
        }
    }

    public static EscalationConfig from(ConfigurationSection section) {
        return new EscalationConfig(
                section.getString("usher-alert-url", DEFAULT_URL),
                section.getString("usher-alert-token", ""),
                section.getInt("kicks-before-ban", 2),
                section.getInt("kick-window-hours", 24),
                section.getInt("ban-hours", 12),
                section.getInt("flag-context-seconds", 300));
    }

    public boolean hasToken() {
        return !usherAlertToken.isEmpty();
    }

    public Duration kickWindow() {
        return Duration.ofHours(kickWindowHours);
    }

    public Duration banDuration() {
        return Duration.ofHours(banHours);
    }

    public Duration flagContext() {
        return Duration.ofSeconds(flagContextSeconds);
    }

    public String banReason() {
        return "Cheating detected (" + kicksBeforeBan + " anticheat kicks in " + kickWindowHours
                + "h). Ban expires in " + banHours + " hours.";
    }

    private static String normalizeToken(String raw) {
        if (raw == null) {
            return "";
        }
        String token = raw.trim();
        return token.startsWith("${") && token.endsWith("}") ? "" : token;
    }
}
