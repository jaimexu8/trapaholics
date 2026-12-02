package ac.trapaholics.grimescalation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
import java.util.UUID;
import java.util.stream.Collectors;
import org.junit.jupiter.api.Test;

class MessageBuilderTest {

    private static final UUID UUID1 = UUID.fromString("11111111-2222-3333-4444-555555555555");
    private static final long KICK1 = 1796088461_000L;
    private static final long KICK2 = 1796089114_000L;
    private static final long BAN_UNTIL = 1796132314_000L;

    private final EscalationConfig config = new EscalationConfig("", "tok", 2, 24, 12, 300);
    private final MessageBuilder builder = new MessageBuilder(config);

    private static List<FlagCount> brapFlags() {
        return List.of(new FlagCount("FastBreak", 26), new FlagCount("AimDuplicateLook", 10),
                new FlagCount("RotationPlace", 4), new FlagCount("PositionPlace", 3),
                new FlagCount("PositionBreakB", 2), new FlagCount("AirLiquidPlace", 2));
    }

    private static List<KickRecord> brapKicks() {
        return List.of(new KickRecord(KICK1, "Misc", "FastBreak", "Suspicious activity"),
                new KickRecord(KICK2, "Combat", "AimDuplicateLook", "Unfair combat advantage"));
    }

    private static KickReport brapReport() {
        return new KickReport(UUID1, "BrapChimp", "Combat", "AimDuplicateLook", "Unfair combat advantage", KICK2,
                brapFlags(), OptionalInt.of(10), OptionalInt.of(10), brapKicks(), true, BAN_UNTIL);
    }

    @Test
    void kickMessageMatchesSection6Example() {
        String expected = """
                **Grim kick:** BrapChimp (`11111111-2222-3333-4444-555555555555`)
                Reason shown: Unfair combat advantage
                Triggered by: Combat group, AimDuplicateLook (10 Combat flags in 5 min, kick threshold 10)
                Flags in last 5 min: FastBreak 26, AimDuplicateLook 10, RotationPlace 4, PositionPlace 3, PositionBreakB 2, AirLiquidPlace 2
                Grim kicks in last 24h: 2
                - <t:1796088461:f> Misc (FastBreak)
                - <t:1796089114:f> Combat (AimDuplicateLook)
                Result: 2nd kick in 24h, 12h ban applied""";
        assertEquals(expected, builder.kick(brapReport()));
    }

    @Test
    void banMessageMatchesSection6Example() {
        String expected = """
                **Grim ban:** BrapChimp (`11111111-2222-3333-4444-555555555555`) banned for 12 hours, until <t:1796132314:f> (<t:1796132314:R>)
                Cause: 2 Grim kicks within 24h
                - <t:1796088461:f> Misc (FastBreak): Suspicious activity
                - <t:1796089114:f> Combat (AimDuplicateLook): Unfair combat advantage
                Flags in last 5 min: FastBreak 26, AimDuplicateLook 10, RotationPlace 4, PositionPlace 3, PositionBreakB 2, AirLiquidPlace 2
                Undo: `/unban BrapChimp`""";
        assertEquals(expected, builder.ban(brapReport()));
    }

    @Test
    void firstKickMessageMatchesSection6Wording() {
        KickReport r = new KickReport(UUID1, "XsisT_", "Simulation", "Simulation", "Unfair movement advantage",
                1796088750_000L, List.of(new FlagCount("Simulation", 400), new FlagCount("GroundSpoof", 7)),
                OptionalInt.of(400), OptionalInt.of(400),
                List.of(new KickRecord(1796088750_000L, "Simulation", "Simulation", "Unfair movement advantage")),
                false, 0);
        String msg = builder.kick(r);
        assertTrue(msg.startsWith("**Grim kick:** XsisT\\_ (`11111111-2222-3333-4444-555555555555`)\n"), msg);
        assertTrue(msg.contains("Flags in last 5 min: Simulation 400, GroundSpoof 7\n"), msg);
        assertTrue(msg.contains("Grim kicks in last 24h: 1\n"), msg);
        assertTrue(msg.endsWith("Result: kicked (1 of 2 before a 12h ban)"), msg);
    }

    @Test
    void triggerLineOmitsCountsWhenGroupIsUnknown() {
        KickReport r = new KickReport(UUID1, "P", "Combat", "Aim", "r", KICK2, List.of(), OptionalInt.empty(),
                OptionalInt.empty(), brapKicks(), false, 0);
        String msg = builder.kick(r);
        assertTrue(msg.contains("Triggered by: Combat group, Aim\n"), msg);
        assertTrue(msg.contains("Flags in last 5 min: none\n"), msg);
    }

