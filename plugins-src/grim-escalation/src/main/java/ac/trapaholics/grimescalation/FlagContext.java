package ac.trapaholics.grimescalation;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

public final class FlagContext {

    private record Flag(long at, String check) {
    }

    private final long windowMs;
    private final Map<UUID, ArrayDeque<Flag>> flags = new ConcurrentHashMap<>();

    public FlagContext(long windowMs) {
        this.windowMs = windowMs;
    }

    public void record(UUID uuid, String check, long nowMs) {
        ArrayDeque<Flag> deque = flags.computeIfAbsent(uuid, k -> new ArrayDeque<>());
        synchronized (deque) {
            deque.addLast(new Flag(nowMs, check));
            prune(deque, nowMs);
        }
    }

    public void clear(UUID uuid) {
        flags.remove(uuid);
    }

    public List<FlagCount> snapshot(UUID uuid, long nowMs) {
        ArrayDeque<Flag> deque = flags.get(uuid);
        if (deque == null) {
            return List.of();
        }
        Map<String, Integer> counts = new LinkedHashMap<>();
        synchronized (deque) {
            prune(deque, nowMs);
            for (Flag f : deque) {
                counts.merge(f.check(), 1, Integer::sum);
            }
        }
        List<FlagCount> result = new ArrayList<>();
        counts.forEach((check, count) -> result.add(new FlagCount(check, count)));
        result.sort(Comparator.comparingInt(FlagCount::count).reversed());
        return List.copyOf(result);
    }

    private void prune(ArrayDeque<Flag> deque, long nowMs) {
        while (!deque.isEmpty() && nowMs - deque.peekFirst().at() > windowMs) {
            deque.removeFirst();
        }
    }
}
