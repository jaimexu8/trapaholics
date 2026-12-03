package ac.trapaholics.spawn;

import java.nio.file.Path;
import org.bukkit.Bukkit;
import org.bukkit.command.PluginCommand;
import org.bukkit.plugin.java.JavaPlugin;

public final class TrapaholicsSpawnPlugin extends JavaPlugin {
    private static final String[] COMMANDS = {"spawn", "home", "sethome", "delhome"};

    @Override
    public void onEnable() {
        Path homesDir = getDataFolder().toPath().resolve("homes");
        HomeStore homeStore = new HomeStore(homesDir, getLogger());
        MultiverseSpawnLookup spawnLookup = new MultiverseSpawnLookup(getLogger());
        SpawnHomeService service = new SpawnHomeService(
                homeStore,
                spawnLookup,
                worldName -> Bukkit.getWorld(worldName) != null,
                home -> HomeSafety.check(
                        home,
                        new BukkitBlocks(Bukkit.getWorld(home.position().world())),
                        !spawnLookup.isFlightWorld(home.position().world()))
        );
        VanillaRespawn vanillaRespawn = new VanillaRespawn();

        SpawnHomeCommands executor = new SpawnHomeCommands(service, vanillaRespawn, getLogger());
        for (String name : COMMANDS) {
            PluginCommand cmd = getCommand(name);
            if (cmd == null) {
                getLogger().severe("Command /" + name + " missing from plugin.yml");
                continue;
            }
            cmd.setExecutor(executor);
            cmd.setTabCompleter(executor);
        }

        getServer().getPluginManager().registerEvents(
                new SpawnHomeListeners(service, homeStore, vanillaRespawn, getLogger()),
                this
        );
    }
}