    @Test
    void ordinalsHandleTeensAndSuffixes() {
        assertEquals("1st", MessageBuilder.ordinal(1));
        assertEquals("2nd", MessageBuilder.ordinal(2));
        assertEquals("3rd", MessageBuilder.ordinal(3));
        assertEquals("4th", MessageBuilder.ordinal(4));
        assertEquals("11th", MessageBuilder.ordinal(11));
        assertEquals("12th", MessageBuilder.ordinal(12));
        assertEquals("13th", MessageBuilder.ordinal(13));
        assertEquals("21st", MessageBuilder.ordinal(21));
        assertEquals("112th", MessageBuilder.ordinal(112));
    }

    @Test
    void singularHourWording() {
        MessageBuilder one = new MessageBuilder(new EscalationConfig("", "t", 2, 24, 1, 300));
        assertTrue(one.ban(brapReport()).contains("banned for 1 hour, until"));
    }

    private static List<FlagCount> manyFlags(int n) {
        List<FlagCount> flags = new ArrayList<>();
        for (int i = 0; i < n; i++) {
            flags.add(new FlagCount("VeryLongCheckNameNumber" + i, 1000 - i));
        }
        return flags;
    }

    private static String flagLine(String msg) {
        return msg.lines().filter(l -> l.startsWith("Flags in last 5 min: ")).findFirst().orElseThrow();
    }

    private static String fullFlags(int n) {
        return manyFlags(n).stream().map(f -> f.check() + " " + f.count()).collect(Collectors.joining(", "));
    }

    @Test
    void kickMessageNeverExceeds2000CharsAndKeepsHeader() {
        for (int n : new int[] {30, 31, 45, 60, 100, 500}) {
            KickReport base = brapReport();
            KickReport r = new KickReport(base.uuid(), base.name(), base.group(), base.check(), base.reason(),
                    base.atMs(), manyFlags(n), base.groupFlags(), base.threshold(), base.windowKicks(), true,
                    base.banUntilMs());
            String msg = builder.kick(r);
            assertTrue(msg.length() <= 2000, "n=" + n + " len=" + msg.length());
            assertTrue(msg.startsWith("**Grim kick:** BrapChimp (`11111111-2222-3333-4444-555555555555`)\n"
                    + "Reason shown: Unfair combat advantage\n"
                    + "Triggered by: Combat group, AimDuplicateLook (10 Combat flags in 5 min, kick threshold 10)\n"), "n=" + n);
            assertTrue(msg.endsWith("Result: 2nd kick in 24h, 12h ban applied"), "n=" + n);
            assertTrue(msg.contains("VeryLongCheckNameNumber0 1000, "), "n=" + n);
            int fullLength = msg.length() - flagLine(msg).length() + ("Flags in last 5 min: " + fullFlags(n)).length();
            assertEquals(fullLength > 2000, msg.contains(", +"), "n=" + n);
        }
    }

    @Test
    void banMessageNeverExceeds2000CharsAndKeepsHeaderAndUndo() {
        for (int n : new int[] {30, 45, 100, 500}) {
            KickReport base = brapReport();
            KickReport r = new KickReport(base.uuid(), base.name(), base.group(), base.check(), base.reason(),
                    base.atMs(), manyFlags(n), base.groupFlags(), base.threshold(), base.windowKicks(), true,
                    base.banUntilMs());
            String msg = builder.ban(r);
            assertTrue(msg.length() <= 2000, "n=" + n + " len=" + msg.length());
            assertTrue(msg.startsWith("**Grim ban:** BrapChimp (`11111111-2222-3333-4444-555555555555`) banned for 12 hours, until <t:1796132314:f> (<t:1796132314:R>)\nCause: 2 Grim kicks within 24h\n"), "n=" + n);
            assertTrue(msg.endsWith("Undo: `/unban BrapChimp`"), "n=" + n);
        }
    }

    @Test
    void shortFlagListIsNotTruncated() {
        String msg = builder.kick(brapReport());
        assertFalse(msg.contains("more"), msg);
    }

    @Test
    void truncationReportsHowManyFlagsWereDropped() {
        KickReport base = brapReport();
        List<FlagCount> flags = manyFlags(100);
        KickReport r = new KickReport(base.uuid(), base.name(), base.group(), base.check(), base.reason(),
                base.atMs(), flags, base.groupFlags(), base.threshold(), base.windowKicks(), true, base.banUntilMs());
        String msg = builder.kick(r);
        String line = msg.lines().filter(l -> l.startsWith("Flags in last 5 min: ")).findFirst().orElseThrow();
        int shown = line.split(", ").length - 1;
        assertTrue(line.endsWith(", +" + (100 - shown) + " more"), line);
        assertTrue(shown >= 1 && shown < 100);
    }

