package com.trackr.app;

import android.content.ContentValues;
import android.content.Context;
import android.util.Base64;
import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Everything the old backend did, now on the phone. The dashboard page calls these routes through the JS bridge
 * (same paths and JSON as backend/app/main.py), so the page works the same; SMS, sharing and the overlay call
 * the Java methods directly. Sarvam is called straight from here with the user's own key.
 */
public final class LocalApi {
    /** Labelling and nudge writing run here, one job at a time, after the reply has gone back. */
    static final ExecutorService BG = Executors.newSingleThreadExecutor();
    private static JSONObject lines;   // nudge_lines.json, bundled from backend/app

    private final Context c;

    public LocalApi(Context c) {
        this.c = c.getApplicationContext();
    }

    /** An error the page shows as is. */
    static final class ApiError extends Exception {
        final int status;

        ApiError(int status, String detail) {
            super(detail);
            this.status = status;
        }
    }

    public static final class Response {
        public final int status;
        public final String body;

        Response(int status, String body) {
            this.status = status;
            this.body = body;
        }
    }

    static long now() {
        return System.currentTimeMillis();
    }

    // ---------- routing ----------

    private static final Pattern ID = Pattern.compile("^/api/(payments|bills)/(\\d+)(/match|/split|/count)?$");

    public Response handle(String method, String pathAndQuery, String bodyText) {
        String path = pathAndQuery;
        Map<String, String> q = new HashMap<>();
        int qi = pathAndQuery.indexOf('?');
        if (qi >= 0) {
            path = pathAndQuery.substring(0, qi);
            for (String kv : pathAndQuery.substring(qi + 1).split("&")) {
                int e = kv.indexOf('=');
                if (e > 0) q.put(dec(kv.substring(0, e)), dec(kv.substring(e + 1)));
            }
        }
        try {
            JSONObject body = bodyText == null || bodyText.isEmpty() ? new JSONObject() : new JSONObject(bodyText);
            Object out = route(method, path, q, body);
            return new Response(200, out.toString());
        } catch (ApiError e) {
            return error(e.status, e.getMessage(), false);
        } catch (Sarvam.SarvamException e) {
            return error(503, e.getMessage(), true);
        } catch (Exception e) {
            Log.w(Sync.TAG, "api " + path + " failed: " + e.getClass().getSimpleName());
            return error(500, "Something went wrong. Please try again.", false);
        }
    }

    private static Response error(int status, String detail, boolean sarvam) {
        try {
            return new Response(status, new JSONObject().put("detail", detail).put("sarvam_failed", sarvam).toString());
        } catch (JSONException e) {
            return new Response(status, "{}");
        }
    }

    private static String dec(String s) {
        try {
            return java.net.URLDecoder.decode(s, "UTF-8");
        } catch (Exception e) {
            return s;
        }
    }

    private Object route(String m, String path, Map<String, String> q, JSONObject b) throws Exception {
        Db db = Db.current(c);
        Matcher id = ID.matcher(path);
        if (id.matches()) {
            long n = Long.parseLong(id.group(2));
            String sub = id.group(3);
            if ("payments".equals(id.group(1)) && sub == null && "PUT".equals(m)) return editPayment(db, n, b);
            if ("bills".equals(id.group(1))) {
                if (sub == null && "GET".equals(m)) return getBill(db, n);
                if (sub == null && "PUT".equals(m)) return saveBill(db, n, b);
                if ("/match".equals(sub) && "POST".equals(m)) return matchBill(db, n, b);
                if ("/split".equals(sub) && "POST".equals(m)) return split(db, n, b);
                if ("/count".equals(sub) && "POST".equals(m)) return count(db, n, b);
            }
        }
        switch (m + " " + path) {
            case "POST /api/demo": return startDemo();
            case "DELETE /api/demo": return leaveDemo();
            case "DELETE /api/me": return deleteMe(db);
            case "GET /api/dashboard": return dashboard(db);
            case "PUT /api/settings": return putSettings(db, b);
            case "PUT /api/target": return putTarget(db, b);
            case "POST /api/payments": return addPaymentsFromPage(db, b);
            case "GET /api/payments": return listPayments(db, q);
            case "GET /api/nudge/pack": return buildPack(Db.real(c));
            case "POST /api/nudge/preview": return preview(db, b);
            case "POST /api/nudge/event": return event(db, b);
            case "POST /api/bills": return uploadBill(db, b);
            case "POST /api/bills/sample": return newBill(db, SampleBill.build(now() - Money.DAY), "sample_bill.pdf", "application/pdf");
            case "GET /api/bills": return listBills(db);
            case "POST /api/bills/manual": return manualBill(db, b);
            case "POST /api/chat": return chat(db, b);
            case "POST /api/voice/ask": return Voice.ask(audio(b));
            case "POST /api/voice/people": return Voice.people(audio(b), currentPeople(b));
            case "POST /api/voice/payment": return Voice.payment(audio(b));
            case "POST /api/speak": return new JSONObject().put("audio_b64", Voice.speak(shortText(b), lang(b))).put("type", "audio/mpeg");
            case "POST /api/translate": return new JSONObject().put("text", Voice.translateMessage(shortText(b), lang(b)));
            case "POST /api/buy": return buy(db, b);
            case "GET /api/report": return report(db, q.get("period"), q.get("start"), q.get("end"));
            case "POST /api/report/summary": return summary(db, b);
            case "GET /api/key": return new JSONObject().put("set", Sarvam.hasKey());
            case "PUT /api/key": return putKey(b);
            case "DELETE /api/key": SecretStore.clear(c); return new JSONObject().put("set", false);
            default: throw new ApiError(404, "Not found");
        }
    }

    // ---------- voice and languages ----------

    private static byte[] audio(JSONObject b) throws ApiError {
        byte[] d = Base64.decode(b.optString("audio_b64", ""), Base64.DEFAULT);
        if (d.length > Voice.MAX_AUDIO) throw new ApiError(400, "That recording is too long. Keep it under 28 seconds.");
        if (d.length < 44 || d[0] != 'R' || d[1] != 'I' || d[2] != 'F' || d[3] != 'F') {
            throw new ApiError(400, "That recording couldn't be read. Try again.");
        }
        return d;
    }

