package ac.trapaholics.grimescalation;

import io.papermc.paper.command.brigadier.BasicCommand;
import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.time.Clock;
import java.util.Arrays;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;

public final class GrimEscalateCommand implements BasicCommand {

    private static final String USAGE = "Usage: grimescalate kick <player> <group> <check> <reason...> | grimescalate test-alert";

    private final EscalationService service;
    private final UsherClient usher;
    private final Clock clock;

    public GrimEscalateCommand(EscalationService service, UsherClient usher, Clock clock) {
        this.service = service;
        this.usher = usher;
        this.clock = clock;
    }

    static boolean isConsole(CommandSender sender) {
        return sender instanceof ConsoleCommandSender || sender instanceof RemoteConsoleCommandSender;
    }

    static boolean isDirectConsole(CommandSourceStack stack) {
        return isConsole(stack.getSender()) && stack.getExecutor() == null;
    }

    @Override
    public boolean canUse(CommandSender sender) {
        return isConsole(sender);
    }

    @Override
    public void execute(CommandSourceStack stack, String[] args) {
        CommandSender sender = stack.getSender();
        if (!isDirectConsole(stack)) {
            sender.sendMessage("grimescalate can only be run from the console.");
            return;
        }
        if (args.length == 1 && args[0].equalsIgnoreCase("test-alert")) {
            if (!usher.enabled()) {
                sender.sendMessage("usher-alert-token is empty: nothing was posted.");
                return;
            }
            usher.post("**GrimEscalation test alert:** usher link OK (<t:" + Math.floorDiv(clock.millis(), 1000L) + ":f>)");
            sender.sendMessage("Test alert queued for usher.");
            return;
        }
        if (args.length >= 5 && args[0].equalsIgnoreCase("kick")) {
            String reason = String.join(" ", Arrays.copyOfRange(args, 4, args.length));
            EscalationService.Outcome outcome = service.handleKick(args[1], args[2], args[3], reason);
            sender.sendMessage("grimescalate kick " + args[1] + ": " + outcome);
            return;
        }
        sender.sendMessage(USAGE);
    }
}
