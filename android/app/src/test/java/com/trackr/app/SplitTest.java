package com.trackr.app;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.HashSet;
import java.util.Random;
import java.util.Set;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** Ported from backend/tests/test_split.py. */
public class SplitTest {
    static JSONObject person(String n, boolean nonveg, boolean drinks) throws Exception {
        return new JSONObject().put("name", n).put("nonveg", nonveg).put("drinks", drinks);
    }

    static JSONObject item(String n, long total, String label) throws Exception {
        return new JSONObject().put("name", n).put("line_total", total).put("label", label);
    }

    static JSONArray people() throws Exception {
        return new JSONArray().put(person("Asha", false, false)).put(person("Ben", true, true)).put(person("Chitra", true, false));
    }

    static JSONArray items() throws Exception {   // the sample bill
        return new JSONArray().put(item("Paneer Tikka", 32000, "veg")).put(item("Chicken Ghee Roast", 42000, "nonveg"))
                .put(item("Dal Makhani", 28000, "veg")).put(item("Butter Naan", 24000, "shared"))
                .put(item("Mutton Biryani", 45000, "nonveg")).put(item("Fresh Lime Soda", 18000, "veg"))
                .put(item("Kingfisher Pint", 75000, "alcohol"));
    }

    static JSONObject bill() throws Exception {
        return new JSONObject().put("discount", 19000).put("delivery_fee", 0).put("other_fees", 6000).put("food_tax", 8500)
                .put("alcohol_tax", 15000).put("tip", 10000).put("grand_total", 284500);
    }

    static long sum(JSONArray shares, String k) throws Exception {
        long s = 0;
        for (int i = 0; i < shares.length(); i++) s += shares.getJSONObject(i).getLong(k);
        return s;
    }

    static Set<String> names(JSONObject share) throws Exception {
        Set<String> out = new HashSet<>();
        JSONArray l = share.getJSONArray("lines");
        for (int i = 0; i < l.length(); i++) out.add(l.getJSONObject(i).getString("name"));
        return out;
    }

    @Test public void allocateSumsExactlyAndIsFair() {
        assertArrayEquals(new long[]{34, 33, 33}, Split.allocate(100, new double[]{1, 1, 1}, 0));
        long s = 0;
        for (long v : Split.allocate(1001, new double[]{3, 5, 0, 2}, 0)) s += v;
        assertEquals(1001, s);
        assertArrayEquals(new long[]{-34, -33, -33}, Split.allocate(-100, new double[]{1, 1, 1}, 0));
        assertArrayEquals(new long[]{5, 5}, Split.allocate(10, new double[]{0, 0}, 0));
    }

    @Test public void sampleBillSharesAddUpExactly() throws Exception {
        JSONObject r = Split.splitBill(people(), items(), bill());
        assertEquals(284500, sum(r.getJSONArray("shares"), "total"));
        assertEquals(0, r.getLong("unexplained"));
    }

    @Test public void vegPersonPaysNoMeatAndNonDrinkerNoAlcohol() throws Exception {
        JSONArray s = Split.splitBill(people(), items(), bill()).getJSONArray("shares");
        JSONObject asha = s.getJSONObject(0), ben = s.getJSONObject(1), chitra = s.getJSONObject(2);
        assertFalse(names(asha).contains("Chicken Ghee Roast"));
        assertFalse(names(asha).contains("Kingfisher Pint"));
        assertFalse(names(chitra).contains("Kingfisher Pint"));
        assertEquals(0, asha.getLong("alcohol_tax"));
        assertEquals(0, chitra.getLong("alcohol_tax"));
        assertEquals(15000, ben.getLong("alcohol_tax"));
        assertEquals(34000, asha.getLong("items"));
        assertEquals(34000 + 43500 + 75000, ben.getLong("items"));
    }

