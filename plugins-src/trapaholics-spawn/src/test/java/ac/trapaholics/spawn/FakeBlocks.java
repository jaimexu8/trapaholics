package ac.trapaholics.spawn;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

final class FakeBlocks implements HomeSafety.BlockView {
    enum Kind {
        STONE(true, false, true, 1.0),
        CHEST(false, false, true, 0.875),
        FENCE(false, false, true, 1.5),
        STAIRS(false, false, true, 1.0),
        OPEN_DOOR(false, false, true, 1.0),
        TOP_SLAB(false, false, true, 1.0),
        BOTTOM_SLAB(false, false, true, 0.5),
        CARPET(false, false, true, 0.0625),
        BED(false, false, true, 0.5625),
        WATER(false, false, true, 0.0),
        LAVA(false, true, false, 0.0),
        FIRE(false, true, false, 0.0),
        MAGMA(false, true, true, 1.0);

        final boolean suffocating;
        final boolean hazard;
        final boolean support;
        final double top;

        Kind(boolean suffocating, boolean hazard, boolean support, double top) {
            this.suffocating = suffocating;
            this.hazard = hazard;
            this.support = support;
            this.top = top;
        }
    }

    private final Map<BlockPos, Kind> blocks = new HashMap<>();
    private final Map<BlockPos, BlockPos> bedHalves = new HashMap<>();
    private int minHeight = -64;

    FakeBlocks set(int x, int y, int z, Kind kind) {
        blocks.put(new BlockPos(x, y, z), kind);
        return this;
    }

    FakeBlocks fill(int x1, int y1, int z1, int x2, int y2, int z2, Kind kind) {
        for (int x = Math.min(x1, x2); x <= Math.max(x1, x2); x++) {
            for (int y = Math.min(y1, y2); y <= Math.max(y1, y2); y++) {
                for (int z = Math.min(z1, z2); z <= Math.max(z1, z2); z++) {
                    set(x, y, z, kind);
                }
            }
        }
        return this;
    }

    FakeBlocks clear(int x, int y, int z) {
        blocks.remove(new BlockPos(x, y, z));
        return this;
    }

    FakeBlocks bed(BlockPos foot, BlockPos head) {
        set(foot.x(), foot.y(), foot.z(), Kind.BED);
        set(head.x(), head.y(), head.z(), Kind.BED);
        bedHalves.put(foot, head);
        bedHalves.put(head, foot);
        return this;
    }

    FakeBlocks minHeight(int value) {
        minHeight = value;
        return this;
    }

    private Optional<Kind> kind(int x, int y, int z) {
        return Optional.ofNullable(blocks.get(new BlockPos(x, y, z)));
    }

    @Override
    public boolean isBed(int x, int y, int z) {
        return kind(x, y, z).filter(k -> k == Kind.BED).isPresent();
    }

    @Override
    public Optional<BlockPos> otherBedHalf(int x, int y, int z) {
        return Optional.ofNullable(bedHalves.get(new BlockPos(x, y, z)));
    }

    @Override
    public boolean isSuffocating(int x, int y, int z) {
        return kind(x, y, z).map(k -> k.suffocating).orElse(false);
    }

    @Override
    public boolean isHazard(int x, int y, int z) {
        return kind(x, y, z).map(k -> k.hazard).orElse(false);
    }

    @Override
    public boolean canSupport(int x, int y, int z) {
        return kind(x, y, z).map(k -> k.support).orElse(false);
    }

    @Override
    public double collisionTop(int x, int y, int z) {
        return kind(x, y, z).map(k -> k.top).orElse(0.0);
    }

    @Override
    public int minHeight() {
        return minHeight;
    }
}
