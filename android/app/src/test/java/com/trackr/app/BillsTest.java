package com.trackr.app;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.nio.charset.StandardCharsets;

import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.Test;

/** Bill checks: the parts must add up to the total, and doubtful fields are highlighted. */
public class BillsTest {
    static JSONObject sampleResult() throws Exception {
        JSONArray items = new JSONArray()
                .put(new JSONObject().put("name", "Paneer Tikka").put("quantity", 1).put("line_total", 320))
                .put(new JSONObject().put("name", "Butter Naan").put("quantity", 4).put("line_total", "240.00"))
                .put(new JSONObject().put("name", "Kingfisher Pint").put("quantity", 3).put("line_total", 2080));
        return new JSONObject().put("merchant", "Copper Lantern Kitchen & Bar").put("date", "2026-12-23").put("items", items)
                .put("discount", 190).put("other_fees", 60).put("food_tax", 85).put("alcohol_tax", 150).put("tip", 100)
                .put("grand_total", 2845);
    }

    @Test public void sampleBillAddsUp() throws Exception {
        JSONObject ex = Bills.fromExtract(sampleResult(), new JSONObject());
        JSONObject chk = Bills.check(ex.getJSONObject("bill"), ex.getJSONArray("items"));
        assertTrue(chk.getBoolean("adds_up"));
        assertEquals(0, chk.getLong("gap"));
        assertEquals(284500, ex.getJSONObject("bill").getLong("grand_total"));
        assertEquals(24000, ex.getJSONArray("items").getJSONObject(1).getLong("line_total"));
    }

    @Test public void misreadTotalFlagsTheLikelyFields() throws Exception {
        JSONObject ex = Bills.fromExtract(sampleResult().put("grand_total", 2485), new JSONObject());
        JSONObject chk = Bills.check(ex.getJSONObject("bill"), ex.getJSONArray("items"));
        assertFalse(chk.getBoolean("adds_up"));
        String d = chk.getJSONArray("doubtful").toString();
        assertTrue(d.contains("grand_total") && d.contains("items") && d.contains("tip"));
    }

    @Test public void lowConfidenceFieldsAreDoubtfulAndRoundOffIsFine() throws Exception {
        JSONObject ann = new JSONObject().put("tip", new JSONObject().put("confidence", 0.5))
                .put("merchant", new JSONObject().put("confidence", 0.99));
        JSONObject ex = Bills.fromExtract(sampleResult().put("grand_total", 2845.6), ann);
        JSONObject chk = Bills.check(ex.getJSONObject("bill"), ex.getJSONArray("items"));
        assertTrue(chk.getBoolean("adds_up"));   // 60 paise round-off is within ₹1
        assertEquals("[\"tip\"]", chk.getJSONArray("doubtful").toString());
    }

    @Test public void missingTotalIsDoubtful() throws Exception {
        JSONObject r = sampleResult();
        r.remove("grand_total");
        JSONObject ex = Bills.fromExtract(r, null);
        assertTrue(Bills.check(ex.getJSONObject("bill"), ex.getJSONArray("items")).getJSONArray("doubtful").toString().contains("grand_total"));
    }

    @Test public void billDatesInCommonFormats() {
        assertEquals(Bills.billTimeMs("2026-12-23"), Bills.billTimeMs("23/12/2026"));
        assertEquals(Bills.billTimeMs("2026-12-23"), Bills.billTimeMs("23-12-2026"));
        assertEquals(null, Bills.billTimeMs("yesterday"));
    }

    @Test public void samplePdfIsAWellFormedPdf() {
        String pdf = new String(SampleBill.build(MoneyTest.day(2026, 12, 23)), StandardCharsets.ISO_8859_1);
        assertTrue(pdf.startsWith("%PDF-1.4"));
        assertTrue(pdf.contains("Date: 23/12/2026"));
        assertTrue(pdf.contains("GRAND TOTAL                    Rs. 2845.00"));
        assertTrue(pdf.trim().endsWith("%%EOF"));
    }
}
