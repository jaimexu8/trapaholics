package ac.trapaholics.rave.show;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

public final class Colors {
    // Vanilla dye firework colors, so named colors look the same as dyed fireworks.
    private static final Map<String, Integer> DYES = new LinkedHashMap<>();

    static {
        DYES.put("white", 0xF0F0F0);
        DYES.put("orange", 0xEB8844);
        DYES.put("magenta", 0xC354CD);
        DYES.put("light_blue", 0x6689D3);
        DYES.put("yellow", 0xDECF2A);
        DYES.put("lime", 0x41CD34);
        DYES.put("pink", 0xD88198);
        DYES.put("gray", 0x434343);
        DYES.put("light_gray", 0xABABAB);
        DYES.put("cyan", 0x287697);
        DYES.put("purple", 0x7B2FBE);
        DYES.put("blue", 0x253192);
        DYES.put("brown", 0x51301A);
        DYES.put("green", 0x3B511A);
        DYES.put("red", 0xB3312C);
        DYES.put("black", 0x1E1B1B);
    }

    private Colors() {
    }

    public static Set<String> dyes() {
        return DYES.keySet();
    }

    public static boolean isDye(String name) {
        return DYES.containsKey(name);
    }

    public static int rgbOfDye(String name) {
        Integer rgb = DYES.get(name);
        if (rgb == null) {
            throw new IllegalArgumentException("unknown color " + name);
        }
        return rgb;
    }

    // Blends channel by channel; t is clamped to [0, 1].
    public static int lerp(int from, int to, double t) {
        double u = Math.max(0, Math.min(1, t));
        int rgb = 0;
        for (int shift = 16; shift >= 0; shift -= 8) {
            int a = from >> shift & 0xFF;
            int b = to >> shift & 0xFF;
            rgb |= (int) Math.round(a + (b - a) * u) << shift;
        }
        return rgb;
    }

    // A dye name or #rrggbb.
    public static int parseRgb(String value) {
        if (value.startsWith("#") && value.length() == 7) {
            try {
                return Integer.parseInt(value.substring(1), 16);
            } catch (NumberFormatException e) {
                throw new IllegalArgumentException("bad color " + value);
            }
        }
        return rgbOfDye(value);
    }
}
