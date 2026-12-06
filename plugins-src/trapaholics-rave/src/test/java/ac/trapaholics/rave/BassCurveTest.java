package ac.trapaholics.rave;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class BassCurveTest {
    @TempDir
    Path dir;

    @Test
    void interpolatesBetweenSamples() {
        BassCurve curve = new BassCurve(10, new float[] {0f, 1f, 0.5f});
        assertEquals(0f, curve.at(0), 1e-4);
        assertEquals(0.5f, curve.at(50), 1e-4);
        assertEquals(1f, curve.at(100), 1e-4);
        assertEquals(0.75f, curve.at(150), 1e-4);
        assertEquals(0.5f, curve.at(200), 1e-4);
        assertEquals(0.5f, curve.at(10_000), 1e-4);
        assertEquals(0f, curve.at(-1), 1e-4);
    }

    @Test
    void loadsYamlAndRejectsEmpty() throws IOException {
        Path file = dir.resolve("outside.yml");
        Files.writeString(file, """
                rate: 10
                values: [0.0, 0.5, 1.0]
                """);
        Optional<BassCurve> loaded = BassCurve.load(file.toFile());
        assertTrue(loaded.isPresent());
        assertEquals(0.5f, loaded.get().at(100), 1e-4);
        assertTrue(BassCurve.load(dir.resolve("missing.yml").toFile()).isEmpty());
    }
}
