package com.trackr.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.util.Base64;
import android.util.Log;
import android.webkit.JavascriptInterface;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Toast;

import java.io.File;
import java.io.FileOutputStream;

/**
 * The dashboard is the backend's mobile web page in a WebView. The phone adds what a browser can't:
 * SMS, the overlay, location, sharing. A JS bridge (window.TrackRAndroid) connects the two.
 */
public class MainActivity extends Activity {
    private static final int PICK_FILE = 7;
    private WebView web;
    private ValueCallback<Uri[]> fileCallback;

    @SuppressLint("SetJavaScriptEnabled")
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (!Prefs.onboarded(this)) {
            startActivity(new Intent(this, PermissionsActivity.class));
        }
        web = new WebView(this);
        web.setBackgroundColor(Color.parseColor("#F6F4EE"));
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);
        web.addJavascriptInterface(new Bridge(), "TrackRAndroid");
        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                Uri u = r.getUrl();
                if (u.toString().startsWith(Api.base())) return false;
                startActivity(new Intent(Intent.ACTION_VIEW, u)); // links like wa.me or OSM credits
                return true;
            }

            @Override
            public void onReceivedError(WebView v, WebResourceRequest r, WebResourceError e) {
                if (r.isForMainFrame()) {
                    v.loadData("<body style='font:18px sans-serif;padding:24px;background:#F6F4EE;color:#15201C'>"
                            + "<h2>Can't reach the TrackR server</h2><p>For the local backend, connect the phone by "
                            + "USB and run <b>adb reverse tcp:8000 tcp:8000</b>, then reopen TrackR.</p>"
                            + "<p>Nudges still work offline from the saved lines.</p></body>", "text/html", "utf-8");
                }
            }
        });
        web.setWebChromeClient(new WebChromeClient() {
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

    private void load(Intent i) {
        String extra = i != null ? i.getStringExtra("hash") : null;
        web.loadUrl(Api.base() + "/#token=" + Prefs.token(this) + (extra != null ? "&" + extra : ""));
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
            Sync.flush(this);
            Sync.refreshPack(this);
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

    /** Methods the web page can call. Only harmless, user-initiated actions. */
    class Bridge {
        @JavascriptInterface
        public boolean isDebug() {
            return BuildConfig.DEBUG;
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

        @JavascriptInterface
        public void refreshPack() {
            Sync.refreshPack(MainActivity.this);
        }

        @JavascriptInterface
        public void notifyAlert(int level) {
            Notifier.targetAlert(MainActivity.this, level);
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
                File dir = new File(getCacheDir(), "share");
                if (!dir.exists() && !dir.mkdirs()) return;
                File f = new File(dir, "trackr-report.png");
                try (FileOutputStream o = new FileOutputStream(f)) {
                    o.write(Base64.decode(base64Png, Base64.DEFAULT));
                }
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
            // Server data is gone; start over with a fresh token.
            Prefs.resetToken(MainActivity.this);
            runOnUiThread(() -> {
                Toast.makeText(MainActivity.this, "Your TrackR data was deleted", Toast.LENGTH_LONG).show();
                Prefs.setOnboarded(MainActivity.this);
                load(null);
            });
        }
    }
}
