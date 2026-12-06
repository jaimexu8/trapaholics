package ac.trapaholics.rave;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

// Sounds can only start from their beginning, so a listener who arrives mid-track gets
// fixed-length segments from the next boundary and the full track from the next track on.
public final class AudioDirector {
    static final long FULL_START_TOLERANCE_MS = 250;
    private static final long TICK_MS = 50;

    public interface Sink {
        void play(UUID player, String sound);

        void stop(UUID player, List<String> sounds);
    }

    private final Sink sink;
    private final PlaylistClock clock;
    private final Playlist playlist;
    private final long segmentMs;
    private final long segmentTicks;
    private final Map<UUID, Listener> listeners = new HashMap<>();
    private long lastPlay = -1;
    private int lastGeneration;

    public AudioDirector(Sink sink, PlaylistClock clock, Playlist playlist, long segmentMs) {
        if (segmentMs <= 0 || segmentMs % TICK_MS != 0) {
            throw new IllegalArgumentException("segment length must be a positive multiple of " + TICK_MS + " ms");
        }
        this.sink = sink;
        this.clock = clock;
        this.playlist = playlist;
        this.segmentMs = segmentMs;
        this.segmentTicks = segmentMs / TICK_MS;
    }

    public boolean isListening(UUID player) {
        return listeners.containsKey(player);
    }

    public int listenerCount() {
        return listeners.size();
    }

    public void join(UUID player, long nowMs, long tick) {
        Playlist.Position position = clock.position(playlist, nowMs);
        if (listeners.isEmpty()) {
            lastPlay = position.play();
            lastGeneration = clock.generation();
        }
        Listener listener = new Listener();
        listeners.put(player, listener);
        start(player, listener, position, tick);
        advance(player, listener, tick);
    }

    public void leave(UUID player) {
        Listener listener = listeners.remove(player);
        if (listener != null) {
            stop(player, listener);
        }
    }

    public void forget(UUID player) {
        listeners.remove(player);
    }

    public void stopAll() {
        listeners.forEach(this::stop);
        listeners.clear();
    }

    public void tick(long nowMs, long tick) {
        if (listeners.isEmpty()) {
            return;
        }
        Playlist.Position position = clock.position(playlist, nowMs);
        if (position.play() != lastPlay || clock.generation() != lastGeneration) {
            lastPlay = position.play();
            lastGeneration = clock.generation();
            listeners.forEach((player, listener) -> {
                stop(player, listener);
                start(player, listener, position, tick);
            });
        }
        listeners.forEach((player, listener) -> advance(player, listener, tick));
    }

    private void start(UUID player, Listener listener, Playlist.Position position, long tick) {
        listener.track = null;
        if (clock.paused() || position.inGap()) {
            return;
        }
        Track track = position.track();
        long at = position.positionMs();
        if (at <= FULL_START_TOLERANCE_MS) {
            listener.track = track;
            listener.full = true;
            sink.play(player, track.fullSound());
            return;
        }
        int first = (int) ((at + segmentMs - 1) / segmentMs);
        if (first >= track.segmentCount(segmentMs)) {
            return;
        }
        listener.track = track;
        listener.full = false;
        listener.firstSegment = first;
        listener.nextSegment = first;
        listener.nextTick = tick + Math.round((first * segmentMs - at) / (double) TICK_MS);
    }

    private void advance(UUID player, Listener listener, long tick) {
        if (listener.track == null || listener.full || tick < listener.nextTick
                || listener.nextSegment >= listener.track.segmentCount(segmentMs)) {
            return;
        }
        sink.play(player, listener.track.segmentSound(listener.nextSegment));
        listener.nextSegment++;
        listener.nextTick += segmentTicks;
    }

    private void stop(UUID player, Listener listener) {
        Track track = listener.track;
        if (track == null) {
            return;
        }
        if (listener.full) {
            sink.stop(player, List.of(track.fullSound()));
        } else if (listener.nextSegment > listener.firstSegment) {
            sink.stop(player, List.of(track.segmentSound(listener.nextSegment - 1)));
        }
    }

    private static final class Listener {
        Track track;
        boolean full;
        int firstSegment;
        int nextSegment;
        long nextTick;
    }
}