    @Test
    void escapesDiscordMarkdownInPlayerNamesAndBackticksUndo() {
        KickReport underscore = new KickReport(UUID1, "_a_b_", "Combat", "AimDuplicateLook", "Unfair combat advantage",
                KICK2, brapFlags(), OptionalInt.of(10), OptionalInt.of(10), brapKicks(), true, BAN_UNTIL);
        String kickMsg = builder.kick(underscore);
        String banMsg = builder.ban(underscore);
        assertTrue(kickMsg.startsWith("**Grim kick:** \\_a\\_b\\_ (`11111111-2222-3333-4444-555555555555`)\n"), kickMsg);
        assertTrue(banMsg.startsWith("**Grim ban:** \\_a\\_b\\_ (`11111111-2222-3333-4444-555555555555`) banned for 12 hours"), banMsg);
        assertTrue(banMsg.endsWith("Undo: `/unban _a_b_`"), banMsg);

        assertEquals("a\\\\b\\*c\\_d\\~e\\`f\\|g\\>h", MessageBuilder.escapeMarkdown("a\\b*c_d~e`f|g>h"));
    }

    @Test
    void oversizedReasonCapsReasonWithoutCuttingHeaderOrResultOrUndo() {
        String hugeReason = "Reason ".repeat(400);
        List<KickRecord> kicks = List.of(
                new KickRecord(KICK1, "Misc", "FastBreak", hugeReason),
                new KickRecord(KICK2, "Combat", "AimDuplicateLook", hugeReason));
        KickReport r = new KickReport(UUID1, "BrapChimp", "Combat", "AimDuplicateLook", hugeReason, KICK2,
                brapFlags(), OptionalInt.of(10), OptionalInt.of(10), kicks, true, BAN_UNTIL);

        String kickMsg = builder.kick(r);
        assertTrue(kickMsg.length() <= 2000, "kick len=" + kickMsg.length());
        assertTrue(kickMsg.startsWith("**Grim kick:** BrapChimp (`11111111-2222-3333-4444-555555555555`)\n"), kickMsg);
        assertTrue(kickMsg.endsWith("Result: 2nd kick in 24h, 12h ban applied"), kickMsg);
        assertTrue(kickMsg.contains("Reason shown: Reason "), kickMsg);
        assertTrue(kickMsg.contains("...\n"), kickMsg);
        assertFalse(kickMsg.contains("earlier"), kickMsg);

        String banMsg = builder.ban(r);
        assertTrue(banMsg.length() <= 2000, "ban len=" + banMsg.length());
        assertTrue(banMsg.startsWith("**Grim ban:** BrapChimp (`11111111-2222-3333-4444-555555555555`) banned for 12 hours, until <t:1796132314:f> (<t:1796132314:R>)\n"), banMsg);
        assertTrue(banMsg.endsWith("Undo: `/unban BrapChimp`"), banMsg);
        assertTrue(banMsg.contains("..."), banMsg);
        assertFalse(banMsg.contains("earlier"), banMsg);
    }

    @Test
    void longKickHistoryDropsOldestWithEarlierMarker() {
        List<KickRecord> kicks = new ArrayList<>();
        for (int i = 0; i < 80; i++) {
            kicks.add(new KickRecord(KICK1 + i * 1000L, "Combat", "Check" + i, "Unfair combat advantage"));
        }
        KickReport r = new KickReport(UUID1, "BrapChimp", "Combat", "Check79", "Unfair combat advantage",
                KICK1 + 79_000L, brapFlags(), OptionalInt.of(10), OptionalInt.of(10), kicks, true, BAN_UNTIL);

        String kickMsg = builder.kick(r);
        assertTrue(kickMsg.length() <= 2000, "kick len=" + kickMsg.length());
        assertTrue(kickMsg.startsWith("**Grim kick:** BrapChimp (`11111111-2222-3333-4444-555555555555`)\n"), kickMsg);
        assertTrue(kickMsg.endsWith("Result: 80th kick in 24h, 12h ban applied"), kickMsg);
        assertTrue(kickMsg.contains("- +") && kickMsg.contains(" earlier\n"), kickMsg);
        assertTrue(kickMsg.contains("Check79"), kickMsg);
        assertFalse(kickMsg.contains("(Check0)"), kickMsg);

        String banMsg = builder.ban(r);
        assertTrue(banMsg.length() <= 2000, "ban len=" + banMsg.length());
        assertTrue(banMsg.startsWith("**Grim ban:** BrapChimp (`11111111-2222-3333-4444-555555555555`) banned for 12 hours, until <t:1796132314:f> (<t:1796132314:R>)\n"), banMsg);
        assertTrue(banMsg.endsWith("Undo: `/unban BrapChimp`"), banMsg);
        assertTrue(banMsg.contains("- +") && banMsg.contains(" earlier\n"), banMsg);
        assertTrue(banMsg.contains("Check79"), banMsg);
        assertFalse(banMsg.contains("(Check0)"), banMsg);
    }

