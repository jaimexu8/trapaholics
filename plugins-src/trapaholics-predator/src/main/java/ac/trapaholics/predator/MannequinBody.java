package ac.trapaholics.predator;

import com.destroystokyo.paper.profile.ProfileProperty;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import net.kyori.adventure.text.Component;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

final class MannequinBody implements PredatorBody {
    private final Mannequin mannequin;

    private MannequinBody(Mannequin mannequin) {
        this.mannequin = mannequin;
    }

    static PredatorBody spawn(Plugin plugin, Mob anchor, Player viewer, PredatorSettings settings, Tags tags) {
        ResolvableProfile profile = ResolvableProfile.resolvableProfile()
                .addProperty(new ProfileProperty("textures", settings.skinValue(), settings.skinSignature()))
                .build();
        Mannequin mannequin = anchor.getWorld().spawn(anchor.getLocation(), Mannequin.class, m -> {
            m.setProfile(profile);
            m.setDescription(Component.empty());
            m.setImmovable(true);
            m.setInvulnerable(true);
            m.setSilent(true);
            m.setGravity(false);
            m.setCollidable(false);
            m.setPersistent(false);
            m.setVisibleByDefault(false);
            tags.mark(m);
        });
        viewer.showEntity(plugin, mannequin);
        return new MannequinBody(mannequin);
    }

    @Override
    public void follow(Mob anchor) {
        mannequin.teleport(anchor.getLocation());
        mannequin.setRotation(anchor.getYaw(), anchor.getPitch());
    }

    @Override
    public void animate(String animation) {
    }

    @Override
    public void brightness(int block, int sky) {
    }

    @Override
    public void close() {
        mannequin.remove();
    }
}
