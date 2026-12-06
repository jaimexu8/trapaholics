package ac.trapaholics.rave.show;

// The venue's coordinate system: x to the right, y up, z forward, where forward is the way the
// admin faced when running /rave setvenue (Minecraft yaw: 0 is south, 90 is west).
public record Frame(double x, double y, double z, double yaw) {
    public double[] toWorld(double right, double up, double forward) {
        double rad = Math.toRadians(yaw);
        double sin = Math.sin(rad);
        double cos = Math.cos(rad);
        return new double[] {
            x - forward * sin - right * cos,
            y + up,
            z + forward * cos - right * sin,
        };
    }

    public double worldYaw(double localYaw) {
        return yaw + localYaw;
    }
}
