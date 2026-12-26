package com.trackr.app;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Voice and translation on the phone: Saaras hears, Dictate drafts a cash payment, Bulbul speaks, Mayura translates.
 * Models only hear, word and choose: amounts are checked here and confirmed by the user. Recordings and texts are
 * never stored. Pure Java apart from the Sarvam calls. Ported from backend/app/voice.py and langs.py.
 */
public final class Voice {
    static final int MAX_AUDIO = 5 * 1024 * 1024;   // 28 s of 16 kHz mono WAV is under 1 MB

    /** App language -> {code for Saaras, Bulbul and Mayura; bulbul:v4-flash voice, or null for the default one}. */
    static final Map<String, String[]> LANGS = new LinkedHashMap<>();

    static {
        LANGS.put("en", new String[]{"en-IN", "simran_en_customer"});
        LANGS.put("hinglish", new String[]{"hi-IN", "simran_enhi_customer"});
        LANGS.put("hi", new String[]{"hi-IN", "aparna_hi_customer"});
        LANGS.put("kn", new String[]{"kn-IN", "chaitra_kn_conversation"});
        LANGS.put("ta", new String[]{"ta-IN", "gokul_ta_narration"});
        LANGS.put("te", new String[]{"te-IN", "kavitha_te_conversation"});
        LANGS.put("ml", new String[]{"ml-IN", null});
        LANGS.put("mr", new String[]{"mr-IN", "ishita_mr_conversational"});
        LANGS.put("bn", new String[]{"bn-IN", "roopa_bn_conversational"});
        LANGS.put("gu", new String[]{"gu-IN", "bhavik_gu_conversation"});
        LANGS.put("pa", new String[]{"pa-IN", "anand_pa_conversation"});
        LANGS.put("od", new String[]{"od-IN", null});
    }

    private static final String[] SCRIPTS = {"hi", "bn", "pa", "gu", "od", "ta", "te", "kn", "ml"};   // U+0900, 0x80 each

    private Voice() {}

    /** Language of a text by its script. Hindi and Marathi share one, so {@code hint} settles that case. */
    static String ofText(String text, String hint) {
        int[] n = new int[SCRIPTS.length];
        int best = -1;
        for (int i = 0; i < text.length(); i++) {
            int k = (text.charAt(i) - 0x0900) / 0x80;
            if (text.charAt(i) < 0x0900 || k >= SCRIPTS.length) continue;
            n[k]++;
            if (best < 0 || n[k] > n[best]) best = k;
        }
        if (best < 0) return "hinglish".equals(hint) ? "hinglish" : "en";
        return "hi".equals(SCRIPTS[best]) && "mr".equals(hint) ? "mr" : SCRIPTS[best];
    }

    static String fromCode(String code) {
        for (Map.Entry<String, String[]> e : LANGS.entrySet()) {
            if (!"hinglish".equals(e.getKey()) && e.getValue()[0].equals(code)) return e.getKey();
        }
        return null;
    }

    // ---------- numbers ----------

    private static final Pattern NUM = Pattern.compile("\\d[\\d,]*(?:\\.\\d+)?");

    private static String plain(String token) {
        String n = token.replace(",", "");
        return n.contains(".") ? n.replaceAll("0+$", "").replaceAll("\\.$", "") : n;
    }

    /** Every number in a text, in any Indian script, in a comparable form. */
    static List<String> numbers(String text) {
        List<String> out = new ArrayList<>();
        Matcher m = NUM.matcher(Nudges.asciiDigits(text));
        while (m.find()) out.add(plain(m.group()));
        Collections.sort(out);
        return out;
    }

    // "rupees" in the supported languages, by stem, before or after the number
    private static final Pattern MONEY = Pattern.compile("(?:₹|\\brs\\.?|\\binr)\\s*(\\d[\\d,]*(?:\\.\\d+)?)"
            + "|(\\d[\\d,]*(?:\\.\\d+)?)\\s*(?:/-|₹|rs\\b|inr\\b|rupee|rupay|bucks|रु|টাকা|টাকায়|রুপি|ਰੁ|રૂ|ଟଙ୍କା|ரூ|రూ|ರೂ|രൂ)",
            Pattern.CASE_INSENSITIVE);

