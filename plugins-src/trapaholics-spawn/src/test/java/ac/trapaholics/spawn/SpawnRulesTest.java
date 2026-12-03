package ac.trapaholics.spawn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.destroystokyo.paper.event.player.PlayerSetSpawnEvent.Cause;
import org.bukkit.World.Environment;
import org.bukkit.event.player.PlayerRespawnEvent.RespawnReason;
import org.junit.jupiter.api.Test;

class SpawnRulesTest {
    private static final HomePosition SURVIVAL_HOME = new HomePosition("survival", 80.5, 64, 90.5, 0, 0);

    @Test
    void cancelsOnlyForcedPluginWritesWithALocation() {
        assertTrue(SpawnRules.cancelSpawnWrite(Cause.PLUGIN, true, true));
        assertFalse(SpawnRules.cancelSpawnWrite(Cause.PLUGIN, true, false));
        assertFalse(SpawnRules.cancelSpawnWrite(Cause.PLUGIN, false, true));
        assertFalse(SpawnRules.cancelSpawnWrite(Cause.BED, true, true));
        assertFalse(SpawnRules.cancelSpawnWrite(Cause.COMMAND, true, true));
        assertFalse(SpawnRules.cancelSpawnWrite(Cause.RESPAWN_ANCHOR, true, true));
    }

    @Test
    void recordsBedHomesOnlyForBedsInGroupOverworlds() {
        assertTrue(SpawnRules.recordsBedHome(Cause.BED, "survival", Environment.NORMAL));
        assertTrue(SpawnRules.recordsBedHome(Cause.BED, "creative", Environment.NORMAL));
        assertFalse(SpawnRules.recordsBedHome(Cause.BED, "survival_nether", Environment.NETHER));
        assertFalse(SpawnRules.recordsBedHome(Cause.BED, "survival_the_end", Environment.THE_END));
        assertFalse(SpawnRules.recordsBedHome(Cause.RESPAWN_ANCHOR, "survival_nether", Environment.NETHER));
        assertFalse(SpawnRules.recordsBedHome(Cause.COMMAND, "survival", Environment.NORMAL));
    }

    @Test
    void clearsNonOverworldPointsUnlessAnAnchorIsUsed() {
        assertTrue(SpawnRules.clearStalePoint(false, Environment.NETHER));
        assertTrue(SpawnRules.clearStalePoint(false, Environment.THE_END));
        assertFalse(SpawnRules.clearStalePoint(true, Environment.NETHER));
        assertFalse(SpawnRules.clearStalePoint(false, Environment.NORMAL));
        assertFalse(SpawnRules.clearStalePoint(false, null));
    }

    @Test
    void adoptsExistingBedOnlyWithoutHomeInSameGroupOverworld() {
        assertTrue(SpawnRules.adoptBed(false, "survival", "survival", Environment.NORMAL, true));
        assertTrue(SpawnRules.adoptBed(false, "creative", "creative", Environment.NORMAL, true));
        assertFalse(SpawnRules.adoptBed(true, "survival", "survival", Environment.NORMAL, true));
        assertFalse(SpawnRules.adoptBed(false, "survival", "survival", Environment.NORMAL, false));
        assertFalse(SpawnRules.adoptBed(false, "creative", "survival", Environment.NORMAL, true));
        assertFalse(SpawnRules.adoptBed(false, "survival", "survival_nether", Environment.NETHER, true));
        assertFalse(SpawnRules.adoptBed(false, "survival", null, null, true));
    }

    @Test
    void delHomeClearsVanillaPointOnlyInSameGroup() {
        assertTrue(SpawnRules.clearPointOnDelHome("survival", "survival"));
        assertTrue(SpawnRules.clearPointOnDelHome("survival", "survival_nether"));
        assertFalse(SpawnRules.clearPointOnDelHome("creative", "survival"));
        assertFalse(SpawnRules.clearPointOnDelHome("survival", null));
    }

    @Test
    void endPortalExitsAreNotLoggedAsDeaths() {
        SpawnHomeService.ResolvedTarget home = new SpawnHomeService.ResolvedTarget(
                "survival", SURVIVAL_HOME, SpawnHomeService.TargetSource.HOME, SpawnHomeService.Fallback.NONE);
        String loc = SURVIVAL_HOME.format();

        assertEquals("Respawn player=p reason=DEATH deathWorld=survival_nether group=survival source=home respawn=" + loc,
                SpawnRules.respawnLogLine("p", RespawnReason.DEATH, "survival_nether", home, loc));
        assertEquals("EndExit player=p from=survival_the_end group=survival source=home respawn=" + loc,
                SpawnRules.respawnLogLine("p", RespawnReason.END_PORTAL, "survival_the_end", home, loc));
        assertEquals("Respawn player=p reason=PLUGIN from=survival group=survival source=vanilla respawn=null",
                SpawnRules.respawnLogLine("p", RespawnReason.PLUGIN, "survival", null, "null"));
    }

    @Test
    void setHomeSyncsVanillaPointOnlyInGroupOverworlds() {
        assertTrue(SpawnRules.syncVanillaPointOnSetHome("survival", Environment.NORMAL, null, false));
        assertTrue(SpawnRules.syncVanillaPointOnSetHome("creative", Environment.NORMAL, "survival", false));
        assertFalse(SpawnRules.syncVanillaPointOnSetHome("survival_nether", Environment.NETHER, null, false));
        assertFalse(SpawnRules.syncVanillaPointOnSetHome("creative_the_end", Environment.THE_END, null, false));
    }

    @Test
    void setHomeNeverWipesAnotherGroupsBed() {
        assertFalse(SpawnRules.syncVanillaPointOnSetHome("creative", Environment.NORMAL, "survival", true));
        assertTrue(SpawnRules.syncVanillaPointOnSetHome("survival", Environment.NORMAL, "survival", true));
    }
}
