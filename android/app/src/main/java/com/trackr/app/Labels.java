package com.trackr.app;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Smart labels with Sarvam Prism: category (choice), online (yes/no), impulse (5-level score), one call. */
public final class Labels {
    public static final Map<String, String> CATEGORIES = new LinkedHashMap<>();
    public static final Map<String, String> NAMES = new LinkedHashMap<>();
    static final String[] IMPULSE_LEVELS = {
            "Planned essential: bills, rent, groceries on a routine run, commute",
            "Mostly planned: regular purchase with a clear need",
            "Neutral: could go either way",
            "Likely impulsive: treats, small add-ons, convenience orders",
            "Very impulsive: late-night orders, repeat orders the same day, splurges",
    };
    static final double CONFIDENT = 0.8;

    static {
        cat("food_delivery", "Food delivery", "Food ordered for delivery from an app such as Zomato or Swiggy");
        cat("groceries", "Groceries", "Groceries and quick-commerce such as Blinkit, Zepto, BigBasket, kirana stores");
        cat("dining_out", "Dining out", "Restaurants, cafes, bars and street food paid in person");
        cat("shopping", "Shopping", "Clothes, electronics, Amazon, Flipkart, Myntra and other shopping");
        cat("transport", "Transport", "Cabs, autos, metro, bus, fuel, parking, Rapido, Uber, Ola");
        cat("bills", "Bills", "Electricity, water, phone, internet, rent, subscriptions, recharges");
        cat("entertainment", "Entertainment", "Movies, events, games, streaming, BookMyShow");
        cat("health", "Health", "Pharmacy, doctor, hospital, lab tests, gym");
        cat("transfers", "Transfers", "Money sent to a person (a friend or family member), not a business");
        cat("other", "Other", "None of the above, or not enough information to tell");
    }

    private static void cat(String k, String name, String desc) {
        CATEGORIES.put(k, desc);
        NAMES.put(k, name);
    }

    private Labels() {}

    public static JSONObject namesJson() {
        return new JSONObject(NAMES);
    }

    public static String merchantKey(String merchant, String upiId) {
        String base = (upiId != null && !upiId.isEmpty() ? upiId : merchant == null ? "" : merchant).toLowerCase(Locale.ROOT);
        if (base.contains("@")) base = base.substring(0, base.indexOf('@'));
        base = base.replaceAll("[^a-z0-9]+", "");
        if (base.length() > 40) base = base.substring(0, 40);
        return base.isEmpty() ? "unknown" : base;
    }

    static JSONObject describe(JSONObject p) throws JSONException {
        SimpleDateFormat f = new SimpleDateFormat("EEEE hh:mm a", Locale.US);
        f.setTimeZone(Money.IST);
        return new JSONObject()
                .put("merchant", p.optString("merchant"))
                .put("upi_id", p.isNull("upi_id") ? "" : p.optString("upi_id"))
                .put("amount", "Rs " + Money.rupees(p.optLong("amount")))
                .put("time", f.format(new Date(p.optLong("paid_ms"))));
    }

    /** Result of labelling one payment. */
    public static final class Label {
        public String category;
        public double prob;
        public boolean needsReview;
        public int isOnline;
        public double impulse;
    }

    /** One Prism call. {@code remembered} is a category the user confirmed for this merchant, or null. */
    public static Label label(JSONObject p, String remembered) throws Sarvam.SarvamException, JSONException {
        JSONObject q = new JSONObject();
        q.put("online", new JSONObject().put("type", "noul").put("instructions",
                "Was this paid for something bought online or in an app (delivery, e-commerce, subscription, "
                        + "recharge) rather than in person at a shop or counter?"));
        q.put("impulse", new JSONObject().put("type", "score")
                .put("instructions", "How impulsive does this payment look, given what was bought and the time?")
                .put("criteria", new JSONArray(IMPULSE_LEVELS)));
        if (remembered == null) {
            q.put("category", new JSONObject().put("type", "choice")
                    .put("instructions", "Which spending category is this UPI payment?")
                    .put("criteria", new JSONObject(CATEGORIES)));
        }
        JSONObject a = Sarvam.decide(describe(p), q);
        Label l = new Label();
        l.isOnline = a.getJSONObject("online").optDouble("noul", 0) >= 0.5 ? 1 : 0;
        l.impulse = Math.round(a.getJSONObject("impulse").optDouble("score", 0) * 100) / 100.0;
        if (remembered != null) {
            l.category = remembered;
            l.prob = 1.0;
            l.needsReview = false;
        } else {
            JSONObject c = a.getJSONObject("category");
            l.category = c.optString("choice", "other");
            if (!CATEGORIES.containsKey(l.category)) l.category = "other";
            l.prob = Math.round(Sarvam.topProb(c) * 1000) / 1000.0;
            l.needsReview = l.prob < CONFIDENT || "other".equals(l.category);
        }
        return l;
    }

    static List<String> keys(JSONObject o) {
        List<String> out = new ArrayList<>();
        Iterator<String> it = o.keys();
        while (it.hasNext()) out.add(it.next());
        return out;
    }
}
