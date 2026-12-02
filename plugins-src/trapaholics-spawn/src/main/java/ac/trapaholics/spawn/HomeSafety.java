package ac.trapaholics.spawn;

public final class HomeSafety {
    public interface BlockView {
        /** Height of the block's collision shape above its base (0 when the block has no collision). */
        double collisionTop(int x, int y, int z);

        boolean isHazard(int x, int y, int z);

        boolean isBed(int x, int y, int z);
    }

    public enum Verdict {
        SAFE,
        BED_MISSING,
        OBSTRUCTED,
        UNSAFE_GROUND
    }

    private static final double HALF_WIDTH = 0.3;
    private static final double HEIGHT = 1.8;
    private static final double EPS = 1.0e-3;
    private static final int MAX_DROP = 3;

    private HomeSafety() {
    }

    public static Verdict check(Home home, BlockView blocks) {
        if (home.bedBlock().isPresent()) {
            BlockPos bed = home.bedBlock().get();
            if (!blocks.isBed(bed.x(), bed.y(), bed.z())) {
                return Verdict.BED_MISSING;
            }
        }

        HomePosition pos = home.position();
        int minX = floor(pos.x() - HALF_WIDTH);
        int maxX = floor(pos.x() + HALF_WIDTH - EPS);
        int minZ = floor(pos.z() - HALF_WIDTH);
        int maxZ = floor(pos.z() + HALF_WIDTH - EPS);
        int minY = floor(pos.y());
        int maxY = floor(pos.y() + HEIGHT - EPS);
        for (int x = minX; x <= maxX; x++) {
            for (int z = minZ; z <= maxZ; z++) {
                for (int y = minY; y <= maxY; y++) {
                    if (blocks.isHazard(x, y, z)) {
                        return Verdict.UNSAFE_GROUND;
                    }
                    double top = blocks.collisionTop(x, y, z);
                    if (top > 0 && y + top > pos.y() + EPS) {
                        return Verdict.OBSTRUCTED;
                    }
                }
            }
        }

        int cx = floor(pos.x());
        int cz = floor(pos.z());
        for (int y = minY; y >= minY - MAX_DROP; y--) {
            if (blocks.isHazard(cx, y, cz)) {
                return Verdict.UNSAFE_GROUND;
            }
            double top = blocks.collisionTop(cx, y, cz);
            if (top > 0 && y + top <= pos.y() + EPS) {
                return Verdict.SAFE;
            }
        }
        return Verdict.UNSAFE_GROUND;
    }

    private static int floor(double value) {
        return (int) Math.floor(value);
    }
}
