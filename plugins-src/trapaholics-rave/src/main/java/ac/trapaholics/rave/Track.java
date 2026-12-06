package ac.trapaholics.rave;

public record Track(String id, String title, String artist, long durationMs) {
    public Track {
        if (durationMs <= 0) {
            throw new IllegalArgumentException("track " + id + " has no duration");
        }
    }

    public String label() {
        return artist.isEmpty() ? title : artist + " - " + title;
    }

    public int segmentCount(long segmentMs) {
        return (int) ((durationMs + segmentMs - 1) / segmentMs);
    }

    public String fullSound() {
        return "rave." + id + ".full";
    }

    public String segmentSound(int index) {
        return "rave.%s.seg.%03d".formatted(id, index);
    }
}
