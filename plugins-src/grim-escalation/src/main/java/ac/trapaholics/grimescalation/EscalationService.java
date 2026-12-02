package ac.trapaholics.grimescalation;

import java.time.Clock;
import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.OptionalInt;
import java.util.Set;
import java.util.UUID;

public final class EscalationService {

    public record OnlinePlayer(UUID uuid, String name) {
    }

    public enum Outcome {
        IGNORED_OFFLINE, IGNORED_DUPLICATE, KICKED, BANNED
    }

    public interface Platform {
        Optional<OnlinePlayer> findOnline(String name);

        void kick(UUID uuid, String reason);

        void ban(UUID uuid, String reason, Duration duration);

        void post(String content);

        void persist(String ledgerJson);

        GroupRules groupRules();
    }

    private final Clock clock;
    private final EscalationConfig config;
    private final EscalationPolicy policy;
    private final KickLedger ledger;
    private final FlagContext flags;
    private final MessageBuilder messages;
    private final Platform platform;
    private final Set<UUID> kickedThisSession = new HashSet<>();

    public EscalationService(Clock clock, EscalationConfig config, KickLedger ledger, FlagContext flags, Platform platform) {
        this.clock = clock;
        this.config = config;
        this.policy = new EscalationPolicy(clock, config.kicksBeforeBan(), config.kickWindow());
        this.ledger = ledger;
        this.flags = flags;
        this.messages = new MessageBuilder(config);
        this.platform = platform;
    }

    public void onJoin(UUID uuid) {
        kickedThisSession.remove(uuid);
        flags.clear(uuid);
    }

    public void onQuit(UUID uuid) {
        kickedThisSession.remove(uuid);
        flags.clear(uuid);
    }

    public Outcome handleKick(String playerName, String group, String check, String reason) {
        Optional<OnlinePlayer> online = platform.findOnline(playerName);
        if (online.isEmpty()) {
            return Outcome.IGNORED_OFFLINE;
        }
        UUID uuid = online.get().uuid();
        String name = online.get().name();
        if (!kickedThisSession.add(uuid)) {
            return Outcome.IGNORED_DUPLICATE;
        }

        long now = clock.millis();
        ledger.recordKick(uuid, name, new KickRecord(now, group, check, reason));
        ledger.prune(now);
        List<KickRecord> windowKicks = ledger.kicksSince(uuid, policy.windowStart(now));
        boolean ban = policy.shouldBan(windowKicks.stream().map(KickRecord::at).toList(), now);
        long banUntil = now + config.banDuration().toMillis();
        if (ban) {
            ledger.recordBan(uuid, new BanRecord(now, banUntil));
        }
        platform.persist(ledger.toJson());

        List<FlagCount> flagSnapshot = flags.snapshot(uuid, now);
        GroupRules rules = platform.groupRules();
        OptionalInt groupFlags = rules.flagsInGroup(group, flagSnapshot);
        OptionalInt threshold = rules.threshold(group);
        KickReport report = new KickReport(uuid, name, group, check, reason, now, flagSnapshot,
                groupFlags, threshold, windowKicks, ban, banUntil);

        platform.post(messages.kick(report));
        if (ban) {
            platform.ban(uuid, config.banReason(), config.banDuration());
            platform.post(messages.ban(report));
            return Outcome.BANNED;
        }
        platform.kick(uuid, reason);
        return Outcome.KICKED;
    }
}
