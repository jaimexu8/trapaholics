package ac.trapaholics.spawn;

import com.destroystokyo.paper.event.player.PlayerSetSpawnEvent;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Location;
import org.bukkit.Tag;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;

public final class SpawnHomeListeners implements Listener {
    private record PendingRespawn(String fromWorld, SpawnHomeService.ResolvedTarget target) {
    }

    private final SpawnHomeService service;
    private final HomeStore homeStore;
    private final Logger logger;
    private final Map<UUID, PendingRespawn> pendingRespawns = new ConcurrentHashMap<>();

    public SpawnHomeListeners(SpawnHomeService service, HomeStore homeStore, Logger logger) {
        this.service = service;
        this.homeStore = homeStore;
        this.logger = logger;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerSetSpawn(PlayerSetSpawnEvent event) {
        Player player = event.getPlayer();
        Location location = event.getLocation();
        if (SpawnRules.cancelSpawnWrite(event.getCause(), event.isForced(), location != null)) {
            event.setCancelled(true);
            logger.info("Cancelled forced plugin respawn write player=" + player.getName()
                    + " loc=" + format(location));
            return;
        }
        if (location == null || location.getWorld() == null) {
            return;
        }
        World world = location.getWorld();
        if (!SpawnRules.recordsBedHome(event.getCause(), world.getName(), world.getEnvironment())) {
            return;
        }
        BlockPos bed = blockPos(location);
        SpawnHomeService.HomeSetResult result = saveBedHome(
                player, world, bed, MultiverseSpawnLookup.toHomePosition(player.getLocation()));
        event.setNotifyPlayer(true);
        event.setNotification(result.saved()
                ? Messages.homeSet(result.group(), result.replaced())
                : Messages.saveFailed(result.group()));
        logger.info("Bed home set player=" + player.getName()
                + " group=" + result.group()
                + " saved=" + result.saved()
                + " replaced=" + result.replaced()
                + " bed=" + world.getName() + bed);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        adoptExistingBed(event.getPlayer(), null, "join");
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        String fromWorld = player.getWorld().getName();
        if (event.isBedSpawn()) {
            adoptExistingBed(player, WorldGroups.groupOf(fromWorld), "respawn");
        }

        Location point = player.getRespawnLocation(false);
        if (point != null && point.getWorld() != null
                && SpawnRules.clearStalePoint(event.isAnchorSpawn(), point.getWorld().getEnvironment())) {
            player.setRespawnLocation(null);
            logger.info("Cleared stale non-overworld respawn point player=" + player.getName()
                    + " stale=" + format(point));
        }

        Optional<SpawnHomeService.ResolvedTarget> resolved = service.resolveRespawn(player.getUniqueId(), fromWorld);
        Optional<Location> destination = resolved.flatMap(t -> MultiverseSpawnLookup.toBukkitLocation(t.position()));
        if (destination.isPresent()) {
            event.setRespawnLocation(destination.get());
            pendingRespawns.put(player.getUniqueId(), new PendingRespawn(fromWorld, resolved.get()));
        } else {
            pendingRespawns.put(player.getUniqueId(), new PendingRespawn(fromWorld, null));
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerRespawnAudit(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        PendingRespawn pending = pendingRespawns.remove(player.getUniqueId());
        String fromWorld = pending != null ? pending.fromWorld() : player.getWorld().getName();
        SpawnHomeService.ResolvedTarget target = pending != null ? pending.target() : null;
        logger.info(SpawnRules.respawnLogLine(
                player.getName(), event.getRespawnReason(), fromWorld, target, format(event.getRespawnLocation())));
        if (target != null && target.homeRejected()) {
            player.sendMessage(Component.text(Messages.homeRejected(target), NamedTextColor.YELLOW));
        }
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        pendingRespawns.remove(id);
        homeStore.evict(id);
    }

    private void adoptExistingBed(Player player, String requiredGroup, String trigger) {
        Location point = player.getRespawnLocation(false);
        if (point == null || point.getWorld() == null) {
            return;
        }
        World world = point.getWorld();
        String group = requiredGroup != null ? requiredGroup : WorldGroups.groupOf(world.getName());
        boolean hasHome = service.hasHome(player.getUniqueId(), group);
        if (hasHome) {
            return;
        }
        BlockPos bed = blockPos(point);
        boolean isBed = Tag.BEDS.isTagged(world.getBlockAt(bed.x(), bed.y(), bed.z()).getType());
        if (!SpawnRules.adoptBed(hasHome, group, world.getName(), world.getEnvironment(), isBed)) {
            return;
        }
        SpawnHomeService.HomeSetResult result = saveBedHome(player, world, bed, null);
        if (!result.saved()) {
            player.sendMessage(Messages.saveFailed(result.group()));
            return;
        }
        player.sendMessage(Component.text("Your existing " + result.group()
                + " bed is now your home and respawn point.", NamedTextColor.GREEN));
        logger.info("Adopted bed home player=" + player.getName()
                + " group=" + result.group()
                + " trigger=" + trigger
                + " bed=" + world.getName() + bed);
    }

    private SpawnHomeService.HomeSetResult saveBedHome(Player player, World world, BlockPos bed, HomePosition near) {
        HomePosition standing = BedLocationResolver.resolveStandingPosition(
                world.getName(), bed.x(), bed.y(), bed.z(), near, new BukkitBlocks(world));
        return service.setHome(player.getUniqueId(), world.getName(), Home.atBed(standing, bed));
    }

    private static BlockPos blockPos(Location location) {
        return new BlockPos(location.getBlockX(), location.getBlockY(), location.getBlockZ());
    }

    private static String format(Location location) {
        return location != null && location.getWorld() != null
                ? MultiverseSpawnLookup.toHomePosition(location).format()
                : "null";
    }
}
