package ac.trapaholics.predator;

import java.util.Optional;
import java.util.random.RandomGenerator;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

final class SpawnFinder {
    private static final int ATTEMPTS = 24;
    private static final int SEARCH_UP = 6;
    private static final int SEARCH_DOWN = 10;
    private static final int HEADROOM = 3;

    private SpawnFinder() {
    }

    static Optional<Location> find(Player target, Phase phase, RandomGenerator rng) {
        Location origin = target.getLocation();
        World world = origin.getWorld();
        for (int i = 0; i < ATTEMPTS; i++) {
            double distance = rng.nextDouble(phase.minDistance(), phase.maxDistance());
            double bearing = rng.nextDouble(phase.minBearing(), phase.maxBearing()) * (rng.nextBoolean() ? 1 : -1);
            Vector offset = ViewMath.horizontalOffset(origin.getYaw(), bearing, distance);
            int x = origin.getBlockX() + (int) Math.round(offset.getX());
            int z = origin.getBlockZ() + (int) Math.round(offset.getZ());
            if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                continue;
            }
            Optional<Location> ground = groundAt(world, x, origin.getBlockY(), z);
            if (ground.isPresent()) {
                return ground;
            }
        }
        return Optional.empty();
    }

    private static Optional<Location> groundAt(World world, int x, int startY, int z) {
        int top = Math.min(world.getMaxHeight() - HEADROOM - 1, startY + SEARCH_UP);
        int bottom = Math.max(world.getMinHeight() + 1, startY - SEARCH_DOWN);
        for (int y = top; y >= bottom; y--) {
            if (standable(world, x, y, z)) {
                return Optional.of(new Location(world, x + 0.5, y, z + 0.5));
            }
        }
        return Optional.empty();
    }

    private static boolean standable(World world, int x, int y, int z) {
        Block floor = world.getBlockAt(x, y - 1, z);
        if (!floor.isSolid()) {
            return false;
        }
        for (int dy = 0; dy < HEADROOM; dy++) {
            Block space = world.getBlockAt(x, y + dy, z);
            if (!space.isPassable() || space.isLiquid()) {
                return false;
            }
        }
        return true;
    }
}
