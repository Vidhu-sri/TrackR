package com.trackr.app;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.TreeSet;

/** Chat with sarvam-105b using read-only tools. No free-form SQL: each tool is a fixed query. */
public final class Chat {
    static final List<String> PERIODS = Arrays.asList("this_week", "last_week", "this_month", "last_month", "last_30_days");

    static final String SYSTEM = "You are TrackR, a calm, friendly money coach for someone in India.\n"
            + "Answer questions about their spending using ONLY the tools. Every number you state must come from a tool result;\n"
            + "never calculate new totals yourself (differences are given by compare_periods).\n"
            + "Reply in the same language and script the user writes in (English, Hindi, Kannada, Tamil, Telugu, "
            + "Malayalam, Marathi, Bengali, Gujarati, Punjabi, Odia, Hinglish).\n"
            + "Keep answers short: 1 to 4 sentences. Amounts are in rupees, written like ₹1,234.";

    private Chat() {}

    private static JSONObject fn(String name, String desc, JSONObject props, String... required) throws JSONException {
        return new JSONObject().put("type", "function").put("function", new JSONObject().put("name", name)
                .put("description", desc).put("parameters", new JSONObject().put("type", "object").put("properties", props)
                        .put("required", new JSONArray(Arrays.asList(required)))));
    }

    static JSONArray tools() throws JSONException {
        JSONObject period = new JSONObject().put("type", "string").put("enum", new JSONArray(PERIODS));
        JSONObject cat = new JSONObject().put("type", "string").put("enum", new JSONArray(Labels.CATEGORIES.keySet()));
        return new JSONArray()
                .put(fn("get_spend", "Total amount spent and number of payments in a period, optionally for one category.",
                        new JSONObject().put("period", period).put("category", cat), "period"))
                .put(fn("list_payments", "List individual payments in a period, newest first, optionally filtered by "
                                + "category or merchant name.",
                        new JSONObject().put("period", period).put("category", cat)
                                .put("merchant", new JSONObject().put("type", "string").put("description", "Part of the merchant name, e.g. zomato"))
                                .put("limit", new JSONObject().put("type", "integer").put("description", "At most this many, default 10, max 30")),
                        "period"))
                .put(fn("compare_periods", "Compare spending between two periods, overall and by category, with the difference.",
                        new JSONObject().put("period_a", period).put("period_b", period), "period_a", "period_b"))
                .put(fn("get_bill_items", "Items, labels and totals of an uploaded bill. Without bill_id, returns the latest bill.",
                        new JSONObject().put("bill_id", new JSONObject().put("type", "integer"))));
    }

    private static Stats.Range range(String p, long now) {
        return Stats.period(PERIODS.contains(p) ? p : "this_month", now, null, null);
    }

    private static String cat(JSONObject args) {
        String c = args.optString("category", null);
        return c != null && Labels.CATEGORIES.containsKey(c) ? c : null;
    }

    static String r(long p) {
        return "₹" + Money.rupees(p);
    }

