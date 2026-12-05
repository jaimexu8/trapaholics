package ac.trapaholics.predator;

import java.time.Duration;
import java.util.Set;
import org.bukkit.configuration.ConfigurationSection;

public record PredatorSettings(
        Set<String> worlds,
        long checkIntervalTicks,
        double chancePerCheck,
        Duration cooldown,
        double minDistanceFromOtherPlayers,
        double minDistanceFromSpawn,
        int darkLightLevel,
        int huntDread,
        double huntDamage,
        boolean extinguishLights,
        String skinValue,
        String skinSignature
) {
    public static PredatorSettings from(ConfigurationSection config) {
        return new PredatorSettings(
                Set.copyOf(config.getStringList("worlds")),
                Math.max(1, config.getLong("check-interval-seconds", 30)) * 20L,
                config.getDouble("chance-per-check", 0.05),
                Duration.ofMinutes(config.getLong("cooldown-minutes", 6)),
                config.getDouble("min-distance-from-other-players", 64),
                config.getDouble("min-distance-from-spawn", 160),
                config.getInt("dark-light-level", 7),
                config.getInt("hunt-dread", 80),
                config.getDouble("hunt-damage", 7.0),
                config.getBoolean("extinguish-lights", true),
                config.getString("skin.value", ""),
                config.getString("skin.signature", "")
        );
    }

    public boolean hasBedrockSkin() {
        return !skinValue.isBlank();
    }
}
