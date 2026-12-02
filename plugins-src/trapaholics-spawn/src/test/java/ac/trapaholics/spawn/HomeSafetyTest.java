package ac.trapaholics.spawn;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.Test;

class HomeSafetyTest {
    private static final class FakeBlocks implements HomeSafety.BlockView {
        private final Map<String, Double> tops = new HashMap<>();
        private final Set<String> hazards = new HashSet<>();
        private final Set<String> beds = new HashSet<>();

        private static String key(int x, int y, int z) {
            return x + "," + y + "," + z;
        }

        FakeBlocks solid(int x, int y, int z) {
            tops.put(key(x, y, z), 1.0);
            return this;
        }

        FakeBlocks bed(int x, int y, int z) {
            tops.put(key(x, y, z), 0.5625);
            beds.add(key(x, y, z));
            return this;
        }

        FakeBlocks hazard(int x, int y, int z) {
            hazards.add(key(x, y, z));
            return this;
        }

        @Override
        public double collisionTop(int x, int y, int z) {
            return tops.getOrDefault(key(x, y, z), 0.0);
        }

        @Override
        public boolean isHazard(int x, int y, int z) {
            return hazards.contains(key(x, y, z));
        }

        @Override
        public boolean isBed(int x, int y, int z) {
            return beds.contains(key(x, y, z));
        }
    }

    private static Home at(double x, double y, double z) {
        return Home.at(new HomePosition("survival", x, y, z, 0f, 0f));
    }

    @Test
    void openGroundIsSafe() {
        FakeBlocks blocks = new FakeBlocks().solid(10, 63, 10);
        assertEquals(HomeSafety.Verdict.SAFE, HomeSafety.check(at(10.5, 64, 10.5), blocks));
    }

    @Test
    void blockAtFeetOrHeadIsObstructed() {
        FakeBlocks feet = new FakeBlocks().solid(10, 63, 10).solid(10, 64, 10);
        assertEquals(HomeSafety.Verdict.OBSTRUCTED, HomeSafety.check(at(10.5, 64, 10.5), feet));

        FakeBlocks head = new FakeBlocks().solid(10, 63, 10).solid(10, 65, 10);
        assertEquals(HomeSafety.Verdict.OBSTRUCTED, HomeSafety.check(at(10.5, 64, 10.5), head));
    }

    @Test
    void positionStraddlingBlocksChecksNeighbourColumn() {
        FakeBlocks blocks = new FakeBlocks().solid(10, 63, 10).solid(11, 65, 10);
        assertEquals(HomeSafety.Verdict.OBSTRUCTED, HomeSafety.check(at(10.9, 64, 10.5), blocks));
    }

    @Test
    void lavaOrFireIsUnsafe() {
        FakeBlocks lavaFloor = new FakeBlocks().hazard(10, 63, 10);
        assertEquals(HomeSafety.Verdict.UNSAFE_GROUND, HomeSafety.check(at(10.5, 64, 10.5), lavaFloor));

        FakeBlocks fire = new FakeBlocks().solid(10, 63, 10).hazard(10, 64, 10);
        assertEquals(HomeSafety.Verdict.UNSAFE_GROUND, HomeSafety.check(at(10.5, 64, 10.5), fire));
    }

    @Test
    void longDropOrVoidIsUnsafe() {
        FakeBlocks deep = new FakeBlocks().solid(10, 59, 10);
        assertEquals(HomeSafety.Verdict.UNSAFE_GROUND, HomeSafety.check(at(10.5, 64, 10.5), deep));

        FakeBlocks shortDrop = new FakeBlocks().solid(10, 61, 10);
        assertEquals(HomeSafety.Verdict.SAFE, HomeSafety.check(at(10.5, 64, 10.5), shortDrop));
    }

    @Test
    void standingOnIntactBedIsSafe() {
        FakeBlocks blocks = new FakeBlocks().solid(10, 63, 10).bed(10, 64, 10);
        Home home = Home.atBed(new HomePosition("survival", 10.5, 64.6, 10.5, 0f, 0f), new BlockPos(10, 64, 10));
        assertEquals(HomeSafety.Verdict.SAFE, HomeSafety.check(home, blocks));
    }

    @Test
    void destroyedBedIsReportedEvenWhenGroundIsSafe() {
        FakeBlocks blocks = new FakeBlocks().solid(10, 63, 10);
        Home home = Home.atBed(new HomePosition("survival", 10.5, 64.6, 10.5, 0f, 0f), new BlockPos(10, 64, 10));
        assertEquals(HomeSafety.Verdict.BED_MISSING, HomeSafety.check(home, blocks));
    }

    @Test
    void bedWithBlockedHeadroomIsObstructed() {
        FakeBlocks blocks = new FakeBlocks().solid(10, 63, 10).bed(10, 64, 10).solid(10, 66, 10);
        Home home = Home.atBed(new HomePosition("survival", 10.5, 64.6, 10.5, 0f, 0f), new BlockPos(10, 64, 10));
        assertEquals(HomeSafety.Verdict.OBSTRUCTED, HomeSafety.check(home, blocks));
    }
}
