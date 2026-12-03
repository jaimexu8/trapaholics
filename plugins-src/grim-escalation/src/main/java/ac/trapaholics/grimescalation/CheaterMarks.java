package ac.trapaholics.grimescalation;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.TreeMap;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.configuration.ConfigurationSection;

public final class CheaterMarks {

    public record Breach(String check, int count, int limit) {
    }

    private final Path file;
    private final Map<String, Integer> limits;
    private final Map<UUID, String> marked = new ConcurrentHashMap<>();

    public CheaterMarks(Path file, Map<String, Integer> limits) {
        this.file = file;
        this.limits = Map.copyOf(limits);
    }

    public static Map<String, Integer> limitsFrom(ConfigurationSection section) {
        Map<String, Integer> limits = new TreeMap<>();
        ConfigurationSection limitSection = section.getConfigurationSection("marked-limits");
        if (limitSection == null) {
            return limits;
        }
        for (String check : limitSection.getKeys(false)) {
            int limit = limitSection.getInt(check);
            if (limit < 1) {
                throw new IllegalArgumentException("marked-limits." + check + " must be positive");
            }
            limits.put(check.toLowerCase(Locale.ROOT), limit);
        }
        return limits;
    }

    public void load() throws IOException {
        marked.clear();
        if (!Files.exists(file)) {
            return;
        }
        JsonObject root = JsonParser.parseString(Files.readString(file, StandardCharsets.UTF_8)).getAsJsonObject();
        for (Map.Entry<String, com.google.gson.JsonElement> e : root.entrySet()) {
            marked.put(UUID.fromString(e.getKey()), e.getValue().getAsString());
        }
    }

    public boolean mark(UUID uuid, String name) throws IOException {
        boolean added = marked.put(uuid, name) == null;
        save();
        return added;
    }

    public boolean unmark(UUID uuid) throws IOException {
        boolean removed = marked.remove(uuid) != null;
        save();
        return removed;
    }

    public boolean isMarked(UUID uuid) {
        return marked.containsKey(uuid);
    }

    public Map<UUID, String> marks() {
        return Map.copyOf(marked);
    }

    public Optional<Breach> breach(UUID uuid, List<FlagCount> snapshot) {
        if (!isMarked(uuid)) {
            return Optional.empty();
        }
        List<Breach> breaches = new ArrayList<>();
        for (FlagCount flag : snapshot) {
            Integer limit = limitFor(flag);
            if (limit != null && flag.count() >= limit) {
                breaches.add(new Breach(flag.check(), flag.count(), limit));
            }
        }
        return breaches.stream().findFirst();
    }

    private Integer limitFor(FlagCount flag) {
        Integer byName = limits.get(flag.check().toLowerCase(Locale.ROOT));
        if (byName != null) {
            return byName;
        }
        return flag.alternativeName() == null ? null : limits.get(flag.alternativeName().toLowerCase(Locale.ROOT));
    }

    private void save() throws IOException {
        JsonObject root = new JsonObject();
        marked.forEach((uuid, name) -> root.addProperty(uuid.toString(), name));
        Files.createDirectories(file.getParent());
        Files.writeString(file, new Gson().toJson(root), StandardCharsets.UTF_8);
    }
}
