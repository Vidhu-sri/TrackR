package com.trackr.app;

import android.content.ContentValues;
import android.database.sqlite.SQLiteDatabase;

import java.util.Calendar;
import java.util.Random;

/**
 * Made-up data for "Try with demo data": about 2.5 months of a Bengaluru professional's UPI payments, already
 * labelled. Kept in its own database file, never mixed with real payments. Ported from backend/app/demo.py.
 */
public final class Demo {
    private Demo() {}

    // name, category, online, min, max rupees, impulse
    private static final Object[][] ONLINE = {
            {"Zomato", "food_delivery", 240, 640, 3.1}, {"Swiggy", "food_delivery", 220, 560, 3.0},
            {"Blinkit", "groceries", 140, 720, 2.2}, {"Amazon", "shopping", 450, 2400, 2.4},
            {"Uber", "transport", 120, 380, 1.3}, {"BookMyShow", "entertainment", 380, 760, 2.6},
    };
    // name, category, min, max, impulse, place, lat, lon
    private static final Object[][] PLACES = {
            {"Sri Sagar Darshini", "dining_out", 70, 190, 1.6, "HSR Layout Sector 2", 12.9116, 77.6389},
            {"Lakshmi Fruit Stall", "groceries", 60, 220, 0.8, "HSR Layout Sector 2", 12.9109, 77.6398},
            {"Brew Theory Cafe", "dining_out", 240, 460, 2.4, "Koramangala 5th Block", 12.9346, 77.6200},
            {"Fresh Basket Supermarket", "groceries", 420, 1900, 1.2, "HSR Layout Sector 1", 12.9121, 77.6446},
            {"Wellness Pharmacy", "health", 150, 900, 0.6, "HSR Layout Sector 2", 12.9135, 77.6410},
            {"Indian Oil Fuel Station", "transport", 500, 900, 0.5, "Agara", 12.9227, 77.6448},
            {"Copper Lantern Kitchen & Bar", "dining_out", 1200, 2600, 2.8, "Indiranagar", 12.9719, 77.6412},
    };

    private static final class Seeder {
        final SQLiteDatabase w;
        final Random rnd = new Random(7);
        final long now;
        int count;
        long mtd, food;
        final long monthStart;

        Seeder(SQLiteDatabase w, long now) {
            this.w = w;
            this.now = now;
            this.monthStart = Money.monthStart(now);
        }

        int range(int lo, int hi) {
            return lo + rnd.nextInt(hi - lo);
        }

        void add(long when, String merchant, String cat, int online, long rupees, double impulse, String place, Double lat,
                 Double lon, String upi, int review, double prob) {
            if (when > now) return;
            ContentValues v = new ContentValues();
            v.put("amount", rupees * 100);
            v.put("merchant", merchant);
            v.put("upi_id", upi);
            v.put("ref_no", "D" + (100_000_000_000L + (long) (rnd.nextDouble() * 900_000_000_000L)));
            v.put("paid_ms", when);
            v.put("category", cat);
            v.put("category_prob", prob);
            v.put("needs_review", review);
            v.put("is_online", online);
            v.put("impulse", impulse);
            v.put("lat", lat);
            v.put("lon", lon);
            v.put("place", place);
            v.put("source", "demo");
            v.put("created_ms", when);
            if (w.insertWithOnConflict("payments", null, v, SQLiteDatabase.CONFLICT_IGNORE) != -1) {
                count++;
                if (when >= monthStart) {
                    mtd += rupees * 100;
                    if ("food_delivery".equals(cat)) food += rupees * 100;
                }
            }
        }

        void online(long when, int i, double extraImpulse) {
            Object[] o = ONLINE[i];
            add(when, (String) o[0], (String) o[1], 1, range((Integer) o[2], (Integer) o[3]), (Double) o[4] + extraImpulse,
                    null, null, null, null, 0, 0.96);
        }

        void place(long when, int i) {
            Object[] p = PLACES[i];
            add(when, (String) p[0], (String) p[1], 0, range((Integer) p[2], (Integer) p[3]), (Double) p[4], (String) p[5],
                    (Double) p[6], (Double) p[7], null, 0, 0.96);
        }
    }

    static long at(Calendar day, int hour, int minute) {
        Calendar c = (Calendar) day.clone();
        c.set(Calendar.HOUR_OF_DAY, hour);
        c.set(Calendar.MINUTE, minute);
        return c.getTimeInMillis();
    }

