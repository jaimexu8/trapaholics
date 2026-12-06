package ac.trapaholics.rave;

import ac.trapaholics.rave.show.Colors;
import ac.trapaholics.rave.show.Cue;
import ac.trapaholics.rave.show.Frame;
import ac.trapaholics.rave.show.LaserMotion;
import ac.trapaholics.rave.show.Show;
import ac.trapaholics.rave.show.ShowRunner;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.minecraft.network.protocol.Packet;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Player;

// Plays the current track's show to every player whose client has the venue chunk. All effects
// are sent per player; nothing is placed or spawned in the world.
final class ShowDirector {
    private static final long TICK_MS = 50;

    private final World world;
    private final Frame frame;
    private final Fixtures fixtures;
    private final Map<String, Show> shows;
    private final PlaylistClock clock;
    private final Playlist playlist;
    private final BedrockCheck bedrock;
    private final double nearRadius;
    private final ShowRunner runner = new ShowRunner();
    private final Map<UUID, Player> viewers = new LinkedHashMap<>();
    private final Map<String, List<Laser>> lasers = new HashMap<>();
    private final Map<Long, BeaconState> beacons = new LinkedHashMap<>();

    private record BeaconState(int x, int y, int z, BlockData glass) {
    }

    ShowDirector(World world, Frame frame, Fixtures fixtures, Map<String, Show> shows, PlaylistClock clock,
                 Playlist playlist, BedrockCheck bedrock, double nearRadius) {
        this.world = world;
        this.frame = frame;
        this.fixtures = fixtures;
        this.shows = shows;
        this.clock = clock;
        this.playlist = playlist;
        this.bedrock = bedrock;
        this.nearRadius = nearRadius;
        fixtures.groups().forEach((name, positions) -> {
            List<Laser> group = new ArrayList<>();
            for (double[] local : positions) {
                double[] at = frame.toWorld(local[0], local[1], local[2]);
                group.add(new Laser(new ClientEntities.LaserBeam(world, at[0], at[1], at[2])));
            }
            lasers.put(name, group);
        });
    }

    World world() {
        return world;
    }

    boolean isViewer(UUID player) {
        return viewers.containsKey(player);
    }

    int viewerCount() {
        return viewers.size();
    }

    void addViewer(Player player) {
        if (viewers.isEmpty()) {
            runner.forget();
        }
        viewers.put(player.getUniqueId(), player);
        if (!bedrock.isBedrock(player)) {
            forEachLaser(laser -> {
                if (laser.cue != null) {
                    ClientEntities.send(player, laser.beam.spawn());
                }
            });
        }
        beacons.values().forEach(state -> sendBlock(player, state.x, state.y + 1, state.z, state.glass));
    }

    void removeViewer(Player player, boolean clientStillHasVenue) {
        if (viewers.remove(player.getUniqueId()) == null || !clientStillHasVenue) {
            return;
        }
        if (!bedrock.isBedrock(player)) {
            forEachLaser(laser -> {
                if (laser.cue != null) {
                    ClientEntities.send(player, laser.beam.remove());
                }
            });
        }
        beacons.values().forEach(state -> restoreBlock(player, state));
    }

    void resendChunk(Player player, int chunkX, int chunkZ) {
        if (!viewers.containsKey(player.getUniqueId())) {
            return;
        }
        for (BeaconState state : beacons.values()) {
            if (state.x >> 4 == chunkX && state.z >> 4 == chunkZ) {
                sendBlock(player, state.x, state.y + 1, state.z, state.glass);
            }
        }
    }

    void stop() {
        for (Player player : List.copyOf(viewers.values())) {
            removeViewer(player, true);
        }
        forEachLaser(Laser::clear);
        beacons.clear();
    }

    void tick(long nowMs) {
        if (viewers.isEmpty()) {
            return;
        }
        Playlist.Position position = clock.position(playlist, nowMs);
        Show show = shows.getOrDefault(position.track().id(), Show.EMPTY);
        long at = position.positionMs();
        ShowRunner.Step step = runner.advance(show, position.play(), clock.generation(), clock.paused(), at);
        if (step.reset()) {
            forEachLaser(this::switchOff);
            restoreAllBeacons();
        }
        for (Cue cue : step.cues()) {
            apply(cue, at);
        }
        forEachLaser(laser -> laser.update(at));
    }

    private void apply(Cue cue, long at) {
        switch (cue) {
            case Cue.Laser laser -> {
                List<Laser> group = lasers.getOrDefault(laser.fixtures(), List.of());
                for (int i = 0; i < group.size(); i++) {
                    if (laser.off() || at >= laser.endMs()) {
                        switchOff(group.get(i));
                    } else {
                        group.get(i).start(laser, i, group.size(), at);
                    }
                }
            }
            case Cue.Beacon beacon -> {
                for (int[] pos : fixtures.beaconGroup(beacon.fixtures())) {
                    BlockData glass = (beacon.color().equals("off") ? Material.BLACK_CONCRETE
                            : Material.valueOf(beacon.color().toUpperCase(Locale.ROOT) + "_STAINED_GLASS")).createBlockData();
                    BeaconState state = new BeaconState(pos[0], pos[1], pos[2], glass);
                    beacons.put(key(pos[0], pos[1], pos[2]), state);
                    viewers.values().forEach(p -> sendBlock(p, state.x, state.y + 1, state.z, glass));
                }
            }
            case Cue.Firework firework -> {
                for (double[] local : fixtures.group(firework.fixtures())) {
                    double[] p = frame.toWorld(local[0], local[1] + firework.height(), local[2]);
                    List<Packet<?>> packets = ClientEntities.fireworkBurst(world, p[0], p[1], p[2], firework);
                    viewers.values().forEach(player -> ClientEntities.send(player, packets));
                }
            }
            case Cue.Particles particles -> spawnParticles(particles);
        }
    }

