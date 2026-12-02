package ac.trapaholics.grimescalation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class FlagContextTest {

    private static final long NOW = 1_800_000_000_000L;
    private final UUID uuid = UUID.randomUUID();
    private final FlagContext ctx = new FlagContext(300_000);

    @Test
    void ordersByCountDescendingKeepingFirstSeenOrderOnTies() {
        for (String c : new String[] {"A", "B", "B", "C", "C", "C", "D"}) {
            ctx.record(uuid, c, NOW);
        }
        assertEquals(List.of(new FlagCount("C", 3), new FlagCount("B", 2), new FlagCount("A", 1), new FlagCount("D", 1)),
                ctx.snapshot(uuid, NOW));
    }

    @Test
    void dropsFlagsOlderThanTheWindow() {
        ctx.record(uuid, "Old", NOW - 300_001);
        ctx.record(uuid, "Edge", NOW - 300_000);
        ctx.record(uuid, "New", NOW);
        assertEquals(List.of(new FlagCount("Edge", 1), new FlagCount("New", 1)), ctx.snapshot(uuid, NOW));
        assertEquals(List.of(new FlagCount("New", 1)), ctx.snapshot(uuid, NOW + 1));
    }

    @Test
    void clearRemovesPlayerState() {
        ctx.record(uuid, "A", NOW);
        ctx.clear(uuid);
        assertTrue(ctx.snapshot(uuid, NOW).isEmpty());
    }

    @Test
    void playersAreIndependent() {
        UUID other = UUID.randomUUID();
        ctx.record(uuid, "A", NOW);
        assertTrue(ctx.snapshot(other, NOW).isEmpty());
    }

    @Test
    void preservesAlternativeNameInSnapshot() {
        ctx.record(uuid, "AntiKB", "Knockback", NOW - 10);
        ctx.record(uuid, "AntiKB", "Knockback", NOW);
        assertEquals(List.of(new FlagCount("AntiKB", "Knockback", 2)), ctx.snapshot(uuid, NOW));
    }

    @Test
    void snapshotRemovesEntryWhenAllFlagsExpire() {
        ctx.record(uuid, "Old", NOW - 300_000);
        assertEquals(1, ctx.trackedPlayers());
        assertEquals(1, ctx.snapshot(uuid, NOW).size());
        assertEquals(1, ctx.trackedPlayers());
        assertTrue(ctx.snapshot(uuid, NOW + 1).isEmpty());
        assertEquals(0, ctx.trackedPlayers());
    }
}