    private static JSONArray currentPeople(JSONObject b) throws ApiError {
        try {
            return new JSONArray(b.optString("current", "[]"));
        } catch (JSONException e) {
            throw new ApiError(400, "Please check the list of people.");
        }
    }

    private static String shortText(JSONObject b) throws ApiError {
        String s = b.optString("text", "");
        if (s.trim().isEmpty() || s.length() > 3000) throw new ApiError(400, "Please check the text.");
        return s;
    }

    private static String lang(JSONObject b) throws ApiError {
        String l = b.optString("lang", "en");
        if (!Voice.LANGS.containsKey(l)) throw new ApiError(400, "Unknown language");
        return l;
    }

    /** The overlay shows handwritten lines instantly, so they are translated ahead of time, once per language. */
    private void translateLinesOnce(String lang) {
        if (lines(c).has(lang) || Prefs.lines(c, lang) != null || !Voice.LANGS.containsKey(lang)) return;
        try {
            Prefs.saveLines(c, lang, Voice.translateLines(lines(c).getJSONObject("en"), lang).toString());
        } catch (Exception e) {   // offline, for example: English lines until the next try
            Log.w(Sync.TAG, "translating lines failed: " + e.getClass().getSimpleName());
        }
    }

    // ---------- demo, key, delete ----------

    private JSONObject startDemo() throws JSONException {
        int n = Demo.seed(Db.demo(c), now());
        Prefs.setDemoMode(c, true);
        return new JSONObject().put("token", "demo").put("payments", n);
    }

    private JSONObject leaveDemo() throws JSONException {
        Prefs.setDemoMode(c, false);
        Db.demo(c).wipe();
        return new JSONObject().put("ok", true);
    }

    private JSONObject deleteMe(Db db) throws JSONException {
        db.wipe();
        if (!db.isDemo) {
            // Everything derived from it on the phone goes too. Old SMS are not read in again.
            Prefs.clearDerived(c);
            refreshPackAsync(false);
        }
        return new JSONObject().put("deleted", true);
    }

    private JSONObject putKey(JSONObject b) throws Exception {
        String key = b.optString("key", "").trim();
        if (key.isEmpty() || key.length() > 200 || !key.matches("[A-Za-z0-9_\\-.]+")) {
            throw new ApiError(400, "That doesn't look like a Sarvam API key. Copy it again from the Sarvam dashboard.");
        }
        int status = Sarvam.verifyKey(key);
        if (status == 401 || status == 403) throw new ApiError(400, "Sarvam rejected that key. Check you copied all of it.");
        SecretStore.save(c, key);
        // Payments that arrived without a key get their labels now, then fresh AI nudge lines.
        if (status == 200) labelPendingAsync();
        refreshPackAsync(true);
        String note = status == 200 ? "Key saved and working." : status == 0
                ? "Key saved. Couldn't check it right now (no internet?); TrackR will try it when needed."
                : "Key saved. Sarvam answered with an error (" + status + "); TrackR will try again when needed.";
        return new JSONObject().put("set", true).put("verified", status == 200).put("message", note);
    }

    // ---------- dashboard, settings, targets ----------

    static String monthKey(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM", Locale.US);
        f.setTimeZone(Money.IST);
        return f.format(new Date(ms));
    }

    /** 80% and 100% alerts, each once per month. */
    static List<Integer> newAlerts(Db db, long t) {
        Stats.Range r = Stats.period("this_month", t, null, null);
        long spent = Stats.total(db, r.start, r.end, null)[0];
        List<Integer> out = new ArrayList<>();
        for (int lvl : Money.alertLevels(Stats.nullableLong(db.settings(), "monthly_target"), spent)) {
            ContentValues v = new ContentValues();
            v.put("month", monthKey(t));
            v.put("level", lvl);
            v.put("created_ms", now());
            if (db.insertIgnore("alerts", v)) out.add(lvl);
        }
        return out;
    }

    private JSONObject dashboard(Db db) throws JSONException {
        long t = now();
        List<Integer> fresh = newAlerts(db, t);
        JSONObject d = Stats.dashboard(db, t);
        JSONArray alerts = new JSONArray();
        for (JSONObject r : db.all("SELECT level FROM alerts WHERE month=? ORDER BY level", monthKey(t))) alerts.put(r.optLong("level"));
        return d.put("alerts", alerts).put("new_alerts", new JSONArray(fresh)).put("category_names", Labels.namesJson())
                .put("sarvam_key_set", Sarvam.hasKey()).put("on_phone", true);
    }

    private JSONObject putSettings(Db db, JSONObject b) throws Exception {
        if (b.has("lang")) {
            String lang = b.getString("lang");
            if (!Nudges.LANG_NAMES.containsKey(lang)) throw new ApiError(400, "Unknown language");
            db.exec("UPDATE settings SET lang=? WHERE id=1", lang);
        }
        if (b.has("nudges_on")) db.exec("UPDATE settings SET nudges_on=? WHERE id=1", b.getBoolean("nudges_on") ? 1 : 0);
        if (b.has("notify_on")) db.exec("UPDATE settings SET notify_on=? WHERE id=1", b.getBoolean("notify_on") ? 1 : 0);
        return new JSONObject().put("ok", true);
    }

    private static Long rupeesToPaise(JSONObject o, String k) throws ApiError {
        if (!o.has(k) || o.isNull(k)) return null;
        double v = o.optDouble(k, Double.NaN);
        if (Double.isNaN(v) || v < 0 || v > 10_000_000) throw new ApiError(400, "Please check the amount.");
        return v == 0 ? null : Math.round(v * 100);
    }

    private JSONObject putTarget(Db db, JSONObject b) throws Exception {
        Long monthly = rupeesToPaise(b, "monthly");
        db.exec("UPDATE settings SET monthly_target=? WHERE id=1", monthly);
        JSONObject cats = b.optJSONObject("categories");
        if (cats != null) {
            for (String cat : Labels.keys(cats)) {
                if (!Labels.CATEGORIES.containsKey(cat)) continue;
                Long v = rupeesToPaise(cats, cat);
                if (v != null) db.exec("INSERT OR REPLACE INTO category_targets(category, target) VALUES (?,?)", cat, v);
                else db.exec("DELETE FROM category_targets WHERE category=?", cat);
            }
        }
        if (!db.isDemo) refreshPackAsync(false);
        return new JSONObject().put("ok", true);
    }

