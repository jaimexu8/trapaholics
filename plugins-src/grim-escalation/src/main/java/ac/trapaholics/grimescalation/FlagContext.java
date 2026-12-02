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

    private record Flag(long at, String check, String alternativeName) {
    }

    private static final class Counter {
        final String alternativeName;
        int count;

        Counter(String alternativeName) {
            this.alternativeName = alternativeName;
        }
    }

    private final long windowMs;
    private final ConcurrentHashMap<UUID, ArrayDeque<Flag>> flags = new ConcurrentHashMap<>();

    public FlagContext(long windowMs) {
        this.windowMs = windowMs;
    }

    public void record(UUID uuid, String check, long nowMs) {
        record(uuid, check, check, nowMs);
    }

    public void record(UUID uuid, String check, String alternativeName, long nowMs) {
        String alt = alternativeName == null || alternativeName.isEmpty() ? check : alternativeName;
        flags.compute(uuid, (k, existing) -> {
            ArrayDeque<Flag> deque = existing == null ? new ArrayDeque<>() : existing;
            deque.addLast(new Flag(nowMs, check, alt));
            prune(deque, nowMs);
            return deque;
        });
    }

    public void clear(UUID uuid) {
        flags.remove(uuid);
    }

    public List<FlagCount> snapshot(UUID uuid, long nowMs) {
        Map<String, Counter> counts = new LinkedHashMap<>();
        flags.computeIfPresent(uuid, (k, deque) -> {
            prune(deque, nowMs);
            if (deque.isEmpty()) {
                return null;
            }
            for (Flag f : deque) {
                counts.computeIfAbsent(f.check(), ignored -> new Counter(f.alternativeName())).count++;
            }
            return deque;
        });
        if (counts.isEmpty()) {
            return List.of();
        }
        List<FlagCount> result = new ArrayList<>(counts.size());
        counts.forEach((check, c) -> result.add(new FlagCount(check, c.alternativeName, c.count)));
        result.sort(Comparator.comparingInt(FlagCount::count).reversed());
        return List.copyOf(result);
    }

    int trackedPlayers() {
        return flags.size();
    }

    private void prune(ArrayDeque<Flag> deque, long nowMs) {
        while (!deque.isEmpty() && nowMs - deque.peekFirst().at() > windowMs) {
            deque.removeFirst();
        }
    }
}
