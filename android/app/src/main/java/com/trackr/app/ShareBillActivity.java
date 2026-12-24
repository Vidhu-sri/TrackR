package com.trackr.app;

import android.app.Activity;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.provider.OpenableColumns;
import android.util.Log;
import android.widget.Toast;

import org.json.JSONObject;

import java.io.InputStream;

/** "Share → TrackR" from any app: a bill PDF, photo or screenshot goes to Sarvam Document AI with your key. */
public class ShareBillActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        Intent in = getIntent();
        Uri uri = in.getParcelableExtra(Intent.EXTRA_STREAM);
        if (!Intent.ACTION_SEND.equals(in.getAction()) || uri == null) {
            finish();
            return;
        }
        String mime = in.getType() != null ? in.getType() : getContentResolver().getType(uri);
        Toast.makeText(this, "Reading the bill…", Toast.LENGTH_SHORT).show();
        String name = displayName(uri);
        Sync.run(() -> {
            try (InputStream is = getContentResolver().openInputStream(uri)) {
                byte[] data = Sarvam.readAll(is);
                if (data.length > 20 * 1024 * 1024) throw new Exception("That file is over 20 MB");
                String type = LocalApi.billType(mime, name);
                JSONObject r = new LocalApi(this).newBill(Db.current(this), data, name, type);
                // The Bills tab follows the job; if it failed, it shows why and offers to type the bill in.
                startActivity(Sync.openDashboard(this, "bill=" + r.getLong("id")));
            } catch (Exception e) {
                Log.w(Sync.TAG, "bill share failed: " + e.getClass().getSimpleName());
                String msg = e.getMessage() != null ? e.getMessage() : "Couldn't read the bill";
                runOnUiThread(() -> Toast.makeText(this, msg, Toast.LENGTH_LONG).show());
            }
            runOnUiThread(this::finish);
        });
    }

    private String displayName(Uri uri) {
        try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (c != null && c.moveToFirst()) return c.getString(0);
        } catch (Exception ignored) {
            // fall through
        }
        return "bill";
    }
}