    // ---------- payments ----------

    static boolean isDuplicate(Db db, JSONObject p) {
        String ref = p.isNull("ref_no") ? null : p.optString("ref_no", null);
        if (ref != null && !ref.isEmpty()) return db.one("SELECT 1 FROM payments WHERE ref_no=?", ref) != null;
        // No reference number: same amount and merchant within 2 minutes is the same payment.
        return db.one("SELECT 1 FROM payments WHERE COALESCE(paid_total, amount)=? AND LOWER(merchant)=LOWER(?) AND ABS(paid_ms-?)<120000",
                p.optLong("amount_paise"), p.optString("merchant"), p.optLong("paid_ms")) != null;
    }

    /** Result of storing payments. */
    public static final class Added {
        public final List<Long> ids = new ArrayList<>();
        public int duplicates;
        public List<Integer> alerts = new ArrayList<>();
    }

    /**
     * Stores payments (fields only, never SMS text) and starts labelling and nudge writing in the background.
     * Each: amount_paise, merchant, upi_id?, ref_no?, paid_ms, lat?, lon?, place?, is_online?, category?
     */
    public Added addPayments(Db db, JSONArray list, String source) throws Exception {
        Added out = new Added();
        for (int i = 0; i < list.length() && i < 2000; i++) {
            JSONObject p = list.getJSONObject(i);
            long amt = p.optLong("amount_paise", 0);
            String merchant = p.optString("merchant", "").trim();
            if (amt <= 0 || amt >= 10_000_000_00L || merchant.isEmpty() || merchant.length() > 120) {
                throw new ApiError(400, "Enter who you paid and how much");
            }
            // The user can say that a typed payment is a second, separate one.
            boolean repeat = "manual".equals(source) && p.optBoolean("repeat", false);
            if (!repeat && isDuplicate(db, p)) {
                out.duplicates++;
                continue;
            }
            String upi = p.isNull("upi_id") ? null : p.optString("upi_id", null);
            String cat = p.optString("category", null);
            boolean given = cat != null && Labels.CATEGORIES.containsKey(cat);
            String key = Labels.merchantKey(merchant, upi);
            if (!given) {   // a label the user confirmed earlier for this merchant applies straight away
                JSONObject r = db.one("SELECT category FROM merchant_labels WHERE merchant_key=?", key);
                cat = r == null ? null : r.optString("category");
            }
            ContentValues v = new ContentValues();
            v.put("amount", amt);
            v.put("merchant", merchant);
            v.put("upi_id", upi);
            v.put("ref_no", p.isNull("ref_no") ? null : p.optString("ref_no", null));
            v.put("paid_ms", p.optLong("paid_ms", now()));
            if (p.has("lat") && !p.isNull("lat")) {
                v.put("lat", p.getDouble("lat"));
                v.put("lon", p.getDouble("lon"));
            }
            if (p.has("place") && !p.isNull("place")) v.put("place", p.getString("place"));
            if (p.has("is_online") && !p.isNull("is_online")) v.put("is_online", p.getBoolean("is_online") ? 1 : 0);
            v.put("category", cat);
            v.put("source", source);
            v.put("created_ms", now());
            out.ids.add(db.insert("payments", v));
            if (given) db.exec("INSERT OR REPLACE INTO merchant_labels(merchant_key, category) VALUES (?,?)", key, cat);
        }
        out.alerts = newAlerts(db, now());
        if (!out.ids.isEmpty()) {
            // Reply at once; Prism labels the payments and 105B writes fresh nudge lines in the background.
            final List<Long> ids = new ArrayList<>(out.ids);
            BG.execute(() -> {
                labelAndStore(db, ids);
                if (!db.isDemo) refreshNudgesNow();
            });
        }
        return out;
    }

    private JSONObject addPaymentsFromPage(Db db, JSONObject b) throws Exception {
        JSONArray list = b.optJSONArray("payments");
        if (list == null || list.length() == 0 || list.length() > 500) throw new ApiError(400, "Nothing to add");
        String source = "manual".equals(b.optString("source")) ? "manual" : "sms";
        Added a = addPayments(db, list, source);
        JSONArray rows = new JSONArray();
        for (long id : a.ids) rows.put(db.one("SELECT * FROM payments WHERE id=?", id));
        return new JSONObject().put("added", a.ids.size()).put("duplicates", a.duplicates).put("alerts", new JSONArray(a.alerts))
                .put("payments", rows);
    }

    /** Prism labels for new payments. On failure the payment stays unlabelled and is queued for one tap. */
    void labelAndStore(Db db, List<Long> ids) {
        int done = 0;
        for (long pid : ids) {
            JSONObject p = db.one("SELECT * FROM payments WHERE id=?", pid);
            if (p == null) continue;
            String key = Labels.merchantKey(p.optString("merchant"), p.isNull("upi_id") ? null : p.optString("upi_id"));
            JSONObject r = db.one("SELECT category FROM merchant_labels WHERE merchant_key=?", key);
            // Remembered: a label the user confirmed, or one given with the payment, never a placeholder "other".
            String remembered = r != null ? r.optString("category")
                    : (!p.isNull("category") && p.optLong("needs_review") == 0 ? p.optString("category") : null);
            try {
                Labels.Label l = Labels.label(p, remembered);
                Integer online = p.isNull("is_online") ? l.isOnline : p.optInt("is_online");
                db.exec("UPDATE payments SET category=?, category_prob=?, needs_review=?, is_online=?, impulse=?, "
                                + "lat=CASE WHEN ?=1 THEN NULL ELSE lat END, lon=CASE WHEN ?=1 THEN NULL ELSE lon END WHERE id=?",
                        l.category, l.prob, l.needsReview ? 1 : 0, online, l.impulse, online, online, pid);
                done++;
            } catch (Sarvam.SarvamException e) {
                if (remembered == null) db.exec("UPDATE payments SET category='other', needs_review=1 WHERE id=?", pid);
                if (!Sarvam.hasKey() || e.status == 401 || e.status == 403 || e.status == 402) {
                    // No point trying the rest now: mark them for one tap and stop.
                    for (long rest : ids) {
                        db.exec("UPDATE payments SET category=COALESCE(category,'other'), needs_review=CASE WHEN category IS NULL "
                                + "THEN 1 ELSE needs_review END WHERE id=? AND category_prob IS NULL", rest);
                    }
                    break;
                }
            } catch (JSONException e) {
                Log.w(Sync.TAG, "label parse failed");
            }
        }
        Log.i(Sync.TAG, "labelled " + done + " of " + ids.size() + " payments");
    }

