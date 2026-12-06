package ac.trapaholics.rave;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

// fixtures.yml in the data folder. `groups` are effect positions relative to the venue (x right,
// y up, z forward); `beacons` are absolute block positions of real beacons whose beam is recolored.
record Fixtures(Map<String, List<double[]>> groups, Map<String, List<int[]>> beacons) {
    static Fixtures load(File file, List<String> errors) {
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        Map<String, List<double[]>> groups = readSection(yaml.getConfigurationSection("groups"), "groups", errors);
        Map<String, List<int[]>> beacons = new LinkedHashMap<>();
        readSection(yaml.getConfigurationSection("beacons"), "beacons", errors).forEach((name, positions) ->
                beacons.put(name, positions.stream()
                        .map(xyz -> new int[] {(int) Math.floor(xyz[0]), (int) Math.floor(xyz[1]), (int) Math.floor(xyz[2])})
                        .toList()));
        return new Fixtures(groups, beacons);
    }

    private static Map<String, List<double[]>> readSection(ConfigurationSection section, String what, List<String> errors) {
        Map<String, List<double[]>> result = new LinkedHashMap<>();
        if (section == null) {
            return result;
        }
        for (String name : section.getKeys(false)) {
            List<double[]> positions = new ArrayList<>();
            for (Object entry : section.getList(name, List.of())) {
                if (entry instanceof List<?> xyz && xyz.size() == 3 && xyz.stream().allMatch(Number.class::isInstance)) {
                    positions.add(xyz.stream().mapToDouble(n -> ((Number) n).doubleValue()).toArray());
                } else {
                    errors.add(what + "." + name + ": expected [x, y, z], got " + entry);
                }
            }
            result.put(name, positions);
        }
        return result;
    }

    List<double[]> group(String name) {
        return groups.getOrDefault(name, List.of());
    }

    List<int[]> beaconGroup(String name) {
        return beacons.getOrDefault(name, List.of());
    }

    static void addBeacon(File file, String group, int x, int y, int z) throws IOException {
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        List<Object> list = new ArrayList<>(yaml.getList("beacons." + group, List.of()));
        list.add(List.of(x, y, z));
        yaml.set("beacons." + group, list);
        yaml.save(file);
    }

    static void clearBeacons(File file, String group) throws IOException {
        YamlConfiguration yaml = YamlConfiguration.loadConfiguration(file);
        yaml.set("beacons." + group, List.of());
        yaml.save(file);
    }
}
