package ac.trapaholics.spawn;

public record BlockPos(int x, int y, int z) {
    public String format(String world) {
        return world + "(" + x + ", " + y + ", " + z + ")";
    }
}
