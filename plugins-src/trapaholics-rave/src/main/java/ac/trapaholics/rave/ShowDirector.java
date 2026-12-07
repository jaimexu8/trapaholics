package ac.trapaholics.rave;

import ac.trapaholics.rave.show.Colors;
import ac.trapaholics.rave.show.Cue;
import ac.trapaholics.rave.show.Frame;
import ac.trapaholics.rave.show.LaserMotion;
import ac.trapaholics.rave.show.Show;
import ac.trapaholics.rave.show.ShowRunner;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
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
import org.joml.Quaternionf;
import org.joml.Vector3f;

// Plays the current track's show to every player whose client has the venue chunk. All effects
// are sent per player; nothing is placed or spawned in the world.
final class ShowDirector {
    private static final long TICK_MS = 50;
    private static final long GLIDE_MS = 400;
    private static final long GROW_MS = 300;
    private static final long FADE_MS = 300;
    private static final int DARK = 0x202020;

    // Kick forward and tip; no Y-scale (that made stacked cabinets clip into each other).
    static final float SPEAKER_LIFT = 0.04f;
    static final float SPEAKER_KICK = 0.10f;
    private static final float SPEAKER_TIP_DEG = 5f;
    private static final float SPEAKER_EPSILON = 0.005f;
    private static final int SPEAKER_TICKS = 2;

    private final World world;
    private final Frame frame;
    private final Fixtures fixtures;
    private final Map<String, Show> shows;
    private final Map<String, BassCurve> bass;
    private final PlaylistClock clock;
    private final Playlist playlist;
    private final BedrockCheck bedrock;
    private final double nearRadiusSq;
    private final ShowRunner runner = new ShowRunner();
    private final Map<UUID, Player> viewers = new LinkedHashMap<>();
    private final Set<UUID> nearViewers = new HashSet<>();
    private final Map<String, List<Rig>> rigs = new HashMap<>();
    private final List<ClientEntities.Part> props = new ArrayList<>();
    private final List<Speaker> speakers = new ArrayList<>();
    private final List<Packet<?>> speakerRestPackets = new ArrayList<>();
    private final Map<Long, BeaconState> beacons = new LinkedHashMap<>();
    private int speakerTick;
    private float shownSpeakerLevel;

    private record BeaconState(int x, int y, int z, BlockData glass) {
    }

    private record Speaker(ClientEntities.Part part, Quaternionf rotation) {
    }

