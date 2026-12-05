package ac.trapaholics.predator;

import java.util.Optional;
import java.util.random.RandomGenerator;
import org.bukkit.FluidCollisionMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

final class SpawnFinder {
    static final double FACE_HEIGHT = 2.4;

    private static final int ATTEMPTS = 32;
    private static final int SEARCH_UP = 6;
    private static final int SEARCH_DOWN = 10;
    private static final int HEADROOM = 3;

    private SpawnFinder() {
    }

    static Optional<Location> find(Player target, Phase phase, RandomGenerator rng) {
        Optional<Location> spot = find(target, phase, 1.0, rng);
        if (spot.isEmpty() && phase.needsSight()) {
            spot = find(target, phase, 0.5, rng);
        }
        return spot;
    }

    private static Optional<Location> find(Player target, Phase phase, double scale, RandomGenerator rng) {
        Location origin = target.getLocation();
        World world = origin.getWorld();
        Location eye = target.getEyeLocation();
        for (int i = 0; i < ATTEMPTS; i++) {
            double distance = rng.nextDouble(phase.minDistance(), phase.maxDistance()) * scale;
            double bearing = rng.nextDouble(phase.minBearing(), phase.maxBearing()) * (rng.nextBoolean() ? 1 : -1);
            Vector offset = ViewMath.horizontalOffset(origin.getYaw(), bearing, distance);
            int x = origin.getBlockX() + (int) Math.round(offset.getX());
            int z = origin.getBlockZ() + (int) Math.round(offset.getZ());
            if (!world.isChunkLoaded(x >> 4, z >> 4)) {
                continue;
            }
            Optional<Location> ground = groundAt(world, x, origin.getBlockY(), z)
                    .filter(spot -> !phase.needsSight() || canSee(eye, spot));
            if (ground.isPresent()) {
                return ground;
            }
        }
        return Optional.empty();
    }

    static boolean canSee(Location eye, Location spot) {
        Vector toFace = spot.toVector().add(new Vector(0, FACE_HEIGHT, 0)).subtract(eye.toVector());
        double distance = toFace.length();
        return eye.getWorld().rayTraceBlocks(eye, toFace.normalize(), distance, FluidCollisionMode.NEVER, true) == null;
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
