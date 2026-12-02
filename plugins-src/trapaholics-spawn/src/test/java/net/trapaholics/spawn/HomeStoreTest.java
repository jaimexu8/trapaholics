package net.trapaholics.spawn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HomeStoreTest {
    private static final Logger LOG = Logger.getLogger("HomeStoreTest");

    @Test
    void persistsAndReloadsIndependentGroupHomes(@TempDir Path tmp) {
        UUID player = UUID.randomUUID();
        HomePosition survivalHome = new HomePosition("survival", 100.5, 64.0, -25.5, 90.0f, 15.0f);
        HomePosition creativeHome = new HomePosition("creative", -10.25, 72.0, 44.75, 180.0f, -5.0f);

        HomeStore store = new HomeStore(tmp, LOG);
        assertFalse(store.setHome(player, "survival", survivalHome));
        assertFalse(store.setHome(player, "creative", creativeHome));

        HomeStore reloaded = new HomeStore(tmp, LOG);
        assertEquals(Optional.of(survivalHome), reloaded.getHome(player, "survival"));
        assertEquals(Optional.of(creativeHome), reloaded.getHome(player, "creative"));
        assertEquals(2, reloaded.getAllHomes(player).size());
    }

    @Test
    void settingHomeAgainReplacesExistingGroupHome(@TempDir Path tmp) {
        UUID player = UUID.randomUUID();
        HomePosition first = new HomePosition("survival", 10.0, 64.0, 20.0, 0.0f, 0.0f);
        HomePosition second = new HomePosition("survival", 500.5, 70.0, -300.5, 45.0f, 10.0f);

        HomeStore store = new HomeStore(tmp, LOG);
        assertFalse(store.setHome(player, "survival", first));
        assertTrue(store.setHome(player, "survival", second));

        store.evict(player);
        assertEquals(Optional.of(second), store.getHome(player, "survival"));
        assertEquals(1, store.getAllHomes(player).size());
    }

    @Test
    void deletingHomeRemovesOnlyTargetGroupAndCleansEmptyFile(@TempDir Path tmp) {
        UUID player = UUID.randomUUID();
        HomeStore store = new HomeStore(tmp, LOG);
        store.setHome(player, "survival", new HomePosition("survival", 1, 64, 2, 0, 0));
        store.setHome(player, "creative", new HomePosition("creative", 3, 64, 4, 0, 0));

        assertTrue(store.deleteHome(player, "survival"));
        assertFalse(store.deleteHome(player, "survival"));
        assertTrue(store.getHome(player, "survival").isEmpty());
        assertTrue(store.getHome(player, "creative").isPresent());

        assertTrue(store.deleteHome(player, "creative"));
        assertFalse(Files.exists(tmp.resolve(player + ".yml")));
    }
}
