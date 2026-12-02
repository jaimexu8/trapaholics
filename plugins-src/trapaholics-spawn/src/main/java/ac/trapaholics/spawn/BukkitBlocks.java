package ac.trapaholics.spawn;

import java.util.Set;
import org.bukkit.Material;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.util.BoundingBox;

final class BukkitBlocks implements HomeSafety.BlockView, BedLocationResolver.BlockQuery {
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
    public double collisionTop(int x, int y, int z) {
        double top = 0;
        for (BoundingBox box : world.getBlockAt(x, y, z).getCollisionShape().getBoundingBoxes()) {
            top = Math.max(top, box.getMaxY());
        }
        return top;
    }

    @Override
    public boolean isHazard(int x, int y, int z) {
        return HAZARDS.contains(world.getBlockAt(x, y, z).getType());
    }

    @Override
    public boolean isBed(int x, int y, int z) {
        return Tag.BEDS.isTagged(world.getBlockAt(x, y, z).getType());
    }

    @Override
    public boolean isPassable(int x, int y, int z) {
        return world.getBlockAt(x, y, z).isPassable();
    }

    @Override
    public boolean isSolid(int x, int y, int z) {
        Block block = world.getBlockAt(x, y, z);
        return block.getType().isSolid();
    }
}
