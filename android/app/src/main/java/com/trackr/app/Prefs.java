package com.trackr.app;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.security.SecureRandom;
import java.util.HashSet;
import java.util.Iterator;
import java.util.Set;

/** Small local store: the device token, the cached nudge pack, recent lines and the upload queue. */
public final class Prefs {
    private static final String FILE = "trackr";
    private static final long DAY = 24L * 60 * 60 * 1000;

    private Prefs() {}

    static SharedPreferences p(Context c) {
        return c.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    /** A random token made on first launch. All server data is scoped to it. */
    public static synchronized String token(Context c) {
        String t = p(c).getString("token", null);
        if (t == null) {
            byte[] b = new byte[32];
            new SecureRandom().nextBytes(b);
            t = Base64.encodeToString(b, Base64.URL_SAFE | Base64.NO_PADDING | Base64.NO_WRAP);
            p(c).edit().putString("token", t).apply();
        }
        return t;
    }

    public static void resetToken(Context c) {
        p(c).edit().clear().apply();
    }

    public static boolean onboarded(Context c) { return p(c).getBoolean("onboarded", false); }
    public static void setOnboarded(Context c) { p(c).edit().putBoolean("onboarded", true).apply(); }
    public static boolean imported(Context c) { return p(c).getBoolean("imported", false); }
    public static void setImported(Context c) { p(c).edit().putBoolean("imported", true).apply(); }

    // ---- nudge pack cache ----
    public static void savePack(Context c, String json) { p(c).edit().putString("pack", json).apply(); }
    public static String pack(Context c) { return p(c).getString("pack", null); }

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

    // ---- upload queue: parsed fields only, never SMS text ----
    public static synchronized void enqueue(Context c, JSONObject payment) {
        try {
            JSONArray a = new JSONArray(p(c).getString("queue", "[]"));
            a.put(payment);
            p(c).edit().putString("queue", a.toString()).apply();
        } catch (JSONException ignored) {
            // drop
        }
    }

    public static synchronized JSONArray takeQueue(Context c) {
        try {
            JSONArray a = new JSONArray(p(c).getString("queue", "[]"));
            p(c).edit().putString("queue", "[]").apply();
            return a;
        } catch (JSONException e) {
            return new JSONArray();
        }
    }

    public static synchronized void requeue(Context c, JSONArray items) {
        try {
            JSONArray a = new JSONArray(p(c).getString("queue", "[]"));
            for (int i = 0; i < items.length(); i++) a.put(items.get(i));
            p(c).edit().putString("queue", a.toString()).apply();
        } catch (JSONException ignored) {
            // drop
        }
    }

    /** Reference numbers already sent, to skip duplicates before they hit the network. */
    public static synchronized boolean seenRef(Context c, String ref) {
        if (ref == null) return false;
        Set<String> s = new HashSet<>(p(c).getStringSet("refs", new HashSet<>()));
        if (s.contains(ref)) return true;
        s.add(ref);
        p(c).edit().putStringSet("refs", s).apply();
        return false;
    }
}
