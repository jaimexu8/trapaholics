package ac.trapaholics.rave;

import ac.trapaholics.rave.show.Frame;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldguard.WorldGuard;
import com.sk89q.worldguard.protection.flags.Flags;
import com.sk89q.worldguard.protection.flags.StateFlag;
import com.sk89q.worldguard.protection.managers.RegionManager;
import com.sk89q.worldguard.protection.managers.storage.StorageException;
import com.sk89q.worldguard.protection.regions.ProtectedCuboidRegion;
import com.sk89q.worldguard.protection.regions.RegionContainer;
import java.util.logging.Level;
import java.util.logging.Logger;
import org.bukkit.Bukkit;
import org.bukkit.World;

final class VenueRegion {
    static final String REGION_ID = "rave";
    private static final int RIGHT_EXTENT = 20;
    private static final int BACK_EXTENT = -16;
    private static final int FRONT_EXTENT = 28;
    private static final int PRIORITY = 10;

    record Cuboid(int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
    }

    private VenueRegion() {
    }

    static Cuboid bounds(Frame frame, int minY, int maxY) {
        int[][] corners = {
            {-RIGHT_EXTENT, BACK_EXTENT},
            {RIGHT_EXTENT, BACK_EXTENT},
            {-RIGHT_EXTENT, FRONT_EXTENT},
            {RIGHT_EXTENT, FRONT_EXTENT},
        };
        int minX = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        for (int[] c : corners) {
            double[] p = frame.toWorld(c[0], 0, c[1]);
            int bx = (int) Math.floor(p[0]);
            int bz = (int) Math.floor(p[2]);
            minX = Math.min(minX, bx);
            minZ = Math.min(minZ, bz);
            maxX = Math.max(maxX, bx);
            maxZ = Math.max(maxZ, bz);
        }
        return new Cuboid(minX, minY, minZ, maxX, maxY, maxZ);
    }

    static void sync(Venue venue, Logger logger) {
        if (!Bukkit.getPluginManager().isPluginEnabled("WorldGuard")) {
            return;
        }
        WorldGuardBridge.sync(venue, logger);
    }

    private static final class WorldGuardBridge {
        private static void sync(Venue venue, Logger logger) {
            RegionContainer container = WorldGuard.getInstance().getPlatform().getRegionContainer();
            String activeWorld = venue == null ? null : venue.world();
            for (World world : Bukkit.getWorlds()) {
                if (world.getName().equals(activeWorld)) {
                    continue;
                }
                RegionManager manager = container.get(BukkitAdapter.adapt(world));
                if (manager != null && manager.hasRegion(REGION_ID)) {
                    manager.removeRegion(REGION_ID);
                    save(manager, world.getName(), logger);
                }
            }
            if (venue == null) {
                return;
            }
            World world = venue.bukkitWorld().orElse(null);
            if (world == null) {
                return;
            }
            RegionManager manager = container.get(BukkitAdapter.adapt(world));
            if (manager == null) {
                return;
            }
            Cuboid c = bounds(venue.frame(), world.getMinHeight(), world.getMaxHeight() - 1);
            ProtectedCuboidRegion region = new ProtectedCuboidRegion(
                    REGION_ID,
                    BlockVector3.at(c.minX(), c.minY(), c.minZ()),
                    BlockVector3.at(c.maxX(), c.maxY(), c.maxZ()));
            region.setPriority(PRIORITY);
            region.setFlag(Flags.PVP, StateFlag.State.DENY);
            region.setFlag(Flags.MOB_SPAWNING, StateFlag.State.DENY);
            region.setFlag(Flags.CREEPER_EXPLOSION, StateFlag.State.DENY);
            region.setFlag(Flags.OTHER_EXPLOSION, StateFlag.State.DENY);
            region.setFlag(Flags.TNT, StateFlag.State.DENY);
            region.setFlag(Flags.FIREWORK_DAMAGE, StateFlag.State.DENY);
            region.setFlag(Flags.FIRE_SPREAD, StateFlag.State.DENY);
            region.setFlag(Flags.LAVA_FIRE, StateFlag.State.DENY);
            manager.addRegion(region);
            save(manager, world.getName(), logger);
        }

        private static void save(RegionManager manager, String world, Logger logger) {
            try {
                manager.saveChanges();
            } catch (StorageException e) {
                logger.log(Level.WARNING, "Could not save WorldGuard regions for " + world, e);
            }
        }
    }
}