    static JSONObject runTool(Db db, long now, String name, JSONObject args) throws JSONException {
        switch (name) {
            case "get_spend": {
                Stats.Range rg = range(args.optString("period"), now);
                String c = cat(args);
                long[] t = Stats.total(db, rg.start, rg.end, c);
                return new JSONObject().put("period", rg.label).put("category", c == null ? "all" : c)
                        .put("total", r(t[0])).put("payments", t[1]);
            }
            case "list_payments": {
                Stats.Range rg = range(args.optString("period"), now);
                int lim = Math.max(1, Math.min(args.optInt("limit", 10), 30));
                SimpleDateFormat f = new SimpleDateFormat("dd MMM hh:mm a", Locale.US);
                f.setTimeZone(Money.IST);
                JSONArray out = new JSONArray();
                for (JSONObject p : Stats.payments(db, rg.start, rg.end, cat(args), args.optString("merchant", null), lim)) {
                    JSONObject row = new JSONObject().put("merchant", p.optString("merchant")).put("amount", r(p.optLong("amount")))
                            .put("category", p.opt("category")).put("when", f.format(new Date(p.optLong("paid_ms"))));
                    if (!p.isNull("paid_total")) {
                        row.put("paid_in_full", r(p.optLong("paid_total"))).put("note", "bill was split; amount is the user's own share");
                    }
                    out.put(row);
                }
                return new JSONObject().put("period", rg.label).put("payments", out);
            }
            case "compare_periods": {
                JSONObject[] side = new JSONObject[2];
                String[] keys = {"period_a", "period_b"};
                for (int i = 0; i < 2; i++) {
                    Stats.Range rg = range(args.optString(keys[i]), now);
                    long[] t = Stats.total(db, rg.start, rg.end, null);
                    JSONObject byCat = new JSONObject();
                    JSONArray bc = Stats.byCategory(db, rg.start, rg.end);
                    for (int k = 0; k < bc.length(); k++) byCat.put(bc.getJSONObject(k).getString("category"), bc.getJSONObject(k).getLong("amount"));
                    side[i] = new JSONObject().put("label", rg.label).put("total", t[0]).put("count", t[1]).put("by", byCat);
                }
                TreeSet<String> cats = new TreeSet<>(Labels.keys(side[0].getJSONObject("by")));
                cats.addAll(Labels.keys(side[1].getJSONObject("by")));
                JSONObject byc = new JSONObject();
                for (String c : cats) {
                    long a = side[0].getJSONObject("by").optLong(c, 0), b = side[1].getJSONObject("by").optLong(c, 0);
                    byc.put(c, new JSONObject().put("a", r(a)).put("b", r(b)).put("difference", r(a - b)));
                }
                return new JSONObject()
                        .put("period_a", new JSONObject().put("label", side[0].getString("label")).put("total", r(side[0].getLong("total"))).put("payments", side[0].getLong("count")))
                        .put("period_b", new JSONObject().put("label", side[1].getString("label")).put("total", r(side[1].getLong("total"))).put("payments", side[1].getLong("count")))
                        .put("difference_a_minus_b", r(side[0].getLong("total") - side[1].getLong("total")))
                        .put("by_category", byc);
            }
            case "get_bill_items": {
                long id = args.optLong("bill_id", 0);
                if (id == 0) id = db.scalar("SELECT id FROM bills WHERE status='ready' ORDER BY created_ms DESC LIMIT 1");
                JSONObject b = id == 0 ? null : Bills.load(db, id);
                if (b == null) return new JSONObject().put("error", "No bill uploaded yet");
                JSONArray items = new JSONArray();
                JSONArray its = b.getJSONArray("items");
                for (int i = 0; i < its.length(); i++) {
                    JSONObject it = its.getJSONObject(i);
                    items.put(new JSONObject().put("name", it.optString("name")).put("qty", it.optDouble("qty", 1))
                            .put("amount", r(it.optLong("line_total"))).put("label", it.opt("label")));
                }
                return new JSONObject().put("merchant", b.opt("merchant")).put("date", b.opt("bill_date"))
                        .put("grand_total", r(b.isNull("grand_total") ? 0 : b.optLong("grand_total"))).put("items", items);
            }
            default:
                return new JSONObject().put("error", "Unknown tool " + name);
        }
    }

    /** history: [{role: user|assistant, content}]. Returns {reply, tools_used}. */
    public static JSONObject answer(Db db, long now, JSONArray history) throws Sarvam.SarvamException, JSONException {
        JSONArray msgs = new JSONArray().put(new JSONObject().put("role", "system").put("content", SYSTEM));
        for (int i = Math.max(0, history.length() - 10); i < history.length(); i++) {
            JSONObject m = history.optJSONObject(i);
            if (m == null) continue;
            String role = m.optString("role");
            if (!"user".equals(role) && !"assistant".equals(role)) continue;
            String content = m.optString("content", "");
            msgs.put(new JSONObject().put("role", role).put("content", content.length() > 2000 ? content.substring(0, 2000) : content));
        }
        List<String> used = new ArrayList<>();
        JSONArray tools = tools();
        for (int round = 0; round < 4; round++) {
            JSONObject msg = Sarvam.chat(msgs, 1500, tools, "low");
            JSONArray calls = msg.optJSONArray("tool_calls");
            if (calls == null || calls.length() == 0) {
                return new JSONObject().put("reply", msg.optString("content", "").trim()).put("tools_used", new JSONArray(used));
            }
            JSONArray clean = new JSONArray();
            for (int i = 0; i < calls.length(); i++) {
                JSONObject c = calls.getJSONObject(i), f = c.getJSONObject("function");
                clean.put(new JSONObject().put("id", c.optString("id")).put("type", "function").put("function",
                        new JSONObject().put("name", f.optString("name")).put("arguments", f.optString("arguments", "{}"))));
            }
            msgs.put(new JSONObject().put("role", "assistant").put("content", msg.optString("content", "")).put("tool_calls", clean));
            for (int i = 0; i < calls.length(); i++) {
                JSONObject c = calls.getJSONObject(i);
                JSONObject f = c.getJSONObject("function");
                JSONObject args;
                try {
                    args = new JSONObject(f.optString("arguments", "{}"));
                } catch (JSONException e) {
                    args = new JSONObject();
                }
                JSONObject result = runTool(db, now, f.optString("name"), args);
                used.add(f.optString("name"));
                msgs.put(new JSONObject().put("role", "tool").put("tool_call_id", c.optString("id")).put("content", result.toString()));
            }
        }
        JSONObject msg = Sarvam.chat(msgs, 1200, null, "low");
        return new JSONObject().put("reply", msg.optString("content", "").trim()).put("tools_used", new JSONArray(used));
    }
}
