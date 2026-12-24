package com.trackr.app;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Spend map report: cluster nearby in-person payments, and keep map + pie + total in agreement.
 * total == sum(cluster totals) + online + unmapped, always. Pure Java; ported from backend/app/mapreport.py.
 */
public final class MapReport {
    static final int PIE_MAX = 6;
    static final double RADIUS_M = 250;

    private MapReport() {}

    static double haversineM(double lat1, double lon1, double lat2, double lon2) {
        double p1 = Math.toRadians(lat1), p2 = Math.toRadians(lat2);
        double dp = p2 - p1, dl = Math.toRadians(lon2 - lon1);
        double h = Math.pow(Math.sin(dp / 2), 2) + Math.cos(p1) * Math.cos(p2) * Math.pow(Math.sin(dl / 2), 2);
        return 2 * 6371000 * Math.asin(Math.sqrt(h));
    }

    private static boolean online(JSONObject p) {
        return !p.isNull("is_online") && p.optInt("is_online", 0) == 1;
    }

    private static boolean mapped(JSONObject p) {
        return !p.isNull("lat") && !p.isNull("lon") && p.has("lat") && p.has("lon");
    }

    private static final class Cluster {
        double lat, lon;
        final List<JSONObject> pays = new ArrayList<>();
    }

    /** Greedy clustering: biggest payments seed pins; centroid weighted by amount. */
    static JSONArray cluster(List<JSONObject> mappedPays) throws JSONException {
        List<JSONObject> sorted = new ArrayList<>(mappedPays);
        sorted.sort((a, b) -> Long.compare(b.optLong("amount"), a.optLong("amount")));
        List<Cluster> clusters = new ArrayList<>();
        for (JSONObject p : sorted) {
            double lat = p.getDouble("lat"), lon = p.getDouble("lon");
            Cluster best = null;
            double bestD = 0;
            for (Cluster c : clusters) {
                double d = haversineM(lat, lon, c.lat, c.lon);
                if (d <= RADIUS_M && (best == null || d < bestD)) {
                    best = c;
                    bestD = d;
                }
            }
            if (best != null) {
                best.pays.add(p);
                double w = 0, la = 0, lo = 0;
                for (JSONObject x : best.pays) {
                    long a = x.optLong("amount");
                    w += a;
                    la += x.getDouble("lat") * a;
                    lo += x.getDouble("lon") * a;
                }
                if (w == 0) w = 1;
                best.lat = la / w;
                best.lon = lo / w;
            } else {
                Cluster c = new Cluster();
                c.lat = lat;
                c.lon = lon;
                c.pays.add(p);
                clusters.add(c);
            }
        }
        List<JSONObject> out = new ArrayList<>();
        for (int i = 0; i < clusters.size(); i++) {
            Cluster c = clusters.get(i);
            List<JSONObject> pays = new ArrayList<>(c.pays);
            pays.sort((a, b) -> Long.compare(b.optLong("paid_ms"), a.optLong("paid_ms")));
            long total = 0;
            Map<String, Long> byName = new LinkedHashMap<>();
            Map<String, Integer> areas = new LinkedHashMap<>();
            JSONArray list = new JSONArray();
            for (JSONObject x : pays) {
                long a = x.optLong("amount");
                total += a;
                byName.merge(x.optString("merchant"), a, Long::sum);
                if (!x.isNull("place") && !x.optString("place").isEmpty()) areas.merge(x.optString("place"), 1, Integer::sum);
                list.put(new JSONObject().put("id", x.opt("id")).put("merchant", x.optString("merchant"))
                        .put("amount", a).put("paid_ms", x.optLong("paid_ms")).put("category", x.opt("category")));
            }
            // Pin name: the merchant with most money there; area: the most common place.
            String name = Collections.max(byName.entrySet(), Map.Entry.comparingByValue()).getKey();
            String area = areas.isEmpty() ? null : Collections.max(areas.entrySet(), Map.Entry.comparingByValue()).getKey();
            out.add(new JSONObject().put("id", i).put("lat", Math.round(c.lat * 1e6) / 1e6)
                    .put("lon", Math.round(c.lon * 1e6) / 1e6).put("name", name).put("area", area == null ? JSONObject.NULL : area)
                    .put("total", total).put("visits", pays.size()).put("average", total / pays.size())
                    .put("payments", list));
        }
        out.sort((a, b) -> Long.compare(b.optLong("total"), a.optLong("total")));
        return new JSONArray(out);
    }