    /** {amount or null, clear}. The amount is the only number said as money. Not clear when other numbers were said. */
    static Object[] spokenAmount(String heard) {
        Set<Double> money = new HashSet<>();
        Matcher m = MONEY.matcher(Nudges.asciiDigits(heard));
        while (m.find()) money.add(Double.parseDouble((m.group(1) != null ? m.group(1) : m.group(2)).replace(",", "")));
        if (money.size() != 1) return new Object[]{null, false};
        double a = money.iterator().next();
        return a > 0 && a <= 10_000_000 ? new Object[]{a, numbers(heard).size() == 1} : new Object[]{null, false};
    }

    // ---------- hear ----------

    /** The first JSON object in a model's reply, or an empty one. */
    static JSONObject json(String text) {
        int a = text == null ? -1 : text.indexOf('{'), b = text == null ? -1 : text.lastIndexOf('}');
        try {
            return a >= 0 && b > a ? new JSONObject(text.substring(a, b + 1)) : new JSONObject();
        } catch (JSONException e) {
            return new JSONObject();
        }
    }

    private static Sarvam.SarvamException unheard() {
        return new Sarvam.SarvamException("I didn't catch that. Try again, a little closer to the phone.", 0);
    }

    /** A spoken question, for the chat: {text, lang}. */
    public static JSONObject ask(byte[] wav) throws Sarvam.SarvamException, JSONException {
        String[] h = Sarvam.hear(wav, "transcribe");
        if (h[0].isEmpty()) throw unheard();
        String lang = fromCode(h[1]);
        return new JSONObject().put("text", h[0]).put("lang", lang != null ? lang : ofText(h[0], null));
    }

    private static final String PEOPLE_SYSTEM = "You turn one spoken sentence about a restaurant bill into JSON. Output only JSON:\n"
            + "{\"people\":[{\"name\":\"Rahul\",\"nonveg\":false,\"drinks\":false}]}\n"
            + "Rules:\n"
            + "- List everyone who shared the bill, once each. Call the speaker \"Me\".\n"
            + "- nonveg: did they eat non-veg food? drinks: did they drink alcohol?\n"
            + "- Keep the current value for anything the sentence doesn't mention. For new people, use true for nonveg and\n"
            + "  false for drinks unless the sentence says otherwise.\n"
            + "- Keep everyone already in the current list unless the sentence says they weren't there.\n"
            + "- Never invent people.";

    /** "Rahul is veg, Priya didn't drink": Saaras translates it, 105B fills the table, this checks it. */
    public static JSONObject people(byte[] wav, JSONArray current) throws Sarvam.SarvamException, JSONException {
        String heard = Sarvam.hear(wav, "translate")[0];
        if (heard.isEmpty()) throw unheard();
        String reply = Sarvam.chatText("Current list: " + current + "\nSpoken: " + heard, PEOPLE_SYSTEM, 1200);
        return new JSONObject().put("heard", heard).put("people", cleanPeople(json(reply).optJSONArray("people")));
    }

    static JSONArray cleanPeople(JSONArray rows) throws Sarvam.SarvamException, JSONException {
        JSONArray out = new JSONArray();
        Set<String> seen = new HashSet<>();
        for (int i = 0; rows != null && i < rows.length() && out.length() < 30; i++) {
            JSONObject p = rows.optJSONObject(i);
            String name = p == null || p.isNull("name") ? "" : p.optString("name", "").trim();
            if (name.length() > 40) name = name.substring(0, 40);
            if (name.isEmpty() || !seen.add(name.toLowerCase(java.util.Locale.ROOT))) continue;
            out.put(new JSONObject().put("name", name).put("nonveg", p.optBoolean("nonveg", false)).put("drinks", p.optBoolean("drinks", false)));
        }
        if (out.length() == 0) throw new Sarvam.SarvamException("I couldn't work out who had what. Please set it by hand.", 0);
        return out;
    }

    private static final String PAYMENT_RULES = "The speaker is noting a payment they made in India. Return only JSON: "
            + "{\"merchant\": \"who or what it was paid for, 1 to 4 words, in English letters\", \"amount\": number of rupees}. "
            + "Use null for anything not said. Never guess an amount.";

    /** A draft cash payment the user must check: {heard, merchant, amount or null, clear}. The amount needs both the
     *  model and the words heard to agree; otherwise it is left blank. */
    public static JSONObject payment(byte[] wav) throws Sarvam.SarvamException, JSONException {
        String[] h = Sarvam.dictate(wav, PAYMENT_RULES);
        if (h[0].isEmpty()) throw unheard();
        JSONObject d = json(h[1]);
        Object[] a = spokenAmount(h[0]);
        Object said = d.opt("amount");
        boolean agree = a[0] != null && said instanceof Number && ((Number) said).doubleValue() == (Double) a[0];
        String merchant = d.isNull("merchant") ? "" : d.optString("merchant", "").trim();
        return new JSONObject().put("heard", h[0]).put("merchant", merchant.length() > 120 ? merchant.substring(0, 120) : merchant)
                .put("amount", agree ? a[0] : JSONObject.NULL).put("clear", agree && (Boolean) a[1]);
    }

