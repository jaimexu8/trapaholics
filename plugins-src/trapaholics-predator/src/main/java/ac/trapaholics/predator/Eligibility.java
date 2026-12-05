package ac.trapaholics.predator;

public final class Eligibility {
    public record Conditions(
            boolean survival,
            boolean worldAllowed,
            boolean night,
            int skyLight,
            int lightLevel,
            double nearestOtherPlayer,
            double distanceFromSpawn,
            long millisSinceLastEncounter,
            boolean inEncounter,
            boolean canRender
    ) {
    }

    private Eligibility() {
    }

    public static boolean inDark(int lightLevel, PredatorSettings settings) {
        return lightLevel <= settings.darkLightLevel();
    }

    public static boolean eligible(Conditions c, PredatorSettings settings) {
        boolean underground = c.skyLight() == 0 && inDark(c.lightLevel(), settings);
        return c.survival()
                && c.worldAllowed()
                && c.canRender()
                && !c.inEncounter()
                && (c.night() || underground)
                && c.nearestOtherPlayer() >= settings.minDistanceFromOtherPlayers()
                && c.distanceFromSpawn() >= settings.minDistanceFromSpawn()
                && c.millisSinceLastEncounter() >= settings.cooldown().toMillis();
    }

    public static boolean isNight(long worldTime) {
        long time = Math.floorMod(worldTime, 24000L);
        return time >= 13000L && time < 23000L;
    }
}
