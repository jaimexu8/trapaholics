package ac.trapaholics.predator;

import java.util.Locale;

public enum Trigger {
    AUTO,
    ADMIN;

    public String id() {
        return name().toLowerCase(Locale.ROOT);
    }
}
