package ac.trapaholics.rave;

import static org.junit.jupiter.api.Assertions.assertEquals;

import ac.trapaholics.rave.show.Frame;
import com.sk89q.worldedit.math.Vector3;
import com.sk89q.worldedit.math.transform.AffineTransform;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

// The schematic is stored facing south (right = -x) and pasted with StageBuilder's rotation;
// fixtures are placed with the venue Frame. Both must put a block in the same place.
class StageAlignmentTest {
    @ParameterizedTest
    @ValueSource(doubles = {0, 90, 180, 270})
    void pastedBlocksLandWhereTheFrameExpectsThem(double yaw) {
        Frame frame = new Frame(100.5, 64, -20.5, yaw);
        AffineTransform paste = new AffineTransform().rotateY(-yaw);
        int[][] points = {{-12, 1, -9}, {12, 1, -9}, {-5, 1, -10}, {3, 7, 0}, {0, 2, -7}, {0, 1, 0}, {0, 0, 1}};
        for (int[] p : points) {
            Vector3 rotated = paste.apply(Vector3.at(-p[0], p[1], p[2]));
            double[] world = frame.toWorld(p[0], p[1], p[2]);
            assertEquals(Math.floor(world[0]), 100 + Math.round(rotated.x()), "x of " + p[0] + "," + p[2]);
            assertEquals(Math.floor(world[1]), 64 + Math.round(rotated.y()));
            assertEquals(Math.floor(world[2]), -21 + Math.round(rotated.z()), "z of " + p[0] + "," + p[2]);
        }
    }
}