    /** Labels real payments Prism never saw (they came in before a key was saved, or while offline). */
    public void labelPendingAsync() {
        BG.execute(() -> {
            Db db = Db.real(c);
            List<Long> ids = new ArrayList<>();
            for (JSONObject r : db.all("SELECT id FROM payments WHERE category_prob IS NULL ORDER BY paid_ms DESC")) ids.add(r.optLong("id"));
            if (!ids.isEmpty()) labelAndStore(db, ids);
        });
    }

    private JSONObject listPayments(Db db, Map<String, String> q) throws JSONException {
        Stats.Range r = Stats.period(q.get("period"), now(), q.get("start"), q.get("end"));
        String cat = q.get("category");
        return new JSONObject().put("label", r.label).put("payments", new JSONArray(Stats.payments(db, r.start, r.end, cat, null, null)));
    }

    private JSONObject editPayment(Db db, long pid, JSONObject e) throws Exception {
        JSONObject p = db.one("SELECT * FROM payments WHERE id=?", pid);
        if (p == null) throw new ApiError(404, "Payment not found");
        String cat = e.optString("category", "");
        if (!cat.isEmpty() && !e.isNull("category")) {
            if (!Labels.CATEGORIES.containsKey(cat)) throw new ApiError(400, "Unknown category");
            db.exec("UPDATE payments SET category=?, category_prob=1, needs_review=0 WHERE id=?", cat, pid);
            // Remember the answer for this merchant, and apply it to its other unconfirmed payments.
            String key = Labels.merchantKey(p.optString("merchant"), p.isNull("upi_id") ? null : p.optString("upi_id"));
            db.exec("INSERT OR REPLACE INTO merchant_labels(merchant_key, category) VALUES (?,?)", key, cat);
            for (JSONObject o : db.all("SELECT id, merchant, upi_id FROM payments WHERE needs_review=1")) {
                if (key.equals(Labels.merchantKey(o.optString("merchant"), o.isNull("upi_id") ? null : o.optString("upi_id")))) {
                    db.exec("UPDATE payments SET category=?, needs_review=0 WHERE id=?", cat, o.getLong("id"));
                }
            }
        }
        boolean hasPlace = e.has("place") && !e.isNull("place"), hasLat = e.has("lat") && !e.isNull("lat");
        if (hasPlace || hasLat) {
            String place = hasPlace ? e.getString("place") : null;
            if (place != null && place.length() > 120) place = place.substring(0, 120);
            db.exec("UPDATE payments SET place=COALESCE(?, place), lat=COALESCE(?, lat), lon=COALESCE(?, lon) WHERE id=?",
                    place, hasLat ? e.getDouble("lat") : null, hasLat ? e.getDouble("lon") : null, pid);
        }
        if (e.has("is_online") && !e.isNull("is_online")) {
            db.exec("UPDATE payments SET is_online=? WHERE id=?", e.getBoolean("is_online") ? 1 : 0, pid);
        }
        if (!db.isDemo) refreshPackAsync(false);
        return db.one("SELECT * FROM payments WHERE id=?", pid);
    }

    // ---------- nudges ----------

    static synchronized JSONObject lines(Context c) {
        if (lines == null) {
            try (InputStream in = c.getAssets().open("nudge_lines.json")) {
                lines = new JSONObject(new String(Sarvam.readAll(in), StandardCharsets.UTF_8));
                lines.remove("_doc");
            } catch (Exception e) {
                lines = new JSONObject();
            }
        }
        return lines;
    }

    JSONObject langLines(String lang) {
        JSONObject all = lines(c);
        JSONObject l = all.optJSONObject(lang);
        String saved = l == null ? Prefs.lines(c, lang) : null;
        if (saved != null) {
            try {
                return new JSONObject(saved);
            } catch (JSONException e) {
                Log.w(Sync.TAG, "saved lines unreadable");
            }
        }
        return l != null ? l : all.optJSONObject("en") != null ? all.optJSONObject("en") : new JSONObject();
    }

    static Set<String> recentLines(Db db) {
        long since = now() - 14 * Money.DAY;
        Set<String> out = new HashSet<>();
        for (JSONObject r : db.all("SELECT line FROM nudge_events WHERE action='shown' AND created_ms>=? "
                + "UNION SELECT line FROM nudges WHERE created_ms>=?", since, since)) {
            out.add(NudgeEngine.norm(r.optString("line")));
        }
        return out;
    }

    /** The pack the overlay reads: facts, display strings, placeholders, latest AI lines and the backup lines. */
    JSONObject buildPack(Db db) throws JSONException {
        JSONObject set = db.settings();
        JSONObject f = Stats.nudgeFacts(db, now());
        JSONObject ai = new JSONObject();
        for (String kind : new String[]{"food", "grocery"}) {
            JSONObject r = db.one("SELECT * FROM nudges WHERE moment LIKE ? ORDER BY id DESC LIMIT 1", kind + ":%");
            if (r != null) {
                ai.put(kind, new JSONObject().put("moment", r.getString("moment").split(":", 2)[1]).put("line", r.getString("line"))
                        .put("strength", r.getString("strength")).put("source", r.getString("source")).put("created_ms", r.getLong("created_ms")));
            }
        }
        String lang = set.optString("lang", "en");
        return new JSONObject()
                .put("generated_ms", now())
                .put("lang", lang)
                .put("nudges_on", set.optLong("nudges_on", 1) == 1)
                .put("notify_on", set.optLong("notify_on", 1) == 1)
                .put("facts", f)
                .put("display", new JSONObject().put("spent_week", "₹" + Money.rupees(f.optLong("spent_week")))
                        .put("left_till_sunday", f.isNull("left_till_sunday") ? JSONObject.NULL : "₹" + Money.rupees(f.optLong("left_till_sunday")))
                        .put("scope", f.optString("scope")))
                .put("placeholders", new JSONObject(Nudges.placeholders(f, null)))
                .put("ai", ai)
                .put("backup", langLines(lang))
                .put("pay", new JSONObject()
                        .put("spent_week", "₹" + Money.rupees(f.optLong("pay_spent_week")))
                        .put("left_till_sunday", f.isNull("pay_left_till_sunday") ? JSONObject.NULL : "₹" + Money.rupees(f.optLong("pay_left_till_sunday")))
                        .put("near_limit", f.optBoolean("pay_near_limit"))
                        .put("placeholders", new JSONObject(Nudges.payPlaceholders(f))));
    }

