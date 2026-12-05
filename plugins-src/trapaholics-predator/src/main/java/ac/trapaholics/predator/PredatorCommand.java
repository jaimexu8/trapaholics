package ac.trapaholics.predator;

import java.time.ZoneId;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

final class PredatorCommand implements TabExecutor {
    private static final List<String> SUBCOMMANDS = List.of("summon", "dismiss", "dread", "history");
    private static final int DEFAULT_HISTORY = 10;
    private static final int MAX_HISTORY = 50;

    private final Plugin plugin;
    private final EncounterManager manager;
    private final Tags tags;
    private final Optional<EncounterJournal> journal;
    private final ZoneId timeZone;

    PredatorCommand(Plugin plugin, EncounterManager manager, Tags tags, Optional<EncounterJournal> journal,
                    ZoneId timeZone) {
        this.plugin = plugin;
        this.manager = manager;
        this.tags = tags;
        this.journal = journal;
        this.timeZone = timeZone;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length < 2) {
            return false;
        }
        if (args[0].equalsIgnoreCase("history")) {
            history(sender, args);
            return true;
        }
        Player target = Bukkit.getPlayerExact(args[1]);
        if (target == null) {
            sender.sendMessage("Player " + args[1] + " is not online.");
            return true;
        }
        switch (args[0].toLowerCase(Locale.ROOT)) {
            case "summon" -> summon(sender, target, args);
            case "dismiss" -> sender.sendMessage(manager.dismiss(target.getUniqueId())
                    ? "Dismissed The Predator from " + target.getName() + "."
                    : target.getName() + " is not being stalked.");
            case "dread" -> dread(sender, target, args);
            default -> {
                return false;
            }
        }
        return true;
    }

    private void summon(CommandSender sender, Player target, String[] args) {
        Optional<Phase> phase = args.length >= 3 ? Phase.parse(args[2]) : Optional.of(manager.phaseFor(target));
        if (phase.isEmpty()) {
            sender.sendMessage("Unknown phase " + args[2] + ".");
            return;
        }
        String message = switch (manager.start(target, phase.get(), Trigger.ADMIN)) {
            case STARTED -> "The Predator appeared for " + target.getName() + " (" + phase.get().id() + ").";
            case ALREADY_ACTIVE -> target.getName() + " is already being stalked.";
            case NO_SPOT -> "No place to stand near " + target.getName() + ".";
            case NO_MODEL -> "BetterModel has no '" + ModelBody.MODEL + "' model loaded.";
            case NO_BEDROCK_SKIN -> target.getName() + " is on Bedrock and no skin is configured.";
        };
        sender.sendMessage(message);
    }

    private void dread(CommandSender sender, Player target, String[] args) {
        if (args.length >= 3) {
            try {
                tags.setDread(target, Integer.parseInt(args[2]));
            } catch (NumberFormatException e) {
                sender.sendMessage("Dread must be a number from 0 to " + Dread.MAX + ".");
                return;
            }
        }
        sender.sendMessage(target.getName() + " dread: " + tags.dread(target) + "/" + Dread.MAX);
    }

    private void history(CommandSender sender, String[] args) {
        if (journal.isEmpty()) {
            sender.sendMessage("Encounter history is unavailable; see the server log.");
            return;
        }
        int limit = DEFAULT_HISTORY;
        if (args.length >= 3) {
            try {
                limit = Math.clamp(Integer.parseInt(args[2]), 1, MAX_HISTORY);
            } catch (NumberFormatException e) {
                sender.sendMessage("Count must be a number from 1 to " + MAX_HISTORY + ".");
                return;
            }
        }
        String name = args[1];
        journal.get().history(name, limit).whenComplete((records, error) -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (error != null) {
                plugin.getLogger().warning("Could not read encounter history: " + error);
                sender.sendMessage("Could not read encounter history; see the server log.");
            } else {
                HistoryFormat.lines(name, records, timeZone).forEach(sender::sendMessage);
            }
        }));
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        return switch (args.length) {
            case 1 -> filter(SUBCOMMANDS, args[0]);
            case 2 -> filter(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[1]);
            case 3 -> switch (args[0].toLowerCase(Locale.ROOT)) {
                case "summon" -> filter(Arrays.stream(Phase.values()).map(Phase::id).toList(), args[2]);
                case "history" -> filter(List.of("10", "25", "50"), args[2]);
                default -> List.of();
            };
            default -> List.of();
        };
    }

    private static List<String> filter(List<String> options, String prefix) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        return options.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(lower)).toList();
    }
}
