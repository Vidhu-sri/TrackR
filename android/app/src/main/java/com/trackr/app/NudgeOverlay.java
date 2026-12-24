package com.trackr.app;

import android.content.Context;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.PixelFormat;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Build;
import android.util.Log;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.util.Calendar;

/**
 * The nudge card drawn over the food or UPI app. From PaymentZeroFin's OverlayViewService (WindowManager,
 * TYPE_APPLICATION_OVERLAY), rebuilt as a card with the line, spent this week, what's left, and
 * "Continue" / "Not today" buttons. Everything comes from the cached pack: no network wait.
 */
public final class NudgeOverlay {
    private static View current;

    private NudgeOverlay() {}

    private static int dp(Context c, float v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, c.getResources().getDisplayMetrics());
    }

    private static GradientDrawable round(int color, float radius, Context c) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(color);
        g.setCornerRadius(dp(c, radius));
        return g;
    }

    public static void show(Context ctx, String pkg) {
        Context c = ctx.getApplicationContext();
        NudgeEngine.Pack pack = Sync.pack(c);
        if (!pack.nudgesOn) return; // switched off in settings
        Calendar now = Calendar.getInstance();
        String kind = NudgeEngine.appKind(pkg);
        NudgeEngine.Nudge n = NudgeEngine.choose(pack, kind, now.get(Calendar.HOUR_OF_DAY), now.get(Calendar.MINUTE),
                Prefs.recentLines(c));
        dismiss(c);

        int ink = Color.parseColor("#15201C"), muted = Color.parseColor("#4A5651"), accent = Color.parseColor("#1E6B52");
        LinearLayout card = new LinearLayout(c);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(c, 22), dp(c, 18), dp(c, 22), dp(c, 18));
        card.setBackground(round(Color.WHITE, 22, c));
        card.setElevation(dp(c, 12));

        View stripe = new View(c);
        stripe.setBackground(round("strong".equals(n.strength) ? Color.parseColor("#C77700") : accent, 3, c));
        card.addView(stripe, new LinearLayout.LayoutParams(dp(c, 48), dp(c, 6)));

        TextView app = new TextView(c);
        app.setText(("Opening " + NudgeEngine.appName(pkg)).toUpperCase());
        app.setTextColor(muted);
        app.setTextSize(12);
        app.setTypeface(Typeface.DEFAULT_BOLD);
        app.setPadding(0, dp(c, 10), 0, 0);
        card.addView(app);

        TextView line = new TextView(c);
        line.setText(n.line);
        line.setTextColor(ink);
        line.setTextSize(23);
        line.setTypeface(Typeface.DEFAULT_BOLD);
        line.setLineSpacing(0, 1.1f);
        line.setPadding(0, dp(c, 8), 0, dp(c, 12));
        card.addView(line);

        LinearLayout stats = new LinearLayout(c);
        stats.setOrientation(LinearLayout.HORIZONTAL);
        boolean pay = "pay".equals(kind);   // UPI apps: the whole monthly budget
        stats.addView(stat(c, "Spent this week", pay ? pack.paySpentWeek : pack.spentWeek), new LinearLayout.LayoutParams(0, -2, 1));
        View gap = new View(c);
        stats.addView(gap, new LinearLayout.LayoutParams(dp(c, 10), 1));
        String left = pay ? pack.payLeftTillSunday : pack.leftTillSunday;
        stats.addView(stat(c, "Left till Sunday", left == null ? "—" : left),
                new LinearLayout.LayoutParams(0, -2, 1));
        card.addView(stats);

        LinearLayout buttons = new LinearLayout(c);
        buttons.setOrientation(LinearLayout.HORIZONTAL);
        buttons.setPadding(0, dp(c, 14), 0, 0);
        Button cont = button(c, "Continue", false);
        Button no = button(c, "Not today", true);
        buttons.addView(cont, new LinearLayout.LayoutParams(0, dp(c, 52), 1));
        View gap2 = new View(c);
        buttons.addView(gap2, new LinearLayout.LayoutParams(dp(c, 10), 1));
        buttons.addView(no, new LinearLayout.LayoutParams(0, dp(c, 52), 1));
        card.addView(buttons);

        String appName = NudgeEngine.appName(pkg).toLowerCase();
        cont.setOnClickListener(v -> {
            Sync.logEvent(c, n.line, n.moment, appName, "continue");
            dismiss(c);
        });
        no.setOnClickListener(v -> {
            Sync.logEvent(c, n.line, n.moment, appName, "not_today");
            dismiss(c);
            Intent home = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(home);
        });

        LinearLayout root = new LinearLayout(c);
        root.setGravity(Gravity.BOTTOM);
        root.setPadding(dp(c, 12), 0, dp(c, 12), dp(c, 24));
        root.addView(card, new LinearLayout.LayoutParams(-1, -2));

        int type = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY : WindowManager.LayoutParams.TYPE_PHONE;
        WindowManager.LayoutParams lp = new WindowManager.LayoutParams(
                WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT, type,
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE | WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                PixelFormat.TRANSLUCENT);
        lp.gravity = Gravity.BOTTOM;
        try {
            ((WindowManager) c.getSystemService(Context.WINDOW_SERVICE)).addView(root, lp);
            current = root;
            Prefs.markShown(c, NudgeEngine.norm(n.line));
            Sync.logEvent(c, n.line, n.moment, appName, "shown");
            Log.i(Sync.TAG, "nudge shown (" + n.source + ", " + n.moment + ")");
        } catch (Exception e) {
            Log.w(Sync.TAG, "overlay failed: " + e.getClass().getSimpleName());
        }
    }

    private static View stat(Context c, String k, String v) {
        LinearLayout box = new LinearLayout(c);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setPadding(dp(c, 12), dp(c, 10), dp(c, 12), dp(c, 10));
        box.setBackground(round(Color.parseColor("#F6F4EE"), 12, c));
        TextView a = new TextView(c);
        a.setText(k);
        a.setTextSize(12);
        a.setTextColor(Color.parseColor("#4A5651"));
        TextView b = new TextView(c);
        b.setText(v);
        b.setTextSize(20);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(Color.parseColor("#15201C"));
        box.addView(a);
        box.addView(b);
        return box;
    }

    private static Button button(Context c, String text, boolean primary) {
        Button b = new Button(c);
        b.setText(text);
        b.setAllCaps(false);
        b.setTextSize(16);
        b.setTypeface(Typeface.DEFAULT_BOLD);
        b.setTextColor(primary ? Color.WHITE : Color.parseColor("#15201C"));
        GradientDrawable g = round(primary ? Color.parseColor("#1E6B52") : Color.WHITE, 12, c);
        if (!primary) g.setStroke(dp(c, 1), Color.parseColor("#DAD6CC"));
        b.setBackground(g);
        return b;
    }

    public static void dismiss(Context c) {
        if (current != null) {
            try {
                ((WindowManager) c.getSystemService(Context.WINDOW_SERVICE)).removeView(current);
            } catch (Exception ignored) {
                // already gone
            }
            current = null;
        }
    }
}
