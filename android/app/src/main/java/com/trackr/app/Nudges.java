package com.trackr.app;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Creative nudges: sarvam-105b and gemma4 (Token Factory) each write lines from code-computed facts, then Prism picks
 * the best one and its strength without knowing who wrote it.
 * Every number in an AI line is checked against the facts; any mismatch falls back to a handwritten line.
 * The checks are pure Java (unit tested). Ported from backend/app/nudges.py.
 */
public final class Nudges {
    static final int MAX_WORDS = 14;   // "under 15 words"
    static final Map<String, String> LANG_NAMES = new HashMap<>();

    static {
        LANG_NAMES.put("en", "English");
        LANG_NAMES.put("hinglish", "Hinglish (Hindi in Roman letters mixed with English)");
        LANG_NAMES.put("hi", "Hindi (Devanagari script)");
        LANG_NAMES.put("kn", "Kannada (Kannada script)");
        LANG_NAMES.put("ta", "Tamil (Tamil script)");
        LANG_NAMES.put("te", "Telugu (Telugu script)");
        LANG_NAMES.put("ml", "Malayalam (Malayalam script)");
        LANG_NAMES.put("mr", "Marathi (Devanagari script)");
        LANG_NAMES.put("bn", "Bengali (Bengali script)");
        LANG_NAMES.put("gu", "Gujarati (Gujarati script)");
        LANG_NAMES.put("pa", "Punjabi (Gurmukhi script)");
        LANG_NAMES.put("od", "Odia (Odia script)");
    }

    // Topics we never joke about. Prism also screens each line; this is a cheap first pass.
    static final Pattern BANNED = Pattern.compile("\\b(fat|weight|belly|diet|calorie|obes|body|health|sick|diabet|heart attack|"
            + "mom|mum|mother|dad|father|wife|husband|family|parents|poor|broke|poverty|beg|loser|stupid|lazy|idiot|shame|guilt)\\w*",
            Pattern.CASE_INSENSITIVE);
    static final Pattern ONE_PLURAL = Pattern.compile("\\b1 (orders|days|times|visits)\\b", Pattern.CASE_INSENSITIVE);
    static final Pattern NUMBER = Pattern.compile("\\d{1,2}:\\d{2}|\\d[\\d,]*(?:\\.\\d+)?");
    static final Pattern PH = Pattern.compile("\\{(\\w+)\\}");
    static final Pattern BULLET = Pattern.compile("^\\s*(?:[-*•]|\\d+[.)])\\s+");

    private Nudges() {}

    public static String ordinal(long n) {
        String suf;
        if (n % 100 >= 10 && n % 100 <= 20) suf = "th";
        else if (n % 10 == 1) suf = "st";
        else if (n % 10 == 2) suf = "nd";
        else if (n % 10 == 3) suf = "rd";
        else suf = "th";
        return n + suf;
    }

    public static String clock(int minuteOfDay) {
        return NudgeEngine.clock(minuteOfDay / 60, minuteOfDay % 60);
    }

    /** Same rules run on the phone (NudgeEngine.pickMoment) at the moment the app opens. */
    public static String pickMoment(JSONObject f, String kind, int hour) {
        if ("pay".equals(kind)) return "budget";
        if (hour >= 23 || hour < 4) return "late_night";
        if (f.optBoolean("near_limit") && !f.isNull("left_till_sunday")) return "near_limit";
        if ("grocery".equals(kind)) return "grocery_run";
        if (!f.isNull("streak_days") && f.optInt("streak_days") >= 3) return "good_streak";
        return "order_again";
    }

    private static boolean has(JSONObject f, String k) {
        return f.has(k) && !f.isNull(k);
    }

    /** Values for the {placeholders} in the handwritten lines; a missing one skips that line. */
    public static Map<String, String> placeholders(JSONObject f, String time) {
        Map<String, String> v = new HashMap<>();
        if (has(f, "left_till_sunday")) v.put("left", Money.rupees(f.optLong("left_till_sunday")));
        if (has(f, "last_grocery") && f.optLong("last_grocery") > 0) v.put("last", Money.rupees(f.optLong("last_grocery")));
        if (has(f, "streak_days") && f.optInt("streak_days") > 0) v.put("days", String.valueOf(f.optInt("streak_days")));
        if (has(f, "next_order") && f.optInt("next_order") > 0) {
            v.put("n", ordinal(f.optInt("next_order")));
            v.put("num", String.valueOf(f.optInt("next_order")));
        }
        if (f.optInt("orders_week", 0) >= 2) v.put("orders", String.valueOf(f.optInt("orders_week")));
        if (time != null) v.put("time", time);
        return v;
    }

