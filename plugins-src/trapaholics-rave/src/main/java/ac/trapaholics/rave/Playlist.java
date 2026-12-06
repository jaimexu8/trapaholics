package ac.trapaholics.rave;

import java.util.List;

public record Playlist(List<Track> tracks, long gapMs) {
    public Playlist {
        if (tracks.isEmpty()) {
            throw new IllegalArgumentException("playlist is empty");
        }
        if (gapMs < 0) {
            throw new IllegalArgumentException("gap must not be negative");
        }
        tracks = List.copyOf(tracks);
    }

    public long cycleMs() {
        return tracks.stream().mapToLong(t -> t.durationMs() + gapMs).sum();
    }

    public long startOf(long cycle, int index) {
        long start = cycle * cycleMs();
        for (int i = 0; i < index; i++) {
            start += tracks.get(i).durationMs() + gapMs;
        }
        return start;
    }

    public int indexOf(String trackId) {
        for (int i = 0; i < tracks.size(); i++) {
            if (tracks.get(i).id().equals(trackId)) {
                return i;
            }
        }
        return -1;
    }

    public Position at(long offsetMs) {
        long cycleMs = cycleMs();
        long cycle = Math.floorDiv(offsetMs, cycleMs);
        long rest = Math.floorMod(offsetMs, cycleMs);
        for (int i = 0; i < tracks.size(); i++) {
            Track track = tracks.get(i);
            long slot = track.durationMs() + gapMs;
            if (rest < slot) {
                return new Position(track, i, cycle * tracks.size() + i, rest);
            }
            rest -= slot;
        }
        throw new IllegalStateException("offset outside cycle");
    }

    // play counts tracks played since the anchor, so a change means a new track started.
    public record Position(Track track, int index, long play, long positionMs) {
        public boolean inGap() {
            return positionMs >= track.durationMs();
        }
    }
}
