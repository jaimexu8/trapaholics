package ac.trapaholics.grimescalation;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

public final class KickLedger {

    public static final long RETENTION_MS = Duration.ofDays(7).toMillis();

    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    private static final class Entry {
        String name;
        final List<KickRecord> kicks = new ArrayList<>();
        BanRecord lastBan;
    }

    private final Map<UUID, Entry> players = new LinkedHashMap<>();

    public synchronized void recordKick(UUID uuid, String name, KickRecord kick) {
        Entry entry = players.computeIfAbsent(uuid, k -> new Entry());
        entry.name = name;
        entry.kicks.add(kick);
    }

    public synchronized void recordBan(UUID uuid, BanRecord ban) {
        Entry entry = players.computeIfAbsent(uuid, k -> new Entry());
        entry.lastBan = ban;
    }

    public synchronized List<KickRecord> kicksSince(UUID uuid, long sinceMs) {
        Entry entry = players.get(uuid);
        if (entry == null) {
            return List.of();
        }
        return entry.kicks.stream().filter(k -> k.at() >= sinceMs).toList();
    }

    public synchronized Optional<BanRecord> lastBan(UUID uuid) {
        Entry entry = players.get(uuid);
        return entry == null ? Optional.empty() : Optional.ofNullable(entry.lastBan);
    }

    public synchronized Optional<String> lastKnownName(UUID uuid) {
        Entry entry = players.get(uuid);
        return entry == null ? Optional.empty() : Optional.ofNullable(entry.name);
    }

    public synchronized void prune(long nowMs) {
        long cutoff = nowMs - RETENTION_MS;
        players.values().removeIf(entry -> {
            entry.kicks.removeIf(k -> k.at() < cutoff);
            if (entry.lastBan != null && entry.lastBan.at() < cutoff) {
                entry.lastBan = null;
            }
            return entry.kicks.isEmpty() && entry.lastBan == null;
        });
    }

    public synchronized String toJson() {
        JsonObject root = new JsonObject();
        JsonObject all = new JsonObject();
        players.forEach((uuid, entry) -> {
            JsonObject p = new JsonObject();
            p.addProperty("name", entry.name);
            JsonArray kicks = new JsonArray();
            for (KickRecord k : entry.kicks) {
                JsonObject o = new JsonObject();
                o.addProperty("at", k.at());
                o.addProperty("group", k.group());
                o.addProperty("check", k.check());
                o.addProperty("reason", k.reason());
                kicks.add(o);
            }
            p.add("kicks", kicks);
            if (entry.lastBan != null) {
                JsonObject b = new JsonObject();
                b.addProperty("at", entry.lastBan.at());
                b.addProperty("until", entry.lastBan.until());
                p.add("lastBan", b);
            }
            all.add(uuid.toString(), p);
        });
        root.add("players", all);
        return GSON.toJson(root);
    }

    public static KickLedger fromJson(String json) {
        KickLedger ledger = new KickLedger();
        JsonElement parsed = GSON.fromJson(json, JsonElement.class);
        if (parsed == null || !parsed.isJsonObject()) {
            throw new JsonParseException("ledger root must be an object");
        }
        JsonObject all = parsed.getAsJsonObject().getAsJsonObject("players");
        if (all == null) {
            return ledger;
        }
        for (Map.Entry<String, JsonElement> e : all.entrySet()) {
            UUID uuid = UUID.fromString(e.getKey());
            JsonObject p = e.getValue().getAsJsonObject();
            Entry entry = new Entry();
            entry.name = p.has("name") && !p.get("name").isJsonNull() ? p.get("name").getAsString() : null;
            for (JsonElement ke : p.getAsJsonArray("kicks")) {
                JsonObject k = ke.getAsJsonObject();
                entry.kicks.add(new KickRecord(
                        k.get("at").getAsLong(),
                        k.get("group").getAsString(),
                        k.get("check").getAsString(),
                        k.get("reason").getAsString()));
            }
            if (p.has("lastBan") && p.get("lastBan").isJsonObject()) {
                JsonObject b = p.getAsJsonObject("lastBan");
                entry.lastBan = new BanRecord(b.get("at").getAsLong(), b.get("until").getAsLong());
            }
            ledger.players.put(uuid, entry);
        }
        return ledger;
    }
}
