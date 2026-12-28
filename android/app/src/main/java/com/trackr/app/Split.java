package com.trackr.app;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Fair bill split. Pure code, integer paise; shares always sum exactly to the grand total.
 * Ported from backend/app/split.py.
 */
public final class Split {
    private Split() {}

    /**
     * Split {@code total} paise in proportion to {@code weights} (largest remainder). The result always sums
     * to total. All-zero weights mean an equal split. {@code rotate} moves who wins ties, so leftover paise
     * don't always land on the first person.
     */
    public static long[] allocate(long total, double[] weights, int rotate) {
        int n = weights.length;
        if (n == 0) return new long[0];
        if (total < 0) {
            long[] pos = allocate(-total, weights, rotate);
            for (int i = 0; i < n; i++) pos[i] = -pos[i];
            return pos;
        }
        double wsum = 0;
        for (double w : weights) wsum += w;
        double[] w = weights;
        if (wsum <= 0) {
            w = new double[n];
            Arrays.fill(w, 1);
            wsum = n;
        }
        long[] base = new long[n];
        double[] frac = new double[n];
        long given = 0;
        for (int i = 0; i < n; i++) {
            double exact = total * w[i] / wsum;
            base[i] = (long) exact;
            frac[i] = Math.round((exact - base[i]) * 1e9) / 1e9;
            given += base[i];
        }
        long left = total - given;
        Integer[] order = new Integer[n];
        for (int i = 0; i < n; i++) order[i] = i;
        final double[] f = frac;
        Arrays.sort(order, (a, b) -> {
            int c = Double.compare(f[b], f[a]);                       // bigger remainder first
            if (c != 0) return c;
            return Integer.compare(Math.floorMod(a - rotate, n), Math.floorMod(b - rotate, n));
        });
        for (int k = 0; k < left; k++) base[order[k]] += 1;
        return base;
    }

    public static long[] allocate(long total, long[] weights) {
        double[] w = new double[weights.length];
        for (int i = 0; i < w.length; i++) w[i] = weights[i];
        return allocate(total, w, 0);
    }

    static List<Integer> eligible(String label, JSONArray people) {
        List<Integer> sel = new ArrayList<>(), all = new ArrayList<>();
        for (int i = 0; i < people.length(); i++) {
            all.add(i);
            JSONObject p = people.optJSONObject(i);
            if ("nonveg".equals(label) && p.optBoolean("nonveg", true)) sel.add(i);
            else if ("alcohol".equals(label) && p.optBoolean("drinks", false)) sel.add(i);
        }
        if (!"nonveg".equals(label) && !"alcohol".equals(label)) return all;   // veg and shared: everyone
        return sel.isEmpty() ? all : sel;   // nobody matches: everyone, rather than lose money
    }

    private static long g(JSONObject bill, String k) {
        return bill.isNull(k) ? 0 : bill.optLong(k, 0);
    }

    /**
     * What "Me" really spent out of a payment, or null when nobody is called Me. If the payment differs a little from
     * the bill (a tip, a round-off), the difference is shared in proportion.
     */
    static Long myShare(JSONArray shares, long paid, long grand) {
        if (grand <= 0) return null;
        for (int i = 0; i < shares.length(); i++) {
            JSONObject s = shares.optJSONObject(i);
            if (!"me".equalsIgnoreCase(s.optString("name", "").trim())) continue;
            long mine = Math.floorDiv(2 * paid * s.optLong("total") + grand, 2 * grand);   // nearest paisa
            return Math.max(0, Math.min(paid, mine));
        }
        return null;
    }

    /**
     * people: [{name, nonveg, drinks}]; items: [{name, line_total, label}] (paise);
     * bill: discount, delivery_fee, other_fees, food_tax, alcohol_tax, tip, grand_total (paise).
     */
    public static JSONObject splitBill(JSONArray people, JSONArray items, JSONObject bill) throws JSONException {
        int n = people.length();
        if (n == 0) throw new IllegalArgumentException("Add at least one person");
        long[] food = new long[n], alcohol = new long[n];
        List<JSONArray> lines = new ArrayList<>();
        for (int i = 0; i < n; i++) lines.add(new JSONArray());
        for (int k = 0; k < items.length(); k++) {
            JSONObject it = items.getJSONObject(k);
            String label = it.optString("label", "shared");
            if (label.isEmpty() || it.isNull("label")) label = "shared";
            List<Integer> who = eligible(label, people);
            double[] ones = new double[who.size()];
            Arrays.fill(ones, 1);
            long[] parts = allocate(it.getLong("line_total"), ones, k);
            for (int j = 0; j < who.size(); j++) {
                int i = who.get(j);
                if ("alcohol".equals(label)) alcohol[i] += parts[j];
                else food[i] += parts[j];
                lines.get(i).put(new JSONObject().put("name", it.getString("name")).put("amount", parts[j])
                        .put("shared_by", who.size()));
            }
        }
        long[] sub = new long[n];
        long subSum = 0, foodSum = 0, alcSum = 0;
        for (int i = 0; i < n; i++) {
            sub[i] = food[i] + alcohol[i];
            subSum += sub[i];
            foodSum += food[i];
            alcSum += alcohol[i];
        }
        long[] fees = allocate(g(bill, "delivery_fee") + g(bill, "other_fees"), sub);
        long[] tip = allocate(g(bill, "tip"), sub);
        long[] discount = allocate(-g(bill, "discount"), sub);
        long[] foodTax = allocate(g(bill, "food_tax"), foodSum != 0 ? food : sub);
        long[] alcTax = allocate(g(bill, "alcohol_tax"), alcSum != 0 ? alcohol : sub);

        long computed = subSum + g(bill, "delivery_fee") + g(bill, "other_fees") + g(bill, "tip")
                - g(bill, "discount") + g(bill, "food_tax") + g(bill, "alcohol_tax");
        long grand = bill.isNull("grand_total") || !bill.has("grand_total") ? computed : bill.getLong("grand_total");
        long[] adjust = allocate(grand - computed, sub);   // round-off or anything not itemised

        JSONArray shares = new JSONArray();
        long check = 0;
        for (int i = 0; i < n; i++) {
            long total = sub[i] + fees[i] + tip[i] + discount[i] + foodTax[i] + alcTax[i] + adjust[i];
            check += total;
            shares.put(new JSONObject()
                    .put("name", people.getJSONObject(i).optString("name", "Someone"))
                    .put("items", sub[i]).put("fees", fees[i]).put("tip", tip[i]).put("discount", discount[i])
                    .put("food_tax", foodTax[i]).put("alcohol_tax", alcTax[i]).put("adjustment", adjust[i])
                    .put("total", total).put("lines", lines.get(i)));
        }
        if (check != grand) throw new IllegalStateException("split does not add up");
        return new JSONObject().put("shares", shares).put("grand_total", grand).put("unexplained", grand - computed);
    }

    public static String whatsappMessage(String merchant, JSONObject result) throws JSONException {
        StringBuilder b = new StringBuilder();
        b.append('*').append(merchant == null || merchant.isEmpty() ? "Bill" : merchant).append("* split (via TrackR)\n\n");
        JSONArray shares = result.getJSONArray("shares");
        for (int i = 0; i < shares.length(); i++) {
            JSONObject s = shares.getJSONObject(i);
            b.append(s.getString("name")).append(": ₹").append(Money.rupees(s.getLong("total"))).append('\n');
        }
        b.append("\nTotal: ₹").append(Money.rupees(result.getLong("grand_total"))).append('\n')
                .append("Split by what each person ate and drank. Taxes, fees and tip shared fairly.");
        return b.toString();
    }
}
