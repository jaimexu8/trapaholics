package ac.trapaholics.grimescalation;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;

final class FakePlatform implements EscalationService.Platform {

    record Ban(UUID uuid, String reason, Duration duration) {
    }

    record Kick(UUID uuid, String reason) {
    }

    final Map<String, EscalationService.OnlinePlayer> online = new HashMap<>();
    final List<Kick> kicks = new ArrayList<>();
    final List<Ban> bans = new ArrayList<>();
    final List<String> posts = new ArrayList<>();
    final List<String> persisted = new ArrayList<>();
    final List<String> events = new ArrayList<>();
    GroupRules rules = GroupRules.EMPTY;

    UUID join(String name) {
        UUID uuid = UUID.nameUUIDFromBytes(name.getBytes());
        online.put(name.toLowerCase(), new EscalationService.OnlinePlayer(uuid, name));
        return uuid;
    }

    void leave(String name) {
        online.remove(name.toLowerCase());
    }

    @Override
    public Optional<EscalationService.OnlinePlayer> findOnline(String name) {
        return Optional.ofNullable(online.get(name.toLowerCase()));
    }

    @Override
    public void kick(UUID uuid, String reason) {
        kicks.add(new Kick(uuid, reason));
        events.add("kick");
    }

    @Override
    public void ban(UUID uuid, String reason, Duration duration) {
        bans.add(new Ban(uuid, reason, duration));
        events.add("ban");
    }

    @Override
    public void post(String content) {
        posts.add(content);
        events.add("post");
    }

    @Override
    public void persist(String ledgerJson) {
        persisted.add(ledgerJson);
    }

    @Override
    public GroupRules groupRules() {
        return rules;
    }
}
