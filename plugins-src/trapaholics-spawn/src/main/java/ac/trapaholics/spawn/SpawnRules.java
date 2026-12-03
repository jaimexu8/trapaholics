package ac.trapaholics.spawn;

import com.destroystokyo.paper.event.player.PlayerSetSpawnEvent;
import org.bukkit.World;
import org.bukkit.event.player.PlayerRespawnEvent;

public final class SpawnRules {
    private SpawnRules() {
    }

    public static boolean cancelSpawnWrite(PlayerSetSpawnEvent.Cause cause, boolean forced, boolean hasLocation) {
        return cause == PlayerSetSpawnEvent.Cause.PLUGIN && forced && hasLocation;
    }

    public static boolean recordsBedHome(PlayerSetSpawnEvent.Cause cause, String world, World.Environment environment) {
        return cause == PlayerSetSpawnEvent.Cause.BED && isGroupOverworld(world, environment);
    }

    public static boolean clearStalePoint(boolean anchorSpawn, World.Environment pointEnvironment) {
        return !anchorSpawn && pointEnvironment != null && pointEnvironment != World.Environment.NORMAL;
    }

    public static boolean adoptBed(
            boolean groupHasHome,
            String group,
            String bedWorld,
            World.Environment bedEnvironment,
            boolean blockIsBed
    ) {
        return !groupHasHome
                && blockIsBed
                && bedWorld != null
                && isGroupOverworld(bedWorld, bedEnvironment)
                && WorldGroups.groupOf(bedWorld).equals(group);
    }

    public static boolean syncVanillaPointOnSetHome(
            String homeWorld,
            World.Environment environment,
            String pointWorld,
            boolean pointIsBed
    ) {
        boolean otherGroupsBed = pointWorld != null
                && pointIsBed
                && !WorldGroups.groupOf(pointWorld).equals(WorldGroups.groupOf(homeWorld));
        return isGroupOverworld(homeWorld, environment) && !otherGroupsBed;
    }

    public static boolean clearPointOnDelHome(String group, String pointWorld) {
        return pointWorld != null && WorldGroups.groupOf(pointWorld).equals(group);
    }

    public static String respawnLogLine(
            String player,
            PlayerRespawnEvent.RespawnReason reason,
            String fromWorld,
            SpawnHomeService.ResolvedTarget target,
            String finalLocation
    ) {
        String detail = " group=" + (target == null ? WorldGroups.groupOf(fromWorld) : target.group())
                + " source=" + (target == null ? "vanilla" : target.describeSource())
                + " respawn=" + finalLocation;
        return switch (reason) {
            case DEATH -> "Respawn player=" + player + " reason=DEATH deathWorld=" + fromWorld + detail;
            case END_PORTAL -> "EndExit player=" + player + " from=" + fromWorld + detail;
            default -> "Respawn player=" + player + " reason=" + reason + " from=" + fromWorld + detail;
        };
    }

    private static boolean isGroupOverworld(String world, World.Environment environment) {
        return environment == World.Environment.NORMAL && WorldGroups.isOverworld(world);
    }
}
