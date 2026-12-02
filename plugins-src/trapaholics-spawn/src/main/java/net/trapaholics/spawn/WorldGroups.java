package net.trapaholics.spawn;

import java.util.Objects;

public final class WorldGroups {
    private static final String NETHER_SUFFIX = "_nether";
    private static final String END_SUFFIX = "_the_end";

    private WorldGroups() {
    }

    public static String groupOf(String worldName) {
        Objects.requireNonNull(worldName, "worldName");
        if (worldName.endsWith(NETHER_SUFFIX) && worldName.length() > NETHER_SUFFIX.length()) {
            return worldName.substring(0, worldName.length() - NETHER_SUFFIX.length());
        }
        if (worldName.endsWith(END_SUFFIX) && worldName.length() > END_SUFFIX.length()) {
            return worldName.substring(0, worldName.length() - END_SUFFIX.length());
        }
        return worldName;
    }

    public static boolean isOverworld(String worldName) {
        return groupOf(worldName).equals(worldName);
    }
}
