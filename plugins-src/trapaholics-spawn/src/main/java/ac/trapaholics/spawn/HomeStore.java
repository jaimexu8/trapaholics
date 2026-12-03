package ac.trapaholics.spawn;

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
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

public final class HomeStore {
    public record WriteResult(boolean saved, boolean existed) {
    }

    private record Entry(Map<String, Home> homes, boolean readable) {
    }

    private static final char PATH_SEPARATOR = '/';

    private final Path homesDir;
    private final Logger logger;
    private final Map<UUID, Entry> cache = new LinkedHashMap<>();

    public HomeStore(Path homesDir, Logger logger) {
        this.homesDir = homesDir;
        this.logger = logger;
    }

    public synchronized Optional<Home> getHome(UUID playerId, String group) {
        return Optional.ofNullable(load(playerId).homes().get(group));
    }

    public synchronized Map<String, Home> getAllHomes(UUID playerId) {
        return load(playerId).homes();
    }

    public synchronized WriteResult setHome(UUID playerId, String group, Home home) {
        Entry entry = load(playerId);
        boolean existed = entry.homes().containsKey(group);
        if (!entry.readable()) {
            logger.severe("Refusing to overwrite unreadable homes file " + fileFor(playerId));
            return new WriteResult(false, existed);
        }
        Map<String, Home> updated = new LinkedHashMap<>(entry.homes());
        updated.put(group, home);
        return write(playerId, updated, existed);
    }

    public synchronized WriteResult deleteHome(UUID playerId, String group) {
        Entry entry = load(playerId);
        boolean existed = entry.homes().containsKey(group);
        if (!entry.readable()) {
            logger.severe("Refusing to overwrite unreadable homes file " + fileFor(playerId));
            return new WriteResult(false, existed);
        }
        if (!existed) {
            return new WriteResult(true, false);
        }
        Map<String, Home> updated = new LinkedHashMap<>(entry.homes());
        updated.remove(group);
        return write(playerId, updated, true);
    }

    public synchronized void evict(UUID playerId) {
        cache.remove(playerId);
    }

    private WriteResult write(UUID playerId, Map<String, Home> homes, boolean existed) {
        try {
            save(playerId, homes);
        } catch (IOException e) {
            logger.log(Level.SEVERE, "Failed to save homes for " + playerId, e);
            return new WriteResult(false, existed);
        }
        cache.put(playerId, new Entry(Collections.unmodifiableMap(homes), true));
        return new WriteResult(true, existed);
    }

    private Entry load(UUID playerId) {
        return cache.computeIfAbsent(playerId, this::loadFromDisk);
    }

    private Entry loadFromDisk(UUID playerId) {
        Path file = fileFor(playerId);
        if (!Files.exists(file)) {
            return new Entry(Map.of(), true);
        }
        try {
            return new Entry(Collections.unmodifiableMap(parse(file)), true);
        } catch (IOException | InvalidConfigurationException e) {
            logger.log(Level.SEVERE, "Unreadable homes file " + file
                    + "; homes for this player are ignored and the file is left untouched until it is fixed", e);
            return new Entry(Map.of(), false);
        }
    }

    private static Map<String, Home> parse(Path file) throws IOException, InvalidConfigurationException {
        YamlConfiguration yaml = newYaml();
        yaml.load(file.toFile());
        Map<String, Home> result = new LinkedHashMap<>();
        if (!yaml.contains("homes")) {
            return result;
        }
        ConfigurationSection section = yaml.getConfigurationSection("homes");
        if (section == null) {
            throw new InvalidConfigurationException("'homes' is not a section");
        }
        for (String group : section.getKeys(false)) {
            ConfigurationSection entry = section.getConfigurationSection(group);
            if (entry == null) {
                throw new InvalidConfigurationException("home '" + group + "' is not a section");
            }
            String world = entry.getString("world");
            if (world == null || world.isEmpty()) {
                throw new InvalidConfigurationException("home '" + group + "' has no world");
            }
            HomePosition position = new HomePosition(
                    world,
                    coordinate(entry, group, "x"),
                    coordinate(entry, group, "y"),
                    coordinate(entry, group, "z"),
                    (float) angle(entry, group, "yaw"),
                    (float) angle(entry, group, "pitch")
            );
            if (!entry.contains("bed")) {
                result.put(group, Home.at(position));
                continue;
            }
            ConfigurationSection bed = entry.getConfigurationSection("bed");
            if (bed == null) {
                throw new InvalidConfigurationException("home '" + group + "' bed is not a section");
            }
            result.put(group, Home.atBed(position, new BlockPos(
                    blockCoordinate(bed, group, "x"),
                    blockCoordinate(bed, group, "y"),
                    blockCoordinate(bed, group, "z"))));
        }
        return result;
    }

    private static double coordinate(ConfigurationSection entry, String group, String key)
            throws InvalidConfigurationException {
        if (!(entry.get(key) instanceof Number number) || !Double.isFinite(number.doubleValue())) {
            throw new InvalidConfigurationException("home '" + group + "' has a missing or invalid " + key);
        }
        return number.doubleValue();
    }

    private static double angle(ConfigurationSection entry, String group, String key)
            throws InvalidConfigurationException {
        return entry.contains(key) ? coordinate(entry, group, key) : 0.0;
    }

    private static int blockCoordinate(ConfigurationSection bed, String group, String key)
            throws InvalidConfigurationException {
        if (!(bed.get(key) instanceof Integer value)) {
            throw new InvalidConfigurationException("home '" + group + "' bed has a missing or invalid " + key);
        }
        return value;
    }

    private void save(UUID playerId, Map<String, Home> homes) throws IOException {
        Files.createDirectories(homesDir);
        Path file = fileFor(playerId);
        if (homes.isEmpty()) {
            Files.deleteIfExists(file);
            return;
        }
        YamlConfiguration yaml = newYaml();
        ConfigurationSection root = yaml.createSection("homes");
        for (Map.Entry<String, Home> e : homes.entrySet()) {
            ConfigurationSection section = root.createSection(e.getKey());
            HomePosition pos = e.getValue().position();
            section.set("world", pos.world());
            section.set("x", pos.x());
            section.set("y", pos.y());
            section.set("z", pos.z());
            section.set("yaw", (double) pos.yaw());
            section.set("pitch", (double) pos.pitch());
            e.getValue().bedBlock().ifPresent(bed -> {
                ConfigurationSection bedSection = section.createSection("bed");
                bedSection.set("x", bed.x());
                bedSection.set("y", bed.y());
                bedSection.set("z", bed.z());
            });
        }
        Path tmp = homesDir.resolve(playerId + ".yml.tmp");
        yaml.save(tmp.toFile());
        try {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(tmp, file, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    private static YamlConfiguration newYaml() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.options().pathSeparator(PATH_SEPARATOR);
        return yaml;
    }

    private Path fileFor(UUID playerId) {
        return homesDir.resolve(playerId + ".yml");
    }
}
