package ac.trapaholics.rave;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ac.trapaholics.rave.show.Frame;
import org.joml.Quaternionf;
import org.joml.Vector3f;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class VenueIntegrationTest {
    @ParameterizedTest
    @ValueSource(doubles = {0, 90, 180, 270})
    void regionCoversStageAndDancefloorOnEveryFacing(double yaw) {
        Frame frame = new Frame(184.5, 62, 376.5, yaw);
        VenueRegion.Cuboid cuboid = VenueRegion.bounds(frame, -64, 319);
        assertEquals(-64, cuboid.minY());
        assertEquals(319, cuboid.maxY());
        int spanA = cuboid.maxX() - cuboid.minX() + 1;
        int spanB = cuboid.maxZ() - cuboid.minZ() + 1;
        assertEquals(41 * 45, spanA * spanB);

        int[][] mustContain = {{-14, -11}, {14, -11}, {-14, 1}, {14, 1}, {0, 28}, {-20, -16}, {20, 28}};
        for (int[] local : mustContain) {
            double[] p = frame.toWorld(local[0], 0, local[1]);
            int bx = (int) Math.floor(p[0]);
            int bz = (int) Math.floor(p[2]);
            assertTrue(bx >= cuboid.minX() && bx <= cuboid.maxX(), "x of " + local[0] + "," + local[1]);
            assertTrue(bz >= cuboid.minZ() && bz <= cuboid.maxZ(), "z of " + local[0] + "," + local[1]);
        }
    }

    @ParameterizedTest
    @ValueSource(doubles = {0, 90, 180, 270})
    void djStandsOnRiserFacingOverDecksTowardCrowd(double yaw) {
        Frame frame = new Frame(184.5, 62, 376.5, yaw);
        DjNpc.Pose pose = DjNpc.pose(frame);
        double[] deck = frame.toWorld(0, 3.5, -5.5);
        assertEquals(64.5, pose.y(), 1e-6);
        assertEquals((float) yaw, pose.yaw(), 1e-4f);

        double lookX = -Math.sin(Math.toRadians(pose.yaw()));
        double lookZ = Math.cos(Math.toRadians(pose.yaw()));
        double toDeckX = deck[0] - pose.x();
        double toDeckZ = deck[2] - pose.z();
        double dist = Math.hypot(toDeckX, toDeckZ);
        assertEquals(1.5, dist, 1e-6);
        assertEquals(1.0, (lookX * toDeckX + lookZ * toDeckZ) / dist, 1e-6);
    }

    @ParameterizedTest
    @ValueSource(doubles = {0, 90, 180, 270})
    void speakerKickMovesForwardInWorldSpaceOnEveryFacing(double yaw) {
        Frame frame = new Frame(100.5, 64, -20.5, yaw);
        Quaternionf base = new Quaternionf().rotateY((float) Math.toRadians(-frame.worldYaw(0)));
        Vector3f kick = ShowDirector.speakerTranslation(base, 1.0f);

        double[] origin = frame.toWorld(0, 0, 0);
        double[] expected = frame.toWorld(0, ShowDirector.SPEAKER_LIFT, ShowDirector.SPEAKER_KICK);
        assertEquals(expected[0] - origin[0], kick.x, 1e-5, "dx at yaw " + yaw);
        assertEquals(expected[1] - origin[1], kick.y, 1e-5, "dy at yaw " + yaw);
        assertEquals(expected[2] - origin[2], kick.z, 1e-5, "dz at yaw " + yaw);
    }

    @ParameterizedTest
    @ValueSource(doubles = {0, 90, 180, 270})
    void audioEmittersMatchSpeakerStacksAndDjStandOnEveryFacing(double yaw) {
        Venue venue = new Venue("survival", 184.5, 62, 376.5, yaw);
        Frame frame = venue.frame();
        java.util.List<double[]> emitters = RavePlugin.audioEmitters(venue);
        assertEquals(3, emitters.size());
        org.junit.jupiter.api.Assertions.assertArrayEquals(frame.toWorld(-11.5, 4.0, -2.0), emitters.get(0), 1e-6);
        org.junit.jupiter.api.Assertions.assertArrayEquals(frame.toWorld(11.5, 4.0, -2.0), emitters.get(1), 1e-6);
        org.junit.jupiter.api.Assertions.assertArrayEquals(frame.toWorld(0.0, 3.5, -5.5), emitters.get(2), 1e-6);
    }

    @Test
    void lodViewRangesMatchPartRole() {
        assertEquals(ClientEntities.BEAM_VIEW_RANGE, ClientEntities.viewRange("laser_beam"));
        assertEquals(ClientEntities.BEAM_VIEW_RANGE, ClientEntities.viewRange("spot_beam"));
        assertEquals(ClientEntities.STRUCTURE_VIEW_RANGE, ClientEntities.viewRange("truss"));
        assertEquals(ClientEntities.STRUCTURE_VIEW_RANGE, ClientEntities.viewRange("speaker"));
        assertEquals(ClientEntities.DETAIL_VIEW_RANGE, ClientEntities.viewRange("dj_deck"));
        assertEquals(ClientEntities.DETAIL_VIEW_RANGE, ClientEntities.viewRange("laser_emitter"));
        assertEquals(ClientEntities.DETAIL_VIEW_RANGE, ClientEntities.viewRange("moving_head"));
    }
}