    @Test
    void combinedOversizedReasonsAndLongHistoryPreserveProtectedLines() {
        String longReason = "Bad movement ".repeat(60);
        List<KickRecord> kicks = new ArrayList<>();
        for (int i = 0; i < 60; i++) {
            kicks.add(new KickRecord(KICK1 + i * 1000L, "Simulation", "Sim" + i, longReason));
        }
        KickReport r = new KickReport(UUID1, "_a_b_", "Simulation", "Sim59", longReason,
                KICK1 + 59_000L, manyFlags(50), OptionalInt.of(400), OptionalInt.of(400), kicks, true, BAN_UNTIL);

        String kickMsg = builder.kick(r);
        assertTrue(kickMsg.length() <= 2000, "kick len=" + kickMsg.length());
        assertTrue(kickMsg.startsWith("**Grim kick:** \\_a\\_b\\_ (`11111111-2222-3333-4444-555555555555`)\n"), kickMsg);
        assertTrue(kickMsg.endsWith("Result: 60th kick in 24h, 12h ban applied"), kickMsg);
        assertTrue(kickMsg.contains(" earlier\n"), kickMsg);

        String banMsg = builder.ban(r);
        assertTrue(banMsg.length() <= 2000, "ban len=" + banMsg.length());
        assertTrue(banMsg.startsWith("**Grim ban:** \\_a\\_b\\_ (`11111111-2222-3333-4444-555555555555`) banned for 12 hours, until <t:1796132314:f> (<t:1796132314:R>)\n"), banMsg);
        assertTrue(banMsg.endsWith("Undo: `/unban _a_b_`"), banMsg);
        assertTrue(banMsg.contains(" earlier\n"), banMsg);
    }

    private static void assertValidTokensAndSurrogates(String s) {
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isHighSurrogate(c)) {
                assertTrue(i + 1 < s.length() && Character.isLowSurrogate(s.charAt(i + 1)),
                        "unpaired high surrogate at " + i);
                i++;
            } else {
                assertFalse(Character.isLowSurrogate(c), "unpaired low surrogate at " + i);
            }
        }
        int idx = 0;
        while ((idx = s.indexOf("<t:", idx)) != -1) {
            int close = s.indexOf('>', idx);
            assertTrue(close > idx, "unclosed <t: token at " + idx + " in: " + s);
            String token = s.substring(idx, close + 1);
            assertTrue(token.matches("<t:-?\\d+(?::[tTdDfFR])?>"), "broken timestamp token: " + token);
            idx = close + 1;
        }
    }

    @Test
    void truncationNeverSplitsTimestampTokenOrSurrogatePair() {
        String withTimestamp = "prefix <t:1796088461:f> middle <t:1796132314:R> suffix";
        for (int max = 0; max <= withTimestamp.length(); max++) {
            String out = MessageBuilder.truncateSafe(withTimestamp, max);
            assertTrue(out.length() <= max, "max=" + max + " out=" + out);
            assertValidTokensAndSurrogates(out);
        }

        String withEmoji = "a\uD83D\uDE00b\uD83D\uDE00\uD83D\uDE00c";
        for (int max = 0; max <= withEmoji.length(); max++) {
            String out = MessageBuilder.truncateSafe(withEmoji, max);
            assertTrue(out.length() <= max, "max=" + max + " out=" + out);
            assertValidTokensAndSurrogates(out);
        }

        String tokenReason = "at <t:1796088461:f> ".repeat(150);
        String emojiReason = "x" + "\uD83D\uDE00".repeat(1200);
        for (String reason : List.of(tokenReason, emojiReason)) {
            List<KickRecord> kicks = List.of(
                    new KickRecord(KICK1, "Misc", "FastBreak", reason),
                    new KickRecord(KICK2, "Combat", "AimDuplicateLook", reason));
            KickReport r = new KickReport(UUID1, "BrapChimp", "Combat", "AimDuplicateLook", reason, KICK2,
                    brapFlags(), OptionalInt.of(10), OptionalInt.of(10), kicks, true, BAN_UNTIL);
            String kickMsg = builder.kick(r);
            String banMsg = builder.ban(r);
            assertTrue(kickMsg.length() <= 2000);
            assertTrue(banMsg.length() <= 2000);
            assertValidTokensAndSurrogates(kickMsg);
            assertValidTokensAndSurrogates(banMsg);
        }
    }
}
