package ac.trapaholics.rave;

import org.bukkit.entity.Player;
import org.geysermc.floodgate.api.FloodgateApi;

final class FloodgateBedrockCheck implements BedrockCheck {
    @Override
    public boolean isBedrock(Player player) {
        return FloodgateApi.getInstance().isFloodgatePlayer(player.getUniqueId());
    }
}
