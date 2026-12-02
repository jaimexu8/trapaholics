package ac.trapaholics.grimescalation;

public record FlagCount(String check, String alternativeName, int count) {

    public FlagCount(String check, int count) {
        this(check, check, count);
    }
}
