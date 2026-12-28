package com.trackr.app;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Calendar;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/**
 * Bills with Sarvam Document AI Extract: schema, validation (parts must add up), matching to a payment, and
 * Prism item labels for the fair split. The maths is pure Java. Ported from backend/app/bills.py.
 */
public final class Bills {
    static final String[] MONEY_FIELDS = {"discount", "delivery_fee", "other_fees", "food_tax", "alcohol_tax", "tip", "grand_total"};
    static final long TOLERANCE = 100;   // paise: allow a ₹1 round-off

    private Bills() {}

    private static JSONObject num(String d) throws JSONException {
        return new JSONObject().put("type", "number").put("description", d);
    }

    private static JSONObject str(String d) throws JSONException {
        return new JSONObject().put("type", "string").put("description", d);
    }

    public static String schema() {
        try {
            JSONObject item = new JSONObject().put("type", "object").put("properties", new JSONObject()
                    .put("name", str("Item name"))
                    .put("quantity", num("Quantity, 1 if not shown"))
                    .put("line_total", num("Amount for this line in rupees (quantity times price)")));
            return new JSONObject().put("type", "object").put("properties", new JSONObject()
                    .put("merchant", str("Restaurant, shop or app name at the top of the bill"))
                    .put("date", str("Bill date as YYYY-MM-DD"))
                    .put("items", new JSONObject().put("type", "array")
                            .put("description", "Every ordered item line, not totals, taxes or fees").put("items", item))
                    .put("discount", num("Total discount or offer in rupees, as a positive number; 0 if none"))
                    .put("delivery_fee", num("Delivery fee in rupees; 0 if none"))
                    .put("other_fees", num("Service charge, packaging, platform and other fees, summed; 0 if none"))
                    .put("food_tax", num("GST on food: CGST plus SGST plus IGST, summed; 0 if none"))
                    .put("alcohol_tax", num("VAT or tax on liquor or alcohol; 0 if none"))
                    .put("tip", num("Tip in rupees; 0 if none"))
                    .put("grand_total", num("Grand total payable in rupees"))).toString();
        } catch (JSONException e) {
            throw new IllegalStateException(e);
        }
    }

    public static long paise(Object v) {
        if (v == null || v == JSONObject.NULL) return 0;
        try {
            String s = String.valueOf(v).replace(",", "").replace("₹", "").trim();
            return s.isEmpty() ? 0 : Math.round(Double.parseDouble(s) * 100);
        } catch (NumberFormatException e) {
            return 0;
        }
    }

    /** Document AI result + annotations -> bill fields (paise) and items; low-confidence fields noted. */
    public static JSONObject fromExtract(JSONObject result, JSONObject annotations) throws JSONException {
        JSONObject bill = new JSONObject();
        String merchant = result.isNull("merchant") ? "" : result.optString("merchant", "").trim();
        bill.put("merchant", merchant.isEmpty() ? JSONObject.NULL : merchant);
        bill.put("bill_date", result.isNull("date") ? JSONObject.NULL : result.optString("date", ""));
        for (String k : MONEY_FIELDS) {
            if (result.has(k) && !result.isNull(k)) bill.put(k, paise(result.get(k)));
            else bill.put(k, "grand_total".equals(k) ? JSONObject.NULL : (Object) 0L);
        }
        JSONArray items = new JSONArray();
        JSONArray raw = result.optJSONArray("items");
        if (raw != null) {
            for (int i = 0; i < raw.length(); i++) {
                JSONObject it = raw.optJSONObject(i);
                if (it == null) continue;
                String name = it.optString("name", "").trim();
                if (name.isEmpty() || it.isNull("name")) continue;
                double qty = it.isNull("quantity") ? 1 : it.optDouble("quantity", 1);
                if (Double.isNaN(qty) || qty == 0) qty = 1;
                items.put(new JSONObject().put("name", name).put("qty", qty).put("line_total", paise(it.opt("line_total"))));
            }
        }
        JSONArray low = new JSONArray();
        if (annotations != null) {
            for (String k : Labels.keys(annotations)) {
                JSONObject a = annotations.optJSONObject(k);
                if (a != null && a.has("confidence") && !a.isNull("confidence") && a.optDouble("confidence", 1) < 0.85) low.put(k);
            }
        }
        bill.put("_low_confidence", low);
        return new JSONObject().put("bill", bill).put("items", items);
    }

