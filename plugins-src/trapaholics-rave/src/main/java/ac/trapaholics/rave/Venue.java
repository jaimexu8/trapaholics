package ac.trapaholics.rave;

import ac.trapaholics.rave.show.Frame;
import java.io.File;
import java.io.IOException;
import java.util.Optional;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;

// Where the music plays from and which way the stage faces. Stored in venue.yml in the data
// folder, set in game with /rave setvenue.
record Venue(String world, double x, double y, double z, double yaw) {
    static Optional<Venue> load(File file) {
        if (!file.isFile()) {
            return Optional.empty();
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        String world = yaml.getString("world");
        if (world == null) {
            return Optional.empty();
        }
        return Optional.of(new Venue(world, yaml.getDouble("x"), yaml.getDouble("y"), yaml.getDouble("z"),
                yaml.getDouble("yaw")));
    }

    static Venue of(Location location) {
        return new Venue(location.getWorld().getName(), location.getX(), location.getY(), location.getZ(),
                location.getYaw());
    }

    void save(File file) throws IOException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("world", world);
        yaml.set("x", x);
        yaml.set("y", y);
        yaml.set("z", z);
        yaml.set("yaw", yaw);
        yaml.save(file);
    }

    Optional<World> bukkitWorld() {
        return Optional.ofNullable(Bukkit.getWorld(world));
    }

    Optional<Location> location() {
        return bukkitWorld().map(w -> new Location(w, x, y, z));
    }

    Frame frame() {
        return new Frame(x, y, z, yaw);
    }

    int chunkX() {
        return (int) Math.floor(x) >> 4;
    }

    int chunkZ() {
        return (int) Math.floor(z) >> 4;
    }

    long chunkKey() {
        return Chunk.getChunkKey(chunkX(), chunkZ());
    }

    String describe() {
        return "%s %.1f %.1f %.1f facing %.0f".formatted(world, x, y, z, yaw);
    }
}