    /** At most 6 slices, the rest become "other". Keys in {@code keep} always get their own slice. */
    static JSONArray pie(List<Map.Entry<String, Long>> slicesIn, long total, int max, List<String> keep) throws JSONException {
        List<Map.Entry<String, Long>> slices = new ArrayList<>();
        for (Map.Entry<String, Long> e : slicesIn) if (e.getValue() > 0) slices.add(e);
        slices.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
        if (slices.size() > max) {
            List<Map.Entry<String, Long>> kept = new ArrayList<>(), rest = new ArrayList<>();
            for (Map.Entry<String, Long> e : slices) (keep.contains(e.getKey()) ? kept : rest).add(e);
            int room = max - kept.size() - 1;
            List<Map.Entry<String, Long>> head = new ArrayList<>(kept);
            head.addAll(rest.subList(0, Math.max(0, room)));
            long other = 0;
            for (Map.Entry<String, Long> e : rest.subList(Math.max(0, room), rest.size())) other += e.getValue();
            List<Map.Entry<String, Long>> merged = new ArrayList<>();
            for (Map.Entry<String, Long> e : head) {
                if ("other".equals(e.getKey())) other += e.getValue();
                else merged.add(e);
            }
            merged.add(new java.util.AbstractMap.SimpleEntry<>("other", other));
            merged.sort((a, b) -> Long.compare(b.getValue(), a.getValue()));
            slices = merged;
        }
        JSONArray out = new JSONArray();
        for (Map.Entry<String, Long> e : slices) {
            out.put(new JSONObject().put("key", e.getKey()).put("amount", e.getValue())
                    .put("pct", total != 0 ? Math.round(1000.0 * e.getValue() / total) / 10.0 : 0));
        }
        return out;
    }

    public static JSONObject report(List<JSONObject> payments) throws JSONException {
        List<JSONObject> on = new ArrayList<>(), map = new ArrayList<>(), un = new ArrayList<>();
        for (JSONObject p : payments) {
            if (online(p)) on.add(p);
            else if (mapped(p)) map.add(p);
            else un.add(p);
        }
        JSONArray clusters = cluster(map);
        long total = 0, onT = 0, unT = 0, mapT = 0;
        Map<String, Long> byCat = new HashMap<>();
        for (JSONObject p : payments) {
            total += p.optLong("amount");
            String cat = p.isNull("category") || p.optString("category").isEmpty() ? "other" : p.optString("category");
            byCat.merge(cat, p.optLong("amount"), Long::sum);
        }
        for (JSONObject p : on) onT += p.optLong("amount");
        for (JSONObject p : un) unT += p.optLong("amount");
        List<Map.Entry<String, Long>> places = new ArrayList<>();
        JSONArray ranked = new JSONArray();
        for (int i = 0; i < clusters.length(); i++) {
            JSONObject c = clusters.getJSONObject(i);
            mapT += c.getLong("total");
            places.add(new java.util.AbstractMap.SimpleEntry<>("pin:" + c.getInt("id"), c.getLong("total")));
            ranked.put(new JSONObject().put("id", c.getInt("id")).put("name", c.getString("name"))
                    .put("total", c.getLong("total")).put("visits", c.getInt("visits")));
        }
        places.add(new java.util.AbstractMap.SimpleEntry<>("online", onT));
        places.add(new java.util.AbstractMap.SimpleEntry<>("unmapped", unT));
        un.sort((a, b) -> Long.compare(b.optLong("paid_ms"), a.optLong("paid_ms")));
        JSONArray unList = new JSONArray();
        for (JSONObject p : un.subList(0, Math.min(20, un.size()))) {
            unList.put(new JSONObject().put("id", p.opt("id")).put("merchant", p.optString("merchant"))
                    .put("amount", p.optLong("amount")).put("paid_ms", p.optLong("paid_ms")));
        }
        List<String> none = Collections.emptyList();
        return new JSONObject()
                .put("total", total).put("mapped", mapT).put("online", onT).put("unmapped", unT)
                .put("counts", new JSONObject().put("online", on.size()).put("mapped", map.size()).put("unmapped", un.size()))
                .put("clusters", clusters)
                .put("pie_category", pie(new ArrayList<>(byCat.entrySet()), total, PIE_MAX, none))
                .put("pie_place", pie(places, total, PIE_MAX, java.util.Arrays.asList("online", "unmapped")))
                .put("ranked_places", ranked)
                .put("unmapped_payments", unList);
    }
}
