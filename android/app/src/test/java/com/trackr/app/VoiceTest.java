package com.trackr.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;
import static org.junit.Assert.fail;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** The checks around voice and translation. No network. Same cases as backend/tests/test_voice.py. */
public class VoiceTest {
    private static void amount(String heard, Double want, boolean clear) {
        Object[] a = Voice.spokenAmount(heard);
        assertEquals(heard, want, a[0]);
        assertEquals(heard, clear, a[1]);
    }

    @Test public void onlyANumberSaidAsMoneyIsAnAmount() {
        amount("Paid ₹40 for chai.", 40.0, true);
        amount("Auto Rs. 1,250", 1250.0, true);
        amount("2 teas, 50 rupees", 50.0, false);                       // 50 in all, or 50 each: ask
        amount("50 rupees tea and 30 rupees samosa", null, false);
        amount("Chai 40", null, false);
        amount("Nothing", null, false);
    }

    @Test public void rupeesInEveryLanguage() {
        for (String s : new String[]{"चाय के लिए ४० रुपये दिए", "ಚಹಾಗೆ 40 ರೂಪಾಯಿ", "தேநீர் 40 ரூபாய்", "టీ 40 రూపాయలు", "ചായ 40 രൂപ",
                "চা 40 টাকা", "ચા 40 રૂપિયા", "ਚਾਹ 40 ਰੁਪਏ", "ଚା 40 ଟଙ୍କା"}) amount(s, 40.0, true);
    }

    @Test public void numbersMatchAcrossScripts() {
        assertEquals(Voice.numbers("₹1,234.50 and 4"), Voice.numbers("₹೧,೨೩೪.೫ ೪"));
    }

    @Test public void languageComesFromTheScript() {
        assertEquals("kn", Voice.ofText("ನಮಸ್ಕಾರ", "en"));
        assertEquals("ta", Voice.ofText("₹40 வணக்கம்", null));
        assertEquals("ml", Voice.ofText("നമസ്കാരം", null));
        assertEquals("od", Voice.ofText("ନମସ୍କାର", null));
        assertEquals("hi", Voice.ofText("नमस्कार", "en"));
        assertEquals("mr", Voice.ofText("नमस्कार", "mr"));
        assertEquals("en", Voice.ofText("hello", "ta"));
        assertEquals("hinglish", Voice.ofText("kitna kharcha", "hinglish"));
        assertEquals("hi", Voice.fromCode("hi-IN"));
        assertNull(Voice.fromCode("fr-FR"));
    }

    @Test public void everyVoiceLanguageIsANudgeLanguage() {
        assertEquals(Nudges.LANG_NAMES.keySet(), Voice.LANGS.keySet());
    }

    @Test public void peopleAreCleaned() throws Exception {
        JSONArray a = Voice.cleanPeople(new JSONArray("[{\"name\":\"Me\",\"nonveg\":true},{\"name\":\"me\"},{\"name\":\" \"},{\"name\":\"Rahul\",\"drinks\":true}]"));
        assertEquals(2, a.length());
        JSONObject r = a.getJSONObject(1);
        assertEquals("Rahul", r.getString("name"));
        assertEquals(true, r.getBoolean("drinks"));
        assertEquals(false, r.getBoolean("nonveg"));
        try {
            Voice.cleanPeople(null);
            fail("nobody to split with");
        } catch (Sarvam.SarvamException expected) {
            // the user sets it by hand
        }
    }
}