    private static long g(JSONObject b, String k) {
        return b.isNull(k) ? 0 : b.optLong(k, 0);
    }

    /** Do the parts add up to the total? Returns the computed sum, the gap and doubtful fields. */
    public static JSONObject check(JSONObject bill, JSONArray items) throws JSONException {
        long itemsSum = 0;
        for (int i = 0; i < items.length(); i++) itemsSum += items.getJSONObject(i).optLong("line_total");
        long computed = itemsSum - g(bill, "discount") + g(bill, "delivery_fee") + g(bill, "other_fees")
                + g(bill, "food_tax") + g(bill, "alcohol_tax") + g(bill, "tip");
        boolean hasTotal = bill.has("grand_total") && !bill.isNull("grand_total");
        TreeSet<String> doubt = new TreeSet<>();
        JSONArray low = bill.optJSONArray("_low_confidence");
        if (low != null) for (int i = 0; i < low.length(); i++) doubt.add(low.optString(i));
        Long gap = null;
        if (!hasTotal) {
            doubt.add("grand_total");
        } else {
            gap = bill.getLong("grand_total") - computed;
            if (Math.abs(gap) > TOLERANCE) {
                // Highlight the fields most likely to be misread: the total, the items and any non-zero extras.
                doubt.add("grand_total");
                doubt.add("items");
                for (int i = 0; i < MONEY_FIELDS.length - 1; i++) if (g(bill, MONEY_FIELDS[i]) != 0) doubt.add(MONEY_FIELDS[i]);
            }
        }
        return new JSONObject().put("items_sum", itemsSum).put("computed", computed)
                .put("gap", gap == null ? JSONObject.NULL : gap)
                .put("adds_up", gap != null && Math.abs(gap) <= TOLERANCE)
                .put("doubtful", new JSONArray(new ArrayList<>(doubt)));
    }

    static Long billTimeMs(String billDate) {
        if (billDate == null || billDate.trim().isEmpty()) return null;
        for (String fmt : new String[]{"yyyy-MM-dd", "dd/MM/yyyy", "dd-MM-yyyy", "dd/MM/yy"}) {
            try {
                SimpleDateFormat f = new SimpleDateFormat(fmt, Locale.US);
                f.setTimeZone(Money.IST);
                f.setLenient(false);
                Calendar c = Money.cal(f.parse(billDate.trim()).getTime());
                c.set(Calendar.HOUR_OF_DAY, 12);
                return c.getTimeInMillis();
            } catch (Exception ignored) {
                // try the next format
            }
        }
        return null;
    }

    /** Payments with the same total (±₹1) within 3 days of the bill date, closest first. */
    static JSONArray matchCandidates(Db db, Long total, String billDate, long createdMs) {
        if (total == null || total == 0) return new JSONArray();
        Long bt = billTimeMs(billDate);
        long t = bt != null ? bt : createdMs, window = 3 * Money.DAY;
        List<JSONObject> rows = db.all("SELECT * FROM payments WHERE ABS(COALESCE(paid_total, amount)-?)<=? AND paid_ms BETWEEN ? AND ?",
                total, TOLERANCE, t - window, t + window);
        final long tt = t, tot = total;
        Collections.sort(rows, (a, b) -> {
            int c = Long.compare(Math.abs(paid(a) - tot), Math.abs(paid(b) - tot));
            return c != 0 ? c : Long.compare(Math.abs(a.optLong("paid_ms") - tt), Math.abs(b.optLong("paid_ms") - tt));
        });
        return new JSONArray(rows.subList(0, Math.min(3, rows.size())));
    }

