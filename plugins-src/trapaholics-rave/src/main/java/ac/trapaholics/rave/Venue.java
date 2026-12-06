package ac.trapaholics.rave;

import java.io.File;
import java.io.IOException;
import java.util.Optional;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;

// Where the music plays from. Stored in venue.yml in the data folder, set in game with /rave setvenue.
record Venue(String world, double x, double y, double z) {
    static Optional<Venue> load(File file) {
        if (!file.isFile()) {
            return Optional.empty();
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        String world = yaml.getString("world");
        if (world == null) {
            return Optional.empty();
        }
        return Optional.of(new Venue(world, yaml.getDouble("x"), yaml.getDouble("y"), yaml.getDouble("z")));
    }

    static Venue of(Location location) {
        return new Venue(location.getWorld().getName(), location.getX(), location.getY(), location.getZ());
    }

    void save(File file) throws IOException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("world", world);
        yaml.set("x", x);
        yaml.set("y", y);
        yaml.set("z", z);
        yaml.save(file);
    }

    Optional<Location> location() {
        World w = Bukkit.getWorld(world);
        return w == null ? Optional.empty() : Optional.of(new Location(w, x, y, z));
    }

    long chunkKey() {
        return Chunk.getChunkKey((int) Math.floor(x) >> 4, (int) Math.floor(z) >> 4);
    }

    String describe() {
        return "%s %.1f %.1f %.1f".formatted(world, x, y, z);
    }
}
