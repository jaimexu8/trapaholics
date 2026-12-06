package ac.trapaholics.rave.show;

import java.util.List;

public sealed interface Cue {
    long atMs();

    String fixtures();

    // State cues set something that lasts and are replayed when a viewer arrives mid-track;
    // the others are one-off moments that are skipped if missed.
    default boolean isState() {
        return false;
    }

    enum Motion { AIM, SWEEP }

    record Laser(long atMs, String fixtures, String color, Motion motion, double yawFrom, double yawTo,
                 double pitch, double spread, long periodMs, double phase, long durationMs, double length,
                 double width, boolean glow) implements Cue {
        public static final long FOREVER = Long.MAX_VALUE;

        public boolean off() {
            return color.equals("off");
        }

        public long endMs() {
            return durationMs == FOREVER ? FOREVER : atMs + durationMs;
        }

        @Override
        public boolean isState() {
            return true;
        }
    }

    record Beacon(long atMs, String fixtures, String color) implements Cue {
        @Override
        public boolean isState() {
            return true;
        }
    }

    enum Shape { BALL, BALL_LARGE, STAR, BURST, CREEPER }

    record Firework(long atMs, String fixtures, Shape shape, List<Integer> colors, List<Integer> fade,
                    double height, boolean trail, boolean flicker) implements Cue {
    }

    record Particles(long atMs, String fixtures, String type, int count, double spread, double speed,
                     Integer color, float size) implements Cue {
    }
}
