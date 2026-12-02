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
import java.util.logging.Logger;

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
        return fromJson(json, null);
    }

    public static KickLedger fromJson(String json, Logger logger) {
        KickLedger ledger = new KickLedger();
        JsonElement parsed = GSON.fromJson(json, JsonElement.class);
        if (parsed == null || !parsed.isJsonObject()) {
            throw new JsonParseException("ledger root must be an object");
        }
        JsonElement playersEl = parsed.getAsJsonObject().get("players");
        if (playersEl == null || playersEl.isJsonNull()) {
            return ledger;
        }
        if (!playersEl.isJsonObject()) {
            throw new JsonParseException("ledger players must be an object");
        }
        JsonObject all = playersEl.getAsJsonObject();
        for (Map.Entry<String, JsonElement> e : all.entrySet()) {
            UUID uuid;
            try {
                uuid = UUID.fromString(e.getKey());
            } catch (IllegalArgumentException ex) {
                warn(logger, "Skipping ledger entry with invalid UUID: " + e.getKey());
                continue;
            }
            if (!e.getValue().isJsonObject()) {
                warn(logger, "Skipping malformed ledger entry for " + uuid);
                continue;
            }
            JsonObject p = e.getValue().getAsJsonObject();
            Entry entry = new Entry();
            entry.name = getString(p, "name");
            JsonElement kicksEl = p.get("kicks");
            if (kicksEl != null && !kicksEl.isJsonNull()) {
                if (kicksEl.isJsonArray()) {
                    for (JsonElement ke : kicksEl.getAsJsonArray()) {
                        KickRecord kick = parseKick(ke);
                        if (kick != null) {
                            entry.kicks.add(kick);
                        } else {
                            warn(logger, "Skipping malformed kick record for " + uuid);
                        }
                    }
                } else {
                    warn(logger, "Skipping malformed kicks list for " + uuid);
                }
            }
            JsonElement banEl = p.get("lastBan");
            if (banEl != null && !banEl.isJsonNull()) {
                BanRecord ban = parseBan(banEl);
                if (ban != null) {
                    entry.lastBan = ban;
                } else {
                    warn(logger, "Skipping malformed lastBan record for " + uuid);
                }
            }
            ledger.players.put(uuid, entry);
        }
        return ledger;
    }

    private static KickRecord parseKick(JsonElement el) {
        if (el == null || !el.isJsonObject()) {
            return null;
        }
        JsonObject k = el.getAsJsonObject();
        Long at = getLong(k, "at");
        String group = getString(k, "group");
        String check = getString(k, "check");
        String reason = getString(k, "reason");
        if (at == null || group == null || check == null || reason == null) {
            return null;
        }
        return new KickRecord(at, group, check, reason);
    }

    private static BanRecord parseBan(JsonElement el) {
        if (el == null || !el.isJsonObject()) {
            return null;
        }
        JsonObject b = el.getAsJsonObject();
        Long at = getLong(b, "at");
        Long until = getLong(b, "until");
        if (at == null || until == null) {
            return null;
        }
        return new BanRecord(at, until);
    }

    private static Long getLong(JsonObject o, String key) {
        JsonElement el = o.get(key);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isNumber()) {
            return null;
        }
        try {
            return el.getAsLong();
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static String getString(JsonObject o, String key) {
        JsonElement el = o.get(key);
        if (el == null || !el.isJsonPrimitive() || !el.getAsJsonPrimitive().isString()) {
            return null;
        }
        return el.getAsString();
    }

    private static void warn(Logger logger, String message) {
        if (logger != null) {
            logger.warning(message);
        }
    }
}
