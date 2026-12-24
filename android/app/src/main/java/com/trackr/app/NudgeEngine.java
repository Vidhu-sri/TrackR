package com.trackr.app;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Picks the line to show when a food or grocery app opens, from the pack cached on the phone.
 * No network here, so the overlay never waits. Same moment rules as backend/app/nudges.py.
 * Pure Java for JVM unit tests.
 */
public final class NudgeEngine {

    private NudgeEngine() {}

    public static final class Pack {
        public boolean nudgesOn = true;
        public boolean nearLimit;
        public boolean hasLeft;                  // left_till_sunday is known (a target is set)
        public Integer streakDays;               // days since last food order, may be null
        public String spentWeek = "—";           // pre-formatted by the server, e.g. "₹1,840"
        public String leftTillSunday;            // may be null
        public String scope = "";
        public Map<String, String> placeholders = new HashMap<>();   // left, last, days, n, num, orders
        public Map<String, String[]> ai = new HashMap<>();           // kind -> {moment, line, strength}
        public Map<String, List<String>> backup = new HashMap<>();   // moment -> templates
    }

    public static final class Nudge {
        public final String line, moment, strength, source;

        Nudge(String line, String moment, String strength, String source) {
            this.line = line;
            this.moment = moment;
            this.strength = strength;
            this.source = source;
        }
    }

    public static String appKind(String pkg) {
        if ("com.grofers.customerapp".equals(pkg)) return "grocery";
        if ("com.application.zomato".equals(pkg) || "in.swiggy.android".equals(pkg)) return "food";
        return null;
    }

    public static String appName(String pkg) {
        switch (pkg == null ? "" : pkg) {
            case "com.application.zomato": return "Zomato";
            case "in.swiggy.android": return "Swiggy";
            case "com.grofers.customerapp": return "Blinkit";
            default: return "";
        }
    }

    public static String pickMoment(Pack p, String kind, int hour) {
        if (p.nearLimit && p.hasLeft) return "near_limit";
        if (hour >= 23 || hour < 4) return "late_night";
        if ("grocery".equals(kind)) return "grocery_run";
        if (p.streakDays != null && p.streakDays >= 3) return "good_streak";
        return "order_again";
    }

    public static String clock(int hour, int minute) {
        String ap = hour < 12 ? "am" : "pm";
        int h12 = hour % 12 == 0 ? 12 : hour % 12;
        return String.format(Locale.US, "%d:%02d %s", h12, minute, ap);
    }

    private static final Pattern PH = Pattern.compile("\\{(\\w+)\\}");

    /** Fills {placeholders} from code-computed values; null if any value is missing. */
    public static String fill(String template, Map<String, String> values) {
        Matcher m = PH.matcher(template);
        StringBuffer out = new StringBuffer();
        while (m.find()) {
            String v = values.get(m.group(1));
            if (v == null || v.isEmpty()) return null;
            m.appendReplacement(out, Matcher.quoteReplacement(v));
        }
        m.appendTail(out);
        return out.toString();
    }

    public static String norm(String s) {
        return s.toLowerCase(Locale.ROOT).replaceAll("(?U)\\W+", " ").trim();
    }

    /**
     * @param recent normalised lines shown in the last 14 days (never repeat within 14 days)
     */
    public static Nudge choose(Pack p, String kind, int hour, int minute, Set<String> recent) {
        String moment = pickMoment(p, kind, hour);
        String[] ai = p.ai.get(kind);
        if (ai != null && moment.equals(ai[0]) && ai[1] != null && !recent.contains(norm(ai[1]))) {
            return new Nudge(ai[1], moment, ai[2], "ai");
        }
        Map<String, String> vals = new HashMap<>(p.placeholders);
        vals.put("time", clock(hour, minute));
        List<String> lines = new ArrayList<>();
        List<String> templates = p.backup.get(moment);
        if (templates != null) {
            for (String t : templates) {
                String s = fill(t, vals);
                if (s != null) lines.add(s);
            }
        }
        String strength = "near_limit".equals(moment) ? "strong" : "gentle";
        for (String s : lines) {
            if (!recent.contains(norm(s))) return new Nudge(s, moment, strength, "backup");
        }
        if (!lines.isEmpty()) return new Nudge(lines.get(0), moment, strength, "backup");
        // Nothing fits (e.g. no data yet): a plain, number-free line.
        return new Nudge("Quick pause. Is this a want or a need?", moment, "gentle", "backup");
    }
}
