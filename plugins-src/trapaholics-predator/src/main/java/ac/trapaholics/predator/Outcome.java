package ac.trapaholics.predator;

public enum Outcome {
    SEEN("vanished when seen"),
    CLOSE("crept up behind them"),
    STRUCK("struck them"),
    TIMEOUT("left on its own"),
    CANCELLED("cancelled");

    private final String description;

    Outcome(String description) {
        this.description = description;
    }

    public String description() {
        return description;
    }
}
