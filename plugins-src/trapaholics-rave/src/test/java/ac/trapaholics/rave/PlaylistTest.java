package ac.trapaholics.rave;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class PlaylistTest {
    static final Track A = new Track("a", "A", "", 10_000);
    static final Track B = new Track("b", "B", "Artist", 20_000);
    static final Playlist PLAYLIST = new Playlist(List.of(A, B), 2_000);

    @Test
    void cycleCoversEveryTrackAndGap() {
        assertEquals(34_000, PLAYLIST.cycleMs());
    }

    @Test
    void mapsOffsetsToTrackAndPosition() {
        assertPosition(PLAYLIST.at(0), "a", 0, 0);
        assertPosition(PLAYLIST.at(9_999), "a", 0, 9_999);
        assertPosition(PLAYLIST.at(12_000), "b", 1, 0);
        assertPosition(PLAYLIST.at(33_999), "b", 1, 21_999);
    }

    @Test
    void gapBelongsToThePrecedingTrack() {
        Playlist.Position gap = PLAYLIST.at(11_000);
        assertEquals("a", gap.track().id());
        assertTrue(gap.inGap());
        assertFalse(PLAYLIST.at(9_000).inGap());
    }

    @Test
    void loopsForeverAndCountsPlays() {
        Playlist.Position second = PLAYLIST.at(34_000 + 12_500);
        assertPosition(second, "b", 1, 500);
        assertEquals(3, second.play());
        assertEquals(0, PLAYLIST.at(0).play());
        assertEquals(1, PLAYLIST.at(12_000).play());
    }

    @Test
    void negativeOffsetsWrapIntoThePreviousCycle() {
        assertPosition(PLAYLIST.at(-1), "b", 1, 21_999);
    }

    @Test
    void startOfMatchesAt() {
        assertEquals(46_000, PLAYLIST.startOf(1, 1));
        assertEquals(68_000, PLAYLIST.startOf(1, 2));
        assertPosition(PLAYLIST.at(PLAYLIST.startOf(5, 1)), "b", 1, 0);
    }

    @Test
    void trackSoundNamesMatchThePackGenerator() {
        assertEquals("rave.b.full", B.fullSound());
        assertEquals("rave.b.seg.007", B.segmentSound(7));
        assertEquals(2, A.segmentCount(8_000));
        assertEquals(3, B.segmentCount(8_000));
        assertEquals("Artist - B", B.label());
        assertEquals("A", A.label());
    }

    private static void assertPosition(Playlist.Position position, String id, int index, long ms) {
        assertEquals(id, position.track().id());
        assertEquals(index, position.index());
        assertEquals(ms, position.positionMs());
    }
}