    @Test public void taxFeesTipDiscountProportionalToItems() throws Exception {
        JSONArray s = Split.splitBill(people(), items(), bill()).getJSONArray("shares");
        assertEquals(6000, sum(s, "fees"));
        assertEquals(10000, sum(s, "tip"));
        assertEquals(-19000, sum(s, "discount"));
        assertEquals(8500, sum(s, "food_tax"));
        assertTrue(s.getJSONObject(1).getLong("tip") > s.getJSONObject(2).getLong("tip"));
        assertTrue(s.getJSONObject(2).getLong("tip") > s.getJSONObject(0).getLong("tip"));
    }

    @Test public void nobodyMatchesLabelFallsBackToEveryone() throws Exception {
        JSONArray ps = new JSONArray().put(person("A", false, false)).put(person("B", false, false));
        JSONObject r = Split.splitBill(ps, new JSONArray().put(item("Beer", 1001, "alcohol")),
                new JSONObject().put("alcohol_tax", 333).put("grand_total", 1334));
        long a = r.getJSONArray("shares").getJSONObject(0).getLong("total"), b = r.getJSONArray("shares").getJSONObject(1).getLong("total");
        assertEquals(1334, a + b);
        assertTrue(Math.abs(a - b) <= 2);
    }

    @Test public void leftoverPaiseRotateBetweenPeople() throws Exception {
        JSONArray its = new JSONArray();
        for (int k = 0; k < 3; k++) its.put(item("i" + k, 100, "veg"));
        JSONArray s = Split.splitBill(people(), its, new JSONObject().put("grand_total", 300)).getJSONArray("shares");
        for (int i = 0; i < 3; i++) assertEquals(100, s.getJSONObject(i).getLong("total"));
    }

    @Test public void roundOffGoesIntoAdjustment() throws Exception {
        JSONObject r = Split.splitBill(people(), items(), bill().put("grand_total", 284450));
        assertEquals(284450, sum(r.getJSONArray("shares"), "total"));
        assertEquals(-50, r.getLong("unexplained"));
    }

    @Test public void randomBillsAlwaysAddUp() throws Exception {
        Random rnd = new Random(1);
        String[] labels = {"veg", "nonveg", "alcohol", "shared"};
        for (int t = 0; t < 300; t++) {
            JSONArray ps = new JSONArray();
            for (int i = 0, n = 1 + rnd.nextInt(7); i < n; i++) ps.put(person("p" + i, rnd.nextDouble() < .6, rnd.nextDouble() < .4));
            JSONArray its = new JSONArray();
            long itemsSum = 0;
            for (int j = 0, n = 1 + rnd.nextInt(12); j < n; j++) {
                long v = 1 + rnd.nextInt(90000);
                itemsSum += v;
                its.put(item("i" + j, v, labels[rnd.nextInt(4)]));
            }
            JSONObject b = new JSONObject();
            for (String k : new String[]{"discount", "delivery_fee", "other_fees", "food_tax", "alcohol_tax", "tip"}) b.put(k, rnd.nextInt(5001));
            b.put("grand_total", itemsSum + rnd.nextInt(20001));
            assertEquals(b.getLong("grand_total"), sum(Split.splitBill(ps, its, b).getJSONArray("shares"), "total"));
        }
    }

    @Test(expected = IllegalArgumentException.class) public void needsPeople() throws Exception {
        Split.splitBill(new JSONArray(), items(), bill());
    }

    @Test public void onlyMyShareOfThePaymentCounts() throws Exception {
        JSONArray s = new JSONArray().put(new JSONObject().put("name", " me ").put("total", 40000L))
                .put(new JSONObject().put("name", "A").put("total", 440000L));
        assertEquals(Long.valueOf(40000), Split.myShare(s, 480000, 480000));
        assertEquals(Long.valueOf(44000), Split.myShare(s, 528000, 480000));   // a tip on top is shared too
        assertEquals(null, Split.myShare(new JSONArray().put(new JSONObject().put("name", "A").put("total", 1L)), 1, 1));
        assertEquals(null, Split.myShare(s, 480000, 0));
    }
}