    ShowDirector(World world, Frame frame, Fixtures fixtures, Map<String, Show> shows, Map<String, BassCurve> bass,
                 PlaylistClock clock, Playlist playlist, BedrockCheck bedrock, double nearRadius) {
        this.world = world;
        this.frame = frame;
        this.fixtures = fixtures;
        this.shows = shows;
        this.bass = bass;
        this.clock = clock;
        this.playlist = playlist;
        this.bedrock = bedrock;
        this.nearRadiusSq = nearRadius * nearRadius;
        fixtures.groups().forEach((name, group) -> {
            List<Rig> list = new ArrayList<>();
            for (double[] local : group.points()) {
                list.add(new Rig(group.model(), frame.toWorld(local[0], local[1], local[2])));
            }
            rigs.put(name, list);
        });
        for (Fixtures.Prop prop : fixtures.props()) {
            double[] at = frame.toWorld(prop.at()[0], prop.at()[1], prop.at()[2]);
            boolean fullBright = "dj_deck".equals(prop.model());
            ClientEntities.Part part = new ClientEntities.Part(world, at[0], at[1], at[2], prop.model(), fullBright);
            Quaternionf rotation = new Quaternionf().rotateY((float) Math.toRadians(-frame.worldYaw(prop.yaw())));
            if ("x".equals(prop.axis())) {
                rotation.rotateZ((float) (Math.PI / 2));
            } else if ("z".equals(prop.axis())) {
                rotation.rotateX((float) (Math.PI / 2));
            }
            if ("speaker".equals(prop.model())) {
                part.pose(new Vector3f(0f, 1f, 0f), new Quaternionf(), new Vector3f(1), 0);
                part.changes();
                part.pose(new Vector3f(), new Quaternionf(rotation), new Vector3f(1), SPEAKER_TICKS);
                speakerRestPackets.addAll(part.changes());
                speakers.add(new Speaker(part, new Quaternionf(rotation)));
            }
            part.pose(rotation, new Vector3f(1), 0);
            props.add(part);
        }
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
            forEachRig(Rig::forget);
            resetSpeakersToRest();
        }
        UUID id = player.getUniqueId();
        viewers.put(id, player);
        boolean near = isWithinNearRadius(player);
        if (near) {
            nearViewers.add(id);
        } else {
            nearViewers.remove(id);
        }
        if (!bedrock.isBedrock(player)) {
            props.forEach(part -> ClientEntities.send(player, part.spawn()));
            if (!near && shownSpeakerLevel > 0f) {
                ClientEntities.send(player, speakerRestPackets);
            }
            forEachRig(rig -> ClientEntities.send(player, rig.spawn()));
        }
        beacons.values().forEach(state -> sendBlock(player, state.x, state.y + 1, state.z, state.glass));
    }

    void updateNear(Player player, boolean near) {
        UUID id = player.getUniqueId();
        if (!viewers.containsKey(id)) {
            return;
        }
        if (near) {
            nearViewers.add(id);
        } else if (nearViewers.remove(id) && !bedrock.isBedrock(player) && shownSpeakerLevel > 0f) {
            ClientEntities.send(player, speakerRestPackets);
        }
    }

    void removeViewer(Player player, boolean clientStillHasVenue) {
        UUID id = player.getUniqueId();
        nearViewers.remove(id);
        if (viewers.remove(id) == null || !clientStillHasVenue) {
            return;
        }
        if (!bedrock.isBedrock(player)) {
            props.forEach(part -> ClientEntities.send(player, part.remove()));
            forEachRig(rig -> ClientEntities.send(player, rig.remove()));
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
        forEachRig(Rig::forget);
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
            forEachRig(rig -> rig.off(at));
            restoreAllBeacons();
        }
        for (Cue cue : step.cues()) {
            apply(cue, at);
        }
        forEachRig(rig -> rig.update(at));
        speakerTick++;
        if (speakerTick >= SPEAKER_TICKS) {
            speakerTick = 0;
            boolean animateSpeakers = !nearViewers.isEmpty() && !position.inGap() && !clock.paused();
            updateSpeakers(animateSpeakers ? bassLevel(position.track().id(), at) : 0f);
        }
    }

    static Vector3f speakerTranslation(Quaternionf baseRotation, float level) {
        return baseRotation.transform(new Vector3f(0f, level * SPEAKER_LIFT, level * SPEAKER_KICK));
    }

    private float bassLevel(String trackId, long atMs) {
        BassCurve curve = bass.get(trackId);
        return curve == null ? 0f : curve.at(atMs);
    }

    private void resetSpeakersToRest() {
        if (shownSpeakerLevel == 0f) {
            return;
        }
        shownSpeakerLevel = 0f;
        Vector3f zero = new Vector3f();
        Vector3f scale = new Vector3f(1);
        for (Speaker speaker : speakers) {
            speaker.part().pose(zero, new Quaternionf(speaker.rotation()), scale, 0);
            speaker.part().changes();
        }
    }

    private void updateSpeakers(float rawLevel) {
        if (speakers.isEmpty()) {
            return;
        }
        float level = rawLevel < SPEAKER_EPSILON ? 0f : rawLevel;
        if (Math.abs(level - shownSpeakerLevel) < SPEAKER_EPSILON) {
            return;
        }
        shownSpeakerLevel = level;
        Vector3f scale = new Vector3f(1);
        List<Packet<?>> packets = new ArrayList<>();
        for (Speaker speaker : speakers) {
            Vector3f translation = speakerTranslation(speaker.rotation(), level);
            Quaternionf rotation = new Quaternionf(speaker.rotation())
                    .rotateX((float) Math.toRadians(-level * SPEAKER_TIP_DEG));
            speaker.part().pose(translation, rotation, scale, SPEAKER_TICKS);
            packets.addAll(speaker.part().changes());
        }
        sendToNearJava(packets);
    }

    private void apply(Cue cue, long at) {
        switch (cue) {
            case Cue.Laser laser -> {
                List<Rig> group = rigs.getOrDefault(laser.fixtures(), List.of());
                for (int i = 0; i < group.size(); i++) {
                    if (laser.off() || at >= laser.endMs()) {
                        group.get(i).off(at);
                    } else {
                        group.get(i).start(laser, i, group.size(), at);
                    }
                }
            }
            case Cue.Beacon beacon -> {
                BlockData glass = (beacon.color().equals("off") ? Material.BLACK_CONCRETE
                        : Material.valueOf(beacon.color().toUpperCase(Locale.ROOT) + "_STAINED_GLASS")).createBlockData();
                for (int[] local : fixtures.beaconGroup(beacon.fixtures())) {
                    double[] p = frame.toWorld(local[0], local[1], local[2]);
                    int x = (int) Math.floor(p[0]);
                    int y = (int) Math.floor(p[1]);
                    int z = (int) Math.floor(p[2]);
                    BeaconState state = new BeaconState(x, y, z, glass);
                    beacons.put(key(x, y, z), state);
                    viewers.values().forEach(player -> sendBlock(player, state.x, state.y + 1, state.z, glass));
                }
            }
            case Cue.Firework firework -> {
                for (double[] local : fixtures.points(firework.fixtures())) {
                    double[] p = frame.toWorld(local[0], local[1] + firework.height(), local[2]);
                    List<Packet<?>> packets = ClientEntities.fireworkBurst(world, p[0], p[1], p[2], firework);
                    viewers.values().forEach(player -> ClientEntities.send(player, packets));
                }
            }
            case Cue.Particles particles -> spawnParticles(particles);
        }
    }

    private void spawnParticles(Cue.Particles cue) {
        if (nearViewers.isEmpty()) {
            return;
        }
        Particle particle = Particle.valueOf(cue.type().toUpperCase(Locale.ROOT));
        Object data = particle == Particle.DUST
                ? new Particle.DustOptions(Color.fromRGB(cue.color() == null ? 0xFFFFFF : cue.color()), cue.size())
                : null;
        for (double[] local : fixtures.points(cue.fixtures())) {
            double[] p = frame.toWorld(local[0], local[1], local[2]);
            for (UUID id : nearViewers) {
                Player player = viewers.get(id);
                if (player != null && player.getWorld().equals(world)) {
                    player.spawnParticle(particle, p[0], p[1], p[2], cue.count(), cue.spread(), cue.spread(),
                            cue.spread(), cue.speed(), data, true);
                }
            }
        }
    }

    private boolean isWithinNearRadius(Player player) {
        if (!player.getWorld().equals(world)) {
            return false;
        }
        Location loc = player.getLocation();
        double dx = loc.getX() - frame.x();
        double dy = loc.getY() - frame.y();
        double dz = loc.getZ() - frame.z();
        return dx * dx + dy * dy + dz * dz <= nearRadiusSq;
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

    private void forEachRig(Consumer<Rig> action) {
        rigs.values().forEach(group -> group.forEach(action));
    }

    private void sendToJava(List<Packet<?>> packets) {
        if (packets.isEmpty()) {
            return;
        }
        for (Player player : viewers.values()) {
            if (!bedrock.isBedrock(player)) {
                ClientEntities.send(player, packets);
            }
        }
    }

    private void sendToNearJava(List<Packet<?>> packets) {
        if (packets.isEmpty() || nearViewers.isEmpty()) {
            return;
        }
        for (UUID id : nearViewers) {
            Player player = viewers.get(id);
            if (player != null && !bedrock.isBedrock(player)) {
                ClientEntities.send(player, packets);
            }
        }
    }

    // One fixture: a beam plus, for modelled fixtures, the housing parts that turn with it.
    // Changes between cues glide and crossfade; beams grow out of the lens and shrink back in.
    private final class Rig {
        private final ClientEntities.Part beam;
        private final double beamScale;
        private final boolean pitchHeads;
        private final List<ClientEntities.Part> heads = new ArrayList<>();
        private final List<ClientEntities.Part> lenses = new ArrayList<>();
        private final ClientEntities.Part yoke;
        private Cue.Laser cue;
        private int index;
        private int count;
        private boolean beamShown;
        private long glideEndMs;
        private long nextKeyMs = Long.MAX_VALUE;
        private long removeAtMs = Long.MAX_VALUE;
        private int colorFrom = DARK;
        private int colorTo = DARK;
        private long colorStartMs = Long.MIN_VALUE / 2;
        private int shownColor = DARK;
        private LaserMotion.Aim aim;

        Rig(String model, double[] at) {
            boolean head = "moving_head".equals(model);
            // Moving-head cabinets pitch; laser bodies stay level on their posts so upward
            // aim does not swing the housing into the mount (only aperture + beam pitch).
            pitchHeads = head;
            beam = new ClientEntities.Part(world, at[0], at[1], at[2], head ? "spot_beam" : "laser_beam", true);
            beamScale = head ? 4 : 8;
            aim = new LaserMotion.Aim(0, head ? 45 : -30);
            if (head) {
                yoke = new ClientEntities.Part(world, at[0], at[1], at[2], "moving_head_base", false);
                heads.add(new ClientEntities.Part(world, at[0], at[1], at[2], "moving_head", false));
                lenses.add(new ClientEntities.Part(world, at[0], at[1], at[2], "moving_head_lens", true));
            } else {
                yoke = null;
                if ("laser".equals(model)) {
                    heads.add(new ClientEntities.Part(world, at[0], at[1], at[2], "laser_emitter", false));
                    lenses.add(new ClientEntities.Part(world, at[0], at[1], at[2], "laser_aperture", true));
                }
            }
            lenses.forEach(lens -> lens.color(DARK));
            poseHousing(0);
        }

        List<Packet<?>> spawn() {
            List<Packet<?>> packets = new ArrayList<>();
            housing().forEach(part -> packets.addAll(part.spawn()));
            if (beamShown) {
                packets.addAll(beam.spawn());
            }
            return packets;
        }

        List<Packet<?>> remove() {
            List<Packet<?>> packets = new ArrayList<>();
            housing().forEach(part -> packets.add(part.remove()));
            if (beamShown) {
                packets.add(beam.remove());
            }
            return packets;
        }

        void forget() {
            cue = null;
            beamShown = false;
            nextKeyMs = Long.MAX_VALUE;
            removeAtMs = Long.MAX_VALUE;
            colorFrom = DARK;
            colorTo = DARK;
            setColor(DARK);
        }

        void start(Cue.Laser laser, int i, int n, long at) {
            colorFrom = shownColor;
            colorTo = Colors.rgbOfDye(laser.color());
            colorStartMs = at;
            cue = laser;
            index = i;
            count = n;
            removeAtMs = Long.MAX_VALUE;
            if (beamShown) {
                glideEndMs = at + GLIDE_MS;
                nextKeyMs = at;
                return;
            }
            poseBeam(0.01, 0);
            beam.color(shownColor);
            sendToJava(beam.spawn());
            beamShown = true;
            glideEndMs = at + GROW_MS;
            nextKeyMs = at + TICK_MS;
        }

        void off(long at) {
            if (cue == null) {
                return;
            }
            cue = null;
            nextKeyMs = Long.MAX_VALUE;
            colorFrom = shownColor;
            colorTo = DARK;
            colorStartMs = at;
            poseBeam(0.01, ticks(FADE_MS));
            removeAtMs = at + FADE_MS;
        }

        void update(long at) {
            if (cue != null && at >= cue.endMs()) {
                off(at);
            }
            if (at >= removeAtMs) {
                sendToJava(List.of(beam.remove()));
                beamShown = false;
                removeAtMs = Long.MAX_VALUE;
            }
            setColor(Colors.lerp(colorFrom, colorTo, (double) (at - colorStartMs) / FADE_MS));
            if (cue != null && at >= nextKeyMs) {
                long elapsed = at - cue.atMs();
                long target = glideEndMs > at ? glideEndMs - cue.atMs() : LaserMotion.nextTurn(cue, index, elapsed);
                if (target == Long.MAX_VALUE) {
                    nextKeyMs = Long.MAX_VALUE;
                } else {
                    int ticks = ticks(target - elapsed);
                    aim = LaserMotion.at(cue, index, count, target);
                    poseBeam(cue.length(), ticks);
                    poseHousing(ticks);
                    nextKeyMs = cue.atMs() + target;
                }
            }
            List<Packet<?>> packets = new ArrayList<>();
            housing().forEach(part -> packets.addAll(part.changes()));
            if (beamShown) {
                packets.addAll(beam.changes());
            } else {
                beam.changes();
            }
            sendToJava(packets);
        }

        private void setColor(int rgb) {
            if (rgb == shownColor) {
                return;
            }
            shownColor = rgb;
            beam.color(rgb);
            lenses.forEach(lens -> lens.color(rgb));
        }

        private void poseBeam(double length, int ticks) {
            float width = (float) ((cue != null ? cue.width() : 0.15) * beamScale);
            beam.pose(rotation(aim.pitch()), new Vector3f(width, width, (float) length), ticks);
        }

        private void poseHousing(int ticks) {
            Quaternionf pitched = rotation(aim.pitch());
            Quaternionf yawOnly = rotation(0);
            heads.forEach(part -> part.pose(pitchHeads ? pitched : yawOnly, new Vector3f(1), ticks));
            lenses.forEach(part -> part.pose(pitched, new Vector3f(1), ticks));
            if (yoke != null) {
                yoke.pose(yawOnly, new Vector3f(1), ticks);
            }
        }

        private Quaternionf rotation(double pitch) {
            return ClientEntities.aim(frame.worldYaw(aim.yaw()), pitch);
        }

        private List<ClientEntities.Part> housing() {
            List<ClientEntities.Part> parts = new ArrayList<>(heads);
            parts.addAll(lenses);
            if (yoke != null) {
                parts.add(yoke);
            }
            return parts;
        }

        private static int ticks(long ms) {
            return (int) Math.max(1, Math.round(ms / (double) TICK_MS));
        }
    }
}
