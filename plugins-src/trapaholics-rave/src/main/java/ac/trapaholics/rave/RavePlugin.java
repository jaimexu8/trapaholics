package ac.trapaholics.rave;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Level;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.sound.SoundStop;
import org.bukkit.Location;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

public final class RavePlugin extends JavaPlugin implements Listener {
    private static final long SCAN_INTERVAL_TICKS = 10;

    private PlaylistClock clock;
    private Catalog catalog;
    private Playlist playlist;
    private Venue venue;
    private double exitMargin;
    private AudioDirector director;
    private long ticks;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        clock = loadClock();
        load();

        PluginCommand command = getCommand("rave");
        if (command == null) {
            getLogger().severe("Command /rave missing from plugin.yml");
        } else {
            RaveCommand executor = new RaveCommand(this);
            command.setExecutor(executor);
            command.setTabCompleter(executor);
        }
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getScheduler().runTaskTimer(this, this::tick, 1L, 1L);
        getServer().getScheduler().runTaskTimer(this, this::scan, SCAN_INTERVAL_TICKS, SCAN_INTERVAL_TICKS);
    }

    @Override
    public void onDisable() {
        if (director != null) {
            director.stopAll();
        }
        if (clock != null) {
            saveClock();
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        if (director != null) {
            director.forget(event.getPlayer().getUniqueId());
        }
    }

    void reload() {
        reloadConfig();
        Optional<Playlist.Position> before = Optional.ofNullable(playlist).map(p -> clock.position(p, now()));
        load();
        if (playlist != null && before.isPresent()) {
            int index = playlist.indexOf(before.get().track().id());
            if (index >= 0) {
                clock.jump(playlist, index, before.get().positionMs(), now());
                saveClock();
            }
        }
    }

    private void load() {
        if (director != null) {
            director.stopAll();
            director = null;
        }
        catalog = Catalog.load(new File(getDataFolder(), "tracks.yml"));
        venue = Venue.load(new File(getDataFolder(), "venue.yml")).orElse(null);
        exitMargin = getConfig().getDouble("exit-margin", 16);
        long gapMs = Math.round(getConfig().getDouble("gap-seconds", 2) * 1000);

        List<String> missing = new ArrayList<>();
        List<Track> tracks = catalog.resolve(getConfig().getStringList("playlist"), missing);
        if (!missing.isEmpty()) {
            getLogger().warning("Playlist tracks missing from tracks.yml, skipped: " + String.join(", ", missing));
        }
        playlist = tracks.isEmpty() ? null : new Playlist(tracks, gapMs);
        if (playlist == null) {
            getLogger().warning("No playable tracks: the rave is silent until tracks.yml and the playlist are set");
            return;
        }
        if (venue == null) {
            getLogger().warning("No venue set: run /rave setvenue where the music should play from");
            return;
        }
        director = new AudioDirector(new VenueSink(venue), clock, playlist, catalog.segmentMs());
    }

    private void tick() {
        ticks++;
        if (director != null) {
            director.tick(now(), ticks);
        }
    }

    private void scan() {
        if (director == null) {
            return;
        }
        Optional<Location> center = venue.location();
        if (center.isEmpty()) {
            return;
        }
        long chunkKey = venue.chunkKey();
        for (Player player : getServer().getOnlinePlayers()) {
            UUID id = player.getUniqueId();
            boolean listening = director.isListening(id);
            boolean sent = player.getWorld().equals(center.get().getWorld()) && player.isChunkSent(chunkKey);
            double distanceSq = sent ? player.getLocation().distanceSquared(center.get()) : Double.MAX_VALUE;
            boolean hears = Range.hears(listening, sent, distanceSq, catalog.audioRadius(), exitMargin);
            if (hears && !listening) {
                director.join(id, now(), ticks);
            } else if (!hears && listening) {
                director.leave(id);
            }
        }
    }

    Optional<Playlist> playlist() {
        return Optional.ofNullable(playlist);
    }

    Optional<Venue> venue() {
        return Optional.ofNullable(venue);
    }

    PlaylistClock clock() {
        return clock;
    }

    int listenerCount() {
        return director == null ? 0 : director.listenerCount();
    }

    long now() {
        return System.currentTimeMillis();
    }

    void setVenue(Venue newVenue) throws IOException {
        newVenue.save(new File(getDataFolder(), "venue.yml"));
        load();
    }

    void saveClock() {
        PlaylistClock.State state = clock.state();
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("anchor-ms", state.anchorMs());
        yaml.set("paused", state.paused());
        yaml.set("paused-offset-ms", state.pausedOffsetMs());
        try {
            yaml.save(new File(getDataFolder(), "state.yml"));
        } catch (IOException e) {
            getLogger().log(Level.WARNING, "Could not save state.yml", e);
        }
    }

    private PlaylistClock loadClock() {
        File file = new File(getDataFolder(), "state.yml");
        if (!file.isFile()) {
            return PlaylistClock.startingAt(now());
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        return new PlaylistClock(new PlaylistClock.State(
                yaml.getLong("anchor-ms", now()), yaml.getBoolean("paused"), yaml.getLong("paused-offset-ms")));
    }

    private final class VenueSink implements AudioDirector.Sink {
        private final Venue venue;

        VenueSink(Venue venue) {
            this.venue = venue;
        }

        @Override
        public void play(UUID id, String sound) {
            Player player = getServer().getPlayer(id);
            if (player != null) {
                player.playSound(Sound.sound(Key.key(Key.MINECRAFT_NAMESPACE, sound), Sound.Source.RECORD, 1f, 1f),
                        venue.x(), venue.y(), venue.z());
            }
        }

        @Override
        public void stop(UUID id, List<String> sounds) {
            Player player = getServer().getPlayer(id);
            if (player != null) {
                for (String sound : sounds) {
                    player.stopSound(SoundStop.namedOnSource(Key.key(Key.MINECRAFT_NAMESPACE, sound), Sound.Source.RECORD));
                }
            }
        }
    }
}
