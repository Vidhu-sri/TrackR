package com.trackr.app;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.ParseException;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/** Read-only spending queries. Code does the maths here, never a model. Ported from backend/app/stats.py. */
public final class Stats {
    private Stats() {}

    /** {start_ms, end_ms exclusive} and a label. */
    public static final class Range {
        public final long start, end;
        public final String label;

        Range(long start, long end, String label) {
            this.start = start;
            this.end = end;
            this.label = label;
        }
    }

    static String monthLabel(long ms) {
        SimpleDateFormat f = new SimpleDateFormat("MMMM yyyy", Locale.US);
        f.setTimeZone(Money.IST);
        return f.format(new Date(ms));
    }

    static long parseDay(String s) throws ParseException {
        SimpleDateFormat f = new SimpleDateFormat("yyyy-MM-dd", Locale.US);
        f.setTimeZone(Money.IST);
        f.setLenient(false);
        return f.parse(s).getTime();
    }

    public static Range period(String period, long now, String start, String end) {
        if (period == null) period = "this_month";
        switch (period) {
            case "this_week": {
                long s = Money.weekStart(now);
                return new Range(s, Money.addDays(s, 7), "this week");
            }
            case "last_week": {
                long s = Money.addDays(Money.weekStart(now), -7);
                return new Range(s, Money.addDays(s, 7), "last week");
            }
            case "last_month": {
                long e = Money.monthStart(now);
                long s = Money.monthStart(e - 1);
                return new Range(s, e, monthLabel(s));
            }
            case "custom":
                if (start != null && end != null) {
                    try {
                        return new Range(parseDay(start), Money.addDays(parseDay(end), 1), start + " to " + end);
                    } catch (ParseException ignored) {
                        // fall through to this month
                    }
                }
                break;
            case "last_30_days":
                return new Range(now - 30 * Money.DAY, now + 1, "last 30 days");
            default:
                break;
        }
        return new Range(Money.monthStart(now), Money.nextMonthStart(now), "this month");
    }

    public static List<JSONObject> payments(Db db, long s, long e, String category, String merchant, Integer limit) {
        StringBuilder q = new StringBuilder("SELECT * FROM payments WHERE paid_ms>=? AND paid_ms<?");
        List<Object> a = new ArrayList<>();
        a.add(s);
        a.add(e);
        if (category != null) {
            q.append(" AND category=?");
            a.add(category);
        }
        if (merchant != null && !merchant.isEmpty()) {
            q.append(" AND LOWER(merchant) LIKE ?");
            a.add("%" + merchant.toLowerCase(Locale.ROOT) + "%");
        }
        q.append(" ORDER BY paid_ms DESC");
        if (limit != null) q.append(" LIMIT ").append(Math.max(1, limit));
        return db.all(q.toString(), a.toArray());
    }

    /** {sum, count}. */
    public static long[] total(Db db, long s, long e, String category) {
        JSONObject r = category == null
                ? db.one("SELECT COALESCE(SUM(amount),0) s, COUNT(*) n FROM payments WHERE paid_ms>=? AND paid_ms<?", s, e)
                : db.one("SELECT COALESCE(SUM(amount),0) s, COUNT(*) n FROM payments WHERE paid_ms>=? AND paid_ms<? AND category=?",
                s, e, category);
        return new long[]{r.optLong("s"), r.optLong("n")};
    }

    public static JSONArray byCategory(Db db, long s, long e) throws JSONException {
        JSONArray out = new JSONArray();
        for (JSONObject r : db.all("SELECT COALESCE(category,'other') c, SUM(amount) s, COUNT(*) n FROM payments "
                + "WHERE paid_ms>=? AND paid_ms<? GROUP BY c ORDER BY s DESC", s, e)) {
            out.put(new JSONObject().put("category", r.optString("c")).put("amount", r.optLong("s")).put("count", r.optLong("n")));
        }
        return out;
    }

    static JSONArray topMerchants(Db db, long s, long e, int n) throws JSONException {
        JSONArray out = new JSONArray();
        for (JSONObject r : db.all("SELECT merchant, SUM(amount) s, COUNT(*) c FROM payments WHERE paid_ms>=? AND paid_ms<? "
                + "GROUP BY LOWER(merchant) ORDER BY s DESC LIMIT " + n, s, e)) {
            out.put(new JSONObject().put("merchant", r.optString("merchant")).put("amount", r.optLong("s")).put("count", r.optLong("c")));
        }
        return out;
    }

