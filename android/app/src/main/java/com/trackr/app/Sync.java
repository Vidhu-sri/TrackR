package com.trackr.app;

import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.TimeZone;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Payment SMS into the phone's database, the cached nudge pack, and the one-time import of recent SMS.
 * Nothing leaves the phone here; only Sarvam calls (with the user's key) go out, from LocalApi.
 */
public final class Sync {
    static final String TAG = "TrackR";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();

    private Sync() {}

    public static void run(Runnable r) {
        IO.execute(r);
    }

    /** Parsed fields only: amount, merchant/UPI ID, time, reference, optional location. Never the SMS text. */
    public static JSONObject toJson(SmsParser.Payment p, double[] loc) {
        JSONObject o = new JSONObject();
        try {
            o.put("amount_paise", p.amountPaise);
            o.put("merchant", p.merchant);
            if (p.upiId != null) o.put("upi_id", p.upiId);
            if (p.refNo != null) o.put("ref_no", p.refNo);
            o.put("paid_ms", p.timeMs);
            if (loc != null) {
                o.put("lat", loc[0]);
                o.put("lon", loc[1]);
            }
        } catch (JSONException ignored) {
            // fields are simple
        }
        return o;
    }

    /** Parse one SMS; returns its fields if it's a UPI payment from a bank sender, else null. */
    static JSONObject parse(Context c, String sender, String body, long timeMs, boolean withLocation) {
        if (!SmsParser.looksLikeBankSender(sender)) return null;
        SmsParser.Result r = SmsParser.parse(body, timeMs);
        if (r.payment == null) return null;
        return toJson(r.payment, withLocation ? Locations.recent(c) : null);
    }

    /** Stores payments in the real database; shows a target alert if one is crossed. Call off the main thread. */
    static int store(Context c, JSONArray list) {
        if (list.length() == 0) return 0;
        try {
            LocalApi.Added a = new LocalApi(c).addPayments(Db.real(c), list, "sms");
            Log.i(TAG, "stored " + a.ids.size() + " new, " + a.duplicates + " duplicates");
            if (!a.alerts.isEmpty()) Notifier.targetAlert(c, a.alerts.get(a.alerts.size() - 1));
            if (a.ids.isEmpty()) refreshPack(c);
            return a.ids.size();
        } catch (Exception e) {
            Log.w(TAG, "store failed: " + e.getClass().getSimpleName());
            return 0;
        }
    }

    /** One new SMS: parse and store. Returns true if it was a new payment. Call off the main thread. */
    public static boolean handleSms(Context c, String sender, String body, long timeMs, boolean withLocation) {
        JSONObject p = parse(c, sender, body, timeMs, withLocation);
        return p != null && store(c, new JSONArray().put(p)) > 0;
    }

    /** Rebuilds the cached pack from the phone's data (no AI, quick). */
    public static void refreshPack(Context c) {
        new LocalApi(c).refreshPackAsync(false);
    }

    /** Fresh AI lines (if a key is saved), then the pack. After a language change, for example. */
    public static void rewriteLines(Context c) {
        new LocalApi(c).refreshPackAsync(true);
    }

    /** Reads payment SMS since the 1st of the month two months back (for the target suggestion), once. */
    public static void importHistory(Context c) {
        run(() -> {
            if (Prefs.imported(c)) return;
            long since = SmsParser.monthStartMillis(System.currentTimeMillis(), TimeZone.getDefault(), 2);
            JSONArray found = new JSONArray();
            try (Cursor cur = c.getContentResolver().query(Uri.parse("content://sms/inbox"),
                    new String[]{"address", "body", "date"}, "date >= ?", new String[]{String.valueOf(since)},
                    "date ASC")) {
                if (cur != null) {
                    while (cur.moveToNext()) {
                        // Old SMS have no location: the map lets the user add a place by hand.
                        JSONObject p = parse(c, cur.getString(0), cur.getString(1), cur.getLong(2), false);
                        if (p != null) found.put(p);
                    }
                }
            } catch (SecurityException e) {
                Log.w(TAG, "SMS permission not granted; skipping import");
                return;
            }
            Log.i(TAG, "history import found " + found.length() + " payments");
            store(c, found);
            Prefs.setImported(c);
        });
    }

    /** Converts the cached pack JSON into the engine's plain-Java form. */
    public static NudgeEngine.Pack pack(Context c) {
        NudgeEngine.Pack p = new NudgeEngine.Pack();
        String raw = Prefs.pack(c);
        JSONObject o = null;
        try {
            o = raw == null ? null : new JSONObject(raw);
        } catch (JSONException ignored) {
            // fall through to bundled lines
        }
        try {
            if (o != null) {
                p.nudgesOn = o.optBoolean("nudges_on", true);
                JSONObject f = o.getJSONObject("facts");
                p.nearLimit = f.optBoolean("near_limit");
                p.hasLeft = !f.isNull("left_till_sunday");
                p.streakDays = f.isNull("streak_days") ? null : f.getInt("streak_days");
                JSONObject d = o.getJSONObject("display");
                p.spentWeek = d.optString("spent_week", "—");
                p.leftTillSunday = d.isNull("left_till_sunday") ? null : d.getString("left_till_sunday");
                p.scope = d.optString("scope", "");
                readMap(o.getJSONObject("placeholders"), p.placeholders);
                JSONObject ai = o.optJSONObject("ai");
                if (ai != null) {
                    for (String kind : new String[]{"food", "grocery"}) {
                        JSONObject a = ai.optJSONObject(kind);
                        if (a != null) p.ai.put(kind, new String[]{a.getString("moment"), a.getString("line"),
                                a.optString("strength", "gentle")});
                    }
                }
                JSONObject pay = o.optJSONObject("pay");
                if (pay != null) {
                    p.paySpentWeek = pay.optString("spent_week", "—");
                    p.payLeftTillSunday = pay.isNull("left_till_sunday") ? null : pay.optString("left_till_sunday");
                    p.payNearLimit = pay.optBoolean("near_limit");
                    JSONObject ph = pay.optJSONObject("placeholders");
                    if (ph != null) readMap(ph, p.payPlaceholders);
                }
                readBackup(p, o.getJSONObject("backup"));
                return p;
            }
        } catch (JSONException e) {
            Log.w(TAG, "bad pack, using bundled lines");
        }
        // No pack yet (first run): the handwritten lines bundled with the app.
        try (InputStream in = c.getAssets().open("nudge_lines.json")) {
            JSONObject all = new JSONObject(new String(Sarvam.readAll(in), StandardCharsets.UTF_8));
            readBackup(p, all.getJSONObject("en"));
        } catch (Exception ignored) {
            // engine has a final fallback line
        }
        return p;
    }

    private static void readMap(JSONObject from, java.util.Map<String, String> into) throws JSONException {
        Iterator<String> it = from.keys();
        while (it.hasNext()) {
            String k = it.next();
            if (!from.isNull(k)) into.put(k, from.getString(k));
        }
    }

    private static void readBackup(NudgeEngine.Pack p, JSONObject b) throws JSONException {
        Iterator<String> it = b.keys();
        while (it.hasNext()) {
            String m = it.next();
            JSONArray a = b.optJSONArray(m);
            if (a == null) continue;
            List<String> l = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) l.add(a.getString(i));
            p.backup.put(m, l);
        }
    }

    /** Logs a tap on the overlay into the real database. */
    public static void logEvent(Context c, String line, String moment, String app, String action) {
        run(() -> {
            try {
                new LocalApi(c).event(Db.real(c), new JSONObject().put("line", line).put("moment", moment)
                        .put("app", app).put("action", action));
            } catch (Exception e) {
                Log.w(TAG, "event log failed: " + e.getClass().getSimpleName());
            }
        });
    }

    static Intent openDashboard(Context c, String extraHash) {
        Intent i = new Intent(c, MainActivity.class);
        i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        if (extraHash != null) i.putExtra("hash", extraHash);
        return i;
    }
}
