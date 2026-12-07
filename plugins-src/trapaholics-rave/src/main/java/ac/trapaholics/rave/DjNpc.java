package ac.trapaholics.rave;

import ac.trapaholics.rave.show.Frame;
import de.oliver.fancynpcs.api.FancyNpcsPlugin;
import de.oliver.fancynpcs.api.Npc;
import de.oliver.fancynpcs.api.NpcData;
import de.oliver.fancynpcs.api.NpcManager;
import de.oliver.fancynpcs.api.events.NpcsLoadedEvent;
import de.oliver.fancynpcs.api.skins.SkinData;
import java.util.Objects;
import java.util.UUID;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;

final class DjNpc {
    static final String NPC_NAME = "rave_dj";
    private static final double DJ_RIGHT = 0.0;
    private static final double DJ_UP = 2.5;
    private static final double DJ_FORWARD = -7.0;
    private static final float DJ_PITCH = 6.0f;
    private static final int TURN_DISTANCE = 6;
    private static final int VISIBILITY_DISTANCE = 160;
    private static final UUID CREATOR = new UUID(0L, 0L);

    record Pose(double x, double y, double z, float yaw, float pitch) {
    }

    private DjNpc() {
    }

    static Pose pose(Frame frame) {
        double[] p = frame.toWorld(DJ_RIGHT, DJ_UP, DJ_FORWARD);
        float yaw = (float) frame.worldYaw(0);
        return new Pose(p[0], p[1], p[2], yaw, DJ_PITCH);
    }

    static void registerListener(RavePlugin plugin) {
        if (!Bukkit.getPluginManager().isPluginEnabled("FancyNpcs")) {
            return;
        }
        FancyNpcsBridge.registerListener(plugin);
    }

    static void sync(RavePlugin plugin, Venue venue) {
        if (!Bukkit.getPluginManager().isPluginEnabled("FancyNpcs")) {
            return;
        }
        FancyNpcsBridge.sync(plugin, venue);
    }

    private static final class FancyNpcsBridge implements Listener {
        private final RavePlugin plugin;

        private FancyNpcsBridge(RavePlugin plugin) {
            this.plugin = plugin;
        }

        private static void registerListener(RavePlugin plugin) {
            plugin.getServer().getPluginManager().registerEvents(new FancyNpcsBridge(plugin), plugin);
        }

        @EventHandler
        public void onNpcsLoaded(NpcsLoadedEvent event) {
            sync(plugin, plugin.venue().orElse(null));
        }

        private static void sync(RavePlugin plugin, Venue venue) {
            FancyNpcsPlugin api = FancyNpcsPlugin.get();
            if (api == null) {
                return;
            }
            NpcManager manager = api.getNpcManager();
            if (!manager.isLoaded()) {
                return;
            }
            Npc existing = manager.getNpc(NPC_NAME);
            World world = venue == null ? null : venue.bukkitWorld().orElse(null);
            if (venue == null || world == null) {
                if (existing != null) {
                    existing.removeForAll();
                    manager.removeNpc(existing);
                }
                return;
            }

            Pose pose = pose(venue.frame());
            Location location = new Location(world, pose.x(), pose.y(), pose.z(), pose.yaw(), pose.pitch());
            String displayName = plugin.getConfig().getString("dj.display-name", "<light_purple><bold>DJ</bold></light_purple>");
            String skin = plugin.getConfig().getString("dj.skin", "rave_dj.png");

            if (existing == null) {
                NpcData data = new NpcData(NPC_NAME, CREATOR, location);
                configure(plugin, data, displayName, skin);
                Npc npc = api.getNpcAdapter().apply(data);
                npc.setSaveToFile(true);
                npc.create();
                manager.registerNpc(npc);
                npc.spawnForAll();
                manager.saveNpcs(true);
                return;
            }

            NpcData data = existing.getData();
            boolean worldChanged = data.getLocation() == null || !Objects.equals(data.getLocation().getWorld(), world);
            if (worldChanged) {
                existing.removeForAll();
            }
            data.setLocation(location);
            configure(plugin, data, displayName, skin);
            if (worldChanged) {
                existing.spawnForAll();
            } else {
                existing.moveForAll();
            }
            existing.updateForAll();
            manager.saveNpcs(true);
        }

        private static void configure(RavePlugin plugin, NpcData data, String displayName, String skin) {
            data.setDisplayName(displayName);
            data.setShowInTab(false);
            data.setTurnToPlayer(true);
            data.setTurnToPlayerDistance(TURN_DISTANCE);
            data.setVisibilityDistance(VISIBILITY_DISTANCE);
            if (skin == null || skin.isBlank()) {
                return;
            }
            SkinData current = data.getSkinData();
            if (current != null && skin.equals(current.getIdentifier())) {
                return;
            }
            try {
                data.setSkin(skin);
            } catch (RuntimeException e) {
                plugin.getLogger().log(Level.WARNING, "Could not load DJ NPC skin " + skin, e);
            }
        }
    }
}
