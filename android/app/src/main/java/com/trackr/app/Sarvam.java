package com.trackr.app;

import android.util.Log;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.UnknownHostException;
import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * The only class that talks to Sarvam, straight from the phone with the user's own key (stored encrypted,
 * see SecretStore). Every call has a token cap, a timeout and a message the user can read.
 * Models: sarvam-105b (chat, tool calling), sarvam-prism (decisions), Document AI Extract, saaras:v4 (speech to text),
 * dictate-v1 (speech to a filled form), bulbul:v4-flash (text to speech), mayura:v1 (translation) and gemma4 on Token
 * Factory (a second nudge writer).
 */
public final class Sarvam {
    static String base = "https://api.sarvam.ai";   // changed only by tests
    static final String CHAT_MODEL = "sarvam-105b";
    static final String SECOND_WRITER = "gemma4";   // Token Factory
    static final String PRISM_MODEL = "sarvam-prism";

    /** Supplies the key; set once by TrackRApp. Returns null or "" when none is saved. */
    public interface KeySource {
        String key();
    }

    static volatile KeySource keys = () -> null;

    private Sarvam() {}

    /** Message is safe to show the user. */
    public static final class SarvamException extends Exception {
        public final int status;

        SarvamException(String msg, int status) {
            super(msg);
            this.status = status;
        }
    }

    public static boolean hasKey() {
        String k = keys.key();
        return k != null && !k.isEmpty();
    }

    private static String key() throws SarvamException {
        String k = keys.key();
        if (k == null || k.isEmpty()) {
            throw new SarvamException("Add your Sarvam API key in Settings to use this. You can carry on by hand.", 0);
        }
        return k;
    }

    private static SarvamException fail(String what, int status, Exception e) {
        // Log the error type and status only: never request bodies (they can hold personal data) or the key.
        Log.w(Sync.TAG, "sarvam " + what + " failed: " + (e != null ? e.getClass().getSimpleName() : "") + " " + status);
        String msg;
        if (e instanceof UnknownHostException) msg = "No internet connection, so Sarvam can't help right now. You can carry on by hand.";
        else if (status == 429) msg = "Sarvam is busy right now. Try again in a minute, or carry on by hand.";
        else if (status == 402) msg = "Your Sarvam account is out of credits. You can carry on by hand.";
        else if (status == 401 || status == 403) msg = "Sarvam rejected your API key. Check it in Settings. You can carry on by hand.";
        else msg = "Couldn't reach Sarvam for " + what + ". You can carry on by hand.";
        return new SarvamException(msg, status);
    }