    /** Rebuilds the cached pack (cheap, no AI). With {@code writeLines}, 105B also writes fresh lines first. */
    public void refreshPackAsync(boolean writeLines) {
        BG.execute(() -> {
            if (writeLines) refreshNudgesNow();
            else savePack();
        });
    }

    void savePack() {
        try {
            Prefs.savePack(c, buildPack(Db.real(c)).toString());
            Log.i(Sync.TAG, "nudge pack cached");
        } catch (Exception e) {
            Log.w(Sync.TAG, "pack build failed: " + e.getClass().getSimpleName());
        }
    }

    /** 105B writes lines, Prism picks; stored so the overlay can show them instantly. Real data only. */
    void refreshNudgesNow() {
        Db db = Db.real(c);
        try {
            JSONObject set = db.settings();
            if (set.optLong("nudges_on", 1) == 1 && Sarvam.hasKey()) {
                translateLinesOnce(set.optString("lang", "en"));
                long t = now();
                JSONObject f = Stats.nudgeFacts(db, t);
                List<String> kinds = new ArrayList<>();
                kinds.add("food");
                if (!f.isNull("last_grocery")) kinds.add("grocery");
                Set<String> recent = recentLines(db);
                for (String kind : kinds) {
                    int hour = "food".equals(kind) && !f.isNull("usual_minute") ? f.getInt("usual_minute") / 60 : Money.hour(t);
                    String moment = Nudges.pickMoment(f, kind, hour);
                    JSONObject n = Nudges.generate(f, moment, set.optString("lang", "en"), langLines(set.optString("lang", "en")), recent);
                    if ("ai".equals(n.optString("source"))) {
                        db.exec("INSERT INTO nudges(moment, line, strength, source, created_ms) VALUES (?,?,?,?,?)",
                                kind + ":" + n.getString("moment"), n.getString("line"), n.getString("strength"), "ai", now());
                    }
                }
            }
        } catch (Exception e) {
            Log.w(Sync.TAG, "nudge refresh failed: " + e.getClass().getSimpleName());
        }
        savePack();
    }

    private JSONObject preview(Db db, JSONObject b) throws Exception {
        String app = b.optString("app", "zomato");
        if (!app.matches("zomato|swiggy|blinkit|gpay")) throw new ApiError(400, "Unknown app");
        String kind = "blinkit".equals(app) ? "grocery" : "gpay".equals(app) ? "pay" : "food";
        long t = now();
        boolean fixedHour = b.has("hour") && !b.isNull("hour");
        int hour = fixedHour ? b.getInt("hour") : Money.hour(t);
        JSONObject set = db.settings();
        String lang = set.optString("lang", "en");
        JSONObject f = Stats.nudgeFacts(db, t);
        f.put("now_minute", hour * 60 + (fixedHour ? 40 : Money.minute(t)));   // preview "12:40 am"
        String moment = Nudges.pickMoment(f, kind, hour);
        JSONObject n;
        String spent, left, scope;
        if ("pay".equals(kind)) {
            // UPI apps get a plain, handwritten budget line against the whole monthly target.
            List<String> ls = Nudges.backupLines(langLines(lang), "budget", Nudges.payPlaceholders(f)), fresh = new ArrayList<>();
            Set<String> recent = recentLines(db);
            for (String s : ls) if (!recent.contains(NudgeEngine.norm(s))) fresh.add(s);
            if (fresh.isEmpty()) fresh = ls;
            n = new JSONObject().put("moment", "budget")
                    .put("line", fresh.isEmpty() ? "Quick pause before you pay. Is this one needed?" : fresh.get(0))
                    .put("strength", f.optBoolean("pay_near_limit") ? "strong" : "gentle").put("source", "backup");
            spent = "₹" + Money.rupees(f.optLong("pay_spent_week"));
            left = f.isNull("pay_left_till_sunday") ? null : "₹" + Money.rupees(f.optLong("pay_left_till_sunday"));
            scope = "all spending";
        } else {
            n = Nudges.generate(f, moment, lang, langLines(lang), recentLines(db));
            if (n.isNull("line")) n.put("line", "Quick pause. Is this a want or a need?");
            db.exec("INSERT INTO nudges(moment, line, strength, source, created_ms) VALUES (?,?,?,?,?)",
                    kind + ":" + n.getString("moment"), n.getString("line"), n.getString("strength"), n.getString("source"), now());
            spent = "₹" + Money.rupees(f.optLong("spent_week"));
            left = f.isNull("left_till_sunday") ? null : "₹" + Money.rupees(f.optLong("left_till_sunday"));
            scope = f.optString("scope");
        }
        return n.put("spent_week", spent).put("left_till_sunday", left == null ? JSONObject.NULL : left).put("scope", scope);
    }

    /** Logs a tap on a nudge. "Not today" on a food app counts the average order as saved. */
    public JSONObject event(Db db, JSONObject e) throws Exception {
        String action = e.optString("action");
        if (!action.matches("shown|continue|not_today")) throw new ApiError(400, "Unknown action");
        String moment = e.isNull("moment") ? null : e.optString("moment", null);
        String app = e.isNull("app") ? null : e.optString("app", null);
        long saved = 0;
        if ("not_today".equals(action) && !"budget".equals(moment)) {   // a UPI app: the amount skipped is unknown
            JSONObject f = Stats.nudgeFacts(db, now());
            saved = "blinkit".equalsIgnoreCase(app == null ? "" : app) ? f.optLong("avg_grocery_order") : f.optLong("avg_food_order");
        }
        String line = e.optString("line", "");
        db.exec("INSERT INTO nudge_events(line, moment, app, action, saved, created_ms) VALUES (?,?,?,?,?,?)",
                line.length() > 300 ? line.substring(0, 300) : line, moment, app, action, saved, now());
        return new JSONObject().put("saved", saved);
    }

