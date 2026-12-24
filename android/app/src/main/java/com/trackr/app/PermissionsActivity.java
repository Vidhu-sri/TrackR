package com.trackr.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.PowerManager;
import android.provider.Settings;
import android.util.TypedValue;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/**
 * Explains each permission before asking. From PaymentZeroFin's MainActivity/SettingsActivity checks
 * (overlay, usage access, SMS, battery), plus notifications and optional location.
 * TrackR still works if location (or anything optional) is refused.
 */
public class PermissionsActivity extends Activity {
    private LinearLayout list;

    static boolean smsAllowed(Context c) {
        return c.checkSelfPermission(Manifest.permission.READ_SMS) == PackageManager.PERMISSION_GRANTED
                && c.checkSelfPermission(Manifest.permission.RECEIVE_SMS) == PackageManager.PERMISSION_GRANTED;
    }

    private int dp(float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        ScrollView scroll = new ScrollView(this);
        list = new LinearLayout(this);
        list.setOrientation(LinearLayout.VERTICAL);
        list.setPadding(dp(20), dp(28), dp(20), dp(28));
        scroll.addView(list);
        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        render();
    }

    private void render() {
        list.removeAllViews();
        TextView h = text("Before TrackR can speak up", 26, true, "#15201C");
        list.addView(h);
        list.addView(text("Each switch is explained. Turn on what you're happy with; the optional ones can stay off.",
                16, false, "#4A5651"));

        item("Read payment SMS", "Lets TrackR log your UPI payments from bank SMS. Only the amount, merchant, time and "
                + "reference number leave your phone, never the SMS text. OTPs, credits and failed payments are skipped.",
                smsAllowed(this), false, () -> requestPermissions(new String[]{Manifest.permission.READ_SMS,
                        Manifest.permission.RECEIVE_SMS}, 1));

        item("Usage access", "Lets TrackR notice when Zomato, Swiggy or Blinkit opens (checked once a second while the "
                + "screen is on). TrackR can't see what you do inside any app.",
                AppMonitorService.usageAllowed(this), false,
                () -> startActivity(new Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)));

        item("Display over other apps", "Shows the short nudge on top of the food app, with Continue and Not today.",
                Settings.canDrawOverlays(this), false, () -> startActivity(new Intent(
                        Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:" + getPackageName()))));

        boolean notif = Build.VERSION.SDK_INT < 33
                || checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
        item("Notifications", "One reminder a day before you usually order (you can switch it off), and an alert at "
                + "80% and 100% of your target.", notif, false, () -> {
                    if (Build.VERSION.SDK_INT >= 33) requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 2);
                });

        item("Location (optional)", "Saves where you paid in person, for your spend map. Online payments are never "
                + "placed. Skip this and everything else still works.", Locations.allowed(this), true,
                () -> requestPermissions(new String[]{Manifest.permission.ACCESS_COARSE_LOCATION,
                        Manifest.permission.ACCESS_FINE_LOCATION}, 3));

        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        item("Battery: don't restrict (optional)", "Keeps the nudge working after the phone has been idle for a while.",
                pm != null && pm.isIgnoringBatteryOptimizations(getPackageName()), true, this::askBattery);

        Button done = new Button(this);
        done.setText(smsAllowed(this) ? "Open TrackR" : "Continue without SMS");
        done.setAllCaps(false);
        done.setTextSize(18);
        done.setTypeface(Typeface.DEFAULT_BOLD);
        done.setTextColor(Color.WHITE);
        GradientDrawable g = new GradientDrawable();
        g.setColor(Color.parseColor("#1E6B52"));
        g.setCornerRadius(dp(12));
        done.setBackground(g);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, dp(56));
        lp.topMargin = dp(20);
        list.addView(done, lp);
        done.setOnClickListener(v -> {
            Prefs.setOnboarded(this);
            AppMonitorService.start(this);
            if (smsAllowed(this) && !Prefs.imported(this)) Sync.importHistory(this);
            finish();
        });
    }

    @SuppressLint("BatteryLife")
    private void askBattery() {
        startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                Uri.parse("package:" + getPackageName())));
    }

    private void item(String title, String why, boolean granted, boolean optional, Runnable ask) {
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.WHITE);
        bg.setCornerRadius(dp(16));
        bg.setStroke(dp(1), Color.parseColor("#DAD6CC"));
        card.setBackground(bg);
        card.addView(text(title, 18, true, "#15201C"));
        card.addView(text(why, 15, false, "#4A5651"));
        if (granted) {
            card.addView(text("✓ On", 16, true, "#1E6B52"));
        } else {
            Button b = new Button(this);
            b.setText(optional ? "Turn on (optional)" : "Turn on");
            b.setAllCaps(false);
            b.setOnClickListener(v -> ask.run());
            card.addView(b);
        }
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
        lp.topMargin = dp(12);
        list.addView(card, lp);
    }

    private TextView text(String s, int size, boolean bold, String color) {
        TextView t = new TextView(this);
        t.setText(s);
        t.setTextSize(size);
        t.setTextColor(Color.parseColor(color));
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(0, dp(4), 0, dp(4));
        return t;
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        render();
    }
}
