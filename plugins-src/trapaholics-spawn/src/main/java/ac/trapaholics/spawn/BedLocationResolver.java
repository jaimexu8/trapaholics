package ac.trapaholics.spawn;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;

public final class BedLocationResolver {
    private static final int[][] OFFSETS = {
            {1, 0}, {-1, 0}, {0, 1}, {0, -1},
            {1, 1}, {1, -1}, {-1, 1}, {-1, -1}
    };
    private static final int[] DY = {0, 1, -1};
    private static final double MAX_FLOOR_IN_CELL = 0.5;
    private static final double BED_TOP = 0.5625;
    private static final double EPS = 1.0e-6;

    private BedLocationResolver() {
    }

    public static Optional<HomePosition> resolveStandingPosition(
            String worldName,
            BlockPos bed,
            HomePosition playerPos,
            HomeSafety.BlockView blocks
    ) {
        float yaw = playerPos != null ? playerPos.yaw() : 0f;
        float pitch = playerPos != null ? playerPos.pitch() : 0f;
        List<BlockPos> halves = new ArrayList<>(2);
        halves.add(bed);
        blocks.otherBedHalf(bed.x(), bed.y(), bed.z()).ifPresent(halves::add);

        List<HomePosition> candidates = new ArrayList<>();
        for (BlockPos half : halves) {
            for (int[] offset : OFFSETS) {
                for (int dy : DY) {
                    int x = half.x() + offset[0];
                    int y = half.y() + dy;
                    int z = half.z() + offset[1];
                    standingY(x, y, z, blocks).ifPresent(sy ->
                            candidates.add(new HomePosition(worldName, x + 0.5, sy, z + 0.5, yaw, pitch)));
                }
            }
        }
        if (playerPos != null && worldName.equals(playerPos.world())) {
            candidates.sort(Comparator.comparingDouble(c -> distanceSq(c, playerPos)));
        }
        for (BlockPos half : halves) {
            candidates.add(new HomePosition(worldName, half.x() + 0.5, half.y() + BED_TOP, half.z() + 0.5, yaw, pitch));
        }

        for (HomePosition candidate : candidates) {
            if (HomeSafety.check(Home.atBed(candidate, bed), blocks, true) == HomeSafety.Verdict.SAFE) {
                return Optional.of(candidate);
            }
        }
        return Optional.empty();
    }

    private static Optional<Double> standingY(int x, int y, int z, HomeSafety.BlockView blocks) {
        if (blocks.isBed(x, y, z)) {
            return Optional.empty();
        }
        double floor = blocks.collisionTop(x, y, z);
        if (floor > MAX_FLOOR_IN_CELL) {
            return Optional.empty();
        }
        if (floor == 0 && Math.abs(blocks.collisionTop(x, y - 1, z) - 1.0) > EPS) {
            return Optional.empty();
        }
        return Optional.of(y + floor);
    }

    private static double distanceSq(HomePosition a, HomePosition b) {
        double dx = a.x() - b.x();
        double dy = a.y() - b.y();
        double dz = a.z() - b.z();
        return dx * dx + dy * dy + dz * dz;
    }
}
