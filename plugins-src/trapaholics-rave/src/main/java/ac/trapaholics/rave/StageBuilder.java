package ac.trapaholics.rave;

import ac.trapaholics.rave.show.Frame;
import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.LocalSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.WorldEditException;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.extent.clipboard.BlockArrayClipboard;
import com.sk89q.worldedit.extent.clipboard.Clipboard;
import com.sk89q.worldedit.extent.clipboard.io.BuiltInClipboardFormat;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardFormat;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardFormats;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardReader;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardWriter;
import com.sk89q.worldedit.function.operation.ForwardExtentCopy;
import com.sk89q.worldedit.function.operation.Operations;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.math.Vector3;
import com.sk89q.worldedit.math.transform.AffineTransform;
import com.sk89q.worldedit.regions.CuboidRegion;
import com.sk89q.worldedit.session.ClipboardHolder;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;

// Pastes stage.schem at the venue through WorldEdit, snapshots the overwritten region into
// venue-backup.schem beforehand, and restores it on /rave unsetvenue.
final class StageBuilder {
    private static final int[][] BEACONS = {{-12, -9}, {12, -9}, {-5, -10}, {5, -10}};

    private StageBuilder() {
    }

    static Clipboard readClipboard(File file) throws IOException {
        ClipboardFormat format = ClipboardFormats.findByFile(file);
        if (format == null) {
            throw new IOException(file.getName() + " is not a schematic");
        }
        try (ClipboardReader reader = format.getReader(new FileInputStream(file))) {
            return reader.read();
        }
    }

    static CuboidRegion worldBounds(Clipboard stage, Venue venue) {
        BlockVector3 relMin = stage.getMinimumPoint().subtract(stage.getOrigin());
        BlockVector3 relMax = stage.getMaximumPoint().subtract(stage.getOrigin());
        AffineTransform rotation = new AffineTransform().rotateY(-venue.yaw());
        Vector3 a = rotation.apply(Vector3.at(relMin.x(), relMin.y(), relMin.z()));
        Vector3 b = rotation.apply(Vector3.at(relMax.x(), relMax.y(), relMax.z()));
        int ax = venue.blockX() + (int) Math.round(a.x());
        int ay = venue.blockY() + (int) Math.round(a.y());
        int az = venue.blockZ() + (int) Math.round(a.z());
        int bx = venue.blockX() + (int) Math.round(b.x());
        int by = venue.blockY() + (int) Math.round(b.y());
        int bz = venue.blockZ() + (int) Math.round(b.z());
        return new CuboidRegion(
                BlockVector3.at(Math.min(ax, bx), Math.min(ay, by), Math.min(az, bz)),
                BlockVector3.at(Math.max(ax, bx), Math.max(ay, by), Math.max(az, bz)));
    }

    static int paste(File schematic, File backupFile, World world, Venue venue, Player player)
            throws IOException, WorldEditException {
        try (Clipboard clipboard = readClipboard(schematic)) {
            CuboidRegion bounds = worldBounds(clipboard, venue);
            saveBackup(world, bounds, backupFile);
            com.sk89q.worldedit.entity.Player actor = player == null ? null : BukkitAdapter.adapt(player);
            try (EditSession edit = WorldEdit.getInstance().newEditSessionBuilder()
                    .world(BukkitAdapter.adapt(world)).actor(actor).build()) {
                ClipboardHolder holder = new ClipboardHolder(clipboard);
                holder.setTransform(new AffineTransform().rotateY(-venue.yaw()));
                Operations.complete(holder.createPaste(edit)
                        .to(BlockVector3.at(venue.blockX(), venue.blockY(), venue.blockZ()))
                        .ignoreAirBlocks(false)
                        .build());
                remember(actor, edit);
                return edit.getBlockChangeCount();
            }
        }
    }

