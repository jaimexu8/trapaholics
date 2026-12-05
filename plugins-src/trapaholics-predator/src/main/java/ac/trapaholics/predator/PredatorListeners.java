package ac.trapaholics.predator;

import org.bukkit.entity.Entity;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.player.PlayerQuitEvent;

final class PredatorListeners implements Listener {
    private final EncounterManager manager;
    private final Tags tags;

    PredatorListeners(EncounterManager manager, Tags tags) {
        this.manager = manager;
        this.tags = tags;
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent event) {
        if (!tags.isPredator(event.getEntity())) {
            return;
        }
        event.setCancelled(true);
        if (event instanceof EntityDamageByEntityEvent byEntity) {
            Entity damager = byEntity.getDamager();
            manager.owning(event.getEntity())
                    .filter(encounter -> encounter.targetId().equals(damager.getUniqueId()))
                    .filter(encounter -> encounter.phase() != Phase.HUNT)
                    .ifPresent(encounter -> encounter.end(Outcome.SEEN));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onCombust(EntityCombustEvent event) {
        if (tags.isPredator(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onTarget(EntityTargetEvent event) {
        if (tags.isPredator(event.getEntity())) {
            event.setCancelled(true);
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        manager.dismiss(event.getPlayer().getUniqueId());
    }
}
