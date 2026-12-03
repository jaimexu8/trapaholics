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
    private final VanillaRespawn vanillaRespawn;
    private final Logger logger;
    private final Map<UUID, PendingRespawn> pendingRespawns = new ConcurrentHashMap<>();

    public SpawnHomeListeners(SpawnHomeService service, HomeStore homeStore, VanillaRespawn vanillaRespawn, Logger logger) {
        this.service = service;
        this.homeStore = homeStore;
        this.vanillaRespawn = vanillaRespawn;
        this.logger = logger;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerSetSpawn(PlayerSetSpawnEvent event) {
        Player player = event.getPlayer();
        if (vanillaRespawn.isOwnWrite(player)) {
            return;
        }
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
        BedSave save = saveBedHome(player, world, bed, MultiverseSpawnLookup.toHomePosition(player.getLocation()));
        if (!save.saved()) {
            event.setCancelled(true);
            player.sendMessage(save.message());
            logger.info("Bed home not set player=" + player.getName()
                    + " group=" + save.group()
                    + " reason=" + save.reason()
                    + " bed=" + bed.format(world.getName()));
            return;
        }
        event.setNotifyPlayer(true);
        event.setNotification(Messages.homeSet(save.group(), save.result().replaced()));
        logger.info("Bed home set player=" + player.getName()
                + " group=" + save.group()
                + " replaced=" + save.result().replaced()
                + " bed=" + bed.format(world.getName())
                + " stand=" + save.standing().format());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerJoin(PlayerJoinEvent event) {
        adoptExistingBed(event.getPlayer(), null, "join");
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        String fromWorld = player.getWorld().getName();
        adoptExistingBed(player, WorldGroups.groupOf(fromWorld), "respawn");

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
        BedSave save = saveBedHome(player, world, bed, null);
        if (!save.saved()) {
            player.sendMessage(save.message());
            logger.info("Bed adoption skipped player=" + player.getName()
                    + " group=" + save.group()
                    + " trigger=" + trigger
                    + " reason=" + save.reason()
                    + " bed=" + bed.format(world.getName()));
            return;
        }
        player.sendMessage(Component.text("Your existing " + save.group()
                + " bed is now your home and respawn point.", NamedTextColor.GREEN));
        logger.info("Adopted bed home player=" + player.getName()
                + " group=" + save.group()
                + " trigger=" + trigger
                + " bed=" + bed.format(world.getName())
                + " stand=" + save.standing().format());
    }

    private record BedSave(
            String group,
            HomePosition standing,
            SpawnHomeService.HomeSetResult result,
            Component message,
            String reason
    ) {
        boolean saved() {
            return reason == null;
        }
    }

    private BedSave saveBedHome(Player player, World world, BlockPos bed, HomePosition near) {
        String group = WorldGroups.groupOf(world.getName());
        Optional<HomePosition> standing = BedLocationResolver.resolveStandingPosition(
                world.getName(), bed, near, new BukkitBlocks(world));
        if (standing.isEmpty()) {
            return new BedSave(group, null, null, Messages.bedNoSafeSpot(group), "no-safe-spot");
        }
        SpawnHomeService.HomeSetResult result =
                service.setHome(player.getUniqueId(), world.getName(), Home.atBed(standing.get(), bed));
        if (result.refused()) {
            return new BedSave(group, standing.get(), result, Messages.bedNoSafeSpot(group),
                    "refused-" + result.verdict());
        }
        if (!result.saved()) {
            return new BedSave(group, standing.get(), result, Messages.saveFailed(group), "save-failed");
        }
        return new BedSave(group, standing.get(), result, null, null);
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
