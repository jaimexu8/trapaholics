package ac.trapaholics.spawn;

import java.util.Optional;

public final class HomeSafety {
    public interface BlockView {
        boolean isBed(int x, int y, int z);

        Optional<BlockPos> otherBedHalf(int x, int y, int z);

        boolean isSuffocating(int x, int y, int z);

        boolean isHazard(int x, int y, int z);

        boolean canSupport(int x, int y, int z);

        /** Highest point of the block's collision shape above its base, 0 when it has none. */
        double collisionTop(int x, int y, int z);

        int minHeight();
    }

    public enum Verdict {
        SAFE,
        BED_MISSING,
        OBSTRUCTED,
        UNSAFE_GROUND
    }

    static final double HALF_WIDTH = 0.3;
    static final double HEIGHT = 1.8;
    static final int MAX_DROP = 3;
    private static final double EPS = 1.0e-3;

    private HomeSafety() {
    }

    public static Verdict check(Home home, BlockView blocks, boolean requireSupport) {
        if (home.bedBlock().isPresent()) {
            BlockPos bed = home.bedBlock().get();
            if (!blocks.isBed(bed.x(), bed.y(), bed.z())) {
                return Verdict.BED_MISSING;
            }
        }

        HomePosition pos = home.position();
        int cx = floor(pos.x());
        int cz = floor(pos.z());
        int feet = floor(pos.y() + EPS);
        int top = floor(pos.y() + HEIGHT - EPS);
        if (feet < blocks.minHeight()) {
            return Verdict.UNSAFE_GROUND;
        }
        for (int y = feet; y <= top; y++) {
            if (blocks.isSuffocating(cx, y, cz)) {
                return Verdict.OBSTRUCTED;
            }
        }
        for (int y = feet - 1; y <= top; y++) {
            if (blocks.isHazard(cx, y, cz)) {
                return Verdict.UNSAFE_GROUND;
            }
        }
        if (requireSupport && !supported(pos, feet, blocks)) {
            return Verdict.UNSAFE_GROUND;
        }
        return Verdict.SAFE;
    }

    private static boolean supported(HomePosition pos, int feet, BlockView blocks) {
        int minX = floor(pos.x() - HALF_WIDTH);
        int maxX = floor(pos.x() + HALF_WIDTH);
        int minZ = floor(pos.z() - HALF_WIDTH);
        int maxZ = floor(pos.z() + HALF_WIDTH);
        int lowest = Math.max(feet - MAX_DROP, blocks.minHeight());
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int y = feet; y >= lowest; y--) {
                    if (blocks.canSupport(x, y, z)) {
                        return true;
                    }
                }
            }
        }
        return false;
    }

    private static int floor(double value) {
        return (int) Math.floor(value);
    }
}