    private static HttpURLConnection open(String path, String method, int readTimeoutMs) throws IOException, SarvamException {
        HttpURLConnection h = (HttpURLConnection) new URL(base + path).openConnection();
        h.setRequestMethod(method);
        h.setConnectTimeout(10000);
        h.setReadTimeout(readTimeoutMs);
        h.setRequestProperty("api-subscription-key", key());
        h.setRequestProperty("Accept", "application/json");
        return h;
    }

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        return out.toByteArray();
    }

    private static JSONObject read(HttpURLConnection h, String what) throws SarvamException {
        try {
            int code = h.getResponseCode();
            InputStream in = code < 400 ? h.getInputStream() : h.getErrorStream();
            String body = in == null ? "" : new String(readAll(in), StandardCharsets.UTF_8);
            if (code >= 400) throw fail(what, code, null);
            return body.isEmpty() ? new JSONObject() : new JSONObject(body);
        } catch (SarvamException e) {
            throw e;
        } catch (IOException | JSONException e) {
            throw fail(what, 0, e);
        } finally {
            h.disconnect();
        }
    }

    private static JSONObject postJson(String path, JSONObject body, String what, int timeoutMs) throws SarvamException {
        try {
            HttpURLConnection h = open(path, "POST", timeoutMs);
            h.setDoOutput(true);
            h.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            try (OutputStream o = h.getOutputStream()) {
                o.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            return read(h, what);
        } catch (SarvamException e) {
            throw e;
        } catch (IOException e) {
            throw fail(what, 0, e);
        }
    }

    // ---------- Prism ----------

    /** Returns the answers object: {id: {type, noul | choice+probabilities | score+probabilities}}. */
    public static JSONObject decide(Object state, JSONObject questions) throws SarvamException {
        try {
            JSONObject body = new JSONObject().put("model", PRISM_MODEL).put("state", state).put("questions", questions);
            JSONObject r = postJson("/v2/systemone", body, "labelling", 60000);
            JSONObject a = r.optJSONObject("answers");
            if (a == null) throw fail("labelling", 0, null);
            return a;
        } catch (JSONException e) {
            throw fail("labelling", 0, e);
        }
    }

    public static double topProb(JSONObject answer) {
        JSONObject p = answer.optJSONObject("probabilities");
        return p == null ? 0 : p.optDouble(answer.optString("choice"), 0);
    }

    // ---------- 105B chat ----------

    private static boolean empty(JSONObject msg) {
        JSONArray calls = msg.optJSONArray("tool_calls");
        return msg.optString("content", "").trim().isEmpty() && (calls == null || calls.length() == 0);
    }

    /** Returns the assistant message. Retries once with reasoning off if the reply is empty. */
    public static JSONObject chat(JSONArray messages, int maxTokens, JSONArray tools, String reasoning) throws SarvamException {
        return chat(CHAT_MODEL, messages, maxTokens, tools, reasoning);
    }

    private static JSONObject chat(String model, JSONArray messages, int maxTokens, JSONArray tools, String reasoning)
            throws SarvamException {
        try {
            JSONObject body = new JSONObject().put("model", model).put("messages", messages).put("max_tokens", maxTokens);
            if (tools != null) body.put("tools", tools);
            if (reasoning != null) body.put("reasoning_effort", reasoning);
            JSONObject msg = message(postJson("/v2/chat/completions", body, "chat", 90000));
            if (CHAT_MODEL.equals(model) && empty(msg)) {
                // Reasoning ate the budget: retry once with reasoning off.
                body.put("reasoning_effort", "none");
                msg = message(postJson("/v2/chat/completions", body, "chat", 90000));
            }
            if (empty(msg)) throw new SarvamException("Sarvam returned an empty reply. Try again, or carry on by hand.", 0);
            if (msg.isNull("content")) msg.put("content", "");
            return msg;
        } catch (JSONException e) {
            throw fail("chat", 0, e);
        }
    }

    private static JSONObject message(JSONObject r) throws JSONException {
        JSONArray choices = r.optJSONArray("choices");
        if (choices == null || choices.length() == 0) return new JSONObject();
        JSONObject m = choices.getJSONObject(0).optJSONObject("message");
        return m == null ? new JSONObject() : m;
    }

    public static String chatText(String prompt, String system, int maxTokens) throws SarvamException {
        return chatText(CHAT_MODEL, prompt, system, maxTokens);
    }

    public static String chatText(String model, String prompt, String system, int maxTokens) throws SarvamException {
        try {
            JSONArray msgs = new JSONArray();
            if (system != null) msgs.put(new JSONObject().put("role", "system").put("content", system));
            msgs.put(new JSONObject().put("role", "user").put("content", prompt));
            // gemma4 answers without reasoning when the setting is left out
            return chat(model, msgs, maxTokens, null, CHAT_MODEL.equals(model) ? "low" : null).optString("content", "").trim();
        } catch (JSONException e) {
            throw fail("chat", 0, e);
        }
    }

    // ---------- Document AI Extract ----------

    public static String extractStart(byte[] data, String filename, String ctype, String schemaJson) throws SarvamException {
        String what = "reading the bill";
        Map<String, String> f = new LinkedHashMap<>();
        f.put("schema", schemaJson);
        f.put("language", "en-IN");
        f.put("output_format", "json");
        String id = postFile("/doc-ai/v1/job/extract", data, filename, ctype, f, what, 90000).optString("job_id", "");
        if (id.isEmpty()) throw fail(what, 0, null);
        return id;
    }

    private static JSONObject postFile(String path, byte[] data, String filename, String ctype, Map<String, String> fields,
                                       String what, int timeoutMs) throws SarvamException {
        try {
            String boundary = "----trackr" + UUID.randomUUID();
            HttpURLConnection h = open(path, "POST", timeoutMs);
            h.setDoOutput(true);
            h.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
            try (OutputStream o = h.getOutputStream()) {
                String head = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\""
                        + filename.replaceAll("[\"\\r\\n]", "") + "\"\r\nContent-Type: " + ctype + "\r\n\r\n";
                o.write(head.getBytes(StandardCharsets.UTF_8));
                o.write(data);
                o.write("\r\n".getBytes(StandardCharsets.UTF_8));
                for (Map.Entry<String, String> e : fields.entrySet()) field(o, boundary, e.getKey(), e.getValue());
                o.write(("--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
            }
            return read(h, what);
        } catch (SarvamException e) {
            throw e;
        } catch (IOException e) {
            throw fail(what, 0, e);
        }
    }

    private static void field(OutputStream o, String boundary, String name, String value) throws IOException {
        o.write(("--" + boundary + "\r\nContent-Disposition: form-data; name=\"" + name
                + "\"\r\nContent-Type: text/plain; charset=utf-8\r\n\r\n").getBytes(StandardCharsets.UTF_8));
        o.write(value.getBytes(StandardCharsets.UTF_8));
        o.write("\r\n".getBytes(StandardCharsets.UTF_8));
    }

    public static String extractStatus(String jobId) throws SarvamException {
        try {
            return read(open("/doc-ai/v1/job/" + jobId + "/status", "GET", 30000), "reading the bill")
                    .optString("status", "").toLowerCase(java.util.Locale.ROOT);
        } catch (IOException e) {
            throw fail("reading the bill", 0, e);
        }
    }

    /** {result: fields, annotations: per-field confidence}. */
    public static JSONObject extractResults(String jobId) throws SarvamException {
        try {
            return read(open("/doc-ai/v1/job/" + jobId + "/results", "GET", 30000), "reading the bill");
        } catch (IOException e) {
            throw fail("reading the bill", 0, e);
        }
    }

    // ---------- voice and translation ----------

    private static String text(JSONObject o, String k) {
        return o == null || o.isNull(k) ? "" : o.optString(k, "").trim();
    }

    /** Saaras. mode: transcribe (same language) or translate (to English). Returns {text, language code}. */
    public static String[] hear(byte[] wav, String mode) throws SarvamException {
        Map<String, String> f = new LinkedHashMap<>();
        f.put("model", "saaras:v4");
        f.put("mode", mode);
        f.put("language_code", "unknown");
        JSONObject r = postFile("/speech-to-text", wav, "speech.wav", "audio/wav", f, "listening", 60000);
        return new String[]{text(r, "transcript"), text(r, "language_code")};
    }

    /** Dictate. Returns {clean text with numbers as digits, the output made by the rules}. */
    public static String[] dictate(byte[] wav, String outputRules) throws SarvamException {
        Map<String, String> f = new LinkedHashMap<>();
        f.put("output_rules", outputRules);
        JSONObject r = postFile("/v2/dictate", wav, "speech.wav", "audio/wav", f, "listening", 60000);
        JSONObject out = r.optJSONObject("output");
        return new String[]{text(r, "text"), out == null || !out.isNull("degraded") ? "" : text(out, "text")};
    }

    /** Bulbul. Returns base64 MP3. */
    public static String say(String text, String languageCode, String speaker) throws SarvamException {
        try {
            JSONObject b = new JSONObject().put("text", text).put("language_code", languageCode).put("model", "bulbul:v4-flash")
                    .put("output_audio_codec", "mp3").put("enable_preprocessing", true);
            if (speaker != null) b.put("speaker", speaker);
            JSONArray a = postJson("/text-to-speech", b, "speaking", 60000).optJSONArray("audios");
            if (a == null || a.length() == 0) throw fail("speaking", 0, null);
            return a.getString(0);
        } catch (JSONException e) {
            throw fail("speaking", 0, e);
        }
    }

    /** Mayura, from English. */
    public static String translate(String text, String target, boolean roman) throws SarvamException {
        try {
            JSONObject b = new JSONObject().put("input", text.length() > 1000 ? text.substring(0, 1000) : text)
                    .put("source_language_code", "en-IN").put("target_language_code", target).put("model", "mayura:v1")
                    .put("mode", "modern-colloquial").put("numerals_format", "international");
            if (roman) b.put("output_script", "roman");
            return text(postJson("/translate", b, "translating", 30000), "translated_text");
        } catch (JSONException e) {
            throw fail("translating", 0, e);
        }
    }

    /**
     * Checks a key before saving it, with the cheapest call there is (one Prism yes/no, about 30 tokens).
     * Returns the HTTP status: 200 works, 401/403 rejected; 0 means no answer (offline).
     */
    public static int verifyKey(String key) {
        HttpURLConnection h = null;
        try {
            h = (HttpURLConnection) new URL(base + "/v2/systemone").openConnection();
            h.setRequestMethod("POST");
            h.setConnectTimeout(10000);
            h.setReadTimeout(30000);
            h.setRequestProperty("api-subscription-key", key);
            h.setRequestProperty("Content-Type", "application/json; charset=utf-8");
            h.setDoOutput(true);
            JSONObject body = new JSONObject().put("model", PRISM_MODEL).put("state", "TrackR key check")
                    .put("questions", new JSONObject().put("ok", new JSONObject().put("type", "noul")
                            .put("instructions", "Is this a short test message?")));
            try (OutputStream o = h.getOutputStream()) {
                o.write(body.toString().getBytes(StandardCharsets.UTF_8));
            }
            return h.getResponseCode();
        } catch (Exception e) {
            Log.w(Sync.TAG, "key check failed: " + e.getClass().getSimpleName());
            return 0;
        } finally {
            if (h != null) h.disconnect();
        }
    }

    public static boolean terminal(String status) {
        return "completed".equals(status) || "partially_completed".equals(status)
                || "failed".equals(status) || "rejected".equals(status);
    }
}
