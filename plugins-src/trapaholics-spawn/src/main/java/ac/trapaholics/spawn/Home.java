package ac.trapaholics.spawn;

import java.util.Objects;
import java.util.Optional;

public record Home(HomePosition position, BlockPos bed) {
    public Home {
        Objects.requireNonNull(position, "position");
    }

    public static Home at(HomePosition position) {
        return new Home(position, null);
    }

    public static Home atBed(HomePosition position, BlockPos bed) {
        return new Home(position, Objects.requireNonNull(bed, "bed"));
    }

    public Optional<BlockPos> bedBlock() {
        return Optional.ofNullable(bed);
    }
}