    /** Fills the demo database (wiped first). Returns the number of payments. */
    public static int seed(Db db, long now) {
        db.wipe();
        SQLiteDatabase w = db.getWritableDatabase();
        Seeder s = new Seeder(w, now);
        w.beginTransaction();
        try {
            Calendar day = Money.midnight(Money.monthStart(Money.monthStart(now) - 40 * Money.DAY));
            Calendar today = Money.midnight(now);
            Random rnd = s.rnd;
            while (!day.after(today)) {
                long dms = day.getTimeInMillis();
                int wd = Money.weekday(dms), dom = day.get(Calendar.DAY_OF_MONTH);
                // Food delivery: more on weekends and late evenings.
                int[] counts = wd < 4 ? new int[]{0, 0, 1, 1} : new int[]{0, 1, 1, 2};
                int orders = counts[rnd.nextInt(4)];
                for (int k = 0; k < orders; k++) {
                    int app = new int[]{0, 0, 1}[rnd.nextInt(3)];
                    int hour = new int[]{13, 20, 21, 21, 22, 23, 0}[rnd.nextInt(7)];
                    long t = at(day, hour, rnd.nextInt(60)) + (hour == 0 ? Money.DAY : 0);
                    s.online(t, app, hour == 23 || hour == 0 ? 0.6 : 0);
                }
                if (rnd.nextDouble() < 0.3) s.online(at(day, new int[]{8, 19, 22}[rnd.nextInt(3)], rnd.nextInt(60)), 2, 0);
                if (wd < 5 && rnd.nextDouble() < 0.55) s.online(at(day, 9, s.range(10, 50)), 4, 0);
                if (rnd.nextDouble() < 0.6) s.place(at(day, 8, rnd.nextInt(60)), 0);
                if (rnd.nextDouble() < 0.25) s.place(at(day, 18, rnd.nextInt(60)), 1);
                if (wd < 5 && rnd.nextDouble() < 0.3) s.place(at(day, 16, rnd.nextInt(60)), 2);
                if (wd == 6) s.place(at(day, 11, rnd.nextInt(60)), 3);
                if (rnd.nextDouble() < 0.06) s.place(at(day, 19, rnd.nextInt(60)), 4);
                if (dom == 6 || dom == 19) s.place(at(day, 10, 5), 5);
                if (rnd.nextDouble() < 0.05) s.online(at(day, 14, rnd.nextInt(60)), 3, 0);
                if (dom == 14) s.online(at(day, 12, 30), 5, 0);
                if (dom == 3) s.add(at(day, 10, 0), "BESCOM", "bills", 1, 1460, 0.2, null, null, null, null, 0, 0.96);
                if (dom == 5) s.add(at(day, 10, 0), "Airtel Prepaid", "bills", 1, 349, 0.2, null, null, null, null, 0, 0.96);
                if (dom == 8) s.add(at(day, 10, 0), "Netflix", "bills", 1, 649, 0.2, null, null, null, null, 0, 0.96);
                // Old SMS from before TrackR was installed have no location: in person, unmapped.
                if (dom == 9 || dom == 23) {
                    s.add(at(day, 13, 10), "Auto - Manjunath K", "transport", 0, s.range(60, 140), 0.8, null, null, null, null, 0, 0.96);
                }
                if (dom == 12) {
                    s.add(at(day, 20, 0), "Rohit S", "transfers", 0, new int[]{500, 800, 1200}[rnd.nextInt(3)], 1.0,
                            null, null, null, null, 0, 0.96);
                }
                day.add(Calendar.DAY_OF_MONTH, 1);
            }
            // The dinner on the sample bill: yesterday 21:52 at Copper Lantern, ₹2,845.
            Object[] cl = PLACES[6];
            s.add(at(Money.midnight(now - Money.DAY), 21, 52), (String) cl[0], (String) cl[1], 0, 2845, (Double) cl[4],
                    (String) cl[5], (Double) cl[6], (Double) cl[7], "copperlantern@okhdfc", 0, 0.96);
            // Two payments Prism wasn't sure about, to show the one-tap question.
            s.add(now - 2 * Money.DAY - 3 * 3600_000L, "q827364@ybl", "other", 0, 340, 1.5, null, null, null, "q827364@ybl", 1, 0.41);
            s.add(now - 4 * Money.DAY - 6 * 3600_000L, "MANJUNATHA STORES", "groceries", 0, 265, 1.1, null, null, null, null, 1, 0.62);

            // Targets from the demo's own pace, so on any date it sits just past the 80% alert.
            int dim = Money.daysInMonth(now), d = Math.max(1, Money.dayOfMonth(now));
            long paceMtd = s.mtd * dim / d, paceFood = s.food * dim / d;
            long target = Math.max(20000_00L, Math.round(Math.max(s.mtd / 0.82, paceMtd * 0.95) / 1000_00) * 1000_00);
            long foodTarget = Math.max(2000_00L, Math.round(Math.max(s.food / 0.85, paceFood * 0.9) / 500_00) * 500_00);
            w.execSQL("UPDATE settings SET monthly_target=? WHERE id=1", new Object[]{target});
            w.execSQL("INSERT OR REPLACE INTO category_targets(category, target) VALUES ('food_delivery', ?)", new Object[]{foodTarget});
            // A few earlier nudge taps, so "saved from Not today" has history.
            Object[][] taps = {{"not_today", 41000}, {"continue", 0}, {"not_today", 36500}, {"not_today", 29000}, {"continue", 0}};
            for (int i = 0; i < taps.length; i++) {
                w.execSQL("INSERT INTO nudge_events(line, moment, app, action, saved, created_ms) VALUES (?,?,?,?,?,?)",
                        new Object[]{"demo line " + i, "order_again", "zomato", taps[i][0], taps[i][1],
                                Math.min(s.monthStart + (i + 1) * 3 * Money.DAY, now)});
            }
            w.setTransactionSuccessful();
        } finally {
            w.endTransaction();
        }
        return s.count;
    }
}
