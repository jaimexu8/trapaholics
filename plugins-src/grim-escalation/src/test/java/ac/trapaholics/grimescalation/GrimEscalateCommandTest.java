package ac.trapaholics.grimescalation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import io.papermc.paper.command.brigadier.CommandSourceStack;
import java.io.InputStream;
import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicReference;
import java.util.logging.Logger;
import org.bukkit.command.BlockCommandSender;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.command.RemoteConsoleCommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

class GrimEscalateCommandTest {

    private static final long T0 = 1_800_000_000_000L;

    private static <T extends CommandSender> T senderProxy(Class<T> iface, boolean op, List<String> messages) {
        return iface.cast(Proxy.newProxyInstance(
                iface.getClassLoader(),
                new Class<?>[] {iface},
                (proxy, method, args) -> switch (method.getName()) {
                    case "sendMessage" -> {
                        if (args != null && args.length == 1 && args[0] instanceof String s) {
                            messages.add(s);
                        }
                        yield null;
                    }
                    case "isOp", "hasPermission" -> op;
                    case "toString" -> iface.getSimpleName() + "Proxy";
                    default -> defaultValue(method.getReturnType());
                }));
    }

    private static Entity entityProxy() {
        return (Entity) Proxy.newProxyInstance(
                Entity.class.getClassLoader(),
                new Class<?>[] {Entity.class},
                (proxy, method, args) -> defaultValue(method.getReturnType()));
    }

    private static CommandSourceStack stackProxy(CommandSender sender, Entity executor) {
        return (CommandSourceStack) Proxy.newProxyInstance(
                CommandSourceStack.class.getClassLoader(),
                new Class<?>[] {CommandSourceStack.class},
                (proxy, method, args) -> switch (method.getName()) {
                    case "getSender" -> sender;
                    case "getExecutor" -> executor;
                    default -> defaultValue(method.getReturnType());
                });
    }

    private static Object defaultValue(Class<?> type) {
        if (type == boolean.class) {
            return false;
        }
        if (type == int.class) {
            return 0;
        }
        if (type == long.class) {
            return 0L;
        }
        if (type == double.class) {
            return 0.0;
        }
        return null;
    }

    @Test
    void canUseAllowsConsoleAndRconOnly() {
        TestClock clock = new TestClock(T0);
        EscalationConfig config = new EscalationConfig("", "", 2, 24, 12, 300);
        EscalationService service = new EscalationService(clock, config, new KickLedger(), new FlagContext(300_000), new FakePlatform());
        try (UsherClient usher = new UsherClient("http://127.0.0.1:1/alert", "", Logger.getAnonymousLogger())) {
            GrimEscalateCommand cmd = new GrimEscalateCommand(service, usher, clock);
            assertTrue(cmd.canUse(senderProxy(ConsoleCommandSender.class, true, new ArrayList<>())));
            assertTrue(cmd.canUse(senderProxy(RemoteConsoleCommandSender.class, true, new ArrayList<>())));
            assertFalse(cmd.canUse(senderProxy(Player.class, true, new ArrayList<>())));
            assertFalse(cmd.canUse(senderProxy(Player.class, false, new ArrayList<>())));
            assertFalse(cmd.canUse(senderProxy(BlockCommandSender.class, true, new ArrayList<>())));
        }
    }

    @Test
    void executeAllowsDirectConsoleAndRcon() {
        TestClock clock = new TestClock(T0);
        FakePlatform platform = new FakePlatform();
        platform.join("Cheater");
        EscalationConfig config = new EscalationConfig("", "", 2, 24, 12, 300);
        EscalationService service = new EscalationService(clock, config, new KickLedger(), new FlagContext(300_000), platform);
        try (UsherClient usher = new UsherClient("http://127.0.0.1:1/alert", "", Logger.getAnonymousLogger())) {
            GrimEscalateCommand cmd = new GrimEscalateCommand(service, usher, clock);

            List<String> consoleMsgs = new ArrayList<>();
            ConsoleCommandSender console = senderProxy(ConsoleCommandSender.class, true, consoleMsgs);
            cmd.execute(stackProxy(console, null), new String[] {"kick", "Cheater", "Combat", "Aim", "Unfair", "combat", "advantage"});
            assertEquals(1, platform.kicks.size());
            assertEquals("Unfair combat advantage", platform.kicks.get(0).reason());
            assertEquals(List.of("grimescalate kick Cheater: KICKED"), consoleMsgs);

            List<String> rconMsgs = new ArrayList<>();
            RemoteConsoleCommandSender rcon = senderProxy(RemoteConsoleCommandSender.class, true, rconMsgs);
            cmd.execute(stackProxy(rcon, null), new String[] {"test-alert"});
            assertEquals(List.of("usher-alert-token is empty: nothing was posted."), rconMsgs);
        }
    }