    private void spawnParticles(Cue.Particles cue) {
        Particle particle = Particle.valueOf(cue.type().toUpperCase(Locale.ROOT));
        Object data = particle == Particle.DUST
                ? new Particle.DustOptions(Color.fromRGB(cue.color() == null ? 0xFFFFFF : cue.color()), cue.size())
                : null;
        Location venue = new Location(world, frame.x(), frame.y(), frame.z());
        double nearSq = nearRadius * nearRadius;
        for (double[] local : fixtures.group(cue.fixtures())) {
            double[] p = frame.toWorld(local[0], local[1], local[2]);
            for (Player player : viewers.values()) {
                if (player.getWorld().equals(world) && player.getLocation().distanceSquared(venue) <= nearSq) {
                    player.spawnParticle(particle, p[0], p[1], p[2], cue.count(), cue.spread(), cue.spread(),
                            cue.spread(), cue.speed(), data, true);
                }
            }
        }
    }

    private void switchOff(Laser laser) {
        if (laser.cue == null) {
            return;
        }
        Packet<?> remove = laser.beam.remove();
        forEachJavaViewer(player -> ClientEntities.send(player, remove));
        laser.clear();
    }

    private void restoreAllBeacons() {
        for (BeaconState state : beacons.values()) {
            viewers.values().forEach(player -> restoreBlock(player, state));
        }
        beacons.clear();
    }

    private void restoreBlock(Player player, BeaconState state) {
        sendBlock(player, state.x, state.y + 1, state.z, world.getBlockAt(state.x, state.y + 1, state.z).getBlockData());
    }

    private void sendBlock(Player player, int x, int y, int z, BlockData data) {
        if (player.getWorld().equals(world)) {
            player.sendBlockChange(new Location(world, x, y, z), data);
        }
    }

    private static long key(int x, int y, int z) {
        return ((long) x & 0x3FFFFFF) << 38 | ((long) z & 0x3FFFFFF) << 12 | (y & 0xFFF);
    }

    private void forEachLaser(Consumer<Laser> action) {
        lasers.values().forEach(group -> group.forEach(action));
    }

    private void forEachJavaViewer(Consumer<Player> action) {
        for (Player player : viewers.values()) {
            if (!bedrock.isBedrock(player)) {
                action.accept(player);
            }
        }
    }

    private final class Laser {
        final ClientEntities.LaserBeam beam;
        Cue.Laser cue;
        int index;
        int count;
        long nextKeyMs;

        Laser(ClientEntities.LaserBeam beam) {
            this.beam = beam;
        }

        void start(Cue.Laser laser, int i, int n, long at) {
            boolean wasOn = cue != null;
            cue = laser;
            index = i;
            count = n;
            beam.style(laser.color(), laser.length(), laser.glow(), Colors.rgbOfDye(laser.color()));
            LaserMotion.Aim aim = LaserMotion.at(laser, i, n, at - laser.atMs());
            beam.aim(frame.worldYaw(aim.yaw()), aim.pitch(), laser.length(), laser.width(), 0);
            if (wasOn) {
                List<Packet<?>> changes = beam.changes();
                forEachJavaViewer(player -> ClientEntities.send(player, changes));
            } else {
                List<Packet<?>> spawn = beam.spawn();
                forEachJavaViewer(player -> ClientEntities.send(player, spawn));
            }
            nextKeyMs = laser.motion() == Cue.Motion.SWEEP ? at + TICK_MS : Long.MAX_VALUE;
        }

        void update(long at) {
            if (cue == null) {
                return;
            }
            if (at >= cue.endMs()) {
                switchOff(this);
                return;
            }
            if (at < nextKeyMs) {
                return;
            }
            long elapsed = at - cue.atMs();
            long turn = LaserMotion.nextTurn(cue, index, elapsed);
            LaserMotion.Aim aim = LaserMotion.at(cue, index, count, turn);
            int ticks = (int) Math.max(1, Math.round((turn - elapsed) / (double) TICK_MS));
            beam.aim(frame.worldYaw(aim.yaw()), aim.pitch(), cue.length(), cue.width(), ticks);
            List<Packet<?>> changes = beam.changes();
            forEachJavaViewer(player -> ClientEntities.send(player, changes));
            nextKeyMs = cue.atMs() + turn;
        }

        void clear() {
            cue = null;
            nextKeyMs = Long.MAX_VALUE;
        }
    }
}
