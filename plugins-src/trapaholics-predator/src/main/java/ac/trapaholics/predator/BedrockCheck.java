package ac.trapaholics.predator;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;

@FunctionalInterface
public interface BedrockCheck {
    boolean isBedrock(Player player);

    static BedrockCheck detect() {
        if (Bukkit.getPluginManager().isPluginEnabled("floodgate")) {
            return new FloodgateBedrockCheck();
        }
        return player -> false;
    }
}