    static JSONObject impulse(Db db, long s, long e) throws JSONException {
        JSONObject r = db.one("SELECT COALESCE(SUM(amount),0) s, COUNT(*) n FROM payments WHERE paid_ms>=? AND paid_ms<? "
                + "AND impulse>=2.5", s, e);
        return new JSONObject().put("amount", r.optLong("s")).put("count", r.optLong("n"));
    }

    static JSONObject savedNotToday(Db db, long since) throws JSONException {
        JSONObject r = db.one("SELECT COALESCE(SUM(saved),0) s, COUNT(*) n FROM nudge_events WHERE action='not_today' "
                + "AND created_ms>=?", since);
        return new JSONObject().put("amount", r.optLong("s")).put("count", r.optLong("n"));
    }

    /** Totals of the last {@code months} full months before this one. */
    static List<Long> monthlyTotals(Db db, long now, int months) {
        List<Long> out = new ArrayList<>();
        long e = Money.monthStart(now);
        for (int i = 0; i < months; i++) {
            long s = Money.monthStart(e - 1);
            out.add(total(db, s, e, null)[0]);
            e = s;
        }
        return out;
    }

    static JSONObject categoryTargets(Db db) throws JSONException {
        JSONObject o = new JSONObject();
        for (JSONObject r : db.all("SELECT category, target FROM category_targets")) o.put(r.optString("category"), r.optLong("target"));
        return o;
    }

    static Long nullableLong(JSONObject o, String k) {
        return o == null || o.isNull(k) || !o.has(k) ? null : o.optLong(k);
    }

    static Object n(Long v) {
        return v == null ? JSONObject.NULL : v;
    }

    static JSONObject statusJson(Money.Status s) throws JSONException {
        return new JSONObject().put("target", n(s.target)).put("spent", s.spent).put("days_left", s.daysLeft)
                .put("days_in_month", s.daysInMonth).put("forecast", s.forecast).put("remaining", n(s.remaining))
                .put("safe_per_day", n(s.safePerDay)).put("weekly_limit", n(s.weeklyLimit))
                .put("left_till_sunday", n(s.leftTillSunday)).put("pct", s.pct == null ? JSONObject.NULL : s.pct)
                .put("forecast_over", n(s.forecastOver));
    }

    public static JSONObject dashboard(Db db, long now) throws JSONException {
        JSONObject set = db.settings();
        Range m = period("this_month", now, null, null);
        long[] t = total(db, m.start, m.end, null);
        Long target = nullableLong(set, "monthly_target");
        JSONArray cats = byCategory(db, m.start, m.end);
        JSONObject ct = categoryTargets(db);
        JSONArray catStatus = new JSONArray();
        for (String cat : Labels.keys(ct)) {
            long spent = 0;
            for (int i = 0; i < cats.length(); i++) {
                if (cat.equals(cats.getJSONObject(i).optString("category"))) spent = cats.getJSONObject(i).optLong("amount");
            }
            catStatus.put(statusJson(Money.targetStatus(ct.getLong(cat), spent, now)).put("category", cat));
        }
        Long suggestion = target == null ? Money.suggestTarget(monthlyTotals(db, now, 3)) : null;
        JSONArray review = new JSONArray(db.all("SELECT * FROM payments WHERE needs_review=1 ORDER BY paid_ms DESC LIMIT 5"));
        return new JSONObject()
                .put("settings", new JSONObject().put("lang", set.optString("lang", "en"))
                        .put("nudges_on", set.optLong("nudges_on", 1) == 1).put("notify_on", set.optLong("notify_on", 1) == 1)
                        .put("is_demo", db.isDemo))
                .put("month", monthLabel(now))
                .put("count", t[1])
                .put("status", statusJson(Money.targetStatus(target, t[0], now)))
                .put("category_targets", catStatus)
                .put("suggested_target", n(suggestion))
                .put("categories", cats)
                .put("top_merchants", topMerchants(db, m.start, m.end, 5))
                .put("impulse", impulse(db, m.start, m.end))
                .put("saved", savedNotToday(db, m.start))
                .put("needs_review", review);
    }

