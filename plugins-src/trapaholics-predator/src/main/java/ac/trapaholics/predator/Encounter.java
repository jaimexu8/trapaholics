package ac.trapaholics.predator;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.random.RandomGenerator;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.util.TriState;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.SoundCategory;
import org.bukkit.Tag;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

final class Encounter {
    private static final double SIGHT_DEGREES = 30;
    private static final double HEAD_HEIGHT = 2.4;
    private static final int GLIMPSE_SEEN_TICKS = 8;
    private static final int WATCH_SEEN_TICKS = 40;
    private static final int STALK_SEEN_TICKS = 15;
    private static final double STALK_TRAIL = 8;
    private static final double STALK_CLOSE = 4;
    private static final int FOOTSTEP_TICKS = 14;
    private static final int LIGHT_BREAK_TICKS = 200;
    private static final int LIGHT_RADIUS = 8;
    private static final int LIGHT_HEIGHT = 3;
    private static final double HUNT_REACH = 2.0;
    private static final int HUNT_REPATH_TICKS = 5;
    private static final int HUNT_WINDUP_TICKS = 20;
    private static final double HUNT_SPEED = 0.3;
    private static final double HUNT_PATH_SPEED = 1.35;

    private final UUID targetId;
    private final Phase phase;
    private final Mob anchor;
    private final PredatorBody body;
    private final PredatorSettings settings;
    private final RandomGenerator rng;
    private final BiConsumer<Encounter, Outcome> onEnd;

    private int age;
    private int seenTicks;
    private boolean staring;
    private boolean ended;

    private Encounter(Player target, Phase phase, Mob anchor, PredatorBody body,
                      PredatorSettings settings, RandomGenerator rng, BiConsumer<Encounter, Outcome> onEnd) {
        this.targetId = target.getUniqueId();
        this.phase = phase;
        this.anchor = anchor;
        this.body = body;
        this.settings = settings;
        this.rng = rng;
        this.onEnd = onEnd;
    }

    static Encounter start(Plugin plugin, Player target, Phase phase, Location at, boolean bedrock,
                           PredatorSettings settings, Tags tags, RandomGenerator rng,
                           BiConsumer<Encounter, Outcome> onEnd) {
        Zombie anchor = at.getWorld().spawn(at, Zombie.class, z -> {
            z.setAdult();
            z.setShouldBurnInDay(false);
            z.setCanPickupItems(false);
            z.getEquipment().clear();
            z.setSilent(true);
            z.setInvisible(true);
            z.setCollidable(false);
            z.setPersistent(false);
            z.setPersistenceRequired(true);
            z.setDespawnInPeacefulOverride(TriState.FALSE);
            z.setVisibleByDefault(false);
            z.customName(Component.text("The Predator"));
            z.setCustomNameVisible(false);
            z.getAttribute(Attribute.FOLLOW_RANGE).setBaseValue(64);
            tags.mark(z);
        });
        Bukkit.getMobGoals().removeAllGoals(anchor);
        target.showEntity(plugin, anchor);
        anchor.lookAt(target);

        PredatorBody body = bedrock
                ? MannequinBody.spawn(plugin, anchor, target, settings, tags)
                : ModelBody.attach(anchor, target.getUniqueId()).orElse(null);
        if (body == null) {
            anchor.remove();
            return null;
        }
        Encounter encounter = new Encounter(target, phase, anchor, body, settings, rng, onEnd);
        if (phase == Phase.HUNT) {
            encounter.beginHunt(target);
        }
        return encounter;
    }

    UUID targetId() {
        return targetId;
    }

    Phase phase() {
        return phase;
    }

    boolean owns(Entity entity) {
        return entity.getUniqueId().equals(anchor.getUniqueId());
    }

    void tick() {
        if (ended) {
            return;
        }
        Player target = Bukkit.getPlayer(targetId);
        if (target == null || target.isDead() || !anchor.isValid()
                || !target.getWorld().equals(anchor.getWorld())) {
            end(Outcome.CANCELLED);
            return;
        }
        if (++age > phase.timeoutTicks()) {
            end(Outcome.TIMEOUT);
            return;
        }
        boolean seen = isSeenBy(target);
        switch (phase) {
            case GLIMPSE -> tickGlimpse(target, seen);
            case WATCH -> tickWatch(target, seen);
            case STALK -> tickStalk(target, seen);
            case HUNT -> tickHunt(target);
        }
        if (!ended) {
            body.follow(anchor);
        }
    }

    void end(Outcome outcome) {
        if (ended) {
            return;
        }
        ended = true;
        Player target = Bukkit.getPlayer(targetId);
        if (target != null && outcome != Outcome.CANCELLED && outcome != Outcome.STRUCK) {
            target.playSound(target.getLocation(), Sound.AMBIENT_CAVE, SoundCategory.AMBIENT, 0.8f, 0.6f);
        }
        body.close();
        anchor.remove();
        onEnd.accept(this, outcome);
    }

