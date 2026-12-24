package com.trackr.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.assertTrue;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Map;
import java.util.HashMap;

import org.junit.Test;

public class NudgeEngineTest {

    private static NudgeEngine.Pack pack() {
        NudgeEngine.Pack p = new NudgeEngine.Pack();
        p.hasLeft = true;
        p.streakDays = 1;
        p.placeholders.put("left", "260");
        p.placeholders.put("n", "4th");
        p.placeholders.put("num", "4");
        p.placeholders.put("orders", "3");
        p.placeholders.put("last", "640");
        p.backup.put("order_again", Arrays.asList("{n} order this week. Your kitchen has filed a missing person report.",
                "Order number {num} this week? Your stove misses you."));
        p.backup.put("late_night", Collections.singletonList("It's {time}. Are you hungry, or just awake?"));
        p.backup.put("near_limit", Collections.singletonList("₹{left} left till Sunday. Let's make it a love story, not a thriller."));
        p.backup.put("grocery_run", Collections.singletonList("Last time you came for milk, the milk cost ₹{last}."));
        p.backup.put("good_streak", Collections.singletonList("{days} days, zero orders. Your bank balance is blushing."));
        return p;
    }

    @Test public void moments() {
        NudgeEngine.Pack p = pack();
        assertEquals("order_again", NudgeEngine.pickMoment(p, "food", 20));
        assertEquals("late_night", NudgeEngine.pickMoment(p, "food", 0));
        assertEquals("grocery_run", NudgeEngine.pickMoment(p, "grocery", 18));
        p.streakDays = 4;
        assertEquals("good_streak", NudgeEngine.pickMoment(p, "food", 19));
        p.nearLimit = true;
        assertEquals("near_limit", NudgeEngine.pickMoment(p, "food", 20));
        assertEquals("late_night", NudgeEngine.pickMoment(p, "food", 0));
    }

    @Test public void lateNightFillsTheClock() {
        NudgeEngine.Nudge n = NudgeEngine.choose(pack(), "food", 0, 40, new HashSet<>());
        assertEquals("It's 12:40 am. Are you hungry, or just awake?", n.line);
        assertEquals("backup", n.source);
    }

    @Test public void aiLineUsedOnlyWhenMomentMatches() {
        NudgeEngine.Pack p = pack();
        p.ai.put("food", new String[]{"order_again", "4th order? The pans are unionising.", "strong"});
        NudgeEngine.Nudge n = NudgeEngine.choose(p, "food", 20, 0, new HashSet<>());
        assertEquals("ai", n.source);
        assertEquals("strong", n.strength);
        assertEquals("late_night", NudgeEngine.choose(p, "food", 23, 30, new HashSet<>()).moment);
    }

    @Test public void neverRepeatsARecentLine() {
        NudgeEngine.Pack p = pack();
        HashSet<String> recent = new HashSet<>();
        recent.add(NudgeEngine.norm("4th order this week. Your kitchen has filed a missing person report."));
        NudgeEngine.Nudge n = NudgeEngine.choose(p, "food", 20, 0, recent);
        assertEquals("Order number 4 this week? Your stove misses you.", n.line);
    }

    @Test public void missingValueSkipsTheTemplate() {
        Map<String, String> v = new HashMap<>();
        assertNull(NudgeEngine.fill("{days} days, zero orders.", v));
        NudgeEngine.Pack p = pack();
        p.streakDays = 5; // good_streak but no {days} placeholder value -> safe fallback line
        NudgeEngine.Nudge n = NudgeEngine.choose(p, "food", 19, 0, new HashSet<>());
        assertTrue(n.line.length() > 0);
        assertEquals("good_streak", n.moment);
    }

    @Test public void apps() {
        assertEquals("food", NudgeEngine.appKind("com.application.zomato"));
        assertEquals("food", NudgeEngine.appKind("in.swiggy.android"));
        assertEquals("grocery", NudgeEngine.appKind("com.grofers.customerapp"));
        assertNull(NudgeEngine.appKind("com.whatsapp"));
    }

    @Test public void upiAppsGetTheBudgetLineAtAnyHour() {
        NudgeEngine.Pack p = pack();
        p.payPlaceholders.put("left", "260");
        p.payPlaceholders.put("spent", "1,840");
        p.backup.put("budget", Arrays.asList("₹{left} left till Sunday. Is this payment a need?",
                "₹{spent} spent this week. Sure about this one?"));
        assertEquals("pay", NudgeEngine.appKind("com.google.android.apps.nbu.paisa.user"));
        assertEquals("pay", NudgeEngine.appKind("com.phonepe.app"));
        assertEquals("Google Pay", NudgeEngine.appName("com.google.android.apps.nbu.paisa.user"));
        assertEquals("budget", NudgeEngine.pickMoment(p, "pay", 0));   // not the late-night food joke
        NudgeEngine.Nudge n = NudgeEngine.choose(p, "pay", 0, 30, new HashSet<>());
        assertEquals("₹260 left till Sunday. Is this payment a need?", n.line);
        n = NudgeEngine.choose(p, "pay", 0, 30, new HashSet<>(Collections.singletonList(NudgeEngine.norm(n.line))));
        assertEquals("₹1,840 spent this week. Sure about this one?", n.line);
    }

    @Test public void budgetLineWithoutDataHasNoNumbers() {
        NudgeEngine.Pack p = new NudgeEngine.Pack();
        p.backup.put("budget", Collections.singletonList("₹{left} left till Sunday. Is this payment a need?"));
        assertEquals("Quick pause before you pay. Is this one needed?", NudgeEngine.choose(p, "pay", 14, 0, new HashSet<>()).line);
    }

    @Test public void normKeepsKannadaVowelSigns() {
        assertEquals("ಖಚಿತವಾ 12", NudgeEngine.norm("ಖಚಿತವಾ? 12!"));
    }
}
