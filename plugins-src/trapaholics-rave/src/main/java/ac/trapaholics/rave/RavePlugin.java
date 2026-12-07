package ac.trapaholics.rave;

import ac.trapaholics.rave.show.Cue;
import ac.trapaholics.rave.show.Frame;
import ac.trapaholics.rave.show.Show;
import io.papermc.paper.event.packet.PlayerChunkLoadEvent;
import io.papermc.paper.event.packet.PlayerChunkUnloadEvent;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Level;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.sound.Sound;
import net.kyori.adventure.sound.SoundStop;
import org.bukkit.Location;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.command.PluginCommand;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

public final class RavePlugin extends JavaPlugin implements Listener {
    private static final long SCAN_INTERVAL_TICKS = 10;

    private PlaylistClock clock;
    private Catalog catalog;
    private Playlist playlist;
    private Venue venue;
    private double exitMargin;
    private AudioDirector audio;
    private ShowDirector show;
    private BedrockCheck bedrock;
    private long ticks;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        bedrock = BedrockCheck.detect();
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
        DjNpc.registerListener(this);
        getServer().getScheduler().runTaskTimer(this, this::tick, 1L, 1L);
        getServer().getScheduler().runTaskTimer(this, this::scan, SCAN_INTERVAL_TICKS, SCAN_INTERVAL_TICKS);
    }

    @Override
    public void onDisable() {
        stopDirectors();
        if (clock != null) {
            saveClock();
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID id = event.getPlayer().getUniqueId();
        if (audio != null) {
            audio.forget(id);
        }
        if (show != null) {
            show.removeViewer(event.getPlayer(), false);
        }
    }

    @EventHandler
    public void onChangedWorld(PlayerChangedWorldEvent event) {
        if (show != null) {
            show.removeViewer(event.getPlayer(), false);
        }
    }

    @EventHandler
    public void onChunkLoad(PlayerChunkLoadEvent event) {
        if (show == null || !event.getWorld().equals(show.world())) {
            return;
        }
        int x = event.getChunk().getX();
        int z = event.getChunk().getZ();
        if (x == venue.chunkX() && z == venue.chunkZ()) {
            show.addViewer(event.getPlayer());
        } else {
            show.resendChunk(event.getPlayer(), x, z);
        }
    }

    @EventHandler
    public void onChunkUnload(PlayerChunkUnloadEvent event) {
        if (show != null && event.getWorld().equals(show.world())
                && event.getChunk().getX() == venue.chunkX() && event.getChunk().getZ() == venue.chunkZ()) {
            show.removeViewer(event.getPlayer(), false);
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

    private void stopDirectors() {
        if (audio != null) {
            audio.stopAll();
            audio = null;
        }
        if (show != null) {
            show.stop();
            show = null;
        }
    }

    private void load() {
        stopDirectors();
        catalog = Catalog.load(new File(getDataFolder(), "tracks.yml"));
        venue = Venue.load(new File(getDataFolder(), "venue.yml")).orElse(null);
        exitMargin = getConfig().getDouble("exit-margin", 4);
        long gapMs = Math.round(getConfig().getDouble("gap-seconds", 2) * 1000);
        VenueRegion.sync(venue, getLogger());
        DjNpc.sync(this, venue);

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
        Optional<World> world = venue.bukkitWorld();
        if (world.isEmpty()) {
            getLogger().warning("Venue world " + venue.world() + " is not loaded");
            return;
        }
        audio = new AudioDirector(new VenueSink(venue), clock, playlist, catalog.segmentMs());

        List<String> errors = new ArrayList<>();
        Fixtures fixtures = Fixtures.load(new File(getDataFolder(), "fixtures.yml"), errors);
        Map<String, Show> shows = loadShows(fixtures, errors);
        errors.forEach(error -> getLogger().warning(error));
        show = new ShowDirector(world.get(), venue.frame(), fixtures, shows, loadBass(), clock, playlist, bedrock,
                catalog.audioRadius() + exitMargin);
        for (Player player : getServer().getOnlinePlayers()) {
            if (player.getWorld().equals(world.get()) && player.isChunkSent(venue.chunkKey())) {
                show.addViewer(player);
            }
        }
    }

    private Map<String, BassCurve> loadBass() {
        Map<String, BassCurve> bass = new HashMap<>();
        for (Track track : playlist.tracks()) {
            BassCurve.load(new File(getDataFolder(), "bass/" + track.id() + ".yml"))
                    .ifPresent(curve -> bass.put(track.id(), curve));
        }
        return bass;
    }

    private Map<String, Show> loadShows(Fixtures fixtures, List<String> errors) {
        Map<String, Show> shows = new HashMap<>();
        for (Track track : playlist.tracks()) {
            File file = new File(getDataFolder(), "shows/" + track.id() + ".yml");
            if (!file.isFile()) {
                continue;
            }
            List<String> showErrors = new ArrayList<>();
            Show parsed = Show.parse(YamlConfiguration.loadConfiguration(file).getMapList("cues"), showErrors);
            List<Cue> usable = new ArrayList<>();
            for (Cue cue : parsed.cues()) {
                Optional<String> problem = check(cue, fixtures);
                if (problem.isPresent()) {
                    showErrors.add("cue at " + cue.atMs() / 1000.0 + "s: " + problem.get());
                } else {
                    usable.add(cue);
                }
            }
            showErrors.forEach(error -> errors.add("shows/" + track.id() + ".yml " + error));
            shows.put(track.id(), new Show(usable));
        }
        return shows;
    }

    private static Optional<String> check(Cue cue, Fixtures fixtures) {
        boolean known = cue instanceof Cue.Beacon
                ? fixtures.beacons().containsKey(cue.fixtures())
                : fixtures.groups().containsKey(cue.fixtures());
        if (!known) {
            return Optional.of("unknown fixtures group " + cue.fixtures());
        }
        if (cue instanceof Cue.Particles particles) {
            try {
                Particle particle = Particle.valueOf(particles.type().toUpperCase(Locale.ROOT));
                if (particle != Particle.DUST && particle.getDataType() != Void.class) {
                    return Optional.of("particle " + particles.type() + " needs data, which shows can't give");
                }
            } catch (IllegalArgumentException e) {
                return Optional.of("unknown particle " + particles.type());
            }
        }
        return Optional.empty();
    }

    private void tick() {
        ticks++;
        long now = now();
        if (audio != null) {
            audio.tick(now, ticks);
        }
        if (show != null) {
            show.tick(now);
        }
    }

    private void scan() {
        if (audio == null) {
            return;
        }
        Optional<Location> center = venue.location();
        if (center.isEmpty()) {
            return;
        }
        long chunkKey = venue.chunkKey();
        for (Player player : getServer().getOnlinePlayers()) {
            UUID id = player.getUniqueId();
            boolean sent = player.getWorld().equals(center.get().getWorld()) && player.isChunkSent(chunkKey);
            if (sent != show.isViewer(id)) {
                if (sent) {
                    show.addViewer(player);
                } else {
                    show.removeViewer(player, false);
                }
            }
            boolean listening = audio.isListening(id);
            double distanceSq = sent ? player.getLocation().distanceSquared(center.get()) : Double.MAX_VALUE;
            double nearRadius = catalog.audioRadius() + exitMargin;
            show.updateNear(player, sent && distanceSq <= nearRadius * nearRadius);
            boolean hears = Range.hears(listening, sent, distanceSq, catalog.audioRadius(), exitMargin);
            if (hears && !listening) {
                audio.join(id, now(), ticks);
            } else if (!hears && listening) {
                audio.leave(id);
            }
        }
    }

    Optional<Playlist> playlist() {
        return Optional.ofNullable(playlist);
    }

    Optional<Venue> venue() {
        return Optional.ofNullable(venue);
    }

    Optional<Venue> placedVenue() {
        return Venue.load(placedVenueFile());
    }

    PlaylistClock clock() {
        return clock;
    }

    int listenerCount() {
        return audio == null ? 0 : audio.listenerCount();
    }

    int viewerCount() {
        return show == null ? 0 : show.viewerCount();
    }

    long now() {
        return System.currentTimeMillis();
    }

    void setVenue(Venue newVenue) throws IOException {
        newVenue.save(new File(getDataFolder(), "venue.yml"));
        load();
    }

    void recordPlacedVenue(Venue placed) throws IOException {
        placed.save(placedVenueFile());
        setVenue(placed);
    }

    void clearVenue() throws IOException {
        Files.deleteIfExists(stageBackupSchematic().toPath());
        Files.deleteIfExists(placedVenueFile().toPath());
        Files.deleteIfExists(new File(getDataFolder(), "venue.yml").toPath());
        load();
    }

    File stageSchematic() {
        return new File(getDataFolder(), "stage.schem");
    }

    File stageBackupSchematic() {
        return new File(getDataFolder(), "venue-backup.schem");
    }

    File placedVenueFile() {
        return new File(getDataFolder(), "placed-venue.yml");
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

    private static final double[][] AUDIO_EMITTERS = {
        {-11.5, 4.0, -2.0},
        {11.5, 4.0, -2.0},
        {0.0, 3.5, -5.5},
    };
    private static final float EMITTER_VOLUME = 0.55f;

    static List<double[]> audioEmitters(Venue venue) {
        Frame frame = venue.frame();
        List<double[]> points = new ArrayList<>(AUDIO_EMITTERS.length);
        for (double[] local : AUDIO_EMITTERS) {
            points.add(frame.toWorld(local[0], local[1], local[2]));
        }
        return points;
    }

    private final class VenueSink implements AudioDirector.Sink {
        private final List<double[]> emitters;

        VenueSink(Venue venue) {
            this.emitters = audioEmitters(venue);
        }

        @Override
        public void play(UUID id, String sound) {
            Player player = getServer().getPlayer(id);
            if (player != null) {
                Sound s = Sound.sound(Key.key(Key.MINECRAFT_NAMESPACE, sound), Sound.Source.RECORD, EMITTER_VOLUME, 1f);
                for (double[] pos : emitters) {
                    player.playSound(s, pos[0], pos[1], pos[2]);
                }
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
