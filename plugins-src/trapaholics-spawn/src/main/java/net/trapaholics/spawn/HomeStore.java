package net.trapaholics.spawn;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

public final class HomeStore {
    private final Path homesDir;
    private final Logger logger;
    private final Map<UUID, Map<String, HomePosition>> cache = new ConcurrentHashMap<>();

    public HomeStore(Path homesDir, Logger logger) {
        this.homesDir = homesDir;
        this.logger = logger;
    }

    public synchronized Optional<HomePosition> getHome(UUID playerId, String group) {
        Map<String, HomePosition> homes = loadOrCached(playerId);
        return Optional.ofNullable(homes.get(group));
    }

    public synchronized boolean setHome(UUID playerId, String group, HomePosition position) {
        Map<String, HomePosition> homes = loadOrCached(playerId);
        boolean replaced = homes.put(group, position) != null;
        save(playerId, homes);
        return replaced;
    }

    public synchronized boolean deleteHome(UUID playerId, String group) {
        Map<String, HomePosition> homes = loadOrCached(playerId);
        boolean removed = homes.remove(group) != null;
        if (removed) {
            save(playerId, homes);
        }
        return removed;
    }

    public synchronized Map<String, HomePosition> getAllHomes(UUID playerId) {
        return Collections.unmodifiableMap(new LinkedHashMap<>(loadOrCached(playerId)));
    }

    public synchronized void evict(UUID playerId) {
        cache.remove(playerId);
    }

    private Map<String, HomePosition> loadOrCached(UUID playerId) {
        return cache.computeIfAbsent(playerId, this::loadFromDisk);
    }

    private Map<String, HomePosition> loadFromDisk(UUID playerId) {
        Map<String, HomePosition> result = new LinkedHashMap<>();
        Path file = fileFor(playerId);
        if (!Files.exists(file)) {
            return result;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file.toFile());
        ConfigurationSection section = yaml.getConfigurationSection("homes");
        if (section == null) {
            return result;
        }
        for (String group : section.getKeys(false)) {
            ConfigurationSection entry = section.getConfigurationSection(group);
            if (entry == null) {
                continue;
            }
            String world = entry.getString("world");
            if (world == null || world.isEmpty()) {
                continue;
            }
            result.put(group, new HomePosition(
                    world,
                    entry.getDouble("x"),
                    entry.getDouble("y"),
                    entry.getDouble("z"),
                    (float) entry.getDouble("yaw"),
                    (float) entry.getDouble("pitch")
            ));
        }
        return result;
    }

    private void save(UUID playerId, Map<String, HomePosition> homes) {
        try {
            Files.createDirectories(homesDir);
            Path file = fileFor(playerId);
            if (homes.isEmpty()) {
                Files.deleteIfExists(file);
                return;
            }
            YamlConfiguration yaml = new YamlConfiguration();
            for (Map.Entry<String, HomePosition> entry : homes.entrySet()) {
                String base = "homes." + entry.getKey() + ".";
                HomePosition pos = entry.getValue();
                yaml.set(base + "world", pos.world());
                yaml.set(base + "x", pos.x());
                yaml.set(base + "y", pos.y());
                yaml.set(base + "z", pos.z());
                yaml.set(base + "yaw", (double) pos.yaw());
                yaml.set(base + "pitch", (double) pos.pitch());
            }
            Path tmp = homesDir.resolve(playerId + ".yml.tmp");
            yaml.save(tmp.toFile());
            try {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException ignored) {
                Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
            }
        } catch (IOException e) {
            logger.log(Level.SEVERE, "Failed to save homes for " + playerId, e);
        }
    }

    private Path fileFor(UUID playerId) {
        return homesDir.resolve(playerId + ".yml");
    }
}
