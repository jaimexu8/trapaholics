package ac.trapaholics.predator;

import org.bukkit.util.Vector;

public final class ViewMath {
    private ViewMath() {
    }

    public static boolean isLookingAt(Vector eye, Vector direction, Vector point, double maxDegrees) {
        Vector toPoint = point.clone().subtract(eye);
        if (toPoint.lengthSquared() < 1.0E-6 || direction.lengthSquared() < 1.0E-6) {
            return true;
        }
        return Math.toDegrees(direction.angle(toPoint)) <= maxDegrees;
    }

    public static Vector horizontalOffset(float yawDegrees, double bearingDegrees, double distance) {
        double radians = Math.toRadians(yawDegrees + bearingDegrees);
        return new Vector(-Math.sin(radians) * distance, 0, Math.cos(radians) * distance);
    }
}
