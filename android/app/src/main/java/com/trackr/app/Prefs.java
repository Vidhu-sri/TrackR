package com.trackr.app;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;

/** Small local settings: onboarding, demo mode, the cached nudge pack and lines shown recently. */
public final class Prefs {
    private static final String FILE = "trackr";
    private static final long DAY = 24L * 60 * 60 * 1000;

    private Prefs() {}

    static SharedPreferences p(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    public static boolean onboarded(Context c) { return p(c).getBoolean("onboarded", false); }
    public static void setOnboarded(Context c) { p(c).edit().putBoolean("onboarded", true).apply(); }

    /** Payment SMS from the last two months were read into the phone's database (once). */
    public static boolean imported(Context c) { return p(c).getBoolean("imported_local", false); }
    public static void setImported(Context c) { p(c).edit().putBoolean("imported_local", true).apply(); }

    /** The dashboard shows the demo copy instead of real data. */
    public static boolean demoMode(Context c) { return p(c).getBoolean("demo", false); }
    public static void setDemoMode(Context c, boolean on) { p(c).edit().putBoolean("demo", on).apply(); }

    // ---- nudge pack cache ----
    /** Handwritten nudge lines translated on this phone, by language. TrackR's own text, nothing personal. */
    static String lines(Context c, String lang) { return p(c).getString("lines_" + lang, null); }
    static void saveLines(Context c, String lang, String json) { p(c).edit().putString("lines_" + lang, json).apply(); }

    public static void savePack(Context c, String json) { p(c).edit().putString("pack", json).apply(); }
    public static String pack(Context c) { return p(c).getString("pack", null); }

    /** After "Delete my data": the cached pack and line history go too. Onboarding and the import flag stay. */
    public static void clearDerived(Context c) {
        p(c).edit().remove("pack").remove("recent").remove("reminder_day").apply();
    }

    // ---- lines shown in the last 14 days ----
    public static synchronized Set<String> recentLines(Context c) {
        Set<String> out = new HashSet<>();
        try {
            JSONObject o = new JSONObject(p(c).getString("recent", "{}"));
            long cutoff = System.currentTimeMillis() - 14 * DAY;
            Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                if (o.getLong(k) >= cutoff) out.add(k);
            }
        } catch (JSONException ignored) {
            // start fresh
        }
        return out;
    }

    public static synchronized void markShown(Context c, String normLine) {
        try {
            JSONObject o = new JSONObject(p(c).getString("recent", "{}"));
            o.put(normLine, System.currentTimeMillis());
            long cutoff = System.currentTimeMillis() - 15 * DAY;
            JSONObject keep = new JSONObject();
            Iterator<String> it = o.keys();
            while (it.hasNext()) {
                String k = it.next();
                if (o.getLong(k) >= cutoff) keep.put(k, o.getLong(k));
            }
            p(c).edit().putString("recent", keep.toString()).apply();
        } catch (JSONException ignored) {
            // not fatal
        }
    }

    // ---- daily reminder bookkeeping ----
    public static String lastReminderDay(Context c) { return p(c).getString("reminder_day", ""); }
    public static void setLastReminderDay(Context c, String d) { p(c).edit().putString("reminder_day", d).apply(); }
}