    // ---------- bills ----------

    /** Starts Document AI on a file. Returns {id, status, error?}. Used by the page and by "Share → TrackR". */
    public JSONObject newBill(Db db, byte[] data, String filename, String ctype) throws JSONException {
        ContentValues v = new ContentValues();
        v.put("status", "processing");
        v.put("created_ms", now());
        long bid = db.insert("bills", v);
        try {
            String job = Sarvam.extractStart(data, filename, ctype, Bills.schema());
            db.exec("UPDATE bills SET job_id=? WHERE id=?", job, bid);
            return new JSONObject().put("id", bid).put("status", "processing");
        } catch (Sarvam.SarvamException e) {
            db.exec("UPDATE bills SET status='failed', error=? WHERE id=?", e.getMessage(), bid);
            return new JSONObject().put("id", bid).put("status", "failed").put("error", e.getMessage());
        }
    }

    public static String billType(String ctype, String name) throws ApiError {
        String t = ctype == null ? "" : ctype.toLowerCase(Locale.ROOT);
        if (t.equals("image/jpg")) t = "image/jpeg";
        if (!t.matches("application/pdf|image/png|image/jpeg")) {
            String n = name == null ? "" : name.toLowerCase(Locale.ROOT);
            if (n.endsWith(".pdf")) t = "application/pdf";
            else if (n.endsWith(".png")) t = "image/png";
            else if (n.endsWith(".jpg") || n.endsWith(".jpeg")) t = "image/jpeg";
            else if (t.equals("image/webp") || n.endsWith(".webp")) throw new ApiError(400, "Please share the bill as a PDF, PNG or JPEG");
            else throw new ApiError(400, "Upload a PDF, photo or screenshot");
        }
        return t;
    }

    private JSONObject uploadBill(Db db, JSONObject b) throws Exception {
        String name = b.optString("name", "bill");
        String type = billType(b.optString("type", ""), name);
        byte[] data = Base64.decode(b.optString("data_b64", ""), Base64.DEFAULT);
        if (data.length == 0) throw new ApiError(400, "That file is empty");
        if (data.length > 20 * 1024 * 1024) throw new ApiError(400, "That file is over 20 MB");
        return newBill(db, data, name, type);
    }

    private String finishBill(Db db, JSONObject b) throws Sarvam.SarvamException, JSONException {
        String status = Sarvam.extractStatus(b.getString("job_id"));
        if (!Sarvam.terminal(status)) return status;
        long id = b.getLong("id");
        if ("failed".equals(status) || "rejected".equals(status)) {
            db.exec("UPDATE bills SET status='failed', error=? WHERE id=?",
                    "Couldn't read this bill. Try a clearer photo, or enter it by hand.", id);
            return "failed";
        }
        JSONObject r = Sarvam.extractResults(b.getString("job_id"));
        JSONObject res = r.optJSONObject("result");
        JSONObject ex = Bills.fromExtract(res == null ? new JSONObject() : res, r.optJSONObject("annotations"));
        JSONObject bill = ex.getJSONObject("bill");
        JSONArray items = ex.getJSONArray("items");
        List<Object[]> labs;
        try {
            labs = Bills.labelItems(items);
        } catch (Sarvam.SarvamException e) {
            labs = new ArrayList<>();
            for (int i = 0; i < items.length(); i++) labs.add(new Object[]{"shared", null});
        }
        for (int i = 0; i < items.length(); i++) {
            JSONObject it = items.getJSONObject(i);
            db.exec("INSERT INTO bill_items(bill_id, name, qty, line_total, label, label_prob) VALUES (?,?,?,?,?,?)",
                    id, it.getString("name"), it.getDouble("qty"), it.getLong("line_total"), labs.get(i)[0], labs.get(i)[1]);
        }
        JSONObject chk = Bills.check(bill, items);
        db.exec("UPDATE bills SET status='ready', merchant=?, bill_date=?, discount=?, delivery_fee=?, other_fees=?, food_tax=?, "
                        + "alcohol_tax=?, tip=?, grand_total=?, doubtful_json=? WHERE id=?",
                bill.isNull("merchant") ? null : bill.getString("merchant"), bill.isNull("bill_date") ? null : bill.getString("bill_date"),
                bill.getLong("discount"), bill.getLong("delivery_fee"), bill.getLong("other_fees"), bill.getLong("food_tax"),
                bill.getLong("alcohol_tax"), bill.getLong("tip"), bill.isNull("grand_total") ? null : bill.getLong("grand_total"),
                chk.getJSONArray("doubtful").toString(), id);
        return "ready";
    }

    private JSONObject getBill(Db db, long id) throws Exception {
        JSONObject b = db.one("SELECT * FROM bills WHERE id=?", id);
        if (b == null) throw new ApiError(404, "Bill not found");
        String progress = null;
        if ("processing".equals(b.optString("status")) && !b.isNull("job_id")) {
            try {
                progress = finishBill(db, b);
            } catch (Sarvam.SarvamException e) {
                db.exec("UPDATE bills SET status='failed', error=? WHERE id=?", e.getMessage(), id);
            }
        }
        return Bills.load(db, id).put("progress", progress == null ? JSONObject.NULL : progress);
    }

    private JSONObject listBills(Db db) throws JSONException {
        return new JSONObject().put("bills", new JSONArray(db.all("SELECT id, status, merchant, bill_date, grand_total, payment_id, "
                + "created_ms FROM bills ORDER BY id DESC LIMIT 20")));
    }

    private static long nonNeg(JSONObject b, String k) throws ApiError {
        long v = b.optLong(k, 0);
        if (v < 0) throw new ApiError(400, "Please check what you entered.");
        return v;
    }

