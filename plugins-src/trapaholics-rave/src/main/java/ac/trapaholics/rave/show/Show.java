package ac.trapaholics.rave.show;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;

public record Show(List<Cue> cues) {
    public static final Show EMPTY = new Show(List.of());

    public Show {
        cues = cues.stream().sorted(Comparator.comparingLong(Cue::atMs)).toList();
    }

    // Parses the `cues` list of a show file. Every problem is reported; bad cues are dropped.
    public static Show parse(List<Map<?, ?>> raw, List<String> errors) {
        List<Cue> cues = new ArrayList<>();
        for (int i = 0; i < raw.size(); i++) {
            try {
                cues.add(parseCue(new Fields(raw.get(i))));
            } catch (IllegalArgumentException e) {
                errors.add("cue " + (i + 1) + ": " + e.getMessage());
            }
        }
        return new Show(cues);
    }

    private static Cue parseCue(Fields f) {
        long at = f.millis("t");
        String fixtures = f.string("fixtures");
        String effect = f.string("effect");
        return switch (effect) {
            case "laser" -> laser(f, at, fixtures);
            case "beacon" -> {
                String color = f.string("color");
                if (!color.equals("off") && !Colors.isDye(color)) {
                    throw new IllegalArgumentException("beacon color must be a dye color or off: " + color);
                }
                yield new Cue.Beacon(at, fixtures, color);
            }
            case "firework" -> new Cue.Firework(at, fixtures,
                    f.enumValue("shape", Cue.Shape.class, Cue.Shape.BALL_LARGE),
                    f.colors("colors", true), f.colors("fade", false),
                    f.number("height", 20), f.bool("trail", false), f.bool("flicker", false));
            case "particles" -> new Cue.Particles(at, fixtures,
                    f.string("type"), (int) f.number("count", 20), f.number("spread", 1), f.number("speed", 0),
                    f.has("color") ? Colors.parseRgb(f.string("color")) : null, (float) f.number("size", 1.5));
            default -> throw new IllegalArgumentException("unknown effect " + effect);
        };
    }

    private static Cue.Laser laser(Fields f, long at, String fixtures) {
        String color = f.string("color");
        if (!color.equals("off") && !Colors.isDye(color)) {
            throw new IllegalArgumentException("laser color must be a dye color or off: " + color);
        }
        Cue.Motion motion = f.enumValue("motion", Cue.Motion.class, Cue.Motion.AIM);
        double yawFrom;
        double yawTo;
        long periodMs = 0;
        if (motion == Cue.Motion.SWEEP) {
            List<Double> yaw = f.pair("yaw");
            yawFrom = yaw.get(0);
            yawTo = yaw.get(1);
            if (Math.abs(yawTo - yawFrom) >= 180) {
                throw new IllegalArgumentException("sweep must span less than 180 degrees");
            }
            periodMs = f.millis("period");
            if (periodMs < 200) {
                throw new IllegalArgumentException("period must be at least 0.2 seconds");
            }
        } else {
            yawFrom = f.number("yaw", 0);
            yawTo = yawFrom;
        }
        long duration = f.has("duration") ? f.millis("duration") : Cue.Laser.FOREVER;
        return new Cue.Laser(at, fixtures, color, motion, yawFrom, yawTo, f.number("pitch", -45),
                f.number("spread", 0), periodMs, f.number("phase", 0), duration,
                f.number("length", 80), f.number("width", 0.15), f.bool("glow", false));
    }

    private record Fields(Map<?, ?> map) {
        boolean has(String key) {
            return map.containsKey(key);
        }

        Object require(String key) {
            Object value = map.get(key);
            if (value == null) {
                throw new IllegalArgumentException("missing " + key);
            }
            return value;
        }

        String string(String key) {
            return String.valueOf(require(key)).toLowerCase(Locale.ROOT);
        }

        double number(String key) {
            if (require(key) instanceof Number n) {
                return n.doubleValue();
            }
            throw new IllegalArgumentException(key + " must be a number");
        }

        double number(String key, double fallback) {
            return has(key) ? number(key) : fallback;
        }

        long millis(String key) {
            double seconds = number(key);
            if (seconds < 0) {
                throw new IllegalArgumentException(key + " must not be negative");
            }
            return Math.round(seconds * 1000);
        }

        boolean bool(String key, boolean fallback) {
            if (!has(key)) {
                return fallback;
            }
            if (map.get(key) instanceof Boolean b) {
                return b;
            }
            throw new IllegalArgumentException(key + " must be true or false");
        }

        <E extends Enum<E>> E enumValue(String key, Class<E> type, E fallback) {
            if (!has(key)) {
                return fallback;
            }
            try {
                return Enum.valueOf(type, string(key).toUpperCase(Locale.ROOT));
            } catch (IllegalArgumentException e) {
                throw new IllegalArgumentException("unknown " + key + " " + map.get(key));
            }
        }

        List<Double> pair(String key) {
            if (require(key) instanceof List<?> list && list.size() == 2
                    && list.get(0) instanceof Number a && list.get(1) instanceof Number b) {
                return List.of(a.doubleValue(), b.doubleValue());
            }
            throw new IllegalArgumentException(key + " must be [from, to]");
        }

        List<Integer> colors(String key, boolean required) {
            if (!required && !has(key)) {
                return List.of();
            }
            Object value = require(key);
            List<?> list = value instanceof List<?> l ? l : List.of(value);
            if (list.isEmpty()) {
                throw new IllegalArgumentException(key + " must not be empty");
            }
            return list.stream().map(c -> Colors.parseRgb(String.valueOf(c).toLowerCase(Locale.ROOT))).toList();
        }
    }
}
