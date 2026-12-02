package ac.trapaholics.grimescalation;

import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;

public record KickReport(
        UUID uuid,
        String name,
        String group,
        String check,
        String reason,
        long atMs,
        List<FlagCount> flags,
        OptionalInt groupFlags,
        OptionalInt threshold,
        List<KickRecord> windowKicks,
        boolean banned,
        long banUntilMs) {
}