    static int remove(File schematic, File backupFile, World world, Venue venue, boolean forceClear, Player player)
            throws IOException, WorldEditException {
        try (Clipboard stage = readClipboard(schematic)) {
            CuboidRegion bounds = worldBounds(stage, venue);
            if (backupFile.isFile()) {
                try (Clipboard backup = readClipboard(backupFile)) {
                    backup.setOrigin(backup.getMinimumPoint());
                    com.sk89q.worldedit.entity.Player actor = player == null ? null : BukkitAdapter.adapt(player);
                    try (EditSession edit = WorldEdit.getInstance().newEditSessionBuilder()
                            .world(BukkitAdapter.adapt(world)).actor(actor).build()) {
                        Operations.complete(new ClipboardHolder(backup).createPaste(edit)
                                .to(bounds.getMinimumPoint())
                                .ignoreAirBlocks(false)
                                .build());
                        remember(actor, edit);
                        return edit.getBlockChangeCount();
                    }
                }
            }
            if (!forceClear && !hasStageBlocks(world, venue.frame())) {
                return 0;
            }
            return clearFootprint(world, venue, bounds);
        }
    }

    private static void saveBackup(World world, CuboidRegion bounds, File backupFile)
            throws IOException, WorldEditException {
        com.sk89q.worldedit.world.World weWorld = BukkitAdapter.adapt(world);
        CuboidRegion region = new CuboidRegion(weWorld, bounds.getMinimumPoint(), bounds.getMaximumPoint());
        try (BlockArrayClipboard backup = new BlockArrayClipboard(region)) {
            backup.setOrigin(region.getMinimumPoint());
            try (EditSession read = WorldEdit.getInstance().newEditSession(weWorld)) {
                ForwardExtentCopy copy = new ForwardExtentCopy(read, region, backup, region.getMinimumPoint());
                copy.setCopyingEntities(false);
                copy.setCopyingBiomes(false);
                Operations.complete(copy);
            }
            try (ClipboardWriter writer = BuiltInClipboardFormat.SPONGE_V3_SCHEMATIC
                    .getWriter(new FileOutputStream(backupFile))) {
                writer.write(backup);
            }
        }
    }

    private static boolean hasStageBlocks(World world, Frame frame) {
        int matches = 0;
        for (int[] b : BEACONS) {
            for (int u : new int[] {1, 0}) {
                double[] p = frame.toWorld(b[0], u, b[1]);
                Block block = world.getBlockAt((int) Math.floor(p[0]), (int) Math.floor(p[1]), (int) Math.floor(p[2]));
                if (block.getType() == Material.BEACON) {
                    matches++;
                    break;
                }
            }
        }
        return matches >= 2;
    }

    private static int clearFootprint(World world, Venue venue, CuboidRegion bounds) {
        double[] samplePos = venue.frame().toWorld(0, -1, 2);
        Block sample = world.getBlockAt(
                (int) Math.floor(samplePos[0]), (int) Math.floor(samplePos[1]), (int) Math.floor(samplePos[2]));
        BlockData ground = sample.getType().isSolid() ? sample.getBlockData() : Material.AIR.createBlockData();
        BlockData air = Material.AIR.createBlockData();
        int floorY = bounds.getMinimumPoint().y();
        int changed = 0;
        for (int y = bounds.getMaximumPoint().y(); y >= floorY; y--) {
            for (int x = bounds.getMinimumPoint().x(); x <= bounds.getMaximumPoint().x(); x++) {
                for (int z = bounds.getMinimumPoint().z(); z <= bounds.getMaximumPoint().z(); z++) {
                    Block block = world.getBlockAt(x, y, z);
                    if (y == floorY) {
                        Material type = block.getType();
                        if (type == Material.POLISHED_BLACKSTONE_BRICKS || type == Material.IRON_BLOCK) {
                            block.setBlockData(ground, false);
                            changed++;
                        }
                    } else if (!block.getType().isAir()) {
                        block.setBlockData(air, false);
                        changed++;
                    }
                }
            }
        }
        return changed;
    }

    private static void remember(com.sk89q.worldedit.entity.Player actor, EditSession edit) {
        if (actor != null) {
            LocalSession session = WorldEdit.getInstance().getSessionManager().get(actor);
            session.remember(edit);
        }
    }
}
