package com.trackr.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Random;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** Ported from backend/tests/test_mapreport.py: map + online + unmapped always equals the total. */
public class MapReportTest {
    static JSONObject pay(int i, long amount, Double lat, Double lon, int online, String cat, String place) throws Exception {
        return new JSONObject().put("id", i).put("amount", amount).put("lat", lat == null ? JSONObject.NULL : lat)
                .put("lon", lon == null ? JSONObject.NULL : lon).put("is_online", online).put("category", cat)
                .put("merchant", place != null ? place : "m" + i).put("place", place == null ? JSONObject.NULL : place)
                .put("paid_ms", 1_700_000_000_000L + i);
    }

    static long sum(JSONArray a, String k) throws Exception {
        long s = 0;
        for (int i = 0; i < a.length(); i++) s += a.getJSONObject(i).getLong(k);
        return s;
    }

    @Test public void totalsAgreeMapPieAndOverall() throws Exception {
        Random rnd = new Random(3);
        String[] cats = {"food_delivery", "groceries", "dining_out", "shopping", "transport", "bills", "health", "other"};
        List<JSONObject> ps = new ArrayList<>();
        long total = 0;
        for (int i = 0; i < 400; i++) {
            double kind = rnd.nextDouble();
            long amt = 100 + rnd.nextInt(89901);
            total += amt;
            String cat = cats[rnd.nextInt(cats.length)];
            if (kind < .4) ps.add(pay(i, amt, null, null, 1, cat, null));
            else if (kind < .85) ps.add(pay(i, amt, 12.9 + rnd.nextDouble() / 20, 77.6 + rnd.nextDouble() / 20, 0, cat, null));
            else ps.add(pay(i, amt, null, null, 0, cat, null));
        }
        JSONObject r = MapReport.report(ps);
        assertEquals(total, r.getLong("total"));
        assertEquals(total, r.getLong("mapped") + r.getLong("online") + r.getLong("unmapped"));
        assertEquals(r.getLong("mapped"), sum(r.getJSONArray("clusters"), "total"));
        assertEquals(total, sum(r.getJSONArray("pie_category"), "amount"));
        assertEquals(total, sum(r.getJSONArray("pie_place"), "amount"));
        assertTrue(r.getJSONArray("pie_category").length() <= 6 && r.getJSONArray("pie_place").length() <= 6);
        double pct = 0;
        for (int i = 0; i < r.getJSONArray("pie_category").length(); i++) pct += r.getJSONArray("pie_category").getJSONObject(i).getDouble("pct");
        assertEquals(100, pct, 0.5);
    }

    @Test public void nearbyPaymentsShareOnePinFarOnesDoNot() throws Exception {
        List<JSONObject> ps = new ArrayList<>();
        ps.add(pay(1, 10000, 12.9116, 77.6389, 0, "dining_out", "Darshini"));
        ps.add(pay(2, 5000, 12.9118, 77.6391, 0, "dining_out", "Darshini"));
        ps.add(pay(3, 20000, 12.9719, 77.6412, 0, "dining_out", "Indiranagar bar"));
        JSONArray cl = MapReport.report(ps).getJSONArray("clusters");
        assertEquals(2, cl.length());
        JSONObject big = cl.getJSONObject(0).getString("name").equals("Darshini") ? cl.getJSONObject(0) : cl.getJSONObject(1);
        assertEquals(2, big.getInt("visits"));
        assertEquals(15000, big.getLong("total"));
        assertEquals(7500, big.getLong("average"));
    }

    @Test public void onlinePaymentsNeverOnTheMapEvenWithLocation() throws Exception {
        JSONObject r = MapReport.report(Collections.singletonList(pay(1, 999, 12.9, 77.6, 1, "shopping", null)));
        assertEquals(0, r.getJSONArray("clusters").length());
        assertEquals(999, r.getLong("online"));
    }

    @Test public void pieOtherBucket() throws Exception {
        List<Map.Entry<String, Long>> sl = new ArrayList<>();
        for (int i = 0; i < 10; i++) sl.add(new AbstractMap.SimpleEntry<>(String.valueOf(i), 100L - i));
        JSONArray s = MapReport.pie(sl, 955, 6, Collections.emptyList());
        assertEquals(6, s.length());
        boolean other = false;
        for (int i = 0; i < s.length(); i++) other |= "other".equals(s.getJSONObject(i).getString("key"));
        assertTrue(other);
        assertEquals(955, sum(s, "amount"));
    }

    @Test public void placePieKeepsOnlineAndUnmappedSeparate() throws Exception {
        List<JSONObject> ps = new ArrayList<>();
        for (int i = 0; i < 8; i++) ps.add(pay(i, 1000L * (i + 1), 12.9 + i / 50.0, 77.6, 0, "dining_out", "P" + i));
        ps.add(pay(100, 50, null, null, 1, "shopping", null));
        ps.add(pay(101, 40, null, null, 0, "other", null));
        JSONObject r = MapReport.report(ps);
        JSONArray pp = r.getJSONArray("pie_place");
        List<String> keys = new ArrayList<>();
        for (int i = 0; i < pp.length(); i++) keys.add(pp.getJSONObject(i).getString("key"));
        assertTrue(keys.contains("online") && keys.contains("unmapped") && keys.contains("other"));
        assertEquals(6, keys.size());
        assertEquals(r.getLong("total"), sum(pp, "amount"));
    }
}
