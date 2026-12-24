package com.trackr.app;

import java.util.Calendar;
import java.util.List;
import java.util.Locale;
import java.util.TimeZone;

/**
 * Money and calendar maths. Pure Java (JVM unit tests), no models. Amounts are integer paise,
 * times are epoch milliseconds, and the calendar is India time (no DST, so a fixed offset is exact).
 * Ported from backend/app/money.py.
 */
public final class Money {
    public static final TimeZone IST = TimeZone.getTimeZone("GMT+05:30");
    static final long DAY = 24L * 60 * 60 * 1000;

    private Money() {}

    public static Calendar cal(long ms) {
        Calendar c = Calendar.getInstance(IST, Locale.US);
        c.setTimeInMillis(ms);
        return c;
    }

    static Calendar midnight(long ms) {
        Calendar c = cal(ms);
        c.set(Calendar.HOUR_OF_DAY, 0);
        c.set(Calendar.MINUTE, 0);
        c.set(Calendar.SECOND, 0);
        c.set(Calendar.MILLISECOND, 0);
        return c;
    }

    /** 1st of the month at 00:00:00.000 IST, never the current time of day. */
    public static long monthStart(long ms) {
        Calendar c = midnight(ms);
        c.set(Calendar.DAY_OF_MONTH, 1);
        return c.getTimeInMillis();
    }

    public static long nextMonthStart(long ms) {
        Calendar c = cal(monthStart(ms));
        c.add(Calendar.MONTH, 1);
        return c.getTimeInMillis();
    }

    public static int daysInMonth(long ms) {
        return cal(ms).getActualMaximum(Calendar.DAY_OF_MONTH);
    }

    /** Monday = 0 … Sunday = 6, like Python's weekday(). */
    public static int weekday(long ms) {
        return (cal(ms).get(Calendar.DAY_OF_WEEK) + 5) % 7;
    }

    /** Monday 00:00 IST. */
    public static long weekStart(long ms) {
        Calendar c = midnight(ms);
        c.add(Calendar.DAY_OF_MONTH, -weekday(ms));
        return c.getTimeInMillis();
    }

    public static long addDays(long ms, int days) {
        Calendar c = cal(ms);
        c.add(Calendar.DAY_OF_MONTH, days);
        return c.getTimeInMillis();
    }

    public static int hour(long ms) { return cal(ms).get(Calendar.HOUR_OF_DAY); }
    public static int minute(long ms) { return cal(ms).get(Calendar.MINUTE); }
    public static int dayOfMonth(long ms) { return cal(ms).get(Calendar.DAY_OF_MONTH); }

    /** Indian grouping, decimals only when needed: 123456 paise -> "1,234.56", 250000 -> "2,500". */
    public static String rupees(long paise) {
        boolean neg = paise < 0;
        long a = Math.abs(paise);
        long r = a / 100, p = a % 100;
        String s = Long.toString(r);
        if (s.length() > 3) {
            String head = s.substring(0, s.length() - 3), tail = s.substring(s.length() - 3);
            StringBuilder b = new StringBuilder();
            while (head.length() > 2) {
                b.insert(0, "," + head.substring(head.length() - 2));
                head = head.substring(0, head.length() - 2);
            }
            s = head + b + "," + tail;
        }
        String out = s + (p != 0 ? String.format(Locale.US, ".%02d", p) : "");
        return (neg ? "-" : "") + out;
    }

    /** Whole rupees, rounded half up: "₹429" reads better in a joke than "₹428.92". */
    public static String wholeRupees(long paise) {
        return rupees(Math.round(paise / 100.0) * 100);
    }

    /** Everything the dashboard and nudges need about a monthly target. */
    public static final class Status {
        public Long target;
        public long spent;
        public int daysLeft, daysInMonth;
        public long forecast;
        public Long remaining, safePerDay, weeklyLimit, leftTillSunday, forecastOver;
        public Double pct;
    }

    /**
     * weekly_limit = (target - spent) / days_left * min(7, days_left);
     * left_till_sunday = same daily rate * days from today to Sunday (capped at month end).
     */
    public static Status targetStatus(Long target, long spentMonth, long now) {
        Status s = new Status();
        int dim = daysInMonth(now), day = dayOfMonth(now);
        s.target = target;
        s.spent = spentMonth;
        s.daysLeft = dim - day + 1;                       // today counts as a spending day
        s.daysInMonth = dim;
        s.forecast = spentMonth * dim / day;              // simple run-rate projection
        if (target == null || target == 0) {
            s.target = null;
            return s;
        }
        long remaining = Math.max(0, target - spentMonth);
        int weekDays = Math.min(7, s.daysLeft);
        int toSunday = Math.min(7 - weekday(now), s.daysLeft);
        s.remaining = remaining;
        s.safePerDay = remaining / s.daysLeft;
        s.weeklyLimit = remaining * weekDays / s.daysLeft;
        s.leftTillSunday = remaining * toSunday / s.daysLeft;
        s.pct = Math.round(1000.0 * spentMonth / target) / 10.0;
        s.forecastOver = Math.max(0, s.forecast - target);
        return s;
    }

    /** Which of the 80% / 100% thresholds have been crossed. */
    public static int[] alertLevels(Long target, long spent) {
        if (target == null || target == 0) return new int[0];
        if (spent * 100 >= target * 100) return new int[]{80, 100};
        if (spent * 100 >= target * 80) return new int[]{80};
        return new int[0];
    }

    /** 90% of the average of past months with spending, rounded down to ₹500 (at least ₹500). */
    public static Long suggestTarget(List<Long> monthlyTotals) {
        long sum = 0;
        int n = 0;
        for (long t : monthlyTotals) {
            if (t > 0) {
                sum += t;
                n++;
            }
        }
        if (n == 0) return null;
        long avg = sum / n, step = 500_00;
        return Math.max(step, (avg * 9 / 10) / step * step);
    }
}
