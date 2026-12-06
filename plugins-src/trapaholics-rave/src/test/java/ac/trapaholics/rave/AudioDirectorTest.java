package ac.trapaholics.rave;

import static ac.trapaholics.rave.PlaylistTest.PLAYLIST;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class AudioDirectorTest {
    private static final long T0 = 1_000_000;
    private static final long SEGMENT_MS = 8_000;
    private static final UUID ALEX = UUID.randomUUID();
    private static final UUID SAM = UUID.randomUUID();

    private final List<String> events = new ArrayList<>();
    private final PlaylistClock clock = PlaylistClock.startingAt(T0);
    private final AudioDirector director = new AudioDirector(new AudioDirector.Sink() {
        @Override
        public void play(UUID player, String sound) {
            events.add(name(player) + " play " + sound);
        }

        @Override
        public void stop(UUID player, List<String> sounds) {
            events.add(name(player) + " stop " + String.join(",", sounds));
        }
    }, clock, PLAYLIST, SEGMENT_MS);

    @Test
    void listenerAtTrackStartGetsTheFullTrack() {
        director.join(ALEX, T0 + 100, 0);
        assertEquals(List.of("alex play rave.a.full"), events);
    }

    @Test
    void lateListenerGetsSegmentsFromTheNextBoundary() {
        director.join(ALEX, T0 + 3_000, 100);
        assertEquals(List.of(), events);

        runTicks(100, 199, T0 + 3_000);
        assertEquals(List.of(), events);
        director.tick(T0 + 8_000, 200);
        assertEquals(List.of("alex play rave.a.seg.001"), events);
    }

    @Test
    void segmentsFollowEverySegmentLengthOfTicks() {
        director.join(SAM, T0 + 12_000 + 1_000, 0);
        runTicks(1, 300, T0 + 13_000);
        assertEquals(List.of("sam play rave.b.seg.001"), events);
        director.tick(T0 + 13_000, 300);
        assertEquals(List.of("sam play rave.b.seg.001", "sam play rave.b.seg.002"), events);
        runTicks(301, 1_000, T0 + 13_000);
        assertEquals(2, events.size());
    }

    @Test
    void listenerOnASegmentBoundaryStartsThatSegmentImmediately() {
        director.join(ALEX, T0 + 8_000, 0);
        assertEquals(List.of("alex play rave.a.seg.001"), events);
    }

    @Test
    void listenerPastTheLastBoundaryWaitsForTheNextTrack() {
        director.join(ALEX, T0 + 9_000, 0);
        director.tick(T0 + 11_000, 40);
        assertEquals(List.of(), events);

        director.tick(T0 + 12_000, 60);
        assertEquals(List.of("alex play rave.b.full"), events);
    }

    @Test
    void listenerInTheGapWaitsForTheNextTrack() {
        director.join(ALEX, T0 + 10_500, 0);
        assertEquals(List.of(), events);
        director.tick(T0 + 12_050, 31);
        assertEquals(List.of("alex play rave.b.full"), events);
    }

    @Test
    void nextTrackStartsFullForEveryoneIncludingLateListeners() {
        director.join(ALEX, T0, 0);
        director.join(SAM, T0 + 3_000, 60);
        director.tick(T0 + 8_000, 160);
        events.clear();

        director.tick(T0 + 12_000, 240);
        assertEquals(List.of("alex stop rave.a.full", "alex play rave.b.full",
                "sam stop rave.a.seg.001", "sam play rave.b.full").stream().sorted().toList(),
                events.stream().sorted().toList());
    }

    @Test
    void leavingStopsWhatIsPlaying() {
        director.join(ALEX, T0, 0);
        director.leave(ALEX);
        assertFalse(director.isListening(ALEX));
        assertEquals(List.of("alex play rave.a.full", "alex stop rave.a.full"), events);
    }

    @Test
    void forgettingSendsNothing() {
        director.join(ALEX, T0, 0);
        director.forget(ALEX);
        assertEquals(List.of("alex play rave.a.full"), events);
        assertEquals(0, director.listenerCount());
    }

    @Test
    void pauseStopsAndResumeRestartsWithSegments() {
        director.join(ALEX, T0, 0);
        clock.pause(T0 + 4_000);
        director.tick(T0 + 4_000, 80);
        assertEquals(List.of("alex play rave.a.full", "alex stop rave.a.full"), events);
        runTicks(81, 500, T0 + 30_000);
        assertEquals(2, events.size());

        clock.resume(T0 + 30_000);
        director.tick(T0 + 30_000, 501);
        director.tick(T0 + 34_000, 581);
        assertEquals("alex play rave.a.seg.001", events.getLast());
    }

    @Test
    void jumpToTheStartOfATrackPlaysItFull() {
        director.join(ALEX, T0 + 1_000, 0);
        clock.jump(PLAYLIST, 1, 0, T0 + 2_000);
        director.tick(T0 + 2_000, 40);
        assertEquals(List.of("alex play rave.b.full"), events);
    }

    @Test
    void joiningAfterAnIdleStretchDoesNotRestartOthers() {
        director.join(ALEX, T0, 0);
        director.leave(ALEX);
        events.clear();

        director.join(SAM, T0 + 50_000, 1_000);
        director.join(ALEX, T0 + 50_000, 1_000);
        director.tick(T0 + 50_000, 1_000);
        assertTrue(events.stream().noneMatch(e -> e.contains("stop")));
    }

    @Test
    void rejectsSegmentsThatAreNotWholeTicks() {
        assertThrows(IllegalArgumentException.class, () -> new AudioDirector(new AudioDirector.Sink() {
            @Override
            public void play(UUID player, String sound) {
            }

            @Override
            public void stop(UUID player, List<String> sounds) {
            }
        }, clock, PLAYLIST, 8_010));
    }

    private void runTicks(long from, long until, long nowMs) {
        for (long tick = from; tick < until; tick++) {
            director.tick(nowMs, tick);
        }
    }

    private static String name(UUID player) {
        return player.equals(ALEX) ? "alex" : "sam";
    }
}
