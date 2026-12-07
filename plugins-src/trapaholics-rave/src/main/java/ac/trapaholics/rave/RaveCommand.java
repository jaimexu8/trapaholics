package ac.trapaholics.rave;

import com.sk89q.worldedit.WorldEditException;
import java.io.File;
import java.io.IOException;
import java.util.List;
import java.util.Optional;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

final class RaveCommand implements TabExecutor {
    private static final List<String> SUBCOMMANDS = List.of(
            "status", "skip", "pause", "resume", "goto", "setvenue", "unsetvenue", "place", "reload");

    private final RavePlugin plugin;

    RaveCommand(RavePlugin plugin) {
        this.plugin = plugin;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 0) {
            return false;
        }
        switch (args[0]) {
            case "status" -> status(sender);
            case "reload" -> {
                plugin.reload();
                status(sender);
            }
            case "setvenue" -> setVenue(sender);
            case "unsetvenue" -> unsetVenue(sender);
            case "place" -> place(sender, args);
            case "skip", "pause", "resume", "goto" -> {
                Optional<Playlist> playlist = plugin.playlist();
                if (playlist.isEmpty()) {
                    error(sender, "No playable tracks. Check tracks.yml and the playlist in config.yml.");
                    return true;
                }
                if (!control(sender, args, playlist.get())) {
                    return false;
                }
                plugin.saveClock();
                status(sender);
            }
            default -> {
                return false;
            }
        }
        return true;
    }

    private boolean control(CommandSender sender, String[] args, Playlist playlist) {
        PlaylistClock clock = plugin.clock();
        long now = plugin.now();
        switch (args[0]) {
            case "skip" -> clock.skip(playlist, now);
            case "pause" -> clock.pause(now);
            case "resume" -> clock.resume(now);
            default -> {
                if (args.length < 2) {
                    return false;
                }
                int index = playlist.indexOf(args[1]);
                if (index < 0) {
                    error(sender, "Not in the playlist: " + args[1]);
                    return true;
                }
                long positionMs = 0;
                if (args.length >= 3) {
                    try {
                        positionMs = Math.round(Double.parseDouble(args[2]) * 1000);
                    } catch (NumberFormatException e) {
                        error(sender, "Not a number of seconds: " + args[2]);
                        return true;
                    }
                }
                long duration = playlist.tracks().get(index).durationMs();
                clock.jump(playlist, index, Math.clamp(positionMs, 0, duration), now);
            }
        }
        return true;
    }

    private void setVenue(CommandSender sender) {
        if (!(sender instanceof Player player)) {
            error(sender, "Run /rave setvenue in game, standing where the music should play from.");
            return;
        }
        try {
            plugin.setVenue(Venue.of(player.getLocation()));
        } catch (IOException e) {
            error(sender, "Could not save venue.yml: " + e.getMessage());
            return;
        }
        status(sender);
    }

    private void unsetVenue(CommandSender sender) {
        Optional<Venue> placed = plugin.placedVenue();
        Optional<Venue> current = plugin.venue();
        if (current.isEmpty() && placed.isEmpty()) {
            error(sender, "No venue is set.");
            return;
        }
        Player player = sender instanceof Player p ? p : null;
        int restored = 0;
        Venue stageTarget = placed.orElseGet(current::get);
        Optional<World> stageWorld = stageTarget.bukkitWorld();
        File schematic = plugin.stageSchematic();
        if (stageWorld.isPresent()
                && schematic.isFile()
                && plugin.getServer().getPluginManager().getPlugin("FastAsyncWorldEdit") != null) {
            try {
                restored = StageBuilder.remove(
                        schematic, plugin.stageBackupSchematic(), stageWorld.get(), stageTarget, placed.isPresent(), player);
            } catch (IOException | WorldEditException e) {
                error(sender, "Could not remove venue blocks: " + e.getMessage());
                return;
            }
        }
        try {
            plugin.clearVenue();
        } catch (IOException e) {
            error(sender, "Could not clear venue.yml: " + e.getMessage());
            return;
        }
        String blockNote = restored > 0 ? "Stage removed (%d blocks restored); ".formatted(restored) : "";
        sender.sendMessage(Component.text(
                blockNote + "audio stopped and fixtures, Miku DJ NPC, and WorldGuard region removed.",
                NamedTextColor.GRAY));
        status(sender);
    }

    private void place(CommandSender sender, String[] args) {
        if (plugin.getServer().getPluginManager().getPlugin("FastAsyncWorldEdit") == null) {
            error(sender, "FastAsyncWorldEdit is needed to build the stage.");
            return;
        }
        File schematic = plugin.stageSchematic();
        if (!schematic.isFile()) {
            error(sender, "stage.schem is missing from the plugin folder.");
            return;
        }
        Player player = sender instanceof Player p ? p : null;
        Venue venue;
        if (args.length == 6) {
            World world = plugin.getServer().getWorld(args[1]);
            if (world == null) {
                error(sender, "Unknown world " + args[1]);
                return;
            }
            try {
                venue = Venue.of(new Location(world, Double.parseDouble(args[2]), Double.parseDouble(args[3]),
                        Double.parseDouble(args[4]), Float.parseFloat(args[5]), 0));
            } catch (NumberFormatException e) {
                error(sender, "x, y, z and facing must be numbers.");
                return;
            }
        } else if (args.length == 1 && player != null) {
            venue = Venue.of(player.getLocation());
        } else {
            error(sender, "Usage: /rave place, standing at the front center of the stage facing the crowd, "
                    + "or /rave place <world> <x> <y> <z> <facing yaw>");
            return;
        }
        World world = venue.bukkitWorld().orElseThrow();
        File backup = plugin.stageBackupSchematic();
        try {
            Optional<Venue> previous = plugin.placedVenue().or(plugin::venue);
            if (previous.isPresent() && previous.get().bukkitWorld().isPresent()) {
                StageBuilder.remove(schematic, backup, previous.get().bukkitWorld().get(), previous.get(),
                        plugin.placedVenue().isPresent(), null);
                java.nio.file.Files.deleteIfExists(backup.toPath());
                java.nio.file.Files.deleteIfExists(plugin.placedVenueFile().toPath());
            }
            int changed = StageBuilder.paste(schematic, backup, world, venue, player);
            plugin.recordPlacedVenue(venue);
            sender.sendMessage(Component.text(
                    "Built the stage (%d blocks changed). /rave unsetvenue removes everything.".formatted(changed),
                    NamedTextColor.GRAY));
        } catch (IOException | WorldEditException e) {
            error(sender, "Could not build the stage: " + e.getMessage());
            return;
        }
        status(sender);
    }

    private void status(CommandSender sender) {
        Optional<Playlist> playlist = plugin.playlist();
        if (playlist.isEmpty()) {
            error(sender, "No playable tracks. Check tracks.yml and the playlist in config.yml.");
            return;
        }
        PlaylistClock clock = plugin.clock();
        Playlist.Position position = clock.position(playlist.get(), plugin.now());
        Track next = playlist.get().tracks().get((position.index() + 1) % playlist.get().tracks().size());
        String state = clock.paused() ? "Paused" : position.inGap() ? "Between tracks" : "Playing";
        long shown = Math.min(position.positionMs(), position.track().durationMs());
        sender.sendMessage(Component.text("%s: %s (%s / %s)".formatted(state, position.track().label(),
                clock(shown), clock(position.track().durationMs())), NamedTextColor.LIGHT_PURPLE));
        sender.sendMessage(Component.text("Next: " + next.label(), NamedTextColor.GRAY));
        sender.sendMessage(Component.text("Venue: " + plugin.venue().map(Venue::describe).orElse("not set, use /rave setvenue")
                + ", listeners: " + plugin.listenerCount() + ", viewers: " + plugin.viewerCount(), NamedTextColor.GRAY));
    }

    private static void error(CommandSender sender, String message) {
        sender.sendMessage(Component.text(message, NamedTextColor.RED));
    }

    private static String clock(long ms) {
        long seconds = ms / 1000;
        return "%d:%02d".formatted(seconds / 60, seconds % 60);
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        if (args.length == 1) {
            return SUBCOMMANDS.stream().filter(s -> s.startsWith(args[0])).toList();
        }
        if (args.length == 2 && args[0].equals("goto")) {
            return plugin.playlist().map(p -> p.tracks().stream().map(Track::id).filter(id -> id.startsWith(args[1])).toList())
                    .orElse(List.of());
        }
        return List.of();
    }
}
