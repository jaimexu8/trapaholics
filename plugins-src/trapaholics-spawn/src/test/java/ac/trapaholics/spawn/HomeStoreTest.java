package ac.trapaholics.spawn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Logger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HomeStoreTest {
    private static final Logger LOG = Logger.getLogger("HomeStoreTest");

    private static Home home(String world, double x, double y, double z) {
        return Home.at(new HomePosition(world, x, y, z, 0f, 0f));
    }

    @Test
    void persistsAndReloadsIndependentGroupHomes(@TempDir Path tmp) {
        UUID player = UUID.randomUUID();
        Home survivalHome = Home.at(new HomePosition("survival", 100.5, 64.0, -25.5, 90.0f, 15.0f));
        Home creativeHome = Home.atBed(new HomePosition("creative", -10.5, 72.6, 44.5, 180.0f, -5.0f),
                new BlockPos(-11, 72, 44));

        HomeStore store = new HomeStore(tmp, LOG);
        assertEquals(new HomeStore.WriteResult(true, false), store.setHome(player, "survival", survivalHome));
        assertEquals(new HomeStore.WriteResult(true, false), store.setHome(player, "creative", creativeHome));

        HomeStore reloaded = new HomeStore(tmp, LOG);
        assertEquals(Optional.of(survivalHome), reloaded.getHome(player, "survival"));
        assertEquals(Optional.of(creativeHome), reloaded.getHome(player, "creative"));
        assertEquals(2, reloaded.getAllHomes(player).size());
    }

    @Test
    void settingHomeAgainReplacesExistingGroupHome(@TempDir Path tmp) {
        UUID player = UUID.randomUUID();
        Home first = home("survival", 10.0, 64.0, 20.0);
        Home second = home("survival", 500.5, 70.0, -300.5);

        HomeStore store = new HomeStore(tmp, LOG);
        assertFalse(store.setHome(player, "survival", first).existed());
        assertTrue(store.setHome(player, "survival", second).existed());

        store.evict(player);
        assertEquals(Optional.of(second), store.getHome(player, "survival"));
        assertEquals(1, store.getAllHomes(player).size());
    }

    @Test
    void deletingHomeRemovesOnlyTargetGroupAndCleansEmptyFile(@TempDir Path tmp) {
        UUID player = UUID.randomUUID();
        HomeStore store = new HomeStore(tmp, LOG);
        store.setHome(player, "survival", home("survival", 1, 64, 2));
        store.setHome(player, "creative", home("creative", 3, 64, 4));

        assertEquals(new HomeStore.WriteResult(true, true), store.deleteHome(player, "survival"));
        assertEquals(new HomeStore.WriteResult(true, false), store.deleteHome(player, "survival"));
        assertTrue(store.getHome(player, "survival").isEmpty());
        assertTrue(store.getHome(player, "creative").isPresent());

        assertTrue(store.deleteHome(player, "creative").existed());
        assertFalse(Files.exists(tmp.resolve(player + ".yml")));
    }

    @Test
    void failedSaveLeavesCachedHomeUnchanged(@TempDir Path tmp) throws IOException {
        UUID player = UUID.randomUUID();
        Path homesDir = tmp.resolve("homes");
        Home original = home("survival", 1, 64, 1);
        HomeStore store = new HomeStore(homesDir, LOG);
        assertTrue(store.setHome(player, "survival", original).saved());

        Files.delete(homesDir.resolve(player + ".yml"));
        Files.delete(homesDir);
        Files.writeString(homesDir, "not a directory");

        HomeStore.WriteResult result = store.setHome(player, "survival", home("survival", 9, 64, 9));
        assertFalse(result.saved());
        assertEquals(Optional.of(original), store.getHome(player, "survival"));

        assertFalse(store.deleteHome(player, "survival").saved());
        assertEquals(Optional.of(original), store.getHome(player, "survival"));
    }

    @Test
    void corruptFileIsNeverOverwritten(@TempDir Path tmp) throws IOException {
        UUID player = UUID.randomUUID();
        Path file = tmp.resolve(player + ".yml");
        String corrupt = "homes:\n  survival: [unclosed\n";
        Files.writeString(file, corrupt);

        HomeStore store = new HomeStore(tmp, LOG);
        assertTrue(store.getHome(player, "survival").isEmpty());
        assertFalse(store.setHome(player, "survival", home("survival", 1, 64, 1)).saved());
        assertFalse(store.deleteHome(player, "survival").saved());
        assertEquals(corrupt, Files.readString(file));
    }

    @Test
    void homeWithoutWorldMarksFileUnreadable(@TempDir Path tmp) throws IOException {
        UUID player = UUID.randomUUID();
        Path file = tmp.resolve(player + ".yml");
        String content = "homes:\n  survival:\n    x: 1.0\n";
        Files.writeString(file, content);

        HomeStore store = new HomeStore(tmp, LOG);
        assertTrue(store.getHome(player, "survival").isEmpty());
        assertFalse(store.setHome(player, "creative", home("creative", 1, 64, 1)).saved());
        assertEquals(content, Files.readString(file));
    }

    @Test
    void groupNamesContainingDotsRoundTrip(@TempDir Path tmp) {
        UUID player = UUID.randomUUID();
        Home dotted = home("my.world", 5, 70, 5);
        HomeStore store = new HomeStore(tmp, LOG);
        assertTrue(store.setHome(player, "my.world", dotted).saved());
        assertTrue(store.setHome(player, "my", home("my", 1, 64, 1)).saved());

        HomeStore reloaded = new HomeStore(tmp, LOG);
        assertEquals(Optional.of(dotted), reloaded.getHome(player, "my.world"));
        assertEquals(2, reloaded.getAllHomes(player).size());
    }

    @Test
    void malformedHomesAreUnreadableAndNeverOverwritten(@TempDir Path tmp) throws IOException {
        String[] bad = {
                "homes: oops\n",
                "homes:\n  survival: 3\n",
                "homes:\n  survival:\n    world: survival\n    y: 64.0\n    z: 1.0\n",
                "homes:\n  survival:\n    world: survival\n    x: .nan\n    y: 64.0\n    z: 1.0\n",
                "homes:\n  survival:\n    world: survival\n    x: abc\n    y: 64.0\n    z: 1.0\n",
                "homes:\n  survival:\n    world: survival\n    x: 1.0\n    y: 64.0\n    z: 1.0\n    bed: 5\n",
                "homes:\n  survival:\n    world: survival\n    x: 1.0\n    y: 64.0\n    z: 1.0\n    bed:\n      x: 1\n",
        };
        for (String content : bad) {
            UUID player = UUID.randomUUID();
            Path file = tmp.resolve(player + ".yml");
            Files.writeString(file, content);
            HomeStore store = new HomeStore(tmp, LOG);
            assertTrue(store.getHome(player, "survival").isEmpty(), content);
            assertFalse(store.setHome(player, "creative", home("creative", 1, 64, 1)).saved(), content);
            assertEquals(content, Files.readString(file));
        }
    }

    @Test
    void missingAnglesDefaultToZero(@TempDir Path tmp) throws IOException {
        UUID player = UUID.randomUUID();
        Files.writeString(tmp.resolve(player + ".yml"),
                "homes:\n  survival:\n    world: survival\n    x: 1\n    y: 64.5\n    z: -2.25\n");
        assertEquals(Optional.of(home("survival", 1, 64.5, -2.25)), new HomeStore(tmp, LOG).getHome(player, "survival"));
    }
}