    private void tickGlimpse(Player target, boolean seen) {
        anchor.lookAt(target);
        if (seen && ++seenTicks >= GLIMPSE_SEEN_TICKS) {
            end(Outcome.SEEN);
        }
    }

    private void tickWatch(Player target, boolean seen) {
        anchor.lookAt(target);
        if (!seen) {
            return;
        }
        if (!staring) {
            staring = true;
            body.animate("stare");
            target.playSound(anchor.getLocation(), Sound.ENTITY_ENDERMAN_STARE, SoundCategory.HOSTILE, 0.5f, 0.5f);
        }
        if (++seenTicks >= WATCH_SEEN_TICKS) {
            end(Outcome.SEEN);
        }
    }

    private void tickStalk(Player target, boolean seen) {
        anchor.lookAt(target);
        if (seen) {
            anchor.getPathfinder().stopPathfinding();
            if (++seenTicks >= STALK_SEEN_TICKS) {
                end(Outcome.SEEN);
            }
            return;
        }
        double distance = anchor.getLocation().distance(target.getLocation());
        if (distance <= STALK_CLOSE) {
            target.playSound(target.getLocation(), Sound.ENTITY_WARDEN_SNIFF, SoundCategory.HOSTILE, 1.0f, 0.6f);
            end(Outcome.CLOSE);
            return;
        }
        Vector behind = ViewMath.horizontalOffset(target.getYaw(), 180, STALK_TRAIL);
        anchor.getPathfinder().moveTo(target.getLocation().add(behind), 1.0);
        if (age % FOOTSTEP_TICKS == 0 && anchor.getPathfinder().hasPath()) {
            Block floor = anchor.getLocation().subtract(0, 1, 0).getBlock();
            target.playSound(anchor.getLocation(), floor.getBlockSoundGroup().getStepSound(),
                    SoundCategory.HOSTILE, 0.7f, 0.8f);
        }
        if (settings.extinguishLights() && age % LIGHT_BREAK_TICKS == 0) {
            breakNearbyLight(target);
        }
    }

    private void beginHunt(Player target) {
        anchor.getAttribute(Attribute.MOVEMENT_SPEED).setBaseValue(HUNT_SPEED);
        body.animate("lunge");
        target.addPotionEffect(new PotionEffect(PotionEffectType.DARKNESS, phase.timeoutTicks(), 0, false, false));
        target.playSound(target.getLocation(), Sound.ENTITY_WARDEN_HEARTBEAT, SoundCategory.HOSTILE, 1.0f, 0.8f);
        target.playSound(anchor.getLocation(), Sound.ENTITY_WARDEN_ROAR, SoundCategory.HOSTILE, 0.7f, 0.6f);
    }

    private void tickHunt(Player target) {
        anchor.lookAt(target);
        if (age < HUNT_WINDUP_TICKS) {
            return;
        }
        if (age % HUNT_REPATH_TICKS == 0) {
            anchor.getPathfinder().moveTo(target, HUNT_PATH_SPEED);
        }
        if (anchor.getLocation().distance(target.getLocation()) <= HUNT_REACH) {
            target.damage(settings.huntDamage(), anchor);
            target.playSound(target.getLocation(), Sound.ENTITY_ENDERMAN_SCREAM, SoundCategory.HOSTILE, 1.0f, 0.5f);
            target.removePotionEffect(PotionEffectType.DARKNESS);
            end(Outcome.STRUCK);
        }
    }

    private boolean isSeenBy(Player target) {
        Location eye = target.getEyeLocation();
        Vector head = anchor.getLocation().toVector().add(new Vector(0, HEAD_HEIGHT, 0));
        return ViewMath.isLookingAt(eye.toVector(), eye.getDirection(), head, SIGHT_DEGREES)
                && target.hasLineOfSight(anchor);
    }

    private void breakNearbyLight(Player target) {
        Block center = target.getLocation().getBlock();
        List<Block> lights = new ArrayList<>();
        for (int dx = -LIGHT_RADIUS; dx <= LIGHT_RADIUS; dx++) {
            for (int dy = -LIGHT_HEIGHT; dy <= LIGHT_HEIGHT; dy++) {
                for (int dz = -LIGHT_RADIUS; dz <= LIGHT_RADIUS; dz++) {
                    Block block = center.getRelative(dx, dy, dz);
                    if (isLight(block.getType())) {
                        lights.add(block);
                    }
                }
            }
        }
        if (lights.isEmpty()) {
            return;
        }
        Block light = lights.get(rng.nextInt(lights.size()));
        light.breakNaturally();
        target.playSound(light.getLocation(), Sound.BLOCK_FIRE_EXTINGUISH, SoundCategory.BLOCKS, 0.6f, 0.7f);
    }

    private static boolean isLight(Material type) {
        return Tag.LANTERNS.isTagged(type)
                || type == Material.TORCH || type == Material.WALL_TORCH
                || type == Material.SOUL_TORCH || type == Material.SOUL_WALL_TORCH;
    }
}
