package net.trapaholics.spawn;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class WorldGroupsTest {
    @Test
    void resolvesSurvivalAndCreativeDimensions() {
        assertEquals("survival", WorldGroups.groupOf("survival"));
        assertEquals("survival", WorldGroups.groupOf("survival_nether"));
        assertEquals("survival", WorldGroups.groupOf("survival_the_end"));

        assertEquals("creative", WorldGroups.groupOf("creative"));
        assertEquals("creative", WorldGroups.groupOf("creative_nether"));
        assertEquals("creative", WorldGroups.groupOf("creative_the_end"));
    }

    @Test
    void handlesArbitraryMultiverseOverworldsAndEdgeNames() {
        assertEquals("skyblock", WorldGroups.groupOf("skyblock_nether"));
        assertEquals("skyblock", WorldGroups.groupOf("skyblock_the_end"));
        assertEquals("my_nether_world", WorldGroups.groupOf("my_nether_world"));
        assertEquals("_nether", WorldGroups.groupOf("_nether"));
        assertEquals("_the_end", WorldGroups.groupOf("_the_end"));
    }

    @Test
    void identifiesOverworlds() {
        assertTrue(WorldGroups.isOverworld("survival"));
        assertTrue(WorldGroups.isOverworld("creative"));
        assertFalse(WorldGroups.isOverworld("survival_nether"));
        assertFalse(WorldGroups.isOverworld("survival_the_end"));
        assertFalse(WorldGroups.isOverworld("creative_nether"));
        assertFalse(WorldGroups.isOverworld("creative_the_end"));
    }
}
