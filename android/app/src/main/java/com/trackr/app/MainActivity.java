package com.trackr.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.util.Base64;
import android.util.Log;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * The dashboard is a web page bundled in the app (assets/web, copied from backend/static), served from a
 * private origin. Its API calls go through the JS bridge to LocalApi on the phone: there is no server.
 * The phone adds what a browser can't: SMS, the overlay, location, sharing.
 */
public class MainActivity extends Activity {
    static final String ORIGIN = "https://trackr.local";
    private static final int PICK_FILE = 7, ASK_MIC = 8;
    private final ExecutorService apiPool = Executors.newFixedThreadPool(3);
    private WebView web;
    private ValueCallback<Uri[]> fileCallback;
    private PermissionRequest micRequest;   // the page is waiting for Android's microphone prompt
    private LocalApi api;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        api = new LocalApi(this);
        if (!Prefs.onboarded(this)) {
            startActivity(new Intent(this, PermissionsActivity.class));
        }
        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#F6F4EE"));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setMediaPlaybackRequiresUserGesture(false);   // a spoken question gets a spoken answer
        web.addJavascriptInterface(new Bridge(), "TrackRAndroid");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public WebResourceResponse shouldInterceptRequest(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (!"trackr.local".equals(u.getHost())) return null;   // Leaflet and map tiles load normally
                return asset(u.getPath());
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if ("trackr.local".equals(u.getHost())) return false;
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, u));   // links like wa.me or OSM credits
                } catch (Exception ignored) {
                    // no app for it
                }
                return true;
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
            /** The microphone, for TrackR's own page only, and only after the user taps a mic button. */
            @Override
            public void onPermissionRequest(PermissionRequest r) {
                boolean mic = r.getResources().length == 1 && PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(r.getResources()[0]);
                if (!mic || !"trackr.local".equals(r.getOrigin().getHost())) {
                    r.deny();
                } else if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
                    r.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
                } else {
                    if (micRequest != null) micRequest.deny();
                    micRequest = r;
                    requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, ASK_MIC);
                }
            }

            @Override
            public void onPermissionRequestCanceled(PermissionRequest r) {
                if (r == micRequest) micRequest = null;
            }

            @Override
            public boolean onShowFileChooser(WebView v, ValueCallback<Uri[]> cb, FileChooserParams params) {
                fileCallback = cb;
                try {
                    startActivityForResult(params.createIntent(), PICK_FILE);
                } catch (Exception e) {
                    fileCallback = null;
                    return false;
                }
                return true;
            }
        });
        setContentView(web);
        load(getIntent());
    }

    /** Serves the bundled page: / and /index.html, and /static/* from assets/web. */
    private WebResourceResponse asset(String path) {
        String name;
        if (path == null || path.equals("/") || path.equals("/index.html")) name = "index.html";
        else if (path.startsWith("/static/") && !path.contains("..")) name = path.substring("/static/".length());
        else return new WebResourceResponse("text/plain", "utf-8", 404, "Not found", null, null);
        String mime = name.endsWith(".js") ? "application/javascript" : name.endsWith(".css") ? "text/css" : "text/html";
        try {
            InputStream in = getAssets().open("web/" + name);
            return new WebResourceResponse(mime, "utf-8", in);
        } catch (IOException e) {
            return new WebResourceResponse("text/plain", "utf-8", 404, "Not found", null, null);
        }
    }

    private void load(Intent i) {
        String extra = i != null ? i.getStringExtra("hash") : null;
        web.loadUrl(ORIGIN + "/index.html#token=phone" + (extra != null ? "&" + extra : ""));
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        if (intent.getStringExtra("hash") != null) load(intent);
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (Prefs.onboarded(this)) {
            AppMonitorService.start(this);
            if (!Prefs.imported(this) && PermissionsActivity.smsAllowed(this)) Sync.importHistory(this);
            Sync.refreshPack(this);
        }
        // Back from the permissions screen or Android settings: let the page redraw its setup checklist.
        if (web != null) web.evaluateJavascript("window.__trackrResume && window.__trackrResume()", null);
    }

    @Override
    public void onRequestPermissionsResult(int req, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(req, permissions, results);
        if (req != ASK_MIC || micRequest == null) return;
        PermissionRequest r = micRequest;
        micRequest = null;
        if (results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) {
            r.grant(new String[]{PermissionRequest.RESOURCE_AUDIO_CAPTURE});
        } else {
            r.deny();
        }
    }

    @Override
    protected void onActivityResult(int req, int res, Intent data) {
        if (req == PICK_FILE && fileCallback != null) {
            fileCallback.onReceiveValue(WebChromeClient.FileChooserParams.parseResult(res, data));
            fileCallback = null;
            return;
        }
        super.onActivityResult(req, res, data);
    }

    @Override
    public void onBackPressed() {
        if (web.canGoBack()) web.goBack();
        else super.onBackPressed();
    }

    @Override
    protected void onDestroy() {
        apiPool.shutdown();
        super.onDestroy();
    }

    private File shareFile(String name, byte[] data) throws IOException {
        File dir = new File(getCacheDir(), "share");
        if (!dir.exists() && !dir.mkdirs()) throw new IOException("no cache dir");
        File f = new File(dir, name);
        try (FileOutputStream o = new FileOutputStream(f)) {
            o.write(data);
        }
        return f;
    }

    /** Methods the web page can call. Only harmless, user-initiated actions. */
    class Bridge {
        /** The page's API call; the answer comes back through window.__trackrReply(id, status, body). */
        @JavascriptInterface
        public void api(String id, String method, String path, String body) {
            apiPool.execute(() -> {
                LocalApi.Response r = api.handle(method, path, body);
                String js = "window.__trackrReply(" + JSONObject.quote(id) + "," + r.status + "," + JSONObject.quote(r.body) + ")";
                web.post(() -> web.evaluateJavascript(js, null));
            });
        }

        @JavascriptInterface
        public boolean isDebug() {
            return BuildConfig.DEBUG;
        }

        /** Which switches are on, for the setup checklist. Booleans only. */
        @JavascriptInterface
        public String permissions() {
            boolean notif = android.os.Build.VERSION.SDK_INT < 33 || checkSelfPermission(
                    android.Manifest.permission.POST_NOTIFICATIONS) == android.content.pm.PackageManager.PERMISSION_GRANTED;
            try {
                return new JSONObject()
                        .put("sms", PermissionsActivity.smsAllowed(MainActivity.this))
                        .put("usage", AppMonitorService.usageAllowed(MainActivity.this))
                        .put("overlay", android.provider.Settings.canDrawOverlays(MainActivity.this))
                        .put("notifications", notif)
                        .put("location", Locations.allowed(MainActivity.this)).toString();
            } catch (org.json.JSONException e) {
                return "{}";
            }
        }

        @JavascriptInterface
        public void openPermissions() {
            startActivity(new Intent(MainActivity.this, PermissionsActivity.class));
        }

        @JavascriptInterface
        public void openTestSms() {
            if (!BuildConfig.DEBUG) return;
            try {
                startActivity(new Intent().setClassName(MainActivity.this, "com.trackr.app.TestSmsActivity"));
            } catch (Exception e) {
                Log.w(Sync.TAG, "test screen missing");
            }
        }

        /** After a language or nudge setting change: new lines in the new language. */
        @JavascriptInterface
        public void refreshPack() {
            Sync.rewriteLines(MainActivity.this);
        }

        @JavascriptInterface
        public void notifyAlert(int level) {
            if (!Prefs.demoMode(MainActivity.this)) Notifier.targetAlert(MainActivity.this, level);
        }

        @JavascriptInterface
        public void openSampleBill() {
            try {
                shareFile("sample_bill.pdf", SampleBill.build(System.currentTimeMillis() - Money.DAY));
                Intent i = new Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("content://com.trackr.app.share/sample_bill.pdf"),
                        "application/pdf").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(i, "Open the sample bill"));
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this, "No app to open PDFs", Toast.LENGTH_SHORT).show());
            }
        }

        @JavascriptInterface
        public void shareText(String text) {
            Intent i = new Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text);
            Intent wa = new Intent(i).setPackage("com.whatsapp");
            try {
                startActivity(wa);
            } catch (Exception e) {
                startActivity(Intent.createChooser(i, "Share split"));
            }
        }

        @JavascriptInterface
        public void shareImage(String base64Png) {
            try {
                shareFile("trackr-report.png", Base64.decode(base64Png, Base64.DEFAULT));
                Uri uri = Uri.parse("content://com.trackr.app.share/trackr-report.png");
                Intent i = new Intent(Intent.ACTION_SEND).setType("image/png").putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivity(Intent.createChooser(i, "Share report"));
            } catch (Exception e) {
                runOnUiThread(() -> Toast.makeText(MainActivity.this, "Couldn't share the image", Toast.LENGTH_SHORT).show());
            }
        }

        @JavascriptInterface
        public void dataDeleted() {
            runOnUiThread(() -> {
                Toast.makeText(MainActivity.this, "Your TrackR data was deleted from this phone", Toast.LENGTH_LONG).show();
                load(null);
            });
        }
    }
}