    @Test
    void executeRejectsOpPlayerAndProxiedEntityExecutor() {
        TestClock clock = new TestClock(T0);
        FakePlatform platform = new FakePlatform();
        platform.join("Cheater");
        EscalationConfig config = new EscalationConfig("", "", 2, 24, 12, 300);
        EscalationService service = new EscalationService(clock, config, new KickLedger(), new FlagContext(300_000), platform);
        try (UsherClient usher = new UsherClient("http://127.0.0.1:1/alert", "", Logger.getAnonymousLogger())) {
            GrimEscalateCommand cmd = new GrimEscalateCommand(service, usher, clock);

            List<String> playerMsgs = new ArrayList<>();
            Player opPlayer = senderProxy(Player.class, true, playerMsgs);
            cmd.execute(stackProxy(opPlayer, opPlayer), new String[] {"kick", "Cheater", "Combat", "Aim", "bad"});
            assertEquals(List.of("grimescalate can only be run from the console."), playerMsgs);
            assertTrue(platform.kicks.isEmpty());

            List<String> proxiedMsgs = new ArrayList<>();
            RemoteConsoleCommandSender rcon = senderProxy(RemoteConsoleCommandSender.class, true, proxiedMsgs);
            cmd.execute(stackProxy(rcon, entityProxy()), new String[] {"kick", "Cheater", "Combat", "Aim", "bad"});
            assertEquals(List.of("grimescalate can only be run from the console."), proxiedMsgs);
            assertTrue(platform.kicks.isEmpty());
        }
    }

    @Test
    void pluginYmlDoesNotRestrictCommandWithDefaultFalsePermission() throws Exception {
        try (InputStream in = GrimEscalationPlugin.class.getResourceAsStream("/plugin.yml")) {
            assertNotNull(in);
            YamlConfiguration yaml = new YamlConfiguration();
            yaml.loadFromString(new String(in.readAllBytes(), StandardCharsets.UTF_8));
            assertFalse(yaml.contains("commands.grimescalate.permission"));
            assertFalse(yaml.contains("permissions.grimescalation.use"));
        }
    }

    @Test
    void banPlayerUsesFourArgOverloadWithKickTrue() {
        AtomicReference<Method> invoked = new AtomicReference<>();
        AtomicReference<Object[]> invokedArgs = new AtomicReference<>();
        Player player = (Player) Proxy.newProxyInstance(
                Player.class.getClassLoader(),
                new Class<?>[] {Player.class},
                (proxy, method, args) -> {
                    if (method.getName().equals("ban")) {
                        invoked.set(method);
                        invokedArgs.set(args);
                    }
                    return defaultValue(method.getReturnType());
                });

        GrimEscalationPlugin.banPlayer(player, "Cheating detected", Duration.ofHours(12));

        Method method = invoked.get();
        assertNotNull(method, "Player.ban was not called");
        assertEquals(4, method.getParameterCount(), "Must call 4-arg Player.ban overload that disconnects online players");
        assertEquals(boolean.class, method.getParameterTypes()[3]);
        assertEquals("Cheating detected", invokedArgs.get()[0]);
        assertEquals(Duration.ofHours(12), invokedArgs.get()[1]);
        assertEquals("GrimEscalation", invokedArgs.get()[2]);
        assertEquals(Boolean.TRUE, invokedArgs.get()[3]);
    }
}
