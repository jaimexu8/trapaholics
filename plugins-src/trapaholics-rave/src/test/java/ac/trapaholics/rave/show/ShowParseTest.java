package ac.trapaholics.rave.show;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class ShowParseTest {
    private final List<String> errors = new ArrayList<>();

    private Show parse(Map<?, ?>... cues) {
        return Show.parse(List.of(cues), errors);
    }

    @Test
    void parsesEveryEffectAndSortsByTime() {
        Show show = parse(
                Map.of("t", 4.5, "effect", "firework", "fixtures", "mortars", "shape", "star",
                        "colors", List.of("magenta", "#00ff00"), "fade", "white", "height", 25, "trail", true),
                Map.of("t", 0, "effect", "laser", "fixtures", "lasers", "color", "Cyan", "motion", "sweep",
                        "yaw", List.of(-40, 40), "pitch", -30, "period", 4, "phase", 0.25, "duration", 16),
                Map.of("t", 8, "effect", "beacon", "fixtures", "beacons", "color", "off"),
                Map.of("t", 2, "effect", "particles", "fixtures", "stage", "type", "dust", "color", "red", "count", 30));
        assertEquals(List.of(), errors);
        assertEquals(List.of(0L, 2000L, 4500L, 8000L), show.cues().stream().map(Cue::atMs).toList());

        Cue.Laser laser = assertInstanceOf(Cue.Laser.class, show.cues().get(0));
        assertEquals("cyan", laser.color());
        assertEquals(Cue.Motion.SWEEP, laser.motion());
        assertEquals(-40, laser.yawFrom());
        assertEquals(40, laser.yawTo());
        assertEquals(4000, laser.periodMs());
        assertEquals(16000, laser.endMs());
        assertTrue(laser.isState());

        Cue.Firework firework = assertInstanceOf(Cue.Firework.class, show.cues().get(2));
        assertEquals(Cue.Shape.STAR, firework.shape());
        assertEquals(List.of(Colors.rgbOfDye("magenta"), 0x00FF00), firework.colors());
        assertEquals(List.of(Colors.rgbOfDye("white")), firework.fade());
        assertFalse(firework.isState());

        Cue.Particles particles = assertInstanceOf(Cue.Particles.class, show.cues().get(1));
        assertEquals(Colors.rgbOfDye("red"), particles.color());
        assertEquals(30, particles.count());
    }

    @Test
    void defaultsAreSensible() {
        Show show = parse(Map.of("t", 1, "effect", "laser", "fixtures", "lasers", "color", "red"));
        Cue.Laser laser = (Cue.Laser) show.cues().getFirst();
        assertEquals(Cue.Motion.AIM, laser.motion());
        assertEquals(Cue.Laser.FOREVER, laser.endMs());
        assertEquals(-45, laser.pitch());
        assertFalse(laser.glow());
    }

    @Test
    void reportsEveryBadCueAndKeepsTheGoodOnes() {
        Show show = parse(
                Map.of("effect", "laser", "fixtures", "lasers", "color", "red"),
                Map.of("t", 1, "effect", "laser", "fixtures", "lasers", "color", "chartreuse"),
                Map.of("t", 1, "effect", "laser", "fixtures", "lasers", "color", "red", "motion", "sweep",
                        "yaw", List.of(-100, 100), "period", 2),
                Map.of("t", 1, "effect", "laser", "fixtures", "lasers", "color", "red", "motion", "sweep",
                        "yaw", List.of(0, 10), "period", 0.1),
                Map.of("t", 1, "effect", "smoke", "fixtures", "x"),
                Map.of("t", -1, "effect", "beacon", "fixtures", "b", "color", "red"),
                Map.of("t", 1, "effect", "firework", "fixtures", "m", "colors", List.of()),
                Map.of("t", 3, "effect", "beacon", "fixtures", "b", "color", "red"));
        assertEquals(1, show.cues().size());
        assertEquals(7, errors.size());
        assertEquals("cue 1: missing t", errors.get(0));
        assertTrue(errors.get(2).contains("less than 180"));
        assertTrue(errors.get(4).contains("unknown effect smoke"));
    }
}