    // ---------- translate ----------

    /** Throws if a number changed on the way, so a wrong amount can never be shown. */
    static String translate(String text, String lang) throws Sarvam.SarvamException {
        if ("en".equals(lang) || text.trim().isEmpty()) return text;
        String out = Sarvam.translate(text, LANGS.get(lang)[0], "hinglish".equals(lang));
        if (out.isEmpty() || !numbers(out).equals(numbers(text))) {
            throw new Sarvam.SarvamException("The translation changed a number, so TrackR kept the original.", 0);
        }
        return out;
    }

    private static final Pattern AMOUNT_LINE = Pattern.compile("^(.+?): (₹[\\d,.]+)$");

    /** The split message in a friend's language. Names and amounts are copied, never sent for translation. */
    public static String translateMessage(String text, String lang) throws Sarvam.SarvamException {
        StringBuilder out = new StringBuilder();
        String[] lines = text.split("\\r?\\n", -1);
        for (int i = 0; i < lines.length; i++) {
            String line = lines[i];
            if (i > 0) out.append('\n');
            Matcher m = AMOUNT_LINE.matcher(line);
            if (m.matches()) out.append("Total".equals(m.group(1)) ? translate("Total", lang) : m.group(1)).append(": ").append(m.group(2));
            else if (line.trim().isEmpty() || line.startsWith("*")) out.append(line);
            else out.append(translate(line, lang));
        }
        return out.toString();
    }

    // Stand-in values, so {left} goes through translation as an ordinary amount and can be found again after it.
    private static final Map<String, String> STAND_IN = new LinkedHashMap<>();

    static {
        STAND_IN.put("left", "7341");
        STAND_IN.put("last", "8642");
        STAND_IN.put("spent", "9753");
        STAND_IN.put("days", "17");
        STAND_IN.put("num", "14");
        STAND_IN.put("orders", "16");
    }

    /** A handwritten line in another language, placeholders intact, or null when it can't be done safely. */
    static String translateTemplate(String template, String lang) throws Sarvam.SarvamException {
        String text = NudgeEngine.fill(template, STAND_IN);
        if (text == null) return null;   // {n} ("4th") and {time} don't survive translation
        String out = Sarvam.translate(text, LANGS.get(lang)[0], false);
        if (!numbers(out).equals(numbers(text))) return null;
        Map<String, String> back = new LinkedHashMap<>();
        Matcher ph = Nudges.PH.matcher(template);
        while (ph.find()) if (back.put(STAND_IN.get(ph.group(1)), "{" + ph.group(1) + "}") != null) return null;
        Matcher m = NUM.matcher(Nudges.asciiDigits(out));   // same length as `out`, so positions match
        StringBuilder s = new StringBuilder();
        int at = 0;
        while (m.find()) {
            String token = m.group();
            int end = m.end();
            while (token.endsWith(",")) {   // a comma after the number, not inside it
                token = token.substring(0, token.length() - 1);
                end--;
            }
            String p = back.get(plain(token));
            if (p == null) return null;
            s.append(out, at, m.start()).append(p);
            at = end;
        }
        return s.append(out.substring(at)).toString().trim();
    }

    /** The English handwritten lines in {@code lang}. A moment with nothing usable keeps its English lines. */
    static JSONObject translateLines(JSONObject english, String lang) throws Sarvam.SarvamException, JSONException {
        JSONObject out = new JSONObject();
        for (String moment : new TreeSet<>(Labels.keys(english))) {
            JSONArray from = english.getJSONArray(moment), to = new JSONArray();
            for (int i = 0; i < from.length(); i++) {
                String s = translateTemplate(from.getString(i), lang);
                if (s != null && !s.isEmpty()) to.put(s);
            }
            out.put(moment, to.length() > 0 ? to : from);
        }
        return out;
    }

    // ---------- speak ----------

    /** Base64 MP3. */
    public static String speak(String text, String lang) throws Sarvam.SarvamException {
        String[] v = LANGS.get(ofText(text, lang));
        return Sarvam.say(text.length() > 1500 ? text.substring(0, 1500) : text, v[0], v[1]);
    }
}
