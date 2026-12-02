package net.trapaholics.spawn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Path;
import java.util.HashSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class SpawnHomeServiceTest {
    private static final Logger LOG = Logger.getLogger("SpawnHomeServiceTest");
    private static final HomePosition SURVIVAL_SPAWN = new HomePosition("survival", 118.5, 74.0, 376.5, 0, 0);
    private static final HomePosition CREATIVE_SPAWN = new HomePosition("creative", 0.5, 80.0, 0.5, 0, 0);

    private static SpawnHomeService newService(Path tmp, Set<String> loadedWorlds) {
        Map<String, HomePosition> spawns = Map.of(
                "survival", SURVIVAL_SPAWN,
                "creative", CREATIVE_SPAWN
        );
        HomeStore store = new HomeStore(tmp, LOG);
        return new SpawnHomeService(
                store,
                world -> Optional.ofNullable(spawns.get(world)),
                loadedWorlds::contains
        );
    }

    private static Set<String> allSixWorlds() {
        return new HashSet<>(Set.of(
                "survival", "survival_nether", "survival_the_end",
                "creative", "creative_nether", "creative_the_end"
        ));
    }

    @Test
    void spawnResolvesOverworldSpawnForAllSixWorlds(@TempDir Path tmp) {
        SpawnHomeService service = newService(tmp, allSixWorlds());

        for (String world : Set.of("survival", "survival_nether", "survival_the_end")) {
            SpawnHomeService.ResolvedTarget target = service.resolveSpawn(world).orElseThrow();
            assertEquals("survival", target.group());
            assertEquals(SURVIVAL_SPAWN, target.position());
            assertEquals(SpawnHomeService.TargetSource.GROUP_SPAWN, target.source());
        }

        for (String world : Set.of("creative", "creative_nether", "creative_the_end")) {
            SpawnHomeService.ResolvedTarget target = service.resolveSpawn(world).orElseThrow();
            assertEquals("creative", target.group());
            assertEquals(CREATIVE_SPAWN, target.position());
            assertEquals(SpawnHomeService.TargetSource.GROUP_SPAWN, target.source());
        }
    }

    @Test
    void homeAndRespawnFallbackToGroupOverworldSpawnWhenNoHomeSet(@TempDir Path tmp) {
        SpawnHomeService service = newService(tmp, allSixWorlds());
        UUID player = UUID.randomUUID();

        for (String world : Set.of("survival", "survival_nether", "survival_the_end")) {
            assertEquals(SURVIVAL_SPAWN, service.resolveHome(player, world).orElseThrow().position());
            assertEquals(SURVIVAL_SPAWN, service.resolveRespawn(player, world).orElseThrow().position());
        }

        for (String world : Set.of("creative", "creative_nether", "creative_the_end")) {
            assertEquals(CREATIVE_SPAWN, service.resolveHome(player, world).orElseThrow().position());
            assertEquals(CREATIVE_SPAWN, service.resolveRespawn(player, world).orElseThrow().position());
        }
    }

    @Test
    void survivalAndCreativeHomesAreIndependentAndNeverCrossGroups(@TempDir Path tmp) {
        SpawnHomeService service = newService(tmp, allSixWorlds());
        UUID player = UUID.randomUUID();
        HomePosition survHome = new HomePosition("survival", 250.5, 65.0, -100.5, 0, 0);
        HomePosition creaHome = new HomePosition("creative", -50.5, 90.0, 75.5, 90, 0);

        assertFalse(service.setHome(player, "survival", survHome).replaced());

        // Survival dims resolve survival home; creative dims still fall back to creative spawn.
        for (String world : Set.of("survival", "survival_nether", "survival_the_end")) {
            SpawnHomeService.ResolvedTarget target = service.resolveRespawn(player, world).orElseThrow();
            assertEquals(survHome, target.position());
            assertEquals(SpawnHomeService.TargetSource.HOME, target.source());
        }
        for (String world : Set.of("creative", "creative_nether", "creative_the_end")) {
            SpawnHomeService.ResolvedTarget target = service.resolveRespawn(player, world).orElseThrow();
            assertEquals(CREATIVE_SPAWN, target.position());
            assertEquals(SpawnHomeService.TargetSource.GROUP_SPAWN, target.source());
        }

        // Setting creative home leaves survival home intact.
        assertFalse(service.setHome(player, "creative", creaHome).replaced());
        assertEquals(survHome, service.resolveHome(player, "survival_nether").orElseThrow().position());
        assertEquals(creaHome, service.resolveHome(player, "creative_the_end").orElseThrow().position());
        assertEquals(creaHome, service.resolveRespawn(player, "creative_nether").orElseThrow().position());
    }

    @Test
    void replacingHomeOverwritesSingleHomeForThatGroup(@TempDir Path tmp) {
        SpawnHomeService service = newService(tmp, allSixWorlds());
        UUID player = UUID.randomUUID();
        HomePosition first = new HomePosition("survival", 10, 64, 10, 0, 0);
        HomePosition second = new HomePosition("survival", 99, 70, -40, 0, 0);

        assertFalse(service.setHome(player, "survival", first).replaced());
        assertTrue(service.setHome(player, "survival", second).replaced());

        assertEquals(second, service.resolveHome(player, "survival").orElseThrow().position());
        assertEquals(second, service.resolveRespawn(player, "survival_nether").orElseThrow().position());
    }

    @Test
    void unloadedHomeWorldFallsBackToGroupSpawn(@TempDir Path tmp) {
        Set<String> loaded = allSixWorlds();
        SpawnHomeService service = newService(tmp, loaded);
        UUID player = UUID.randomUUID();
        service.setHome(player, "survival_nether", new HomePosition("survival_nether", 12, 64, 12, 0, 0));

        loaded.remove("survival_nether");
        SpawnHomeService.ResolvedTarget resolved = service.resolveRespawn(player, "survival").orElseThrow();
        assertEquals(SURVIVAL_SPAWN, resolved.position());
        assertEquals(SpawnHomeService.TargetSource.GROUP_SPAWN, resolved.source());
    }
}
