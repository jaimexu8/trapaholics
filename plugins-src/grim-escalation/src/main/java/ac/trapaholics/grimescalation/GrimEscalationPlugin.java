package ac.trapaholics.grimescalation;

import ac.grim.grimac.api.GrimAPIProvider;
import ac.grim.grimac.api.GrimAbstractAPI;
import ac.grim.grimac.api.event.events.FlagEvent;
import ac.grim.grimac.api.event.events.GrimReloadEvent;
import ac.grim.grimac.api.plugin.GrimPlugin;
import java.io.IOException;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Level;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;

public final class GrimEscalationPlugin extends JavaPlugin implements Listener, EscalationService.Platform {

    private final Clock clock = Clock.systemUTC();
    private EscalationConfig config;
    private LedgerStore store;
    private UsherClient usher;
    private FlagContext flags;
    private EscalationService service;
    private GrimAbstractAPI grimApi;
    private GrimPlugin grimPlugin;
    private GroupRulesCache groupRulesCache;
    private CheaterMarks marks;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        try {
            config = EscalationConfig.from(getConfig());
        } catch (IllegalArgumentException e) {
            getLogger().severe("Invalid config.yml: " + e.getMessage());
            getServer().getPluginManager().disablePlugin(this);
            return;
        }
        if (!config.hasToken()) {
            getLogger().warning("usher-alert-token is empty: Discord alerts are disabled, kicks and bans still apply");
        }

        Path ledgerFile = getDataFolder().toPath().resolve("kicks.json");
        store = new LedgerStore(ledgerFile, getLogger(), clock);
        KickLedger ledger;
        try {
            ledger = store.load();
        } catch (IOException | RuntimeException e) {
            getLogger().log(Level.SEVERE, "Could not read " + ledgerFile + ", starting with an empty ledger", e);
            ledger = new KickLedger();
        }
        ledger.prune(clock.millis());

        usher = new UsherClient(config.usherAlertUrl(), config.usherAlertToken(), getLogger());
        flags = new FlagContext(config.flagContext().toMillis());
        Path punishmentsFile = getDataFolder().toPath().getParent().resolve("GrimAC").resolve("punishments.yml");
        groupRulesCache = new GroupRulesCache(punishmentsFile, getLogger());
        groupRulesCache.refresh();
        service = new EscalationService(clock, config, ledger, flags, this);

        try {
            marks = new CheaterMarks(getDataFolder().toPath().resolve("marks.json"), CheaterMarks.limitsFrom(getConfig()));
            marks.load();
        } catch (IOException | RuntimeException e) {
            getLogger().log(Level.SEVERE, "Invalid marks setup, disabling", e);
            getServer().getPluginManager().disablePlugin(this);
            return;
        }

        grimApi = GrimAPIProvider.get();
        grimPlugin = grimApi.getGrimPlugin(this);
        grimApi.getEventBus().get(FlagEvent.class).onFlagSupplier(grimPlugin, (user, check, verbose, cancelled) -> {
            if (!cancelled) {
                String checkName = check.getCheckName();
                if (checkName != null) {
                    UUID uuid = user.getUniqueId();
                    long now = clock.millis();
                    flags.record(uuid, checkName, check.getAlternativeName(), now);
                    marks.breach(uuid, flags.snapshot(uuid, now)).ifPresent(breach ->
                            Bukkit.getScheduler().runTask(this, () -> service.handleKick(user.getName(), "Marked",
                                    breach.check(), "Unfair advantage")));
                }
            }
            return cancelled;
        });
        grimApi.getEventBus().get(GrimReloadEvent.class).onReload(grimPlugin, success -> {
            if (success) {
                groupRulesCache.refresh();
            }
        });

        getServer().getPluginManager().registerEvents(this, this);
        registerCommand("grimescalate", "Console-only entry point for GrimAC punishment commands.",
                new GrimEscalateCommand(service, usher, clock));
        registerCommand("grimmark", "Console-only: mark players for early anticheat kicks.",
                new GrimMarkCommand(marks, this::resolvePlayer));
    }

    @Override
    public void onDisable() {
        if (grimApi != null && grimPlugin != null) {
            grimApi.getEventBus().unregisterAllListeners(grimPlugin);
        }
        if (usher != null) {
            usher.close();
        }
        if (store != null) {
            store.close();
        }
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent event) {
        service.onJoin(event.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        service.onQuit(event.getPlayer().getUniqueId());
    }

    @Override
    public Optional<EscalationService.OnlinePlayer> findOnline(String name) {
        Player player = Bukkit.getPlayerExact(name);
        return player == null
                ? Optional.empty()
                : Optional.of(new EscalationService.OnlinePlayer(player.getUniqueId(), player.getName()));
    }

    private Optional<EscalationService.OnlinePlayer> resolvePlayer(String name) {
        OfflinePlayer player = Bukkit.getPlayerExact(name);
        if (player == null) {
            player = Bukkit.getOfflinePlayerIfCached(name);
        }
        return player == null || player.getName() == null
                ? Optional.empty()
                : Optional.of(new EscalationService.OnlinePlayer(player.getUniqueId(), player.getName()));
    }

    @Override
    public void kick(UUID uuid, String reason) {
        Player player = Bukkit.getPlayer(uuid);
        if (player != null) {
            player.kick(Component.text(reason));
        }
    }

    static void banPlayer(Player player, String reason, Duration duration) {
        player.ban(reason, duration, "GrimEscalation", true);
    }

    @Override
    public void ban(UUID uuid, String reason, Duration duration) {
        Player player = Bukkit.getPlayer(uuid);
        if (player != null) {
            banPlayer(player, reason, duration);
        }
    }

    @Override
    public void post(String content) {
        usher.post(content);
    }

    @Override
    public void persist(String ledgerJson) {
        store.save(ledgerJson);
    }

    @Override
    public GroupRules groupRules() {
        return groupRulesCache == null ? GroupRules.EMPTY : groupRulesCache.get();
    }
}