    private void writeBill(Db db, long bid, JSONObject e) throws Exception {
        long grand = e.optLong("grand_total", 0);
        if (grand <= 0) throw new ApiError(400, "Enter the grand total");
        JSONArray items = e.optJSONArray("items");
        if (items == null) items = new JSONArray();
        if (items.length() > 200) throw new ApiError(400, "Too many items");
        JSONArray clean = new JSONArray();
        for (int i = 0; i < items.length(); i++) {
            JSONObject it = items.getJSONObject(i);
            String name = it.optString("name", "").trim();
            if (name.isEmpty()) continue;
            String label = it.optString("label", "shared");
            if (!label.matches("veg|nonveg|alcohol|shared")) label = "shared";
            long lt = it.optLong("line_total", 0);
            if (lt < 0) throw new ApiError(400, "Please check the item amounts.");
            clean.put(new JSONObject().put("name", name.length() > 120 ? name.substring(0, 120) : name)
                    .put("qty", it.optDouble("qty", 1)).put("line_total", lt).put("label", label));
        }
        JSONObject bill = new JSONObject();
        for (String k : new String[]{"discount", "delivery_fee", "other_fees", "food_tax", "alcohol_tax", "tip"}) bill.put(k, nonNeg(e, k));
        bill.put("grand_total", grand);
        db.exec("DELETE FROM bill_items WHERE bill_id=?", bid);
        for (int i = 0; i < clean.length(); i++) {
            JSONObject it = clean.getJSONObject(i);
            db.exec("INSERT INTO bill_items(bill_id, name, qty, line_total, label, label_prob) VALUES (?,?,?,?,?,1)",
                    bid, it.getString("name"), it.getDouble("qty"), it.getLong("line_total"), it.getString("label"));
        }
        JSONObject chk = Bills.check(bill, clean);
        String merchant = e.isNull("merchant") ? null : e.optString("merchant", null);
        String date = e.isNull("bill_date") ? null : e.optString("bill_date", null);
        db.exec("UPDATE bills SET status='ready', merchant=?, bill_date=?, discount=?, delivery_fee=?, other_fees=?, food_tax=?, "
                        + "alcohol_tax=?, tip=?, grand_total=?, doubtful_json=?, error=NULL WHERE id=?",
                merchant, date, bill.getLong("discount"), bill.getLong("delivery_fee"), bill.getLong("other_fees"),
                bill.getLong("food_tax"), bill.getLong("alcohol_tax"), bill.getLong("tip"), grand,
                chk.getJSONArray("doubtful").toString(), bid);
        Bills.countFull(db, bid);   // the bill changed, so an earlier split no longer holds
        db.exec("DELETE FROM splits WHERE bill_id=?", bid);
    }

    private JSONObject saveBill(Db db, long bid, JSONObject e) throws Exception {
        if (db.one("SELECT 1 FROM bills WHERE id=?", bid) == null) throw new ApiError(404, "Bill not found");
        writeBill(db, bid, e);
        return Bills.load(db, bid);
    }

    /** When Document AI can't help, the user types the bill in. */
    private JSONObject manualBill(Db db, JSONObject e) throws Exception {
        if (e.optLong("grand_total", 0) <= 0) throw new ApiError(400, "Enter the grand total");
        ContentValues v = new ContentValues();
        v.put("status", "ready");
        v.put("created_ms", now());
        long bid = db.insert("bills", v);
        writeBill(db, bid, e);
        return Bills.load(db, bid);
    }

    private JSONObject matchBill(Db db, long bid, JSONObject m) throws Exception {
        Long pid = m.isNull("payment_id") || !m.has("payment_id") ? null : m.getLong("payment_id");
        if (pid != null && db.one("SELECT 1 FROM payments WHERE id=?", pid) == null) throw new ApiError(404, "Payment not found");
        Bills.countFull(db, bid);
        db.exec("UPDATE bills SET payment_id=? WHERE id=?", pid, bid);
        JSONObject counted = Bills.countMyShare(db, bid), out = Bills.load(db, bid);
        if (out == null) throw new ApiError(404, "Bill not found");
        return out.put("counted", counted == null ? JSONObject.NULL : counted);
    }

    private JSONObject split(Db db, long bid, JSONObject body) throws Exception {
        JSONObject b = Bills.load(db, bid);
        if (b == null || !"ready".equals(b.optString("status"))) throw new ApiError(400, "The bill isn't ready yet");
        JSONArray in = body.optJSONArray("people");
        if (in == null || in.length() == 0) throw new ApiError(400, "Add at least one person");
        if (in.length() > 30) throw new ApiError(400, "That's a lot of people. 30 at most.");
        JSONArray people = new JSONArray();
        for (int i = 0; i < in.length(); i++) {
            JSONObject p = in.getJSONObject(i);
            String name = p.optString("name", "").trim();
            if (name.isEmpty()) name = "Someone";
            people.put(new JSONObject().put("name", name.length() > 40 ? name.substring(0, 40) : name)
                    .put("nonveg", p.optBoolean("nonveg", true)).put("drinks", p.optBoolean("drinks", false)));
        }
        JSONObject res = Split.splitBill(people, b.getJSONArray("items"), b);
        res.put("message", Split.whatsappMessage(b.isNull("merchant") ? null : b.optString("merchant"), res));
        db.exec("INSERT INTO splits(bill_id, people_json, result_json, created_ms) VALUES (?,?,?,?)",
                bid, people.toString(), res.toString(), now());
        JSONObject counted = Bills.countMyShare(db, bid);
        return res.put("counted", counted == null ? JSONObject.NULL : counted);
    }

    /** Count only your share of a split payment, or all of it (when nobody is paying you back). */
    private JSONObject count(Db db, long bid, JSONObject b) throws Exception {
        JSONObject counted = null;
        if (b.optBoolean("mine", true)) counted = Bills.countMyShare(db, bid);
        else Bills.countFull(db, bid);
        return new JSONObject().put("counted", counted == null ? JSONObject.NULL : counted);
    }

    // ---------- chat, should I buy, report ----------

