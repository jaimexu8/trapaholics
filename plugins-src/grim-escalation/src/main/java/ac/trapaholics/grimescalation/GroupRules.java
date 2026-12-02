package ac.trapaholics.grimescalation;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.OptionalInt;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;

public final class GroupRules {

    private static final Pattern KICK_LINE =
            Pattern.compile("^\\s*(\\d+):\\d+\\s+grimescalate\\s+kick\\s+\\S+\\s+(\\S+)\\b.*$");

    private record Rule(List<String> includes, List<String> excludes, OptionalInt threshold) {

        boolean matches(String check) {
            String name = check.toLowerCase(Locale.ROOT);
            return includes.stream().anyMatch(name::contains) && excludes.stream().noneMatch(name::contains);
        }
    }

    public static final GroupRules EMPTY = new GroupRules(Map.of());

    private final Map<String, Rule> rules;

    private GroupRules(Map<String, Rule> rules) {
        this.rules = rules;
    }

    public static GroupRules parse(String punishmentsYaml) throws InvalidConfigurationException {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(punishmentsYaml);
        var section = yaml.getConfigurationSection("Punishments");
        if (section == null) {
            return EMPTY;
        }
        Map<String, Rule> parsed = new HashMap<>();
        Map<String, Integer> thresholds = new HashMap<>();
        for (String group : section.getKeys(false)) {
            for (String command : section.getStringList(group + ".commands")) {
                Matcher m = KICK_LINE.matcher(command);
                if (m.matches()) {
                    thresholds.put(m.group(2), Integer.parseInt(m.group(1)));
                }
            }
        }
        for (String group : section.getKeys(false)) {
            List<String> includes = new ArrayList<>();
            List<String> excludes = new ArrayList<>();
            for (String check : section.getStringList(group + ".checks")) {
                String lower = check.toLowerCase(Locale.ROOT);
                if (lower.startsWith("!")) {
                    excludes.add(lower.substring(1));
                } else {
                    includes.add(lower);
                }
            }
            Integer threshold = thresholds.get(group);
            parsed.put(group, new Rule(includes, excludes, threshold == null ? OptionalInt.empty() : OptionalInt.of(threshold)));
        }
        return new GroupRules(Map.copyOf(parsed));
    }

    public OptionalInt threshold(String group) {
        Rule rule = rules.get(group);
        return rule == null ? OptionalInt.empty() : rule.threshold();
    }

    public OptionalInt flagsInGroup(String group, List<FlagCount> flags) {
        Rule rule = rules.get(group);
        if (rule == null) {
            return OptionalInt.empty();
        }
        return OptionalInt.of(flags.stream().filter(f -> rule.matches(f.check())).mapToInt(FlagCount::count).sum());
    }
}
