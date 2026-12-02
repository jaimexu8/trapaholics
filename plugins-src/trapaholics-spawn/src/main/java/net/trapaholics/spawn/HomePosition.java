package net.trapaholics.spawn;

import java.util.Locale;
import java.util.Objects;

public record HomePosition(
        String world,
        double x,
        double y,
        double z,
        float yaw,
        float pitch
) {
    public HomePosition {
        Objects.requireNonNull(world, "world");
    }

    public String format() {
        return String.format(Locale.ROOT, "%s(%.2f, %.2f, %.2f)", world, x, y, z);
    }
}
