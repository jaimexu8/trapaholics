package ac.trapaholics.rave;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class VenueTest {
    @TempDir
    Path dir;

    @Test
    void saveLoadRoundTripAndMissingFile() throws IOException {
        Path file = dir.resolve("venue.yml");
        Venue venue = new Venue("survival", 10.5, 64, -20.5, 90);
        venue.save(file.toFile());
        assertEquals(venue, Venue.load(file.toFile()).orElseThrow());
        Files.delete(file);
        assertTrue(Venue.load(file.toFile()).isEmpty());
    }
}