    private JSONObject chat(Db db, JSONObject b) throws Exception {
        JSONArray msgs = b.optJSONArray("messages");
        if (msgs == null || msgs.length() == 0 || msgs.length() > 20) throw new ApiError(400, "Ask a question");
        return Chat.answer(db, now(), msgs);
    }

    private JSONObject buy(Db db, JSONObject b) throws Exception {
        String item = b.optString("item", "").trim();
        double priceR = b.optDouble("price", 0);
        if (item.isEmpty() || item.length() > 120 || !(priceR > 0) || priceR > 10_000_000) throw new ApiError(400, "Enter an item and a price");
        long t = now(), price = Math.round(priceR * 100);
        Stats.Range r = Stats.period("this_month", t, null, null);
        long spent = Stats.total(db, r.start, r.end, null)[0];
        Money.Status st = Money.targetStatus(Stats.nullableLong(db.settings(), "monthly_target"), spent, t);
        JSONObject facts = new JSONObject().put("item", item).put("price", Chat.r(price)).put("spent_this_month", Chat.r(spent))
                .put("days_left_in_month", st.daysLeft);
        if (st.target != null) {
            facts.put("monthly_target", Chat.r(st.target)).put("left_this_month", Chat.r(st.remaining))
                    .put("safe_to_spend_per_day", Chat.r(st.safePerDay))
                    .put("price_as_percent_of_what_is_left", st.remaining > 0 ? Math.round(100.0 * price / st.remaining) + "%" : "more than what is left");
        }
        JSONObject a = Sarvam.decide(facts, new JSONObject().put("verdict", new JSONObject().put("type", "choice")
                .put("instructions", "Given the budget facts, should this person buy the item now?")
                .put("criteria", new JSONObject()
                        .put("buy", "Affordable within what is left and sensible to buy now")
                        .put("wait", "Useful, but better to wait until next month or until it is on sale")
                        .put("skip", "Not affordable or not worth it given what is left")))).getJSONObject("verdict");
        JSONObject probs = new JSONObject();
        JSONObject raw = a.optJSONObject("probabilities");
        for (String k : new String[]{"buy", "wait", "skip"}) probs.put(k, Math.round((raw == null ? 0 : raw.optDouble(k, 0)) * 1000) / 1000.0);
        String choice = a.optString("choice", "wait");
        String why;
        try {
            why = Sarvam.chatText("Facts: " + facts + "\nDecision: " + choice + ".\nExplain this decision in exactly two short, kind "
                    + "sentences. Use only numbers from the facts; do no maths.", null, 700);
        } catch (Sarvam.SarvamException e) {
            why = e.getMessage();
        }
        return new JSONObject().put("verdict", choice).put("probability", probs.optDouble(choice)).put("probabilities", probs)
                .put("why", why).put("facts", facts);
    }

    private JSONObject report(Db db, String period, String start, String end) throws JSONException {
        long t = now();
        if (period == null) period = "this_month";
        Stats.Range r = Stats.period(period, t, start, end);
        JSONObject rep = MapReport.report(Stats.payments(db, r.start, r.end, null, null, null));
        rep.put("label", r.label);
        Long tgt = Stats.nullableLong(db.settings(), "monthly_target");
        if (tgt != null && "this_week".equals(period)) tgt = tgt * 7 / Money.daysInMonth(t);
        else if (tgt != null && "custom".equals(period)) tgt = tgt * Math.max(1, (r.end - r.start) / Money.DAY) / Money.daysInMonth(t);
        return rep.put("target", Stats.n(tgt)).put("category_names", Labels.namesJson());
    }

    private static final Pattern NUM = Pattern.compile("\\d[\\d,.]*");

    private static Set<String> numbers(String s) {
        Set<String> out = new HashSet<>();
        Matcher m = NUM.matcher(Nudges.asciiDigits(s));
        while (m.find()) out.add(m.group().replaceAll("[.,]+$", ""));
        return out;
    }

    private JSONObject summary(Db db, JSONObject q) throws JSONException {
        JSONObject r = report(db, q.optString("period", "this_month"), q.optString("start", null), q.optString("end", null));
        JSONArray pc = r.getJSONArray("pie_category"), rp = r.getJSONArray("ranked_places");
        JSONObject topCat = pc.length() > 0 ? pc.getJSONObject(0) : null, topPlace = rp.length() > 0 ? rp.getJSONObject(0) : null;
        JSONObject facts = new JSONObject().put("period", r.getString("label")).put("total spent", Chat.r(r.getLong("total")))
                .put("spent online", Chat.r(r.getLong("online")))
                .put("spent in person at places on the map", Chat.r(r.getLong("mapped")))
                .put("spent in person with no location", Chat.r(r.getLong("unmapped")));
        if (!r.isNull("target")) facts.put("target for the period", Chat.r(r.getLong("target")));
        if (topCat != null) {
            String nm = Labels.NAMES.containsKey(topCat.getString("key")) ? Labels.NAMES.get(topCat.getString("key")) : "Other";
            facts.put("biggest category", nm + " " + Chat.r(topCat.getLong("amount")) + " (" + topCat.get("pct") + "%)");
        }
        if (topPlace != null) {
            facts.put("top place", topPlace.getString("name") + " " + Chat.r(topPlace.getLong("total")) + ", " + topPlace.getInt("visits") + " visits");
        }
        String fallback = "You spent " + facts.getString("total spent") + " " + r.getString("label")
                + (!r.isNull("target") ? ", against a target of " + facts.getString("target for the period") + "." : ".")
                + (topCat != null ? " " + facts.getString("biggest category") + " was the biggest category." : "");
        try {
            String text = Sarvam.chatText("Facts: " + facts + "\nWrite exactly two short sentences summarising this spending report "
                    + "for the person who spent it (say 'you'). Use only these numbers, copied exactly. Plain words, no field names, "
                    + "no advice lists, no maths.", null, 700);
            Set<String> allowed = numbers(facts.toString());
            for (String n : numbers(text)) {
                if (!allowed.contains(n)) return new JSONObject().put("summary", fallback).put("source", "code");
            }
            return new JSONObject().put("summary", text).put("source", "ai");
        } catch (Sarvam.SarvamException e) {
            return new JSONObject().put("summary", fallback).put("source", "code").put("error", e.getMessage());
        }
    }
}