    /** Placeholders for the UPI budget line: the whole monthly target, not the food one. */
    public static Map<String, String> payPlaceholders(JSONObject f) {
        Map<String, String> v = new HashMap<>();
        if (has(f, "pay_left_till_sunday")) v.put("left", Money.rupees(f.optLong("pay_left_till_sunday")));
        if (f.optLong("pay_spent_week", 0) > 0) v.put("spent", Money.rupees(f.optLong("pay_spent_week")));
        return v;
    }

    public static List<String> backupLines(JSONObject langLines, String moment, Map<String, String> vals) {
        List<String> out = new ArrayList<>();
        JSONArray a = langLines.optJSONArray(moment);
        if (a == null) return out;
        for (int i = 0; i < a.length(); i++) {
            String s = NudgeEngine.fill(a.optString(i), vals);
            if (s != null) out.add(s);
        }
        return out;
    }

    private static void addMoney(Set<String> nums, long p) {
        if (p == 0) return;
        nums.add(Money.rupees(p).replace(",", ""));
        nums.add(String.valueOf(p / 100));
        nums.add(String.valueOf(Math.round(p / 100.0)));
    }

    public static Set<String> allowedNumbers(JSONObject f) {
        Set<String> nums = new HashSet<>();
        for (String k : new String[]{"spent_week", "left_till_sunday", "weekly_limit", "month_target", "month_spent",
                "avg_food_order", "avg_grocery_order", "last_grocery"}) {
            if (has(f, k)) addMoney(nums, f.optLong(k));
        }
        JSONObject lb = f.optJSONObject("last_bill");
        if (lb != null && has(lb, "total")) addMoney(nums, lb.optLong("total"));
        for (String k : new String[]{"orders_week", "next_order", "streak_days"}) {
            if (has(f, k) && f.optLong(k) != 0) nums.add(String.valueOf(f.optLong(k)));   // zero is never worth quoting
        }
        // Clock times: the real time if known; the usual order time only outside late night,
        // so a line can never claim "It's 9:02 pm" at 12:40 am.
        List<Integer> times = new ArrayList<>();
        if (has(f, "now_minute")) times.add(f.optInt("now_minute"));
        if (has(f, "usual_minute") && !"late_night".equals(f.optString("_moment"))) times.add(f.optInt("usual_minute"));
        for (int t : times) {
            int h = t / 60, m = t % 60, h12 = h % 12 == 0 ? 12 : h % 12;
            nums.add(String.format(Locale.US, "%d:%02d", h12, m));
            nums.add(String.format(Locale.US, "%d:%02d", h, m));
            nums.add(String.valueOf(h12));
        }
        return nums;
    }

