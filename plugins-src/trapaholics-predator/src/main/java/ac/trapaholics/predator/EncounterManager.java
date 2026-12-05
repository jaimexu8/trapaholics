package ac.trapaholics.predator;

import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.logging.Logger;
import java.util.random.RandomGenerator;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

final class EncounterManager {
    enum StartResult {
        STARTED,
        ALREADY_ACTIVE,
        NO_SPOT,
        NO_MODEL,
        NO_BEDROCK_SKIN
    }

    private final Plugin plugin;
    private final PredatorSettings settings;
    private final Tags tags;
    private final BedrockCheck bedrock;
    private final Logger logger;
    private final RandomGenerator rng = RandomGenerator.getDefault();
    private final Map<UUID, Encounter> active = new HashMap<>();
    private final Map<UUID, Long> lastEncounter = new HashMap<>();
    private final Map<UUID, Started> started = new HashMap<>();
    private final Consumer<EncounterRecord> recorder;

    private record Started(Trigger trigger, String playerName, Instant at, Location spot, double distance,
                           int dreadBefore) {
    }

    EncounterManager(Plugin plugin, PredatorSettings settings, Tags tags, BedrockCheck bedrock, Logger logger,
                     Consumer<EncounterRecord> recorder) {
        this.plugin = plugin;
        this.settings = settings;
        this.tags = tags;
        this.bedrock = bedrock;
        this.logger = logger;
        this.recorder = recorder;
    }

    void tick() {
        for (Encounter encounter : List.copyOf(active.values())) {
            encounter.tick();
        }
    }

    void check() {
        long now = System.currentTimeMillis();
        for (Player player : Bukkit.getOnlinePlayers()) {
            if (Eligibility.eligible(conditions(player, now), settings) && rng.nextDouble() < settings.chancePerCheck()) {
                start(player, phaseFor(player), Trigger.AUTO);
            }
        }
    }

    Phase phaseFor(Player player) {
        boolean dark = Eligibility.inDark(player.getEyeLocation().getBlock().getLightLevel(), settings);
        return Dread.phaseFor(tags.dread(player), dark, settings.huntDread());
    }

    StartResult start(Player target, Phase phase, Trigger trigger) {
        if (active.containsKey(target.getUniqueId())) {
            return StartResult.ALREADY_ACTIVE;
        }
        boolean isBedrock = bedrock.isBedrock(target);
        if (isBedrock && !settings.hasBedrockSkin()) {
            return StartResult.NO_BEDROCK_SKIN;
        }
        Optional<Location> spot = SpawnFinder.find(target, phase, rng);
        if (spot.isEmpty()) {
            return StartResult.NO_SPOT;
        }
        Encounter encounter = Encounter.start(plugin, target, phase, spot.get(), isBedrock, settings, tags, rng, this::ended);
        if (encounter == null) {
            logger.warning("BetterModel has no model named '" + ModelBody.MODEL + "'");
            return StartResult.NO_MODEL;
        }
        active.put(target.getUniqueId(), encounter);
        started.put(target.getUniqueId(), new Started(trigger, target.getName(), Instant.now(), spot.get(),
                spot.get().distance(target.getLocation()), tags.dread(target)));
        return StartResult.STARTED;
    }

    boolean dismiss(UUID target) {
        Encounter encounter = active.get(target);
        if (encounter == null) {
            return false;
        }
        encounter.end(Outcome.CANCELLED);
        return true;
    }

    Optional<Encounter> owning(Entity entity) {
        if (!tags.isPredator(entity)) {
            return Optional.empty();
        }
        return active.values().stream().filter(e -> e.owns(entity)).findFirst();
    }

    void shutdown() {
        for (Encounter encounter : List.copyOf(active.values())) {
            encounter.end(Outcome.CANCELLED);
        }
    }

    private void ended(Encounter encounter, Outcome outcome) {
        active.remove(encounter.targetId());
        Started start = started.remove(encounter.targetId());
        int dreadAfter = start == null ? 0 : start.dreadBefore();
        if (outcome != Outcome.CANCELLED) {
            lastEncounter.put(encounter.targetId(), System.currentTimeMillis());
            Player target = Bukkit.getPlayer(encounter.targetId());
            if (target != null) {
                dreadAfter = Dread.after(tags.dread(target), encounter.phase(), outcome);
                tags.setDread(target, dreadAfter);
            }
        }
        if (start != null) {
            Location spot = start.spot();
            recorder.accept(new EncounterRecord(encounter.targetId(), start.playerName(), start.trigger(),
                    encounter.phase(), start.at(), Instant.now(), spot.getWorld().getName(),
                    spot.getX(), spot.getY(), spot.getZ(), start.distance(), outcome,
                    encounter.noticed() || outcome == Outcome.SEEN, start.dreadBefore(), dreadAfter));
        }
    }

    private Eligibility.Conditions conditions(Player player, long now) {
        World world = player.getWorld();
        Location location = player.getLocation();
        Block eye = player.getEyeLocation().getBlock();
        boolean isBedrock = bedrock.isBedrock(player);
        return new Eligibility.Conditions(
                player.getGameMode() == GameMode.SURVIVAL,
                settings.worlds().contains(world.getName()),
                world.getEnvironment() == World.Environment.NORMAL && Eligibility.isNight(world.getTime()),
                eye.getLightFromSky(),
                eye.getLightLevel(),
                nearestOtherPlayer(player),
                location.distance(world.getSpawnLocation()),
                now - lastEncounter.getOrDefault(player.getUniqueId(), 0L),
                active.containsKey(player.getUniqueId()),
                !isBedrock || settings.hasBedrockSkin()
        );
    }

    private static double nearestOtherPlayer(Player player) {
        double nearest = Double.MAX_VALUE;
        for (Player other : player.getWorld().getPlayers()) {
            if (!other.equals(player)) {
                nearest = Math.min(nearest, other.getLocation().distance(player.getLocation()));
            }
        }
        return nearest;
    }
}
