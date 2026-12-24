package com.trackr.app;

import android.content.Context;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.UUID;

/** Tiny JSON client for the TrackR backend. The Sarvam key lives only on the server. */
public final class Api {
    private Api() {}

    public static String base() {
        return BuildConfig.BACKEND_URL;
    }

    private static HttpURLConnection open(Context c, String path, String method) throws IOException {
        HttpURLConnection h = (HttpURLConnection) new URL(base() + path).openConnection();
        h.setRequestMethod(method);
        h.setConnectTimeout(8000);
        h.setReadTimeout(45000);
        h.setRequestProperty("X-TrackR-Token", Prefs.token(c));
        return h;
    }

    private static JSONObject read(HttpURLConnection h) throws IOException, JSONException {
        int code = h.getResponseCode();
        InputStream in = code < 400 ? h.getInputStream() : h.getErrorStream();
        String body = in == null ? "" : new String(readAll(in), StandardCharsets.UTF_8);
        if (code >= 400) {
            String msg = "Server error " + code;
            try {
                msg = new JSONObject(body).optString("detail", msg);
            } catch (JSONException ignored) {
                // keep default
            }
            throw new IOException(msg);
        }
        return body.isEmpty() ? new JSONObject() : new JSONObject(body);
    }

    static byte[] readAll(InputStream in) throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        byte[] buf = new byte[8192];
        int n;
        while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
        in.close();
        return out.toByteArray();
    }

    public static JSONObject get(Context c, String path) throws IOException, JSONException {
        return read(open(c, path, "GET"));
    }

    public static JSONObject post(Context c, String path, JSONObject body) throws IOException, JSONException {
        HttpURLConnection h = open(c, path, "POST");
        h.setDoOutput(true);
        h.setRequestProperty("Content-Type", "application/json; charset=utf-8");
        try (OutputStream o = h.getOutputStream()) {
            o.write(body.toString().getBytes(StandardCharsets.UTF_8));
        }
        return read(h);
    }

    public static JSONObject upload(Context c, String path, String filename, String mime, byte[] data)
            throws IOException, JSONException {
        String boundary = "----trackr" + UUID.randomUUID();
        HttpURLConnection h = open(c, path, "POST");
        h.setDoOutput(true);
        h.setRequestProperty("Content-Type", "multipart/form-data; boundary=" + boundary);
        try (OutputStream o = h.getOutputStream()) {
            String head = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"file\"; filename=\""
                    + filename.replace("\"", "") + "\"\r\nContent-Type: " + mime + "\r\n\r\n";
            o.write(head.getBytes(StandardCharsets.UTF_8));
            o.write(data);
            o.write(("\r\n--" + boundary + "--\r\n").getBytes(StandardCharsets.UTF_8));
        }
        return read(h);
    }
}
