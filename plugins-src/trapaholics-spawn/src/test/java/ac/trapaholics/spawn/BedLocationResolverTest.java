package ac.trapaholics.spawn;

import static ac.trapaholics.spawn.FakeBlocks.Kind.CARPET;
import static ac.trapaholics.spawn.FakeBlocks.Kind.LAVA;
import static ac.trapaholics.spawn.FakeBlocks.Kind.MAGMA;
import static ac.trapaholics.spawn.FakeBlocks.Kind.STONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Optional;
import org.junit.jupiter.api.Test;

class BedLocationResolverTest {
    private static final BlockPos FOOT = new BlockPos(10, 64, 20);
    private static final BlockPos HEAD = new BlockPos(10, 64, 19);

    private static FakeBlocks room() {
        return new FakeBlocks().fill(5, 63, 15, 15, 63, 25, STONE).bed(FOOT, HEAD);
    }

    private static Optional<HomePosition> resolve(BlockPos clicked, HomePosition player, FakeBlocks blocks) {
        return BedLocationResolver.resolveStandingPosition("survival", clicked, player, blocks);
    }

    private static HomePosition pos(double x, double y, double z) {
        return new HomePosition("survival", x, y, z, 0f, 0f);
    }

    @Test
    void standsBesideTheBedNearestThePlayer() {
        HomePosition player = new HomePosition("survival", 12.0, 64.0, 20.5, 90f, 10f);
        assertEquals(Optional.of(new HomePosition("survival", 11.5, 64.0, 20.5, 90f, 10f)),
                resolve(HEAD, player, room()));
    }

    @Test
    void twoHighRoomWithCarpetFloorStandsOnTheCarpet() {
        FakeBlocks blocks = room().fill(5, 64, 15, 15, 64, 25, CARPET).bed(FOOT, HEAD).fill(5, 66, 15, 15, 66, 25, STONE);
        HomePosition stand = resolve(FOOT, null, blocks).orElseThrow();
        assertEquals(64.0625, stand.y(), 1e-9);
        assertEquals(HomeSafety.Verdict.SAFE, HomeSafety.check(Home.atBed(stand, FOOT), blocks, true));
    }

    @Test
    void cornerBedUsesTheOnlyOpenDiagonal() {
        FakeBlocks blocks = room();
        int[][] walls = {{11, 20}, {9, 20}, {10, 21}, {11, 19}, {9, 19}, {10, 18}, {9, 21}, {9, 18}, {11, 18}};
        for (int[] w : walls) {
            blocks.fill(w[0], 64, w[1], w[0], 65, w[1], STONE);
        }
        blocks.fill(9, 66, 18, 11, 66, 21, STONE).clear(11, 66, 21);
        assertEquals(Optional.of(pos(11.5, 64.0, 21.5)), resolve(HEAD, null, blocks));
    }

    @Test
    void skipsLavaAndMagmaNeighbours() {
        HomePosition player = new HomePosition("survival", 12.0, 64.0, 20.5, 0f, 0f);
        FakeBlocks blocks = room().set(11, 64, 20, LAVA).set(11, 63, 21, MAGMA).set(11, 63, 19, MAGMA);
        HomePosition stand = resolve(FOOT, player, blocks).orElseThrow();
        assertTrue(stand.x() != 11.5 || stand.z() == 18.5, "stood next to a hazard: " + stand);
        assertEquals(HomeSafety.Verdict.SAFE, HomeSafety.check(Home.atBed(stand, FOOT), blocks, true));
    }

    @Test
    void fallsBackToTopOfBedWhenSurroundedButHeadroomIsClear() {
        FakeBlocks blocks = room().fill(9, 64, 18, 11, 65, 21, STONE).bed(FOOT, HEAD).clear(10, 65, 19).clear(10, 65, 20);
        assertEquals(Optional.of(pos(10.5, 64.5625, 20.5)), resolve(FOOT, null, blocks));
    }

    @Test
    void noSafeSpotWhenEnclosedUnderALowCeiling() {
        FakeBlocks blocks = room().fill(9, 64, 18, 11, 66, 21, STONE).bed(FOOT, HEAD);
        assertEquals(Optional.empty(), resolve(FOOT, null, blocks));
    }
}
