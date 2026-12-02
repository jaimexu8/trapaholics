package ac.trapaholics.grimescalation;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

public final class MessageBuilder {

    public static final int MAX_CONTENT = 2000;
    private static final int REASON_CAP = 200;
    private static final Pattern TIMESTAMP_TOKEN = Pattern.compile("<t:[^>\\s]+>");

    private final EscalationConfig config;

    public MessageBuilder(EscalationConfig config) {
        this.config = config;
    }

    public String kick(KickReport r) {
        int count = r.windowKicks().size();
        String firstLine = "**Grim kick:** " + escapeMarkdown(r.name()) + " (`" + r.uuid() + "`)";
        String triggerLine = buildTriggerLine(r);
        String flagPrefix = "Flags in last " + contextLabel() + ": ";
        String minFlagLine = flagPrefix + flagList(r.flags(), 0);
        String kicksHeader = "Grim kicks in last " + config.kickWindowHours() + "h: " + count;
        String resultLine = buildResultLine(count, r.banned());

        String reason = r.reason();
        String reasonLine = "Reason shown: " + reason;
        List<String> kickLines = r.windowKicks().stream()
                .map(k -> "- " + stamp(k.at()) + " " + k.group() + " (" + k.check() + ")")
                .toList();
        int dropped = 0;

        if (kickTotalLength(firstLine, reasonLine, triggerLine, minFlagLine, kicksHeader, kickLines, dropped, resultLine) > MAX_CONTENT) {
            if (reason.length() > REASON_CAP) {
                reason = truncateSafe(reason, REASON_CAP);
                reasonLine = "Reason shown: " + reason;
            }
            while (dropped < kickLines.size()
                    && kickTotalLength(firstLine, reasonLine, triggerLine, minFlagLine, kicksHeader, kickLines, dropped, resultLine) > MAX_CONTENT) {
                dropped++;
            }
            int overflow = kickTotalLength(firstLine, reasonLine, triggerLine, minFlagLine, kicksHeader, kickLines, dropped, resultLine) - MAX_CONTENT;
            if (overflow > 0 && !reason.isEmpty()) {
                reason = truncateSafe(reason, Math.max(0, reason.length() - overflow));
                reasonLine = "Reason shown: " + reason;
            }
            overflow = kickTotalLength(firstLine, reasonLine, triggerLine, minFlagLine, kicksHeader, kickLines, dropped, resultLine) - MAX_CONTENT;
            if (overflow > 0) {
                triggerLine = truncateSafe(triggerLine, Math.max(0, triggerLine.length() - overflow));
            }
        }

        int fixedWithoutFlags = kickTotalLength(firstLine, reasonLine, triggerLine, flagPrefix, kicksHeader, kickLines, dropped, resultLine);
        String flagLine = flagPrefix + fitFlags(r.flags(), MAX_CONTENT - fixedWithoutFlags);
        return assembleKick(firstLine, reasonLine, triggerLine, flagLine, kicksHeader, kickLines, dropped, resultLine);
    }

    public String ban(KickReport r) {
        String firstLine = "**Grim ban:** " + escapeMarkdown(r.name()) + " (`" + r.uuid() + "`) banned for "
                + config.banHours() + (config.banHours() == 1 ? " hour" : " hours")
                + ", until " + stamp(r.banUntilMs()) + " (" + relative(r.banUntilMs()) + ")";
        String causeLine = "Cause: " + r.windowKicks().size() + " Grim kicks within " + config.kickWindowHours() + "h";
        String flagPrefix = "Flags in last " + contextLabel() + ": ";
        String minFlagLine = flagPrefix + flagList(r.flags(), 0);
        String undoLine = undoLine(r.name());

        List<String> kickLines = formatBanKickLines(r.windowKicks(), Integer.MAX_VALUE);
        int dropped = 0;

        if (banTotalLength(firstLine, causeLine, kickLines, dropped, minFlagLine, undoLine) > MAX_CONTENT) {
            kickLines = formatBanKickLines(r.windowKicks(), REASON_CAP);
            while (dropped < kickLines.size()
                    && banTotalLength(firstLine, causeLine, kickLines, dropped, minFlagLine, undoLine) > MAX_CONTENT) {
                dropped++;
            }
        }

        int fixedWithoutFlags = banTotalLength(firstLine, causeLine, kickLines, dropped, flagPrefix, undoLine);
        String flagLine = flagPrefix + fitFlags(r.flags(), MAX_CONTENT - fixedWithoutFlags);
        return assembleBan(firstLine, causeLine, kickLines, dropped, flagLine, undoLine);
    }

    private String buildTriggerLine(KickReport r) {
        StringBuilder sb = new StringBuilder();
        sb.append("Triggered by: ").append(r.group()).append(" group, ").append(r.check());
        if (r.groupFlags().isPresent() && r.threshold().isPresent()) {
            sb.append(" (").append(r.groupFlags().getAsInt()).append(' ').append(r.group())
                    .append(" flags in ").append(contextLabel()).append(", kick threshold ")
                    .append(r.threshold().getAsInt()).append(')');
        }
        return sb.toString();
    }

    private String buildResultLine(int count, boolean banned) {
        if (banned) {
            return "Result: " + ordinal(count) + " kick in " + config.kickWindowHours() + "h, "
                    + config.banHours() + "h ban applied";
        }
        return "Result: kicked (" + count + " of " + config.kicksBeforeBan()
                + " before a " + config.banHours() + "h ban)";
    }

