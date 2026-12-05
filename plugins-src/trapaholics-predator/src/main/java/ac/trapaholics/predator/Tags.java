package ac.trapaholics.predator;

import org.bukkit.NamespacedKey;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

final class Tags {
    private final NamespacedKey predator;
    private final NamespacedKey dread;

    Tags(Plugin plugin) {
        this.predator = new NamespacedKey(plugin, "predator");
        this.dread = new NamespacedKey(plugin, "dread");
    }

    void mark(Entity entity) {
        entity.getPersistentDataContainer().set(predator, PersistentDataType.BOOLEAN, true);
    }

    boolean isPredator(Entity entity) {
        return entity.getPersistentDataContainer().has(predator, PersistentDataType.BOOLEAN);
    }

    int dread(Player player) {
        return player.getPersistentDataContainer().getOrDefault(dread, PersistentDataType.INTEGER, 0);
    }

    void setDread(Player player, int value) {
        player.getPersistentDataContainer().set(dread, PersistentDataType.INTEGER, Dread.clamp(value));
    }
}
