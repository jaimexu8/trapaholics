package ac.trapaholics.rave;

import com.sk89q.worldedit.EditSession;
import com.sk89q.worldedit.LocalSession;
import com.sk89q.worldedit.WorldEdit;
import com.sk89q.worldedit.WorldEditException;
import com.sk89q.worldedit.bukkit.BukkitAdapter;
import com.sk89q.worldedit.extent.clipboard.Clipboard;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardFormat;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardFormats;
import com.sk89q.worldedit.extent.clipboard.io.ClipboardReader;
import com.sk89q.worldedit.function.operation.Operations;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.math.transform.AffineTransform;
import com.sk89q.worldedit.session.ClipboardHolder;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import org.bukkit.World;
import org.bukkit.entity.Player;

// Pastes stage.schem at the venue through WorldEdit. With a player, the paste goes into their
// history so //undo removes it. The schematic is stored facing south with its origin on the venue block.
// Only loaded when FastAsyncWorldEdit is installed.
final class StageBuilder {
    private StageBuilder() {
    }

    static int paste(File schematic, World world, Venue venue, Player player) throws IOException, WorldEditException {
        ClipboardFormat format = ClipboardFormats.findByFile(schematic);
        if (format == null) {
            throw new IOException(schematic.getName() + " is not a schematic");
        }
        Clipboard clipboard;
        try (ClipboardReader reader = format.getReader(new FileInputStream(schematic))) {
            clipboard = reader.read();
        }
        com.sk89q.worldedit.entity.Player actor = player == null ? null : BukkitAdapter.adapt(player);
        try (EditSession edit = WorldEdit.getInstance().newEditSessionBuilder()
                .world(BukkitAdapter.adapt(world)).actor(actor).build()) {
            ClipboardHolder holder = new ClipboardHolder(clipboard);
            holder.setTransform(new AffineTransform().rotateY(-venue.yaw()));
            Operations.complete(holder.createPaste(edit)
                    .to(BlockVector3.at(venue.blockX(), venue.blockY(), venue.blockZ()))
                    .ignoreAirBlocks(false)
                    .build());
            if (actor != null) {
                LocalSession session = WorldEdit.getInstance().getSessionManager().get(actor);
                session.remember(edit);
            }
            return edit.getBlockChangeCount();
        }
    }
}
