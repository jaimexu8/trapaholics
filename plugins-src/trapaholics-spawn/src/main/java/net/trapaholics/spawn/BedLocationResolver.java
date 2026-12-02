package net.trapaholics.spawn;

public final class BedLocationResolver {
    public interface BlockQuery {
        boolean isPassable(int x, int y, int z);

        boolean isSolid(int x, int y, int z);
    }

    private static final int[][] CARDINAL_OFFSETS = {
            {1, 0}, {-1, 0}, {0, 1}, {0, -1}
    };

    private BedLocationResolver() {
    }

    public static HomePosition resolveStandingPosition(
            String worldName,
            int bedX,
            int bedY,
            int bedZ,
            HomePosition playerPos,
            BlockQuery blocks
    ) {
        float yaw = playerPos != null ? playerPos.yaw() : 0f;
        float pitch = playerPos != null ? playerPos.pitch() : 0f;

        if (blocks.isPassable(bedX, bedY + 1, bedZ) && blocks.isPassable(bedX, bedY + 2, bedZ)) {
            return new HomePosition(worldName, bedX + 0.5, bedY + 0.6, bedZ + 0.5, yaw, pitch);
        }

        if (playerPos != null && worldName.equals(playerPos.world())) {
            double dx = playerPos.x() - (bedX + 0.5);
            double dy = playerPos.y() - bedY;
            double dz = playerPos.z() - (bedZ + 0.5);
            if (dx * dx + dy * dy + dz * dz <= 36.0) {
                int px = (int) Math.floor(playerPos.x());
                int py = (int) Math.floor(playerPos.y());
                int pz = (int) Math.floor(playerPos.z());
                if (blocks.isPassable(px, py, pz)
                        && blocks.isPassable(px, py + 1, pz)
                        && blocks.isSolid(px, py - 1, pz)) {
                    return playerPos;
                }
            }
        }

        for (int[] offset : CARDINAL_OFFSETS) {
            int nx = bedX + offset[0];
            int nz = bedZ + offset[1];
            if (blocks.isPassable(nx, bedY, nz)
                    && blocks.isPassable(nx, bedY + 1, nz)
                    && blocks.isSolid(nx, bedY - 1, nz)) {
                return new HomePosition(worldName, nx + 0.5, bedY, nz + 0.5, yaw, pitch);
            }
        }

        return new HomePosition(worldName, bedX + 0.5, bedY + 0.6, bedZ + 0.5, yaw, pitch);
    }
}
