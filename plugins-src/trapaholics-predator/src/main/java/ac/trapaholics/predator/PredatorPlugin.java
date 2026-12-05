package ac.trapaholics.predator;

import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

public final class PredatorPlugin extends JavaPlugin {
    private EncounterManager manager;

    @Override
    public void onEnable() {
        saveDefaultConfig();
        PredatorSettings settings = PredatorSettings.from(getConfig());
        Tags tags = new Tags(this);
        manager = new EncounterManager(this, settings, tags, BedrockCheck.detect(), getLogger());

        PluginCommand command = getCommand("predator");
        if (command == null) {
            getLogger().severe("Command /predator missing from plugin.yml");
        } else {
            PredatorCommand executor = new PredatorCommand(manager, tags);
            command.setExecutor(executor);
            command.setTabCompleter(executor);
        }

        getServer().getPluginManager().registerEvents(new PredatorListeners(manager, tags), this);
        getServer().getScheduler().runTaskTimer(this, manager::tick, 1L, 1L);
        getServer().getScheduler().runTaskTimer(this, manager::check, settings.checkIntervalTicks(), settings.checkIntervalTicks());
    }

    @Override
    public void onDisable() {
        if (manager != null) {
            manager.shutdown();
        }
    }
}
