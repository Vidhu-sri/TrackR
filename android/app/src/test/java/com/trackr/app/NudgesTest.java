package com.trackr.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Paths;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** Ported from backend/tests/test_nudges.py: every number in a line must be a computed fact. */
public class NudgesTest {
    static JSONObject facts() throws Exception {
        return new JSONObject().put("scope", "food delivery").put("spent_week", 184000).put("left_till_sunday", 26000)
                .put("weekly_limit", 120000).put("month_target", 600000).put("month_spent", 480000).put("orders_week", 3)
                .put("next_order", 4).put("streak_days", 1).put("usual_minute", 21 * 60 + 30).put("avg_food_order", 41000)
                .put("avg_grocery_order", 38000).put("last_grocery", 64000).put("last_bill", JSONObject.NULL).put("near_limit", true);
    }

    static JSONObject lines() throws Exception {
        String s = new String(Files.readAllBytes(Paths.get("../../backend/app/nudge_lines.json")), StandardCharsets.UTF_8);
        JSONObject o = new JSONObject(s);
        o.remove("_doc");
        return o;
    }

    @Test public void numbersMustMatchFacts() throws Exception {
        JSONObject f = facts();
        assertTrue(Nudges.numbersOk("4th order this week. Your kitchen filed a missing person report.", f));
        assertTrue(Nudges.numbersOk("₹260 left till Sunday. Make it a love story.", f));
        assertTrue(Nudges.numbersOk("Usually you order at 9:30. Early today?", f));
        assertFalse(Nudges.numbersOk("5th order this week!", f));
        assertFalse(Nudges.numbersOk("₹300 left till Sunday.", f));
        assertTrue(Nudges.numbersOk("No numbers here, just vibes.", f));
    }

    @Test public void kannadaAndDevanagariDigitsAreChecked() throws Exception {
        assertTrue(Nudges.numbersOk("ಈ ವಾರದ ೪ನೇ ಆರ್ಡರ್", facts()));   // Kannada 4
        assertFalse(Nudges.numbersOk("इस हफ्ते ७ ऑर्डर", facts()));   // Devanagari 7
    }

    @Test public void zeroIsNeverAFact() throws Exception {
        assertFalse(Nudges.numbersOk("Your bank balance is ₹0.", facts().put("streak_days", 0)));
    }

    @Test public void screenDropsLongBannedAndRepeatedLines() throws Exception {
        List<String> ls = Arrays.asList("4th order this week. Your kitchen misses you.",
                "This line is far too long to be a nudge because it keeps going and going on",
                "Careful, your belly is growing.", "₹999 left, go wild.", "1 orders this week, kitchen misses you.");
        assertEquals(Collections.singletonList("4th order this week. Your kitchen misses you."), Nudges.screen(ls, facts(), new HashSet<>()));
        assertEquals(Collections.emptyList(), Nudges.screen(ls, facts(),
                new HashSet<>(Collections.singletonList(NudgeEngine.norm("4th order this week. Your kitchen misses you.")))));
    }

    @Test public void backupLinesFilledByCodeForEveryLanguageAndMoment() throws Exception {
        JSONObject all = lines();
        JSONObject f = facts();
        for (String lang : new String[]{"en", "hinglish", "kn"}) {
            for (String m : new String[]{"order_again", "late_night", "grocery_run", "near_limit", "good_streak"}) {
                List<String> got = Nudges.backupLines(all.getJSONObject(lang), m, Nudges.placeholders(f, "12:40 am"));
                assertFalse(lang + " " + m, got.isEmpty());
                for (String s : got) {
                    assertFalse(s, s.contains("{"));
                    assertTrue(s, Nudges.numbersOk(s.replace("12:40", ""), f));
                }
            }
            JSONObject pay = new JSONObject().put("pay_left_till_sunday", 26000).put("pay_spent_week", 184000);
            assertEquals(5, Nudges.backupLines(all.getJSONObject(lang), "budget", Nudges.payPlaceholders(pay)).size());
        }
    }

    @Test public void backupLinesAreFivePerMomentShortAndClean() throws Exception {
        JSONObject all = lines();
        for (String lang : Labels.keys(all)) {
            JSONObject moments = all.getJSONObject(lang);
            for (String m : Labels.keys(moments)) {
                JSONArray a = moments.getJSONArray(m);
                assertEquals(lang + " " + m, 5, a.length());
                for (int i = 0; i < a.length(); i++) {
                    String s = a.getString(i);
                    assertTrue(s, s.trim().split("\\s+").length <= Nudges.MAX_WORDS);
                    assertFalse(s, Nudges.BANNED.matcher(s).find());
                }
            }
        }
    }

    @Test public void pickMoment() throws Exception {
        JSONObject calm = facts().put("near_limit", false).put("streak_days", 0);
        assertEquals("near_limit", Nudges.pickMoment(facts(), "food", 20));
        assertEquals("late_night", Nudges.pickMoment(facts(), "food", 0));   // the clock beats the budget
        assertEquals("grocery_run", Nudges.pickMoment(calm, "grocery", 18));
        assertEquals("good_streak", Nudges.pickMoment(new JSONObject(calm.toString()).put("streak_days", 4), "food", 19));
        assertEquals("order_again", Nudges.pickMoment(calm, "food", 19));
        assertEquals("budget", Nudges.pickMoment(calm, "pay", 0));
    }

    @Test public void ordinals() {
        String[] want = {"1st", "2nd", "3rd", "4th", "11th", "12th", "13th", "21st", "22nd"};
        int[] n = {1, 2, 3, 4, 11, 12, 13, 21, 22};
        for (int i = 0; i < n.length; i++) assertEquals(want[i], Nudges.ordinal(n[i]));
    }

    @Test public void lateNightLinesCannotUseTheUsualTimeAsNow() throws Exception {
        JSONObject late = facts().put("_moment", "late_night").put("now_minute", 40);
        assertFalse(Nudges.numbersOk("It's 9:30 pm. The fridge misses you.", late));
        assertTrue(Nudges.numbersOk("It's 12:40 am. Hungry, or just awake?", late));
        assertTrue(Nudges.numbersOk("You usually order at 9:30.", facts()));
    }

    @Test public void modelOutputIsCleanedIntoLines() {
        assertEquals(Arrays.asList("One line", "Two line", "Three"),
                Nudges.parseCandidates("1. One line\n- \"Two line\"\n\n• Three"));
    }
}
