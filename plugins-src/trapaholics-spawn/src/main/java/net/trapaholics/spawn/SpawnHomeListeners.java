package net.trapaholics.spawn;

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
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.inventory.EquipmentSlot;

public final class SpawnHomeListeners implements Listener {
    private record RespawnAudit(String deathWorld, String group, String source) {
    }

    private final SpawnHomeService service;
    private final HomeStore homeStore;
    private final Logger logger;
    private final Map<UUID, RespawnAudit> pendingAudits = new ConcurrentHashMap<>();

    public SpawnHomeListeners(SpawnHomeService service, HomeStore homeStore, Logger logger) {
        this.service = service;
        this.homeStore = homeStore;
        this.logger = logger;
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onPlayerSetSpawn(PlayerSetSpawnEvent event) {
        if (event.getCause() == PlayerSetSpawnEvent.Cause.PLUGIN && event.isForced() && event.getLocation() != null) {
            event.setCancelled(true);
            return;
        }
        if (event.getCause() != PlayerSetSpawnEvent.Cause.BED) {
            return;
        }
        Location newSpawn = event.getLocation();
        if (newSpawn == null || newSpawn.getWorld() == null) {
            return;
        }
        World world = newSpawn.getWorld();
        if (world.getEnvironment() != World.Environment.NORMAL || !WorldGroups.isOverworld(world.getName())) {
            return;
        }
        recordBedHome(event.getPlayer(), world, newSpawn.getBlockX(), newSpawn.getBlockY(), newSpawn.getBlockZ());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBedInteractFallback(PlayerInteractEvent event) {
        if (event.getAction() != Action.RIGHT_CLICK_BLOCK || event.getHand() != EquipmentSlot.HAND) {
            return;
        }
        Block block = event.getClickedBlock();
        if (block == null || !Tag.BEDS.isTagged(block.getType())) {
            return;
        }
        Player player = event.getPlayer();
        if (player.isSneaking() && !player.getInventory().getItemInMainHand().getType().isAir()) {
            return;
        }
        World world = block.getWorld();
        if (world.getEnvironment() != World.Environment.NORMAL || !WorldGroups.isOverworld(world.getName())) {
            return;
        }
        if (service.getHome(player.getUniqueId(), world.getName()).isPresent()) {
            return;
        }
        Location existing = player.getRespawnLocation(false);
        if (existing != null && world.equals(existing.getWorld())
                && existing.distanceSquared(block.getLocation()) <= 4.0) {
            recordBedHome(player, world, block.getX(), block.getY(), block.getZ());
        }
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onPlayerRespawn(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        String deathWorld = player.getWorld().getName();
        Optional<SpawnHomeService.ResolvedTarget> resolved = service.resolveRespawn(player.getUniqueId(), deathWorld);

        if (!event.isAnchorSpawn()) {
            Location vanillaRespawn = player.getRespawnLocation(false);
            if (vanillaRespawn != null && vanillaRespawn.getWorld() != null
                    && vanillaRespawn.getWorld().getEnvironment() != World.Environment.NORMAL) {
                player.setRespawnLocation(null);
                logger.info("Cleared stale non-overworld respawn point player=" + player.getName()
                        + " stale=" + MultiverseSpawnLookup.toHomePosition(vanillaRespawn).format());
            }
        }

        if (resolved.isPresent()) {
            SpawnHomeService.ResolvedTarget target = resolved.get();
            Optional<Location> loc = MultiverseSpawnLookup.toBukkitLocation(target.position());
            if (loc.isPresent()) {
                event.setRespawnLocation(loc.get());
                String source = target.source() == SpawnHomeService.TargetSource.HOME ? "home" : "group-spawn";
                pendingAudits.put(player.getUniqueId(), new RespawnAudit(deathWorld, target.group(), source));
                return;
            }
        }
        pendingAudits.put(player.getUniqueId(), new RespawnAudit(deathWorld, WorldGroups.groupOf(deathWorld), "fallback"));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerRespawnAudit(PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        RespawnAudit audit = pendingAudits.remove(player.getUniqueId());
        String deathWorld = audit != null ? audit.deathWorld() : player.getWorld().getName();
        String group = audit != null ? audit.group() : WorldGroups.groupOf(deathWorld);
        String source = audit != null ? audit.source() : "unknown";
        Location finalLoc = event.getRespawnLocation();
        String respawnStr = (finalLoc != null && finalLoc.getWorld() != null)
                ? MultiverseSpawnLookup.toHomePosition(finalLoc).format()
                : "null";
        logger.info("Respawn player=" + player.getName()
                + " reason=" + event.getRespawnReason()
                + " deathWorld=" + deathWorld
                + " group=" + group
                + " source=" + source
                + " respawn=" + respawnStr);
    }

    @EventHandler
    public void onPlayerQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        pendingAudits.remove(id);
        homeStore.evict(id);
    }

    private void recordBedHome(Player player, World world, int bx, int by, int bz) {
        HomePosition playerPos = MultiverseSpawnLookup.toHomePosition(player.getLocation());
        HomePosition bedHome = BedLocationResolver.resolveStandingPosition(
                world.getName(),
                bx,
                by,
                bz,
                playerPos,
                new BedLocationResolver.BlockQuery() {
                    @Override
                    public boolean isPassable(int x, int y, int z) {
                        return world.getBlockAt(x, y, z).isPassable();
                    }

                    @Override
                    public boolean isSolid(int x, int y, int z) {
                        return world.getBlockAt(x, y, z).getType().isSolid();
                    }
                }
        );
        SpawnHomeService.HomeSetResult result = service.setHome(player.getUniqueId(), world.getName(), bedHome);
        player.sendMessage(Component.text(
                "Home and respawn point set for " + result.group() + ".",
                NamedTextColor.GREEN
        ));
        logger.info("Bed home set player=" + player.getName()
                + " group=" + result.group()
                + " replaced=" + result.replaced()
                + " loc=" + bedHome.format());
    }
}
