package ac.trapaholics.spawn;

import java.util.Optional;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.mvplugins.multiverse.core.MultiverseCoreApi;
import org.mvplugins.multiverse.core.world.LoadedMultiverseWorld;

public final class MultiverseSpawnLookup implements SpawnHomeService.SpawnLookup {
    private final Logger logger;

    public MultiverseSpawnLookup(Logger logger) {
        this.logger = logger;
    }

    @Override
    public Optional<HomePosition> findSpawn(String worldName) {
        if (Bukkit.getPluginManager().isPluginEnabled("Multiverse-Core")) {
            Optional<Location> mvSpawn = MultiverseAccessor.getSpawnLocation(worldName, logger);
            if (mvSpawn.isPresent()) {
                return Optional.of(toHomePosition(mvSpawn.get()));
            }
        }
        World world = Bukkit.getWorld(worldName);
        if (world == null) {
            return Optional.empty();
        }
        return Optional.of(toHomePosition(world.getSpawnLocation()));
    }

    public boolean isFlightWorld(String worldName) {
        if (!Bukkit.getPluginManager().isPluginEnabled("Multiverse-Core")) {
            return false;
        }
        return MultiverseAccessor.getGameMode(worldName, logger)
                .map(mode -> mode == GameMode.CREATIVE || mode == GameMode.SPECTATOR)
                .orElse(false);
    }

    public static HomePosition toHomePosition(Location loc) {
        return new HomePosition(
                loc.getWorld().getName(),
                loc.getX(),
                loc.getY(),
                loc.getZ(),
                loc.getYaw(),
                loc.getPitch()
        );
    }

    public static Optional<Location> toBukkitLocation(HomePosition pos) {
        World world = Bukkit.getWorld(pos.world());
        if (world == null) {
            return Optional.empty();
        }
        return Optional.of(new Location(world, pos.x(), pos.y(), pos.z(), pos.yaw(), pos.pitch()));
    }

    private static final class MultiverseAccessor {
        private static Optional<GameMode> getGameMode(String worldName, Logger logger) {
            try {
                MultiverseCoreApi api = MultiverseCoreApi.get();
                if (api == null) {
                    return Optional.empty();
                }
                return Optional.ofNullable(api.getWorldManager().getLoadedWorld(worldName).getOrNull())
                        .map(LoadedMultiverseWorld::getGameMode);
            } catch (RuntimeException e) {
                logger.log(Level.WARNING, "Failed to read Multiverse-Core gamemode for " + worldName, e);
                return Optional.empty();
            }
        }

        private static Optional<Location> getSpawnLocation(String worldName, Logger logger) {
            try {
                MultiverseCoreApi api = MultiverseCoreApi.get();
                if (api == null) {
                    return Optional.empty();
                }
                LoadedMultiverseWorld mvWorld = api.getWorldManager()
                        .getLoadedWorld(worldName)
                        .getOrNull();
                if (mvWorld == null) {
                    return Optional.empty();
                }
                Location spawn = mvWorld.getSpawnLocation();
                if (spawn == null || spawn.getWorld() == null) {
                    return Optional.empty();
                }
                return Optional.of(spawn);
            } catch (RuntimeException e) {
                logger.log(Level.WARNING, "Failed to read Multiverse-Core spawn for " + worldName, e);
                return Optional.empty();
            }
        }
    }
}
