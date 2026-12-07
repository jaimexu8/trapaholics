package ac.trapaholics.rave;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import ac.trapaholics.rave.show.Frame;
import com.sk89q.worldedit.math.BlockVector3;
import com.sk89q.worldedit.math.Vector3;
import com.sk89q.worldedit.math.transform.AffineTransform;
import com.sk89q.worldedit.regions.CuboidRegion;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.zip.GZIPInputStream;
import org.junit.jupiter.api.Test;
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

    @ParameterizedTest
    @ValueSource(doubles = {0, 90, 180, 270})
    void stageWorldBoundsMatchSchematicVolumeOnEveryFacing(double yaw) {
        Venue venue = new Venue("survival", 100.5, 64, -20.5, yaw);
        AffineTransform rotation = new AffineTransform().rotateY(-yaw);
        Vector3 a = rotation.apply(Vector3.at(-14, -1, -11));
        Vector3 b = rotation.apply(Vector3.at(14, 12, 1));
        int ax = venue.blockX() + (int) Math.round(a.x());
        int ay = venue.blockY() + (int) Math.round(a.y());
        int az = venue.blockZ() + (int) Math.round(a.z());
        int bx = venue.blockX() + (int) Math.round(b.x());
        int by = venue.blockY() + (int) Math.round(b.y());
        int bz = venue.blockZ() + (int) Math.round(b.z());
        CuboidRegion bounds = new CuboidRegion(
                BlockVector3.at(Math.min(ax, bx), Math.min(ay, by), Math.min(az, bz)),
                BlockVector3.at(Math.max(ax, bx), Math.max(ay, by), Math.max(az, bz)));
        assertEquals(29L * 14L * 13L, bounds.getVolume());

        Frame frame = venue.frame();
        for (int[] corner : new int[][] {{-14, -1, -11}, {14, 12, 1}, {-14, 0, 1}, {14, 12, -11}}) {
            double[] w = frame.toWorld(corner[0], corner[1], corner[2]);
            assertTrue(bounds.contains(BlockVector3.at(
                    (int) Math.floor(w[0]), (int) Math.floor(w[1]), (int) Math.floor(w[2]))));
        }
    }

    @Test
    void everyBeaconInStageSchemHasIronPyramidAndClearSky() throws IOException {
        File schemFile = findRepoFile("config/minecraft/plugins/trapaholics-rave/stage.schem");
        File fixturesFile = findRepoFile("config/minecraft/plugins/trapaholics-rave/fixtures.yml");
        assertNotNull(schemFile, "stage.schem must be available to test");
        assertNotNull(fixturesFile, "fixtures.yml must be available to test");
        Schem schem = Schem.read(schemFile);
        List<String> errors = new ArrayList<>();
        Fixtures fixtures = Fixtures.load(fixturesFile, errors);
        assertEquals(List.of(), errors);
        List<int[]> beacons = fixtures.beaconGroup("beacons");
        assertEquals(4, beacons.size());

        for (int[] b : beacons) {
            int r = b[0];
            int u = b[1];
            int f = b[2];
            assertEquals("minecraft:beacon", schem.blockAt(r, u, f), "beacon at " + r + "," + u + "," + f);
            for (int dr = -1; dr <= 1; dr++) {
                for (int df = -1; df <= 1; df++) {
                    assertEquals("minecraft:iron_block", schem.blockAt(r + dr, u - 1, f + df),
                            "pyramid under beacon (" + r + "," + f + ") at (" + (r + dr) + "," + (u - 1) + "," + (f + df) + ")");
                }
            }
            for (int above = u + 1; above <= schem.maxU(); above++) {
                assertEquals("minecraft:air", schem.blockAt(r, above, f),
                        "sky column above beacon (" + r + "," + f + ") at u=" + above);
            }
        }
    }

    private static File findRepoFile(String rel) {
        for (Path dir = Path.of("").toAbsolutePath(); dir != null; dir = dir.getParent()) {
            File candidate = dir.resolve(rel).toFile();
            if (candidate.isFile()) {
                return candidate;
            }
        }
        return null;
    }

    private record Schem(int width, int height, int length, int offX, int offY, int offZ,
                         Map<Integer, String> palette, int[] blocks) {
        int maxU() {
            return offY + height - 1;
        }

        String blockAt(int r, int u, int f) {
            int x = -r - offX;
            int y = u - offY;
            int z = f - offZ;
            int idx = (y * length + z) * width + x;
            return palette.get(blocks[idx]);
        }

        static Schem read(File file) throws IOException {
            try (DataInputStream in = new DataInputStream(new GZIPInputStream(new FileInputStream(file)))) {
                int rootTag = in.readUnsignedByte();
                assertEquals(10, rootTag);
                readString(in);
                @SuppressWarnings("unchecked")
                Map<String, Object> root = (Map<String, Object>) readCompound(in);
                @SuppressWarnings("unchecked")
                Map<String, Object> s = root.containsKey("Schematic")
                        ? (Map<String, Object>) root.get("Schematic")
                        : root;
                int width = ((Short) s.get("Width")).intValue();
                int height = ((Short) s.get("Height")).intValue();
                int length = ((Short) s.get("Length")).intValue();
                int[] offset = (int[]) s.get("Offset");
                @SuppressWarnings("unchecked")
                Map<String, Object> blocksTag = (Map<String, Object>) s.get("Blocks");
                @SuppressWarnings("unchecked")
                Map<String, Object> rawPalette = (Map<String, Object>) blocksTag.get("Palette");
                Map<Integer, String> palette = new HashMap<>();
                rawPalette.forEach((state, id) -> palette.put((Integer) id, state));
                byte[] data = (byte[]) blocksTag.get("Data");
                int[] decoded = new int[width * height * length];
                int pos = 0;
                for (int i = 0; i < decoded.length; i++) {
                    int val = 0;
                    int shift = 0;
                    while (true) {
                        int b = data[pos++] & 0xFF;
                        val |= (b & 0x7F) << shift;
                        if ((b & 0x80) == 0) {
                            break;
                        }
                        shift += 7;
                    }
                    decoded[i] = val;
                }
                return new Schem(width, height, length, offset[0], offset[1], offset[2], palette, decoded);
            }
        }

        private static Map<String, Object> readCompound(DataInputStream in) throws IOException {
            Map<String, Object> map = new HashMap<>();
            while (true) {
                int tag = in.readUnsignedByte();
                if (tag == 0) {
                    return map;
                }
                String name = readString(in);
                map.put(name, readPayload(in, tag));
            }
        }

        private static Object readPayload(DataInputStream in, int tag) throws IOException {
            return switch (tag) {
                case 1 -> in.readByte();
                case 2 -> in.readShort();
                case 3 -> in.readInt();
                case 4 -> in.readLong();
                case 5 -> in.readFloat();
                case 6 -> in.readDouble();
                case 7 -> {
                    byte[] bytes = new byte[in.readInt()];
                    in.readFully(bytes);
                    yield bytes;
                }
                case 8 -> readString(in);
                case 9 -> {
                    int elemTag = in.readUnsignedByte();
                    int len = in.readInt();
                    List<Object> list = new ArrayList<>(len);
                    for (int i = 0; i < len; i++) {
                        list.add(readPayload(in, elemTag));
                    }
                    yield list;
                }
                case 10 -> readCompound(in);
                case 11 -> {
                    int[] ints = new int[in.readInt()];
                    for (int i = 0; i < ints.length; i++) {
                        ints[i] = in.readInt();
                    }
                    yield ints;
                }
                default -> throw new IOException("Unsupported NBT tag " + tag);
            };
        }

        private static String readString(DataInputStream in) throws IOException {
            byte[] bytes = new byte[in.readUnsignedShort()];
            in.readFully(bytes);
            return new String(bytes, StandardCharsets.UTF_8);
        }
    }
}
