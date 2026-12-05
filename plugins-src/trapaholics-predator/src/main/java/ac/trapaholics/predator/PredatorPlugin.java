package ac.trapaholics.predator;

import java.time.Clock;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Executors;
import java.util.logging.Level;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

public final class PredatorPlugin extends JavaPlugin {
    private static final String DATABASE = "encounters.db";
    private static final long REPORT_CHECK_TICKS = 10L * 60L * 20L;

    private EncounterManager manager;
    private EncounterJournal journal;
    private UsherClient usher;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        PredatorSettings settings = PredatorSettings.from(getConfig());
        ReportSettings reports = ReportSettings.from(getConfig());
        Tags tags = new Tags(this);

        usher = new UsherClient(reports.usherAlertUrl(), reports.usherAlertToken(), getLogger());
        if (!usher.enabled()) {
            getLogger().warning("report.usher-alert-token is empty: Discord reports are disabled, encounters are still recorded");
        }
        journal = openJournal(reports).orElse(null);

        manager = new EncounterManager(this, settings, tags, BedrockCheck.detect(), getLogger(),
                journal == null ? record -> { } : journal::record);

        PluginCommand command = getCommand("predator");
        if (command == null) {
            getLogger().severe("Command /predator missing from plugin.yml");
        } else {
            PredatorCommand executor = new PredatorCommand(this, manager, tags, Optional.ofNullable(journal),
                    reports.timeZone());
            command.setExecutor(executor);
            command.setTabCompleter(executor);
        }

        getServer().getPluginManager().registerEvents(new PredatorListeners(manager, tags), this);
        getServer().getScheduler().runTaskTimer(this, manager::tick, 1L, 1L);
        getServer().getScheduler().runTaskTimer(this, manager::check, settings.checkIntervalTicks(), settings.checkIntervalTicks());
        if (journal != null) {
            getServer().getScheduler().runTaskTimer(this, journal::reportIfDue, 20L, REPORT_CHECK_TICKS);
        }
    }

    @Override
    public void onDisable() {
        if (manager != null) {
            manager.shutdown();
        }
        if (journal != null) {
            journal.close();
        }
        if (usher != null) {
            usher.close();
        }
    }

    private Optional<EncounterJournal> openJournal(ReportSettings reports) {
        ExecutorService executor = Executors.newSingleThreadExecutor(r -> {
            Thread thread = new Thread(r, "trapaholics-predator-db");
            thread.setDaemon(true);
            return thread;
        });
        try {
            EncounterLog log = executor.submit(() -> EncounterLog.open(getDataFolder().toPath().resolve(DATABASE))).get();
            return Optional.of(new EncounterJournal(log, executor,
                    usher.enabled() ? usher::send : content -> true,
                    reports.interval(), Clock.systemUTC(), getLogger()));
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (ExecutionException e) {
            getLogger().log(Level.SEVERE, "Could not open " + DATABASE + ": encounters will not be recorded", e);
        }
        executor.shutdownNow();
        return Optional.empty();
    }
}
