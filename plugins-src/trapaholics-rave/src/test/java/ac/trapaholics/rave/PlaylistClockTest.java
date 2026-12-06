package ac.trapaholics.rave;

import static ac.trapaholics.rave.PlaylistTest.PLAYLIST;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class PlaylistClockTest {
    private static final long T0 = 1_000_000;

    @Test
    void advancesWithWallClock() {
        PlaylistClock clock = PlaylistClock.startingAt(T0);
        assertEquals(0, clock.offset(T0));
        assertEquals("b", clock.position(PLAYLIST, T0 + 13_000).track().id());
    }

    @Test
    void pauseFreezesAndResumeContinuesFromThere() {
        PlaylistClock clock = PlaylistClock.startingAt(T0);
        clock.pause(T0 + 5_000);
        assertTrue(clock.paused());
        assertEquals(5_000, clock.offset(T0 + 60_000));
        clock.resume(T0 + 60_000);
        assertEquals(6_000, clock.offset(T0 + 61_000));
    }

    @Test
    void jumpStaysInTheCurrentCycle() {
        PlaylistClock clock = PlaylistClock.startingAt(T0);
        long now = T0 + 34_000 + 1_000;
        clock.jump(PLAYLIST, 1, 4_000, now);
        Playlist.Position position = clock.position(PLAYLIST, now);
        assertEquals("b", position.track().id());
        assertEquals(4_000, position.positionMs());
        assertEquals(3, position.play());
    }

    @Test
    void skipStartsTheNextTrackAndWrapsToTheFirst() {
        PlaylistClock clock = PlaylistClock.startingAt(T0);
        clock.skip(PLAYLIST, T0 + 3_000);
        Playlist.Position b = clock.position(PLAYLIST, T0 + 3_000);
        assertEquals("b", b.track().id());
        assertEquals(0, b.positionMs());

        clock.skip(PLAYLIST, T0 + 3_000);
        Playlist.Position a = clock.position(PLAYLIST, T0 + 3_000);
        assertEquals("a", a.track().id());
        assertEquals(0, a.positionMs());
        assertEquals(2, a.play());
    }

    @Test
    void jumpWhilePausedMovesThePausedPosition() {
        PlaylistClock clock = PlaylistClock.startingAt(T0);
        clock.pause(T0);
        clock.jump(PLAYLIST, 1, 1_000, T0 + 99_000);
        assertEquals(13_000, clock.offset(T0 + 500_000));
    }

    @Test
    void controlsChangeTheGeneration() {
        PlaylistClock clock = PlaylistClock.startingAt(T0);
        int start = clock.generation();
        clock.pause(T0);
        int paused = clock.generation();
        assertNotEquals(start, paused);
        clock.pause(T0);
        assertEquals(paused, clock.generation());
        clock.resume(T0);
        clock.skip(PLAYLIST, T0);
        clock.jump(PLAYLIST, 0, 0, T0);
        assertEquals(paused + 3, clock.generation());
    }

    @Test
    void stateRoundTrips() {
        PlaylistClock clock = PlaylistClock.startingAt(T0);
        clock.pause(T0 + 7_000);
        PlaylistClock restored = new PlaylistClock(clock.state());
        assertTrue(restored.paused());
        assertEquals(7_000, restored.offset(T0 + 999_999));
        restored.resume(T0 + 10_000);
        assertEquals(17_000, new PlaylistClock(restored.state()).offset(T0 + 20_000));
    }
}
