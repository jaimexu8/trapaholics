package net.trapaholics.spawn;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.HashSet;
import java.util.Set;
import org.junit.jupiter.api.Test;

class BedLocationResolverTest {
    private static final class MapBlocks implements BedLocationResolver.BlockQuery {
        private final Set<String> solid = new HashSet<>();

        MapBlocks setSolid(int x, int y, int z) {
            solid.add(x + "," + y + "," + z);
            return this;
        }

        @Override
        public boolean isPassable(int x, int y, int z) {
            return !solid.contains(x + "," + y + "," + z);
        }

        @Override
        public boolean isSolid(int x, int y, int z) {
            return solid.contains(x + "," + y + "," + z);
        }
    }

    @Test
    void placesOnTopOfBedWhenHeadroomIsClear() {
        MapBlocks blocks = new MapBlocks().setSolid(10, 63, 20);
        HomePosition playerPos = new HomePosition("survival", 9.5, 64.0, 20.5, 90f, 10f);

        HomePosition pos = BedLocationResolver.resolveStandingPosition("survival", 10, 64, 20, playerPos, blocks);
        assertEquals(new HomePosition("survival", 10.5, 64.6, 20.5, 90f, 10f), pos);
    }

    @Test
    void usesPlayerStandingSpotWhenCeilingAboveBedIsLow() {
        MapBlocks blocks = new MapBlocks()
                .setSolid(10, 66, 20)
                .setSolid(9, 63, 20);
        HomePosition playerPos = new HomePosition("survival", 9.4, 64.0, 20.5, 45f, 0f);

        HomePosition pos = BedLocationResolver.resolveStandingPosition("survival", 10, 64, 20, playerPos, blocks);
        assertEquals(playerPos, pos);
    }

    @Test
    void fallsBackToAdjacentSafeBlockWhenCeilingLowAndPlayerUnsafe() {
        MapBlocks blocks = new MapBlocks()
                .setSolid(10, 66, 20)
                .setSolid(11, 63, 20);
        HomePosition farPlayer = new HomePosition("survival", 100.0, 64.0, 100.0, 0f, 0f);

        HomePosition pos = BedLocationResolver.resolveStandingPosition("survival", 10, 64, 20, farPlayer, blocks);
        assertEquals(new HomePosition("survival", 11.5, 64.0, 20.5, 0f, 0f), pos);
    }
}
