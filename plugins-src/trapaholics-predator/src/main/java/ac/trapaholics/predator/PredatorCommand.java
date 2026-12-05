package ac.trapaholics.predator;

import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;

final class PredatorCommand implements TabExecutor {
    private static final List<String> SUBCOMMANDS = List.of("summon", "dismiss", "dread");

    private final EncounterManager manager;
    private final Tags tags;

    PredatorCommand(EncounterManager manager, Tags tags) {
        this.manager = manager;
        this.tags = tags;
    }

    @Override
    public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
        if (args.length < 2) {
            return false;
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
        String message = switch (manager.start(target, phase.get())) {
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

    @Override
    public List<String> onTabComplete(CommandSender sender, Command command, String label, String[] args) {
        return switch (args.length) {
            case 1 -> filter(SUBCOMMANDS, args[0]);
            case 2 -> filter(Bukkit.getOnlinePlayers().stream().map(Player::getName).toList(), args[1]);
            case 3 -> args[0].equalsIgnoreCase("summon")
                    ? filter(Arrays.stream(Phase.values()).map(Phase::id).toList(), args[2])
                    : List.of();
            default -> List.of();
        };
    }

    private static List<String> filter(List<String> options, String prefix) {
        String lower = prefix.toLowerCase(Locale.ROOT);
        return options.stream().filter(o -> o.toLowerCase(Locale.ROOT).startsWith(lower)).toList();
    }
}
