package ac.trapaholics.grimescalation;

import ac.grim.grimac.api.GrimAPIProvider;
import ac.grim.grimac.api.GrimAbstractAPI;
import ac.grim.grimac.api.event.events.FlagEvent;
import ac.grim.grimac.api.plugin.GrimPlugin;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import net.kyori.adventure.text.Component;

public final class GrimEscalationPlugin extends JavaPlugin implements Listener, EscalationService.Platform {

    private final Clock clock = Clock.systemUTC();
    private EscalationConfig config;
    private LedgerStore store;
    private UsherClient usher;
    private FlagContext flags;
    private EscalationService service;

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
        store = new LedgerStore(ledgerFile, getLogger());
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
        service = new EscalationService(clock, config, ledger, flags, this);

        GrimAbstractAPI api = GrimAPIProvider.get();
        GrimPlugin grim = api.getGrimPlugin(this);
        api.getEventBus().get(FlagEvent.class).onFlagSupplier(grim, (user, check, verbose, cancelled) -> {
            if (!cancelled) {
                flags.record(user.getUniqueId(), check.getCheckName(), clock.millis());
            }
            return cancelled;
        });

        getServer().getPluginManager().registerEvents(this, this);
        GrimEscalateCommand command = new GrimEscalateCommand(service, usher, clock);
        getCommand("grimescalate").setExecutor(command);
    }

    @Override
    public void onDisable() {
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
        flags.clear(event.getPlayer().getUniqueId());
    }

    @Override
    public Optional<EscalationService.OnlinePlayer> findOnline(String name) {
        Player player = Bukkit.getPlayerExact(name);
        return player == null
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

    @Override
    public void ban(UUID uuid, String reason, Duration duration) {
        Player player = Bukkit.getPlayer(uuid);
        if (player != null) {
            player.ban(reason, duration, "GrimEscalation");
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
        Path punishments = getDataFolder().toPath().getParent().resolve("GrimAC").resolve("punishments.yml");
        try {
            return GroupRules.parse(Files.readString(punishments));
        } catch (IOException | InvalidConfigurationException | RuntimeException e) {
            getLogger().warning("Could not read " + punishments + " for group context: " + e.getMessage());
            return GroupRules.EMPTY;
        }
    }
}
