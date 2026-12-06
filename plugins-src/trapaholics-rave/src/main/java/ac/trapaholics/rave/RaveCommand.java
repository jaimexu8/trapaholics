package ac.trapaholics.rave;

import java.io.IOException;
import java.util.List;
import java.util.Optional;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Material;
import org.bukkit.block.Block;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

final class RaveCommand implements TabExecutor {
    private static final List<String> SUBCOMMANDS = List.of("status", "skip", "pause", "resume", "goto", "setvenue", "beacon", "reload");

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
            case "beacon" -> {
                if (args.length < 3 || !(args[1].equals("add") || args[1].equals("clear"))) {
                    error(sender, "Usage: /rave beacon <add|clear> <group>");
                    return true;
                }
                beacon(sender, args[1], args[2]);
            }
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

    private void beacon(CommandSender sender, String action, String group) {
        try {
            if (action.equals("clear")) {
                plugin.clearBeacons(group);
                sender.sendMessage(Component.text("Cleared beacon group " + group, NamedTextColor.GRAY));
                return;
            }
            if (!(sender instanceof Player player)) {
                error(sender, "Run /rave beacon add in game, looking at a beacon.");
                return;
            }
            Block target = player.getTargetBlockExact(20);
            if (target == null || target.getType() != Material.BEACON) {
                error(sender, "Look at a beacon (within 20 blocks).");
                return;
            }
            plugin.addBeacon(group, target.getX(), target.getY(), target.getZ());
            sender.sendMessage(Component.text("Added beacon at %d %d %d to group %s"
                    .formatted(target.getX(), target.getY(), target.getZ(), group), NamedTextColor.GRAY));
        } catch (IOException e) {
            error(sender, "Could not save fixtures.yml: " + e.getMessage());
        }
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
        if (args.length == 2 && args[0].equals("beacon")) {
            return List.of("add", "clear").stream().filter(s -> s.startsWith(args[1])).toList();
        }
        if (args.length == 2 && args[0].equals("goto")) {
            return plugin.playlist().map(p -> p.tracks().stream().map(Track::id).filter(id -> id.startsWith(args[1])).toList())
                    .orElse(List.of());
        }
        return List.of();
    }
}