    private static long paid(JSONObject payment) {
        return payment.isNull("paid_total") ? payment.optLong("amount") : payment.optLong("paid_total");
    }

    /** The linked payment counts in full again. */
    static void countFull(Db db, long billId) {
        db.exec("UPDATE payments SET amount=paid_total, paid_total=NULL WHERE paid_total IS NOT NULL "
                + "AND id=(SELECT payment_id FROM bills WHERE id=?)", billId);
    }

    /** After a split, only your share of the linked payment counts as spending. {paid, mine}, or null if it can't tell. */
    static JSONObject countMyShare(Db db, long billId) throws JSONException {
        countFull(db, billId);
        JSONObject p = db.one("SELECT p.id AS id, p.amount AS amount FROM payments p JOIN bills b ON b.payment_id=p.id WHERE b.id=?", billId);
        JSONObject s = db.one("SELECT result_json FROM splits WHERE bill_id=? ORDER BY id DESC LIMIT 1", billId);
        if (p == null || s == null) return null;
        JSONObject r = new JSONObject(s.getString("result_json"));
        long paid = p.getLong("amount");
        Long mine = Split.myShare(r.getJSONArray("shares"), paid, r.getLong("grand_total"));
        if (mine == null) return null;
        db.exec("UPDATE payments SET amount=?, paid_total=? WHERE id=?", mine, paid, p.getLong("id"));
        return new JSONObject().put("paid", paid).put("mine", mine);
    }

    static final String[][] ITEM_LABELS = {
            {"veg", "Vegetarian food or a non-alcoholic drink"},
            {"nonveg", "Contains meat, chicken, fish, egg or seafood"},
            {"alcohol", "Beer, wine, spirits, cocktails or any alcoholic drink"},
            {"shared", "Something for the whole table: water, bread basket, cover charge, a platter for everyone"},
    };

    /** One Prism call for all items: the item list is the state (billed once), one choice question per item. */
    static List<Object[]> labelItems(JSONArray items) throws Sarvam.SarvamException, JSONException {
        List<Object[]> out = new ArrayList<>();
        if (items.length() == 0) return out;
        JSONObject crit = new JSONObject();
        for (String[] l : ITEM_LABELS) crit.put(l[0], l[1]);
        JSONArray names = new JSONArray();
        JSONObject q = new JSONObject();
        for (int n = 0; n < items.length(); n++) {
            JSONObject it = items.getJSONObject(n);
            double qty = it.optDouble("qty", 1);
            names.put(it.getString("name") + " x" + (qty == Math.rint(qty) ? String.valueOf((long) qty) : String.valueOf(qty)));
            q.put("i" + n, new JSONObject().put("type", "choice")
                    .put("instructions", "Classify the bill item '" + it.getString("name") + "' for splitting the bill.")
                    .put("criteria", crit));
        }
        JSONObject a = Sarvam.decide(new JSONObject().put("bill_items", names), q);
        for (int n = 0; n < items.length(); n++) {
            JSONObject ans = a.getJSONObject("i" + n);
            out.add(new Object[]{ans.optString("choice", "shared"), Math.round(Sarvam.topProb(ans) * 1000) / 1000.0});
        }
        return out;
    }

    public static JSONObject load(Db db, long id) throws JSONException {
        JSONObject b = db.one("SELECT * FROM bills WHERE id=?", id);
        if (b == null) return null;
        JSONArray items = new JSONArray(db.all("SELECT * FROM bill_items WHERE bill_id=? ORDER BY id", id));
        b.put("items", items);
        b.put("doubtful", new JSONArray(b.optString("doubtful_json", "[]")));
        b.remove("doubtful_json");
        if ("ready".equals(b.optString("status"))) {
            b.put("check", check(b, items));
            b.put("candidates", !b.isNull("payment_id") ? new JSONArray()
                    : matchCandidates(db, Stats.nullableLong(b, "grand_total"), b.isNull("bill_date") ? null : b.optString("bill_date"),
                    b.optLong("created_ms")));
        }
        return b;
    }
}
