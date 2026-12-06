package ac.trapaholics.rave;

import java.io.File;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

// fixtures.yml, generated with the stage schematic by scripts/rave/rave.sh stage. Every position
// is relative to the venue point: x right, y up, z forward (towards the crowd).
record Fixtures(Map<String, Group> groups, Map<String, List<int[]>> beacons, List<Prop> props) {
    static final Fixtures NONE = new Fixtures(Map.of(), Map.of(), List.of());

    // model: "laser" (projector + thin beam), "moving_head" (yoke, head and wide beam), or
    // null for a bare position (fireworks, particles, or a bare beam).
    record Group(String model, List<double[]> points) {
    }

    // axis is the direction a truss segment runs (x, y or z); yaw turns other props.
    record Prop(String model, double[] at, String axis, double yaw) {
    }

    static Fixtures load(File file, List<String> errors) {
        if (!file.isFile()) {
            errors.add("fixtures.yml is missing: the show has no fixtures");
            return NONE;
        }
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        Map<String, Group> groups = new LinkedHashMap<>();
        ConfigurationSection groupSection = yaml.getConfigurationSection("groups");
        if (groupSection != null) {
            for (String name : groupSection.getKeys(false)) {
                ConfigurationSection group = groupSection.getConfigurationSection(name);
                List<?> raw = group != null ? group.getList("points", List.of()) : groupSection.getList(name, List.of());
                String model = group != null ? group.getString("model") : null;
                groups.put(name, new Group(model, points(raw, "groups." + name, errors)));
            }
        }
        Map<String, List<int[]>> beacons = new LinkedHashMap<>();
        ConfigurationSection beaconSection = yaml.getConfigurationSection("beacons");
        if (beaconSection != null) {
            for (String name : beaconSection.getKeys(false)) {
                beacons.put(name, points(beaconSection.getList(name, List.of()), "beacons." + name, errors).stream()
                        .map(p -> new int[] {(int) Math.round(p[0]), (int) Math.round(p[1]), (int) Math.round(p[2])})
                        .toList());
            }
        }
        List<Prop> props = new ArrayList<>();
        for (Map<?, ?> raw : yaml.getMapList("props")) {
            List<double[]> at = points(raw.get("at") instanceof List<?> l ? List.of(l) : List.of(), "props", errors);
            if (!(raw.get("model") instanceof String model) || at.isEmpty()) {
                errors.add("props: expected {model, at: [x, y, z]}, got " + raw);
                continue;
            }
            Object axis = raw.get("axis");
            double yaw = raw.get("yaw") instanceof Number n ? n.doubleValue() : 0;
            props.add(new Prop(model, at.getFirst(), axis == null ? null : String.valueOf(axis), yaw));
        }
        return new Fixtures(groups, beacons, props);
    }

    private static List<double[]> points(List<?> raw, String where, List<String> errors) {
        List<double[]> points = new ArrayList<>();
        for (Object entry : raw) {
            if (entry instanceof List<?> xyz && xyz.size() == 3 && xyz.stream().allMatch(Number.class::isInstance)) {
                points.add(xyz.stream().mapToDouble(n -> ((Number) n).doubleValue()).toArray());
            } else {
                errors.add(where + ": expected [x, y, z], got " + entry);
            }
        }
        return points;
    }

    List<double[]> points(String group) {
        Group g = groups.get(group);
        return g == null ? List.of() : g.points();
    }

    List<int[]> beaconGroup(String name) {
        return beacons.getOrDefault(name, List.of());
    }
}