    // ---------- nudge facts: every number a nudge line may use, computed here ----------

    public static JSONObject nudgeFacts(Db db, long now) throws JSONException {
        JSONObject set = db.settings();
        long ws = Money.weekStart(now), nms = now + 1, since60 = now - 60 * Money.DAY;
        List<JSONObject> food = payments(db, since60, nms, "food_delivery", null, null);
        List<JSONObject> groc = payments(db, since60, nms, "groceries", null, null);
        int foodWeek = 0;
        for (JSONObject p : food) if (p.optLong("paid_ms") >= ws) foodWeek++;

        JSONObject ct = categoryTargets(db);
        Range m = period("this_month", now, null, null);
        Long monthly = nullableLong(set, "monthly_target");
        long allMonth = total(db, m.start, m.end, null)[0], allWeek = total(db, ws, nms, null)[0];
        Long tgt;
        long spentM, spentW;
        String scope;
        if (ct.has("food_delivery") && ct.getLong("food_delivery") > 0) {
            tgt = ct.getLong("food_delivery");
            spentM = total(db, m.start, m.end, "food_delivery")[0];
            spentW = total(db, ws, nms, "food_delivery")[0];
            scope = "food delivery";
        } else {
            tgt = monthly;
            spentM = allMonth;
            spentW = allWeek;
            scope = "all spending";
        }
        Money.Status st = Money.targetStatus(tgt, spentM, now);

        Integer usual = null;
        if (!food.isEmpty()) {
            List<Integer> mins = new ArrayList<>();
            for (JSONObject p : food) mins.add(Money.hour(p.optLong("paid_ms")) * 60 + Money.minute(p.optLong("paid_ms")));
            Collections.sort(mins);
            int k = mins.size();
            usual = k % 2 == 1 ? mins.get(k / 2) : (mins.get(k / 2 - 1) + mins.get(k / 2)) / 2;   // median, like Python
        }
        long avgFood = 0, avgGroc = 0;
        for (JSONObject p : food) avgFood += p.optLong("amount");
        for (JSONObject p : groc) avgGroc += p.optLong("amount");
        avgFood = food.isEmpty() ? 0 : avgFood / food.size();
        avgGroc = groc.isEmpty() ? 0 : avgGroc / groc.size();
        Integer streak = null;
        if (!food.isEmpty()) {
            streak = (int) ((Money.midnight(now).getTimeInMillis() - Money.midnight(food.get(0).optLong("paid_ms")).getTimeInMillis())
                    / Money.DAY);
        }
        JSONObject lastBill = db.one("SELECT merchant, grand_total FROM bills WHERE status='ready' ORDER BY created_ms DESC LIMIT 1");
        double pct = st.pct == null ? 0 : st.pct;
        long left = st.leftTillSunday == null ? 0 : st.leftTillSunday;
        boolean near = tgt != null && tgt > 0 && (pct >= 80 || left < 2 * Math.max(avgFood, 1));

        // UPI apps get a budget line against the whole monthly target, not the food one.
        Money.Status all = Money.targetStatus(monthly, allMonth, now);
        boolean payNear = all.target != null && ((all.pct == null ? 0 : all.pct) >= 80);

        return new JSONObject()
                .put("scope", scope)
                .put("spent_week", spentW)
                .put("left_till_sunday", n(st.leftTillSunday))
                .put("weekly_limit", n(st.weeklyLimit))
                .put("month_target", n(tgt))
                .put("month_spent", spentM)
                .put("orders_week", foodWeek)
                .put("next_order", foodWeek + 1)
                .put("streak_days", streak == null ? JSONObject.NULL : streak)
                .put("usual_minute", usual == null ? JSONObject.NULL : usual)
                .put("avg_food_order", avgFood)
                .put("avg_grocery_order", avgGroc)
                .put("last_grocery", groc.isEmpty() ? JSONObject.NULL : groc.get(0).optLong("amount"))
                .put("last_bill", lastBill == null ? JSONObject.NULL
                        : new JSONObject().put("merchant", lastBill.opt("merchant")).put("total", lastBill.opt("grand_total")))
                .put("near_limit", near)
                .put("pay_spent_week", allWeek)
                .put("pay_left_till_sunday", n(all.leftTillSunday))
                .put("pay_near_limit", payNear);
    }
}
