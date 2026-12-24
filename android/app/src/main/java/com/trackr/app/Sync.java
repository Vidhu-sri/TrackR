package com.trackr.app;

import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;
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

/** Uploads queued payments, refreshes the cached nudge pack, and imports this month's SMS once. */
public final class Sync {
    static final String TAG = "TrackR";
    private static final ExecutorService IO = Executors.newSingleThreadExecutor();
    private static final Handler MAIN = new Handler(Looper.getMainLooper());

    private Sync() {}

    public static void run(Runnable r) {
        IO.execute(r);
    }

    /** Parsed fields only: amount, merchant/UPI ID, time, reference, optional location. */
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

    /** Parse one SMS; if it's a new payment, queue it. Returns the payment or null. */
    public static SmsParser.Payment handleSms(Context c, String sender, String body, long timeMs, boolean withLocation) {
        if (!SmsParser.looksLikeBankSender(sender)) return null;
        SmsParser.Result r = SmsParser.parse(body, timeMs);
        if (r.payment == null) return null;
        if (Prefs.seenRef(c, r.payment.refNo)) return null;
        double[] loc = withLocation ? Locations.recent(c) : null;
        Prefs.enqueue(c, toJson(r.payment, loc));
        return r.payment;
    }

    /** Sends the queue. Shows target alerts the server reports. Safe to call often. */
    public static void flush(Context c) {
        run(() -> {
            JSONArray q = Prefs.takeQueue(c);
            if (q.length() == 0) return;
            try {
                JSONObject body = new JSONObject().put("payments", q).put("source", "sms");
                JSONObject res = Api.post(c, "/api/payments", body);
                Log.i(TAG, "uploaded " + res.optInt("added") + " new, " + res.optInt("duplicates") + " duplicates");
                JSONArray alerts = res.optJSONArray("alerts");
                if (alerts != null && alerts.length() > 0) Notifier.targetAlert(c, alerts.getInt(alerts.length() - 1));
                // The server labels the payment and writes fresh nudge lines in the background.
                MAIN.postDelayed(() -> refreshPack(c), 20000);
            } catch (Exception e) {
                Log.w(TAG, "upload failed, will retry: " + e.getClass().getSimpleName());
                Prefs.requeue(c, q);
            }
        });
    }

    public static void refreshPack(Context c) {
        run(() -> refreshPackNow(c));
    }

    static void refreshPackNow(Context c) {
        try {
            JSONObject pack = Api.get(c, "/api/nudge/pack");
            Prefs.savePack(c, pack.toString());
            Log.i(TAG, "nudge pack cached");
        } catch (Exception e) {
            Log.w(TAG, "pack refresh failed: " + e.getClass().getSimpleName());
        }
    }

    /** Reads payment SMS since the 1st of the month two months back (for the target suggestion). */
    public static void importHistory(Context c) {
        run(() -> {
            long since = SmsParser.monthStartMillis(System.currentTimeMillis(), TimeZone.getDefault(), 2);
            int n = 0;
            try (Cursor cur = c.getContentResolver().query(Uri.parse("content://sms/inbox"),
                    new String[]{"address", "body", "date"}, "date >= ?", new String[]{String.valueOf(since)},
                    "date ASC")) {
                if (cur != null) {
                    while (cur.moveToNext()) {
                        // Old SMS have no location: the map lets the user add a place by hand.
                        if (handleSms(c, cur.getString(0), cur.getString(1), cur.getLong(2), false) != null) n++;
                    }
                }
            } catch (SecurityException e) {
                Log.w(TAG, "SMS permission not granted; skipping import");
                return;
            }
            Log.i(TAG, "history import queued " + n + " payments");
            Prefs.setImported(c);
            flush(c);
        });
    }

    /** Converts the server pack JSON into the engine's plain-Java form. */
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
                JSONObject ph = o.getJSONObject("placeholders");
                Iterator<String> it = ph.keys();
                while (it.hasNext()) {
                    String k = it.next();
                    if (!ph.isNull(k)) p.placeholders.put(k, ph.getString(k));
                }
                JSONObject ai = o.optJSONObject("ai");
                if (ai != null) {
                    for (String kind : new String[]{"food", "grocery"}) {
                        JSONObject a = ai.optJSONObject(kind);
                        if (a != null) p.ai.put(kind, new String[]{a.getString("moment"), a.getString("line"),
                                a.optString("strength", "gentle")});
                    }
                }
                readBackup(p, o.getJSONObject("backup"));
                return p;
            }
        } catch (JSONException e) {
            Log.w(TAG, "bad pack, using bundled lines");
        }
        // No pack yet (offline first run): the handwritten lines bundled with the app.
        try (InputStream in = c.getAssets().open("nudge_lines.json")) {
            JSONObject all = new JSONObject(new String(Api.readAll(in), StandardCharsets.UTF_8));
            readBackup(p, all.getJSONObject("en"));
        } catch (Exception ignored) {
            // engine has a final fallback line
        }
        return p;
    }

    private static void readBackup(NudgeEngine.Pack p, JSONObject b) throws JSONException {
        Iterator<String> it = b.keys();
        while (it.hasNext()) {
            String m = it.next();
            JSONArray a = b.getJSONArray(m);
            List<String> l = new ArrayList<>();
            for (int i = 0; i < a.length(); i++) l.add(a.getString(i));
            p.backup.put(m, l);
        }
    }

    public static void logEvent(Context c, String line, String moment, String app, String action) {
        run(() -> {
            try {
                Api.post(c, "/api/nudge/event", new JSONObject().put("line", line).put("moment", moment)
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
