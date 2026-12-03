package ac.trapaholics.spawn;

import java.util.Collections;
import java.util.List;
import java.util.Optional;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

public final class SpawnHomeCommands implements TabExecutor {
    private final SpawnHomeService service;
    private final VanillaRespawn vanillaRespawn;
    private final Logger logger;

    public SpawnHomeCommands(SpawnHomeService service, VanillaRespawn vanillaRespawn, Logger logger) {
        this.service = service;
        this.vanillaRespawn = vanillaRespawn;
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
        Component msg;
        if (target.source() == SpawnHomeService.TargetSource.HOME) {
            msg = Component.text("Teleported to your " + target.group() + " home.", NamedTextColor.GREEN);
        } else if (target.homeRejected()) {
            msg = Component.text(Messages.homeRejected(target), NamedTextColor.YELLOW);
        } else {
            msg = Component.text("No home set for " + target.group() + "; teleported to " + target.group() + " spawn.",
                    NamedTextColor.YELLOW);
        }
        teleport(player, target.position(), msg,
                "Home player=" + player.getName() + " from=" + currentWorld
                        + " group=" + target.group() + " source=" + target.describeSource()
                        + " to=" + target.position().format());
        return true;
    }

    private boolean handleSetHome(Player player, String[] args) {
        Location loc = player.getLocation();
        HomePosition pos = MultiverseSpawnLookup.toHomePosition(loc);
        SpawnHomeService.HomeSetResult result = service.setHome(player.getUniqueId(), loc.getWorld().getName(), Home.at(pos));
        if (result.refused()) {
            player.sendMessage(Messages.homeRefused(result.verdict()));
            logger.info("SetHome refused player=" + player.getName()
                    + " group=" + result.group()
                    + " verdict=" + result.verdict()
                    + " loc=" + pos.format());
            return true;
        }
        if (!result.saved()) {
            player.sendMessage(Messages.saveFailed(result.group()));
            return true;
        }
        Location point = player.getRespawnLocation(false);
        World pointWorld = point == null ? null : point.getWorld();
        boolean pointIsBed = pointWorld != null && Tag.BEDS.isTagged(point.getBlock().getType());
        if (SpawnRules.syncVanillaPointOnSetHome(loc.getWorld().getName(), loc.getWorld().getEnvironment(),
                pointWorld == null ? null : pointWorld.getName(), pointIsBed)) {
            vanillaRespawn.set(player, loc);
        }
        Component msg = Messages.homeSet(result.group(), result.replaced());
        if (args.length > 0) {
            msg = msg.append(Component.text(" (One home per world group; custom names are ignored.)", NamedTextColor.GRAY));
        }
        player.sendMessage(msg);
        logger.info("SetHome player=" + player.getName()
                + " group=" + result.group()
                + " replaced=" + result.replaced()
                + " loc=" + pos.format());
        return true;
    }

    private boolean handleDelHome(Player player) {
        String currentWorld = player.getWorld().getName();
        String group = WorldGroups.groupOf(currentWorld);
        HomeStore.WriteResult result = service.deleteHome(player.getUniqueId(), currentWorld);
        if (!result.saved()) {
            player.sendMessage(Messages.saveFailed(group));
            return true;
        }
        Location point = player.getRespawnLocation(false);
        String pointWorld = point == null || point.getWorld() == null ? null : point.getWorld().getName();
        if (SpawnRules.clearPointOnDelHome(group, pointWorld)) {
            player.setRespawnLocation(null);
        }
        if (result.existed()) {
            player.sendMessage(Component.text("Removed your " + group + " home and respawn point.", NamedTextColor.GREEN));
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
