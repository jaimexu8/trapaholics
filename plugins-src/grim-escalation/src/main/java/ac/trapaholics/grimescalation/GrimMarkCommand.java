package ac.trapaholics.grimescalation;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.io.IOException;
import java.util.Optional;
import java.util.UUID;
import java.util.function.Function;
import org.bukkit.command.CommandSender;

public final class GrimMarkCommand implements BasicCommand {

    private static final String USAGE = "Usage: grimmark add <player> | grimmark remove <player> | grimmark list";

    private final CheaterMarks marks;
    private final Function<String, Optional<EscalationService.OnlinePlayer>> resolver;

    public GrimMarkCommand(CheaterMarks marks, Function<String, Optional<EscalationService.OnlinePlayer>> resolver) {
        this.marks = marks;
        this.resolver = resolver;
    }

    @Override
    public boolean canUse(CommandSender sender) {
        return GrimEscalateCommand.isConsole(sender);
    }

    @Override
    public void execute(CommandSourceStack stack, String[] args) {
        CommandSender sender = stack.getSender();
        if (!GrimEscalateCommand.isDirectConsole(stack)) {
            sender.sendMessage("grimmark can only be run from the console.");
            return;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("list")) {
            if (marks.marks().isEmpty()) {
                sender.sendMessage("No marked players.");
            }
            marks.marks().forEach((uuid, name) -> sender.sendMessage(name + " (" + uuid + ")"));
            return;
        }
        if (args.length == 2 && (args[0].equalsIgnoreCase("add") || args[0].equalsIgnoreCase("remove"))) {
            Optional<EscalationService.OnlinePlayer> player = resolver.apply(args[1]);
            if (player.isEmpty()) {
                sender.sendMessage("Unknown player " + args[1] + " (must be online or have joined before).");
                return;
            }
            UUID uuid = player.get().uuid();
            String name = player.get().name();
            try {
                if (args[0].equalsIgnoreCase("add")) {
                    sender.sendMessage(marks.mark(uuid, name) ? "Marked " + name + "." : name + " was already marked.");
                } else {
                    sender.sendMessage(marks.unmark(uuid) ? "Unmarked " + name + "." : name + " was not marked.");
                }
            } catch (IOException e) {
                sender.sendMessage("Could not save marks: " + e.getMessage());
            }
            return;
        }
        sender.sendMessage(USAGE);
    }
}
