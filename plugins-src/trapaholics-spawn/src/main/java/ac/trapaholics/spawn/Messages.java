package ac.trapaholics.spawn;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;

public final class Messages {
    private Messages() {
    }

    public static String homeRejected(SpawnHomeService.ResolvedTarget target) {
        String group = target.group();
        return switch (target.fallback()) {
            case HOME_WORLD_UNLOADED -> "Your " + group + " home's world is not loaded; sent to " + group + " spawn.";
            case BED_MISSING -> "Your " + group + " home bed is missing; sent to " + group
                    + " spawn. Right-click a bed or use /sethome to set a new home.";
            case HOME_UNSAFE -> "Your " + group + " home is obstructed or unsafe; sent to " + group
                    + " spawn. Clear it or use /sethome to set a new home.";
            case NONE, NO_HOME -> throw new IllegalArgumentException("home was not rejected: " + target.fallback());
        };
    }

    public static Component homeSet(String group, boolean replaced) {
        return Component.text((replaced ? "Home and respawn point updated for " : "Home and respawn point set for ")
                + group + ".", NamedTextColor.GREEN);
    }

    public static Component homeRefused(HomeSafety.Verdict verdict) {
        String reason = switch (verdict) {
            case OBSTRUCTED -> "you are inside a block";
            case UNSAFE_GROUND -> "there is no solid ground under you, or lava, fire or the void is in the way";
            case BED_MISSING -> "the bed is gone";
            case SAFE -> throw new IllegalArgumentException("home was not refused");
        };
        return Component.text("You can't set your home here: " + reason
                + ". Stand somewhere safe and try again; your home was not changed.", NamedTextColor.RED);
    }

    public static Component bedNoSafeSpot(String group) {
        return Component.text("There is no safe spot to stand next to this bed, so your " + group
                + " home was not changed. Clear some space around the bed and try again.", NamedTextColor.RED);
    }

    public static Component saveFailed(String group) {
        return Component.text("Could not save your " + group
                + " home; nothing was changed. Please tell an admin.", NamedTextColor.RED);
    }
}
