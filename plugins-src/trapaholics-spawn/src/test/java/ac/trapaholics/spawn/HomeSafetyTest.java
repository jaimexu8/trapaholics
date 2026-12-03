package ac.trapaholics.spawn;

import static ac.trapaholics.spawn.FakeBlocks.Kind.BED;
import static ac.trapaholics.spawn.FakeBlocks.Kind.BOTTOM_SLAB;
import static ac.trapaholics.spawn.FakeBlocks.Kind.CHEST;
import static ac.trapaholics.spawn.FakeBlocks.Kind.FENCE;
import static ac.trapaholics.spawn.FakeBlocks.Kind.FIRE;
import static ac.trapaholics.spawn.FakeBlocks.Kind.LAVA;
import static ac.trapaholics.spawn.FakeBlocks.Kind.MAGMA;
import static ac.trapaholics.spawn.FakeBlocks.Kind.OPEN_DOOR;
import static ac.trapaholics.spawn.FakeBlocks.Kind.STAIRS;
import static ac.trapaholics.spawn.FakeBlocks.Kind.STONE;
import static ac.trapaholics.spawn.FakeBlocks.Kind.TOP_SLAB;
import static ac.trapaholics.spawn.FakeBlocks.Kind.WATER;
import static ac.trapaholics.spawn.HomeSafety.Verdict.BED_MISSING;
import static ac.trapaholics.spawn.HomeSafety.Verdict.OBSTRUCTED;
import static ac.trapaholics.spawn.HomeSafety.Verdict.SAFE;
import static ac.trapaholics.spawn.HomeSafety.Verdict.UNSAFE_GROUND;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class HomeSafetyTest {
    private static Home at(double x, double y, double z) {
        return Home.at(new HomePosition("survival", x, y, z, 0f, 0f));
    }

    private static HomeSafety.Verdict survival(Home home, FakeBlocks blocks) {
        return HomeSafety.check(home, blocks, true);
    }

    private static FakeBlocks floor() {
        return new FakeBlocks().fill(5, 63, 5, 15, 63, 15, STONE);
    }

    @Test
    void openGroundIsSafe() {
        assertEquals(SAFE, survival(at(10.5, 64, 10.5), floor()));
    }

    @Test
    void fullBlockAtFeetOrHeadIsObstructed() {
        assertEquals(OBSTRUCTED, survival(at(10.5, 64, 10.5), floor().set(10, 64, 10, STONE)));
        assertEquals(OBSTRUCTED, survival(at(10.5, 64, 10.5), floor().set(10, 65, 10, STONE)));
    }

    @Test
    void standingNextToChestFenceOrWallIsSafe() {
        FakeBlocks blocks = floor()
                .set(11, 64, 10, CHEST)
                .set(9, 64, 10, FENCE)
                .fill(10, 64, 11, 10, 66, 11, STONE)
                .set(10, 64, 9, STONE);
        assertEquals(SAFE, survival(at(10.95, 64, 10.95), blocks));
        assertEquals(SAFE, survival(at(10.05, 64, 10.05), blocks));
    }

    @Test
    void standingOnStairsIsSafe() {
        FakeBlocks blocks = floor().set(10, 64, 10, STAIRS).set(10, 65, 11, STAIRS);
        assertEquals(SAFE, survival(at(10.5, 64.5, 10.5), blocks));
        assertEquals(SAFE, survival(at(10.5, 65.0, 10.5), blocks));
    }

    @Test
    void openDoorInTheSameCellIsSafe() {
        FakeBlocks blocks = floor().set(10, 64, 10, OPEN_DOOR).set(10, 65, 10, OPEN_DOOR);
        assertEquals(SAFE, survival(at(10.5, 64, 10.5), blocks));
    }

    @Test
    void bottomSlabFloorUnderTopSlabCeilingIsSafe() {
        FakeBlocks blocks = floor().set(10, 64, 10, BOTTOM_SLAB).set(10, 66, 10, TOP_SLAB);
        assertEquals(SAFE, survival(at(10.5, 64.5, 10.5), blocks));
    }

    @Test
    void standingOnFenceOrInWaterIsSafe() {
        assertEquals(SAFE, survival(at(10.5, 64.5, 10.5), new FakeBlocks().set(10, 63, 10, FENCE)));
        assertEquals(SAFE, survival(at(10.5, 64, 10.5), new FakeBlocks().set(10, 63, 10, WATER)));
    }

    @Test
    void standingAtTheEdgeOfABlockIsSafe() {
        FakeBlocks blocks = new FakeBlocks().set(10, 63, 10, STONE);
        assertEquals(SAFE, survival(at(11.2, 64, 10.5), blocks));
        assertEquals(UNSAFE_GROUND, survival(at(11.4, 64, 10.5), blocks));
    }

    @Test
    void lavaFireOrMagmaIsUnsafe() {
        assertEquals(UNSAFE_GROUND, survival(at(10.5, 64, 10.5), floor().set(10, 63, 10, LAVA)));
        assertEquals(UNSAFE_GROUND, survival(at(10.5, 64, 10.5), floor().set(10, 64, 10, LAVA)));
        assertEquals(UNSAFE_GROUND, survival(at(10.5, 64, 10.5), floor().set(10, 64, 10, FIRE)));
        assertEquals(UNSAFE_GROUND, survival(at(10.5, 64, 10.5), floor().set(10, 63, 10, MAGMA)));
    }

    @Test
    void longDropIsUnsafeInSurvivalButMidAirIsFineWhenFlying() {
        FakeBlocks deep = new FakeBlocks().set(10, 59, 10, STONE);
        assertEquals(UNSAFE_GROUND, survival(at(10.5, 64, 10.5), deep));
        assertEquals(SAFE, HomeSafety.check(at(10.5, 64, 10.5), deep, false));
        assertEquals(SAFE, survival(at(10.5, 64, 10.5), new FakeBlocks().set(10, 61, 10, STONE)));
    }

    @Test
    void voidIsUnsafeEvenWhenFlying() {
        FakeBlocks blocks = new FakeBlocks().minHeight(0);
        assertEquals(UNSAFE_GROUND, HomeSafety.check(at(10.5, -3, 10.5), blocks, false));
        assertEquals(UNSAFE_GROUND, survival(at(10.5, 1, 10.5), blocks));
    }

    @Test
    void blockedFlyingHomeIsStillObstructed() {
        assertEquals(OBSTRUCTED, HomeSafety.check(at(10.5, 80, 10.5), new FakeBlocks().set(10, 81, 10, STONE), false));
    }

    @Test
    void bedHomes() {
        BlockPos foot = new BlockPos(10, 64, 10);
        BlockPos head = new BlockPos(10, 64, 9);
        Home onBed = Home.atBed(new HomePosition("survival", 10.5, 64.5625, 10.5, 0f, 0f), foot);
        assertEquals(SAFE, survival(onBed, floor().bed(foot, head)));
        assertEquals(BED_MISSING, survival(onBed, floor()));
        assertEquals(OBSTRUCTED, survival(onBed, floor().bed(foot, head).set(10, 66, 10, STONE)));
        assertEquals(SAFE, survival(onBed, floor().set(10, 64, 10, BED).set(10, 66, 10, TOP_SLAB)));
    }
}
