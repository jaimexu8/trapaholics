package ac.trapaholics.spawn;

import java.util.Optional;
import java.util.Set;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Bed;
import org.bukkit.util.BoundingBox;

final class BukkitBlocks implements HomeSafety.BlockView {
    private static final Set<Material> HAZARDS = Set.of(
            Material.LAVA,
            Material.FIRE,
            Material.SOUL_FIRE,
            Material.MAGMA_BLOCK,
            Material.CAMPFIRE,
            Material.SOUL_CAMPFIRE,
            Material.CACTUS,
            Material.POWDER_SNOW
    );

    private final World world;

    BukkitBlocks(World world) {
        this.world = world;
    }

    @Override
    public boolean isBed(int x, int y, int z) {
        return Tag.BEDS.isTagged(block(x, y, z).getType());
    }

    @Override
    public Optional<BlockPos> otherBedHalf(int x, int y, int z) {
        if (!(block(x, y, z).getBlockData() instanceof Bed bed)) {
            return Optional.empty();
        }
        BlockFace toOther = bed.getPart() == Bed.Part.HEAD ? bed.getFacing().getOppositeFace() : bed.getFacing();
        return Optional.of(new BlockPos(x + toOther.getModX(), y, z + toOther.getModZ()));
    }

    @Override
    public boolean isSuffocating(int x, int y, int z) {
        return block(x, y, z).isSuffocating();
    }

    @Override
    public boolean isHazard(int x, int y, int z) {
        return HAZARDS.contains(block(x, y, z).getType());
    }

    @Override
    public boolean canSupport(int x, int y, int z) {
        Block block = block(x, y, z);
        return block.isCollidable() || block.getType() == Material.WATER;
    }

    @Override
    public double collisionTop(int x, int y, int z) {
        double top = 0;
        for (BoundingBox box : block(x, y, z).getCollisionShape().getBoundingBoxes()) {
            top = Math.max(top, box.getMaxY());
        }
        return top;
    }

    @Override
    public int minHeight() {
        return world.getMinHeight();
    }

    private Block block(int x, int y, int z) {
        return world.getBlockAt(x, y, z);
    }
}