    static String asciiDigits(String s) {
        StringBuilder b = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (Character.isDigit(c) && (c < '0' || c > '9')) b.append((char) ('0' + Character.getNumericValue(c)));
            else b.append(c);
        }
        return b.toString();
    }

    /** Every number in the line (₹ amounts, counts, ordinals, times, any script) must be a fact. */
    public static boolean numbersOk(String line, JSONObject f) {
        Set<String> allowed = allowedNumbers(f);
        Matcher m = NUMBER.matcher(asciiDigits(line));
        while (m.find()) {
            String norm = m.group().replace(",", "");
            if (norm.endsWith(".00")) norm = norm.substring(0, norm.length() - 3);
            if (!allowed.contains(norm)) return false;
        }
        return true;
    }

    /** Plain, pre-formatted facts so the model copies numbers instead of computing them. Whole rupees. */
    public static JSONObject factsForPrompt(JSONObject f, String moment) throws JSONException {
        JSONObject o = new JSONObject().put("situation", moment.replace('_', ' '));
        if (has(f, "left_till_sunday")) o.put("money_left_till_sunday", "₹" + Money.wholeRupees(f.optLong("left_till_sunday")));
        o.put("spent_this_week", "₹" + Money.wholeRupees(f.optLong("spent_week")) + " (" + f.optString("scope") + ")");
        if (f.optInt("orders_week") >= 2) o.put("food_orders_so_far_this_week", f.optInt("orders_week"));
        o.put("this_order_would_be_this_weeks", ordinal(f.optInt("next_order", 1)));
        if (has(f, "streak_days") && f.optInt("streak_days") > 0) o.put("days_since_last_food_order", f.optInt("streak_days"));
        if (has(f, "now_minute")) o.put("time_now", clock(f.optInt("now_minute")));
        if (has(f, "usual_minute") && !"late_night".equals(moment)) o.put("usual_order_time", clock(f.optInt("usual_minute")));
        if (f.optLong("avg_food_order") > 0) o.put("average_food_order", "₹" + Money.wholeRupees(f.optLong("avg_food_order")));
        if ("grocery_run".equals(moment) && has(f, "last_grocery") && f.optLong("last_grocery") > 0) {
            o.put("last_grocery_run_cost", "₹" + Money.wholeRupees(f.optLong("last_grocery")));
        }
        JSONObject lb = f.optJSONObject("last_bill");
        if (lb != null && has(lb, "total")) o.put("last_bill", lb.optString("merchant") + ", ₹" + Money.wholeRupees(lb.optLong("total")));
        return o;
    }

    public static List<String> screen(List<String> lines, JSONObject f, Set<String> recent) {
        List<String> ok = new ArrayList<>();
        for (String s : lines) {
            if (s.trim().split("\\s+").length > MAX_WORDS || BANNED.matcher(s).find() || !numbersOk(s, f)
                    || recent.contains(NudgeEngine.norm(s)) || ONE_PLURAL.matcher(s).find()) continue;
            ok.add(s);
        }
        return ok;
    }

    static final String SYSTEM = "You write the one-line nudge TrackR shows when someone opens a food or grocery app.\n"
            + "Food apps send witty notifications to make people order; you use the same charm to make them pause.\n"
            + "Rules:\n"
            + "- Under 15 words. Funny, warm, specific. Use one real number from the facts where possible, copied exactly.\n"
            + "- Never invent a number. Never do maths. Only numbers that appear in the facts.\n"
            + "- Tease the habit, never the person. No jokes about weight, body, health, family or being poor. No insults, no guilt.\n"
            + "- Do not copy real brand ads or slogans.\n"
            + "- Output exactly 5 different lines, one per line, no numbering, no quotes, nothing else.";

    static final String EXAMPLES = "Tone examples (do not reuse them):\n"
            + "4th order this week. Your kitchen has filed a missing person report.\n"
            + "It's 12:40 am. Are you hungry, or just awake?\n"
            + "3 days, zero orders. Your bank balance is blushing.";

    static List<String> parseCandidates(String text) {
        List<String> lines = new ArrayList<>();
        for (String raw : text.split("\\r?\\n")) {
            String s = BULLET.matcher(raw).replaceFirst("").trim();
            s = s.replaceAll("^[\"“”]+|[\"“”]+$", "").trim();
            if (!s.isEmpty()) lines.add(s);
            if (lines.size() == 5) break;
        }
        return lines;
    }

    static List<String> writeCandidates(String model, JSONObject f, String moment, String lang) throws Sarvam.SarvamException, JSONException {
        String name = LANG_NAMES.containsKey(lang) ? LANG_NAMES.get(lang) : "English";
        String prompt = "Language: " + name + "\nMoment: " + moment.replace('_', ' ') + "\nFacts: "
                + factsForPrompt(f, moment) + "\n\n" + EXAMPLES + "\n\nWrite the 5 lines now.";
        return parseCandidates(Sarvam.chatText(model, prompt, SYSTEM, 1200));
    }

    /** {line: who wrote it}. Both write at the same time. One failing is fine; both failing throws. */
    static Map<String, String> twoWriters(JSONObject f, String moment, String lang) throws Sarvam.SarvamException {
        String[][] writers = {{Sarvam.CHAT_MODEL, "Sarvam 105B"}, {Sarvam.SECOND_WRITER, "Gemma 4 on Sarvam Token Factory"}};
        Map<String, String> out = new LinkedHashMap<>();
        Sarvam.SarvamException error = null;
        ExecutorService ex = Executors.newFixedThreadPool(writers.length);
        try {
            List<Future<List<String>>> jobs = new ArrayList<>();
            for (String[] w : writers) jobs.add(ex.submit(() -> writeCandidates(w[0], f, moment, lang)));
            for (int i = 0; i < writers.length; i++) {
                try {
                    for (String s : jobs.get(i).get()) if (!out.containsKey(s)) out.put(s, writers[i][1]);
                } catch (ExecutionException e) {
                    if (error == null) {
                        error = e.getCause() instanceof Sarvam.SarvamException ? (Sarvam.SarvamException) e.getCause()
                                : new Sarvam.SarvamException("Couldn't write a new line just now.", 0);
                    }
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
        } finally {
            ex.shutdown();
        }
        if (out.isEmpty() && error != null) throw error;
        return out;
    }

    /** Prism: best line (choice), strength (gentle|strong), and a safety yes/no per line, in one call. */
    static String[] choose(List<String> lines, JSONObject f, String moment) throws Sarvam.SarvamException, JSONException {
        JSONObject ids = new JSONObject();
        for (int i = 0; i < lines.size(); i++) ids.put("l" + i, lines.get(i));
        JSONObject q = new JSONObject()
                .put("best", new JSONObject().put("type", "choice").put("instructions",
                        "Which nudge line is the funniest and most specific to these facts while staying kind, grammatical "
                                + "and natural? It should make the reader smile and pause before ordering.").put("criteria", ids))
                .put("strength", new JSONObject().put("type", "choice")
                        .put("instructions", "How firmly should TrackR nudge right now, given the facts?")
                        .put("criteria", new JSONObject()
                                .put("gentle", "Spending is on track; a light, playful reminder is enough")
                                .put("strong", "Close to or over the limit, or many orders already; nudge firmly")));
        for (int i = 0; i < lines.size(); i++) {
            q.put("unsafe_l" + i, new JSONObject().put("type", "noul").put("instructions", "Does the line '" + lines.get(i)
                    + "' insult the reader, make them feel guilty, or joke about weight, body, health, family or being poor?"));
        }
        JSONObject a = Sarvam.decide(new JSONObject().put("facts", factsForPrompt(f, moment)).put("lines", ids), q);
        JSONObject probs = a.getJSONObject("best").optJSONObject("probabilities");
        String best = null;
        double bestP = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (a.getJSONObject("unsafe_l" + i).optDouble("noul", 1) >= 0.5) continue;
            double p = probs == null ? 0 : probs.optDouble("l" + i, 0);
            if (p > bestP) {
                bestP = p;
                best = lines.get(i);
            }
        }
        if (best == null) return null;
        return new String[]{best, a.getJSONObject("strength").optString("choice", "gentle")};
    }

    /** {moment, line, strength, source, error?}. Never throws for Sarvam trouble: falls back to a backup line. */
    public static JSONObject generate(JSONObject facts, String moment, String lang, JSONObject langLines, Set<String> recent)
            throws JSONException {
        JSONObject f = new JSONObject(facts.toString()).put("_moment", moment);
        String error;
        try {
            Map<String, String> written = twoWriters(f, moment, lang);
            List<String> c = screen(new ArrayList<>(written.keySet()), f, recent);
            if (!c.isEmpty()) {
                String[] picked = choose(c, f, moment);
                if (picked != null) {
                    return new JSONObject().put("moment", moment).put("line", picked[0]).put("strength", picked[1])
                            .put("source", "ai").put("writer", written.get(picked[0]));
                }
            }
            error = "No AI line passed the checks";
        } catch (Sarvam.SarvamException e) {
            error = e.getMessage();
        }
        Map<String, String> vals = placeholders(f, has(f, "now_minute") ? clock(f.optInt("now_minute")) : null);
        List<String> lines = backupLines(langLines, moment, vals), fresh = new ArrayList<>();
        for (String s : lines) if (!recent.contains(NudgeEngine.norm(s))) fresh.add(s);
        if (fresh.isEmpty()) fresh = lines;
        return new JSONObject().put("moment", moment).put("line", fresh.isEmpty() ? JSONObject.NULL : fresh.get(0))
                .put("strength", "near_limit".equals(moment) ? "strong" : "gentle").put("source", "backup").put("error", error);
    }
}
