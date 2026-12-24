package com.trackr.app;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import java.util.Arrays;
import java.util.Calendar;
import java.util.Collections;
import java.util.TimeZone;

import org.junit.Test;

/** Ported from backend/tests/test_money.py. */
public class MoneyTest {
    static long at(int y, int mo, int d, int h, int mi, int s, int ms) {
        Calendar c = Calendar.getInstance(Money.IST);
        c.clear();
        c.set(y, mo - 1, d, h, mi, s);
        c.set(Calendar.MILLISECOND, ms);
        return c.getTimeInMillis();
    }

    static long at(int y, int mo, int d, int h) { return at(y, mo, d, h, 0, 0, 0); }
    static long day(int y, int mo, int d) { return at(y, mo, d, 0); }

    @Test public void monthStartIsFirstAtMidnightNotTimeOfDay() {
        assertEquals(day(2026, 12, 1), Money.monthStart(at(2026, 12, 24, 17, 45, 12, 999)));
    }

    @Test public void monthStartOnTheFirstItself() {
        assertEquals(day(2026, 3, 1), Money.monthStart(at(2026, 3, 1, 0, 0, 1, 0)));
    }

    @Test public void monthStartUsesIndiaTimeWhateverThePhoneZone() {
        // 31 Dec 2026 20:00 UTC is already 1 Jan 2027 01:30 in India.
        Calendar utc = Calendar.getInstance(TimeZone.getTimeZone("UTC"));
        utc.clear();
        utc.set(2026, Calendar.DECEMBER, 31, 20, 0, 0);
        assertEquals(day(2027, 1, 1), Money.monthStart(utc.getTimeInMillis()));
    }

    @Test public void daysInMonthAndLeapYear() {
        assertEquals(29, Money.daysInMonth(day(2028, 2, 10)));
        assertEquals(28, Money.daysInMonth(day(2026, 2, 10)));
        assertEquals(31, Money.daysInMonth(day(2026, 12, 31)));
    }

    @Test public void weekStartsMondayMidnight() {
        assertEquals(day(2026, 12, 21), Money.weekStart(at(2026, 12, 24, 15)));   // Thursday -> Monday
        assertEquals(day(2026, 12, 21), Money.weekStart(at(2026, 12, 27, 23)));   // Sunday night -> same Monday
    }

    @Test public void weeklyLimitSpreadsWhatIsLeft() {
        // Target ₹30,000, spent ₹20,000 by 24 Dec: ₹10,000 over 8 days left (24..31) = ₹1,250/day.
        Money.Status st = Money.targetStatus(30000_00L, 20000_00L, at(2026, 12, 24, 10));
        assertEquals(8, st.daysLeft);
        assertEquals(10000_00L, (long) st.remaining);
        assertEquals(1250_00L, (long) st.safePerDay);
        assertEquals(1250_00L * 7, (long) st.weeklyLimit);
        assertEquals(1250_00L * 4, (long) st.leftTillSunday);   // Thursday -> Sunday is 4 days
    }

    @Test public void weeklyLimitShrinksNearMonthEnd() {
        Money.Status st = Money.targetStatus(30000_00L, 27000_00L, at(2026, 12, 29, 10));
        assertEquals(3, st.daysLeft);
        assertEquals(3000_00L, (long) st.weeklyLimit);
    }

    @Test public void overTargetGivesZeroNotNegative() {
        Money.Status st = Money.targetStatus(10000_00L, 12000_00L, day(2026, 12, 10));
        assertEquals(0L, (long) st.remaining);
        assertEquals(0L, (long) st.weeklyLimit);
        assertEquals(0L, (long) st.safePerDay);
        assertEquals(120.0, st.pct, 0.0001);
    }

    @Test public void forecastIsRunRate() {
        Money.Status st = Money.targetStatus(null, 10000_00L, day(2026, 12, 10));
        assertEquals(10000_00L * 31 / 10, st.forecast);
        assertNull(st.weeklyLimit);
    }

    @Test public void alertLevels() {
        assertArrayEquals(new int[0], Money.alertLevels(10000_00L, 7999_00L));
        assertArrayEquals(new int[]{80}, Money.alertLevels(10000_00L, 8000_00L));
        assertArrayEquals(new int[]{80, 100}, Money.alertLevels(10000_00L, 10000_00L));
        assertArrayEquals(new int[0], Money.alertLevels(null, 1_000_000_000L));
    }

    @Test public void suggestTarget() {
        assertNull(Money.suggestTarget(Collections.emptyList()));
        assertEquals(22500_00L, (long) Money.suggestTarget(Arrays.asList(24000_00L, 26000_00L, 0L)));
    }

    @Test public void rupeeFormatIndianGrouping() {
        assertEquals("12,34,567.89", Money.rupees(123456789));
        assertEquals("2,500", Money.rupees(250000));
        assertEquals("50", Money.rupees(5000));
        assertEquals("-190", Money.rupees(-19000));
        assertEquals("429", Money.wholeRupees(42892));
    }
}
