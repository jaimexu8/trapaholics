package ac.trapaholics.rave;

public final class PlaylistClock {
    private long anchorMs;
    private long pausedOffsetMs;
    private boolean paused;
    private int generation;

    public PlaylistClock(State state) {
        this.anchorMs = state.anchorMs();
        this.paused = state.paused();
        this.pausedOffsetMs = state.pausedOffsetMs();
    }

    public static PlaylistClock startingAt(long nowMs) {
        return new PlaylistClock(new State(nowMs, false, 0));
    }

    public long offset(long nowMs) {
        return paused ? pausedOffsetMs : nowMs - anchorMs;
    }

    public Playlist.Position position(Playlist playlist, long nowMs) {
        return playlist.at(offset(nowMs));
    }

    public boolean paused() {
        return paused;
    }

    // Bumped whenever the position jumps instead of advancing, so playback must restart.
    public int generation() {
        return generation;
    }

    public void pause(long nowMs) {
        if (!paused) {
            pausedOffsetMs = offset(nowMs);
            paused = true;
            generation++;
        }
    }

    public void resume(long nowMs) {
        if (paused) {
            anchorMs = nowMs - pausedOffsetMs;
            paused = false;
            generation++;
        }
    }

    public void jump(Playlist playlist, int index, long positionMs, long nowMs) {
        moveTo(playlist.startOf(currentCycle(playlist, nowMs), index) + positionMs, nowMs);
    }

    public void skip(Playlist playlist, long nowMs) {
        int next = position(playlist, nowMs).index() + 1;
        moveTo(playlist.startOf(currentCycle(playlist, nowMs), next), nowMs);
    }

    public State state() {
        return new State(anchorMs, paused, pausedOffsetMs);
    }

    private long currentCycle(Playlist playlist, long nowMs) {
        return Math.floorDiv(offset(nowMs), playlist.cycleMs());
    }

    private void moveTo(long offsetMs, long nowMs) {
        if (paused) {
            pausedOffsetMs = offsetMs;
        } else {
            anchorMs = nowMs - offsetMs;
        }
        generation++;
    }

    public record State(long anchorMs, boolean paused, long pausedOffsetMs) {
    }
}