    private static List<String> formatBanKickLines(List<KickRecord> kicks, int maxReasonLen) {
        return kicks.stream()
                .map(k -> "- " + stamp(k.at()) + " " + k.group() + " (" + k.check() + "): "
                        + truncateSafe(k.reason(), maxReasonLen))
                .toList();
    }

    private static int kickTotalLength(String firstLine, String reasonLine, String triggerLine, String flagLine,
            String kicksHeader, List<String> kickLines, int dropped, String resultLine) {
        return firstLine.length() + 1
                + reasonLine.length() + 1
                + triggerLine.length() + 1
                + flagLine.length() + 1
                + kicksHeader.length() + 1
                + kickLinesLength(kickLines, dropped)
                + resultLine.length();
    }

    private static int banTotalLength(String firstLine, String causeLine, List<String> kickLines, int dropped,
            String flagLine, String undoLine) {
        return firstLine.length() + 1
                + causeLine.length() + 1
                + kickLinesLength(kickLines, dropped)
                + flagLine.length() + 1
                + undoLine.length();
    }

    private static int kickLinesLength(List<String> kickLines, int dropped) {
        int len = 0;
        if (dropped > 0) {
            len += ("- +" + dropped + " earlier\n").length();
        }
        for (int i = dropped; i < kickLines.size(); i++) {
            len += kickLines.get(i).length() + 1;
        }
        return len;
    }

    private static String assembleKick(String firstLine, String reasonLine, String triggerLine, String flagLine,
            String kicksHeader, List<String> kickLines, int dropped, String resultLine) {
        StringBuilder sb = new StringBuilder();
        sb.append(firstLine).append('\n');
        sb.append(reasonLine).append('\n');
        sb.append(triggerLine).append('\n');
        sb.append(flagLine).append('\n');
        sb.append(kicksHeader).append('\n');
        appendKickLines(sb, kickLines, dropped);
        sb.append(resultLine);
        return sb.toString();
    }

    private static String assembleBan(String firstLine, String causeLine, List<String> kickLines, int dropped,
            String flagLine, String undoLine) {
        StringBuilder sb = new StringBuilder();
        sb.append(firstLine).append('\n');
        sb.append(causeLine).append('\n');
        appendKickLines(sb, kickLines, dropped);
        sb.append(flagLine).append('\n');
        sb.append(undoLine);
        return sb.toString();
    }

    private static void appendKickLines(StringBuilder sb, List<String> kickLines, int dropped) {
        if (dropped > 0) {
            sb.append("- +").append(dropped).append(" earlier\n");
        }
        for (int i = dropped; i < kickLines.size(); i++) {
            sb.append(kickLines.get(i)).append('\n');
        }
    }

    private static String fitFlags(List<FlagCount> flags, int budget) {
        if (flags.isEmpty()) {
            return "none";
        }
        for (int shown = flags.size(); shown >= 0; shown--) {
            String text = flagList(flags, shown);
            if (text.length() <= budget) {
                return text;
            }
        }
        return flagList(flags, 0);
    }

    private static String flagList(List<FlagCount> flags, int shown) {
        if (flags.isEmpty()) {
            return "none";
        }
        String joined = flags.stream().limit(shown)
                .map(f -> f.check() + " " + f.count())
                .collect(Collectors.joining(", "));
        int hidden = flags.size() - shown;
        if (hidden == 0) {
            return joined;
        }
        String more = "+" + hidden + " more";
        return joined.isEmpty() ? more : joined + ", " + more;
    }

    static String escapeMarkdown(String s) {
        StringBuilder out = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == '\\' || c == '*' || c == '_' || c == '~' || c == '`' || c == '|' || c == '>') {
                out.append('\\');
            }
            out.append(c);
        }
        return out.toString();
    }

    private static String undoLine(String name) {
        return "Undo: `/unban " + name.replace("`", "") + "`";
    }

    static String truncateSafe(String s, int maxLen) {
        if (s.length() <= maxLen) {
            return s;
        }
        if (maxLen <= 0) {
            return "";
        }
        String suffix = maxLen >= 3 ? "..." : "";
        int cut = maxLen - suffix.length();
        Matcher m = TIMESTAMP_TOKEN.matcher(s);
        while (m.find()) {
            if (m.start() < cut && m.end() > cut) {
                cut = m.start();
                break;
            }
            if (m.start() >= cut) {
                break;
            }
        }
        if (cut > 0 && cut < s.length()
                && Character.isHighSurrogate(s.charAt(cut - 1))
                && Character.isLowSurrogate(s.charAt(cut))) {
            cut--;
        }
        return s.substring(0, cut) + suffix;
    }

    private String contextLabel() {
        int seconds = config.flagContextSeconds();
        return seconds % 60 == 0 ? (seconds / 60) + " min" : seconds + " s";
    }

    private static String stamp(long ms) {
        return "<t:" + Math.floorDiv(ms, 1000L) + ":f>";
    }

    private static String relative(long ms) {
        return "<t:" + Math.floorDiv(ms, 1000L) + ":R>";
    }

    static String ordinal(int n) {
        int mod100 = n % 100;
        if (mod100 >= 11 && mod100 <= 13) {
            return n + "th";
        }
        return n + switch (n % 10) {
            case 1 -> "st";
            case 2 -> "nd";
            case 3 -> "rd";
            default -> "th";
        };
    }
}
