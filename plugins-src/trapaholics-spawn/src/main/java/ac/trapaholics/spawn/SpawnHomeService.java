package ac.trapaholics.spawn;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

public final class SpawnHomeService {
    @FunctionalInterface
    public interface SpawnLookup {
        Optional<HomePosition> findSpawn(String worldName);
    }

    @FunctionalInterface
    public interface HomeCheck {
        HomeSafety.Verdict check(Home home);
    }

    public enum TargetSource {
        HOME,
        GROUP_SPAWN
    }

    public enum Fallback {
        NONE,
        NO_HOME,
        HOME_WORLD_UNLOADED,
        BED_MISSING,
        HOME_UNSAFE
    }

    public record ResolvedTarget(String group, HomePosition position, TargetSource source, Fallback fallback) {
        public String describeSource() {
            if (source == TargetSource.HOME) {
                return "home";
            }
            return switch (fallback) {
                case NONE, NO_HOME -> "group-spawn";
                case HOME_WORLD_UNLOADED -> "group-spawn(home-world-unloaded)";
                case BED_MISSING -> "group-spawn(bed-missing)";
                case HOME_UNSAFE -> "group-spawn(home-unsafe)";
            };
        }

        public boolean homeRejected() {
            return fallback != Fallback.NONE && fallback != Fallback.NO_HOME;
        }
    }

    public record HomeSetResult(String group, HomeSafety.Verdict verdict, boolean saved, boolean replaced) {
        public boolean refused() {
            return verdict != HomeSafety.Verdict.SAFE;
        }
    }

    private final HomeStore homeStore;
    private final SpawnLookup spawnLookup;
    private final Predicate<String> worldLoaded;
    private final HomeCheck homeCheck;

    public SpawnHomeService(
            HomeStore homeStore,
            SpawnLookup spawnLookup,
            Predicate<String> worldLoaded,
            HomeCheck homeCheck
    ) {
        this.homeStore = Objects.requireNonNull(homeStore, "homeStore");
        this.spawnLookup = Objects.requireNonNull(spawnLookup, "spawnLookup");
        this.worldLoaded = Objects.requireNonNull(worldLoaded, "worldLoaded");
        this.homeCheck = Objects.requireNonNull(homeCheck, "homeCheck");
    }

    public Optional<ResolvedTarget> resolveSpawn(String currentWorldName) {
        return groupSpawn(WorldGroups.groupOf(currentWorldName), Fallback.NONE);
    }

    public Optional<ResolvedTarget> resolveHome(UUID playerId, String currentWorldName) {
        String group = WorldGroups.groupOf(currentWorldName);
        Optional<Home> stored = storedHome(playerId, group);
        if (stored.isEmpty()) {
            return groupSpawn(group, Fallback.NO_HOME);
        }
        Home home = stored.get();
        if (!worldLoaded.test(home.position().world())) {
            return groupSpawn(group, Fallback.HOME_WORLD_UNLOADED);
        }
        return switch (homeCheck.check(home)) {
            case SAFE -> Optional.of(new ResolvedTarget(group, home.position(), TargetSource.HOME, Fallback.NONE));
            case BED_MISSING -> groupSpawn(group, Fallback.BED_MISSING);
            case OBSTRUCTED, UNSAFE_GROUND -> groupSpawn(group, Fallback.HOME_UNSAFE);
        };
    }

    public Optional<ResolvedTarget> resolveRespawn(UUID playerId, String deathWorldName) {
        return resolveHome(playerId, deathWorldName);
    }

    public HomeSetResult setHome(UUID playerId, String currentWorldName, Home home) {
        String group = WorldGroups.groupOf(currentWorldName);
        HomeSafety.Verdict verdict = homeCheck.check(home);
        if (verdict != HomeSafety.Verdict.SAFE) {
            return new HomeSetResult(group, verdict, false, storedHome(playerId, group).isPresent());
        }
        HomeStore.WriteResult result = homeStore.setHome(playerId, group, home);
        return new HomeSetResult(group, verdict, result.saved(), result.existed());
    }

    public HomeStore.WriteResult deleteHome(UUID playerId, String currentWorldName) {
        return homeStore.deleteHome(playerId, WorldGroups.groupOf(currentWorldName));
    }

    public boolean hasHome(UUID playerId, String currentWorldName) {
        return storedHome(playerId, WorldGroups.groupOf(currentWorldName)).isPresent();
    }

    private Optional<Home> storedHome(UUID playerId, String group) {
        return homeStore.getHome(playerId, group)
                .filter(home -> WorldGroups.groupOf(home.position().world()).equals(group));
    }

    private Optional<ResolvedTarget> groupSpawn(String group, Fallback fallback) {
        return spawnLookup.findSpawn(group)
                .map(pos -> new ResolvedTarget(group, pos, TargetSource.GROUP_SPAWN, fallback));
    }
}
