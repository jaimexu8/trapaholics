package ac.trapaholics.grimescalation;

import java.util.List;
import java.util.stream.Collectors;

public final class MessageBuilder {

    public static final int MAX_CONTENT = 2000;

    private final EscalationConfig config;

    public MessageBuilder(EscalationConfig config) {
        this.config = config;
    }

    public String kick(KickReport r) {
        int count = r.windowKicks().size();
        StringBuilder head = new StringBuilder();
        head.append("**Grim kick:** ").append(r.name()).append(" (`").append(r.uuid()).append("`)\n");
        head.append("Reason shown: ").append(r.reason()).append('\n');
        head.append("Triggered by: ").append(r.group()).append(" group, ").append(r.check());
        if (r.groupFlags().isPresent() && r.threshold().isPresent()) {
            head.append(" (").append(r.groupFlags().getAsInt()).append(' ').append(r.group())
                    .append(" flags in ").append(contextLabel()).append(", kick threshold ")
                    .append(r.threshold().getAsInt()).append(')');
        }
        head.append('\n');

        StringBuilder tail = new StringBuilder();
        tail.append("Grim kicks in last ").append(config.kickWindowHours()).append("h: ").append(count).append('\n');
        for (KickRecord k : r.windowKicks()) {
            tail.append("- ").append(stamp(k.at())).append(' ').append(k.group()).append(" (").append(k.check()).append(")\n");
        }
        tail.append("Result: ");
        if (r.banned()) {
            tail.append(ordinal(count)).append(" kick in ").append(config.kickWindowHours()).append("h, ")
                    .append(config.banHours()).append("h ban applied");
        } else {
            tail.append("kicked (").append(count).append(" of ").append(config.kicksBeforeBan())
                    .append(" before a ").append(config.banHours()).append("h ban)");
        }
        return assemble(head.toString(), r.flags(), tail.toString());
    }

    public String ban(KickReport r) {
        StringBuilder head = new StringBuilder();
        head.append("**Grim ban:** ").append(r.name()).append(" (`").append(r.uuid()).append("`) banned for ")
                .append(config.banHours()).append(config.banHours() == 1 ? " hour" : " hours")
                .append(", until ").append(stamp(r.banUntilMs())).append(" (").append(relative(r.banUntilMs())).append(")\n");
        head.append("Cause: ").append(r.windowKicks().size()).append(" Grim kicks within ")
                .append(config.kickWindowHours()).append("h\n");
        for (KickRecord k : r.windowKicks()) {
            head.append("- ").append(stamp(k.at())).append(' ').append(k.group()).append(" (").append(k.check())
                    .append("): ").append(k.reason()).append('\n');
        }
        String tail = "Undo: /unban " + r.name();
        return assemble(head.toString(), r.flags(), tail);
    }

    private String assemble(String head, List<FlagCount> flags, String tail) {
        String prefix = "Flags in last " + contextLabel() + ": ";
        String best = null;
        for (int shown = flags.size(); shown >= 0 && best == null; shown--) {
            String line = prefix + flagList(flags, shown);
            String candidate = head + line + "\n" + tail;
            if (candidate.length() <= MAX_CONTENT) {
                best = candidate;
            }
        }
        if (best == null) {
            best = head + prefix + flagList(flags, 0) + "\n" + tail;
            best = best.substring(0, MAX_CONTENT);
        }
        return best;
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
