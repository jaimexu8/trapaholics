package net.trapaholics.spawn;

import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

public final class SpawnHomeCommands implements TabExecutor {
    private final SpawnHomeService service;
    private final Logger logger;

    public SpawnHomeCommands(SpawnHomeService service, Logger logger) {
        this.service = service;
        this.logger = logger;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (!(sender instanceof Player player)) {
            sender.sendMessage(Component.text("Only players can run /" + command.getName() + ".", NamedTextColor.RED));
            return true;
        }
        return switch (command.getName().toLowerCase()) {
            case "spawn" -> handleSpawn(player);
            case "home" -> handleHome(player);
            case "sethome" -> handleSetHome(player, args);
            case "delhome" -> handleDelHome(player);
            default -> false;
        };
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String alias, String[] args) {
        return Collections.emptyList();
    }

    private boolean handleSpawn(Player player) {
        String currentWorld = player.getWorld().getName();
        Optional<SpawnHomeService.ResolvedTarget> resolved = service.resolveSpawn(currentWorld);
        if (resolved.isEmpty()) {
            player.sendMessage(Component.text("Spawn world is not available.", NamedTextColor.RED));
            return true;
        }
        SpawnHomeService.ResolvedTarget target = resolved.get();
        teleport(player, target.position(),
                Component.text("Teleported to " + target.group() + " spawn.", NamedTextColor.GREEN),
                "Spawn player=" + player.getName() + " from=" + currentWorld + " to=" + target.position().format());
        return true;
    }

    private boolean handleHome(Player player) {
        String currentWorld = player.getWorld().getName();
        Optional<SpawnHomeService.ResolvedTarget> resolved = service.resolveHome(player.getUniqueId(), currentWorld);
        if (resolved.isEmpty()) {
            player.sendMessage(Component.text("Spawn world is not available.", NamedTextColor.RED));
            return true;
        }
        SpawnHomeService.ResolvedTarget target = resolved.get();
        Component msg = target.source() == SpawnHomeService.TargetSource.HOME
                ? Component.text("Teleported to your " + target.group() + " home.", NamedTextColor.GREEN)
                : Component.text("No home set for " + target.group() + "; teleported to " + target.group() + " spawn.",
                        NamedTextColor.YELLOW);
        String source = target.source() == SpawnHomeService.TargetSource.HOME ? "home" : "group-spawn";
        teleport(player, target.position(), msg,
                "Home player=" + player.getName() + " from=" + currentWorld
                        + " group=" + target.group() + " source=" + source + " to=" + target.position().format());
        return true;
    }

    private boolean handleSetHome(Player player, String[] args) {
        Location loc = player.getLocation();
        HomePosition pos = MultiverseSpawnLookup.toHomePosition(loc);
        SpawnHomeService.HomeSetResult result = service.setHome(player.getUniqueId(), loc.getWorld().getName(), pos);
        // Clears vanilla bed/forced respawn so re-clicking the same bed fires PlayerSetSpawnEvent again.
        player.setRespawnLocation(null);

        String baseMsg = result.replaced()
                ? "Home and respawn point updated for " + result.group() + "."
                : "Home and respawn point set for " + result.group() + ".";
        if (args.length > 0) {
            baseMsg += " (One home per world group; custom names are ignored.)";
        }
        player.sendMessage(Component.text(baseMsg, NamedTextColor.GREEN));
        logger.info("SetHome player=" + player.getName()
                + " group=" + result.group()
                + " replaced=" + result.replaced()
                + " loc=" + pos.format());
        return true;
    }

    private boolean handleDelHome(Player player) {
        String currentWorld = player.getWorld().getName();
        String group = WorldGroups.groupOf(currentWorld);
        boolean removed = service.deleteHome(player.getUniqueId(), currentWorld);
        player.setRespawnLocation(null);
        if (removed) {
            player.sendMessage(Component.text("Removed your " + group + " home.", NamedTextColor.GREEN));
            logger.info("DelHome player=" + player.getName() + " group=" + group);
        } else {
            player.sendMessage(Component.text("No home set for " + group + ".", NamedTextColor.YELLOW));
        }
        return true;
    }

    private void teleport(Player player, HomePosition pos, Component successMessage, String logLine) {
        Optional<Location> dest = MultiverseSpawnLookup.toBukkitLocation(pos);
        if (dest.isEmpty()) {
            player.sendMessage(Component.text("Target world " + pos.world() + " is not loaded.", NamedTextColor.RED));
            return;
        }
        player.teleportAsync(dest.get()).thenAccept(success -> {
            if (Boolean.TRUE.equals(success)) {
                player.sendMessage(successMessage);
                logger.info(logLine);
            } else {
                player.sendMessage(Component.text("Teleport was cancelled.", NamedTextColor.RED));
            }
        });
    }
}
