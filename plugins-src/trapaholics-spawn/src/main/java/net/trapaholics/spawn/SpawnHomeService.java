package net.trapaholics.spawn;

import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Predicate;

public final class SpawnHomeService {
    @FunctionalInterface
    public interface SpawnLookup {
        Optional<HomePosition> findSpawn(String worldName);
    }

    public enum TargetSource {
        HOME,
        GROUP_SPAWN
    }

    public record ResolvedTarget(String group, HomePosition position, TargetSource source) {
    }

    public record HomeSetResult(String group, HomePosition position, boolean replaced) {
    }

    private final HomeStore homeStore;
    private final SpawnLookup spawnLookup;
    private final Predicate<String> worldLoaded;

    public SpawnHomeService(HomeStore homeStore, SpawnLookup spawnLookup, Predicate<String> worldLoaded) {
        this.homeStore = Objects.requireNonNull(homeStore, "homeStore");
        this.spawnLookup = Objects.requireNonNull(spawnLookup, "spawnLookup");
        this.worldLoaded = Objects.requireNonNull(worldLoaded, "worldLoaded");
    }

    public Optional<ResolvedTarget> resolveSpawn(String currentWorldName) {
        String group = WorldGroups.groupOf(currentWorldName);
        return spawnLookup.findSpawn(group)
                .map(pos -> new ResolvedTarget(group, pos, TargetSource.GROUP_SPAWN));
    }

    public Optional<ResolvedTarget> resolveHome(UUID playerId, String currentWorldName) {
        String group = WorldGroups.groupOf(currentWorldName);
        Optional<HomePosition> home = homeStore.getHome(playerId, group)
                .filter(pos -> WorldGroups.groupOf(pos.world()).equals(group))
                .filter(pos -> worldLoaded.test(pos.world()));
        if (home.isPresent()) {
            return Optional.of(new ResolvedTarget(group, home.get(), TargetSource.HOME));
        }
        return resolveSpawn(currentWorldName);
    }

    public Optional<ResolvedTarget> resolveRespawn(UUID playerId, String deathWorldName) {
        return resolveHome(playerId, deathWorldName);
    }

    public HomeSetResult setHome(UUID playerId, String currentWorldName, HomePosition position) {
        String group = WorldGroups.groupOf(currentWorldName);
        boolean replaced = homeStore.setHome(playerId, group, position);
        return new HomeSetResult(group, position, replaced);
    }

    public boolean deleteHome(UUID playerId, String currentWorldName) {
        String group = WorldGroups.groupOf(currentWorldName);
        return homeStore.deleteHome(playerId, group);
    }

    public Optional<HomePosition> getHome(UUID playerId, String currentWorldName) {
        String group = WorldGroups.groupOf(currentWorldName);
        return homeStore.getHome(playerId, group);
    }
}
