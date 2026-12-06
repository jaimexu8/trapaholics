package ac.trapaholics.rave.show;

import java.util.ArrayList;
import java.util.List;

// Decides which cues of the current track's show are due. On a new track, a jump, a pause or
// a fresh start it reports a reset and replays the state cues that are already in effect.
public final class ShowRunner {
    private long play = -1;
    private int generation;
    private boolean paused;
    private Show show = Show.EMPTY;
    private int next;

    public record Step(boolean reset, List<Cue> cues) {
    }

    public void forget() {
        play = -1;
    }

    public Step advance(Show trackShow, long trackPlay, int clockGeneration, boolean clockPaused, long positionMs) {
        boolean reset = trackPlay != play || clockGeneration != generation || clockPaused != paused;
        if (reset) {
            play = trackPlay;
            generation = clockGeneration;
            paused = clockPaused;
            show = trackShow;
            next = 0;
            List<Cue> replay = new ArrayList<>();
            List<Cue> cues = show.cues();
            while (next < cues.size() && cues.get(next).atMs() <= positionMs) {
                if (cues.get(next).isState()) {
                    replay.add(cues.get(next));
                }
                next++;
            }
            return new Step(true, clockPaused ? List.of() : replay);
        }
        if (paused) {
            return new Step(false, List.of());
        }
        List<Cue> due = new ArrayList<>();
        List<Cue> cues = show.cues();
        while (next < cues.size() && cues.get(next).atMs() <= positionMs) {
            due.add(cues.get(next));
            next++;
        }
        return new Step(false, due);
    }
}
