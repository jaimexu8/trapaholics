package ac.trapaholics.rave;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class FixturesTest {
    @TempDir
    Path dir;

    private final List<String> errors = new ArrayList<>();

    private Fixtures load(String yaml) throws IOException {
        File file = dir.resolve("fixtures.yml").toFile();
        Files.writeString(file.toPath(), yaml);
        return Fixtures.load(file, errors);
    }

    @Test
    void readsModelledAndBareGroupsBeaconsAndProps() throws IOException {
        Fixtures fixtures = load("""
                groups:
                  lasers: {model: laser, points: [[-6, 3, 0], [6, 3, 0]]}
                  heads: {model: moving_head, points: [[0, 10.625, -1]]}
                  mortars: {points: [[10, 0, 0]]}
                  empty: {points: []}
                beacons:
                  beacons: [[-12, 0, -9]]
                props:
                  - {"model": "truss", "at": [-13, 1.5, -1], "axis": "y"}
                  - {"model": "speaker", "at": [11, 1.5, -2], "yaw": 180}
                """);
        assertEquals(List.of(), errors);
        assertEquals("laser", fixtures.groups().get("lasers").model());
        assertEquals(2, fixtures.points("lasers").size());
        assertArrayEquals(new double[] {0, 10.625, -1}, fixtures.points("heads").getFirst());
        assertNull(fixtures.groups().get("mortars").model());
        assertTrue(fixtures.groups().containsKey("empty"));
        assertArrayEquals(new int[] {-12, 0, -9}, fixtures.beaconGroup("beacons").getFirst());
        assertEquals(2, fixtures.props().size());
        assertEquals("y", fixtures.props().get(0).axis());
        assertEquals(180, fixtures.props().get(1).yaw());
        assertNull(fixtures.props().get(1).axis());
    }

    @Test
    void reportsBadEntriesAndKeepsTheRest() throws IOException {
        Fixtures fixtures = load("""
                groups:
                  lasers: {model: laser, points: [[1, 2], [0, 3, 0]]}
                props:
                  - {"model": "truss"}
                  - {"model": "truss", "at": [0, 1, 0]}
                """);
        assertEquals(1, fixtures.points("lasers").size());
        assertEquals(1, fixtures.props().size());
        assertEquals(2, errors.size());
    }

    @Test
    void missingFileMeansNoFixtures() {
        Fixtures fixtures = Fixtures.load(dir.resolve("nope.yml").toFile(), errors);
        assertTrue(fixtures.groups().isEmpty());
        assertEquals(1, errors.size());
    }
}
