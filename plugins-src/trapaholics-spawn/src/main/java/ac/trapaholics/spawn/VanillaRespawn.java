package ac.trapaholics.spawn;

import java.util.HashSet;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.entity.Player;

final class VanillaRespawn {
    private final Set<UUID> writing = new HashSet<>();

    void set(Player player, Location location) {
        UUID id = player.getUniqueId();
        writing.add(id);
        try {
            player.setRespawnLocation(location, true);
        } finally {
            writing.remove(id);
        }
    }

    boolean isOwnWrite(Player player) {
        return writing.contains(player.getUniqueId());
    }
}
