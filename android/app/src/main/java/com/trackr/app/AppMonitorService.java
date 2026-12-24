package com.trackr.app;

import android.app.AppOpsManager;
import android.app.Service;
import android.app.usage.UsageEvents;
import android.app.usage.UsageStatsManager;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.pm.ServiceInfo;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.PowerManager;
import android.os.Process;
import android.provider.Settings;
import android.util.Log;

import java.text.SimpleDateFormat;
import java.util.Calendar;
import java.util.Date;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * From PaymentZeroFin's UPIAppMonitorService: a foreground service that watches UsageStats.
 * Changes: Zomato, Swiggy and Blinkit are monitored; it checks every 1 second (was 5) and only while
 * the screen is on; the nudge comes from the cached pack so the overlay shows within 2 seconds.
 */
public class AppMonitorService extends Service {
    static final String[] FOOD_APPS = {"com.application.zomato", "in.swiggy.android", "com.grofers.customerapp"};
    private static final long TICK_MS = 1000;
    private static final long COOLDOWN_MS = 3 * 60 * 1000;   // don't re-nudge the same app within 3 minutes
    private static final long PACK_REFRESH_MS = 30 * 60 * 1000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Map<String, Long> lastShown = new HashMap<>();
    private String foreground = "";
    private long lastQuery = 0, lastPack = 0, lastMinuteCheck = 0;
    private boolean running = false;

    public static void start(Context c) {
        Intent i = new Intent(c, AppMonitorService.class);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) c.startForegroundService(i);
            else c.startService(i);
        } catch (Exception e) {
            Log.w(Sync.TAG, "monitor not started: " + e.getClass().getSimpleName());
        }
    }

    public static boolean usageAllowed(Context c) {
        AppOpsManager ops = (AppOpsManager) c.getSystemService(Context.APP_OPS_SERVICE);
        int mode = ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.getPackageName());
        return mode == AppOpsManager.MODE_ALLOWED;
    }

    private final BroadcastReceiver screen = new BroadcastReceiver() {
        @Override
        public void onReceive(Context context, Intent intent) {
            if (Intent.ACTION_SCREEN_ON.equals(intent.getAction())) resume();
            else pause();
        }
    };

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!running) return;
            try {
                check();
            } catch (Exception e) {
                Log.w(Sync.TAG, "monitor tick: " + e.getClass().getSimpleName());
            }
            handler.postDelayed(this, TICK_MS);
        }
    };

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        int type = 0;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            type = ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC;
            // With location allowed, payment SMS that arrive while TrackR is in the background can be placed.
            if (Locations.allowed(this)) type |= ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION;
            startForeground(1, Notifier.monitor(this), type);
        } else {
            startForeground(1, Notifier.monitor(this));
        }
        if (!running) {
            IntentFilter f = new IntentFilter(Intent.ACTION_SCREEN_ON);
            f.addAction(Intent.ACTION_SCREEN_OFF);
            registerReceiver(screen, f);
            PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
            if (pm == null || pm.isInteractive()) resume();
        }
        return START_STICKY;
    }

    private void resume() {
        if (running) return;
        running = true;
        lastQuery = System.currentTimeMillis() - 2000;
        handler.post(tick);
    }

    private void pause() {
        running = false;
        handler.removeCallbacks(tick);
    }

    private void check() {
        long now = System.currentTimeMillis();
        if (now - lastPack > PACK_REFRESH_MS) {
            lastPack = now;
            Sync.refreshPack(this);
            Sync.flush(this);
        }
        if (now - lastMinuteCheck > 60_000) {
            lastMinuteCheck = now;
            maybeDailyReminder();
        }
        if (!usageAllowed(this)) return;
        UsageStatsManager usm = (UsageStatsManager) getSystemService(USAGE_STATS_SERVICE);
        UsageEvents events = usm.queryEvents(lastQuery - 500, now);
        lastQuery = now;
        UsageEvents.Event e = new UsageEvents.Event();
        String latest = null;
        while (events.hasNextEvent()) {
            events.getNextEvent(e);
            if (e.getEventType() == UsageEvents.Event.MOVE_TO_FOREGROUND) latest = e.getPackageName();
        }
        if (latest == null || latest.equals(foreground)) return;
        foreground = latest;
        if (NudgeEngine.appKind(latest) == null) return;
        Long last = lastShown.get(latest);
        if (last != null && now - last < COOLDOWN_MS) return;
        if (!Settings.canDrawOverlays(this)) return;
        lastShown.put(latest, now);
        NudgeOverlay.show(this, latest);
    }

    /** One reminder a day, 20 minutes before the usual order time, if switched on. */
    private void maybeDailyReminder() {
        String raw = Prefs.pack(this);
        if (raw == null) return;
        try {
            org.json.JSONObject o = new org.json.JSONObject(raw);
            if (!o.optBoolean("notify_on", true) || !o.optBoolean("nudges_on", true)) return;
            org.json.JSONObject f = o.getJSONObject("facts");
            if (f.isNull("usual_minute")) return;
            int target = f.getInt("usual_minute") - 20;
            Calendar c = Calendar.getInstance();
            int nowMin = c.get(Calendar.HOUR_OF_DAY) * 60 + c.get(Calendar.MINUTE);
            String today = new SimpleDateFormat("yyyy-MM-dd", Locale.US).format(new Date());
            if (nowMin < target || nowMin > target + 10 || today.equals(Prefs.lastReminderDay(this))) return;
            Prefs.setLastReminderDay(this, today);
            NudgeEngine.Nudge n = NudgeEngine.choose(Sync.pack(this), "food",
                    c.get(Calendar.HOUR_OF_DAY), c.get(Calendar.MINUTE), Prefs.recentLines(this));
            Notifier.dailyReminder(this, n.line);
            Prefs.markShown(this, NudgeEngine.norm(n.line));
            Sync.logEvent(this, n.line, n.moment, "reminder", "shown");
        } catch (Exception ignored) {
            // no reminder today
        }
    }

    @Override
    public void onDestroy() {
        pause();
        try {
            unregisterReceiver(screen);
        } catch (IllegalArgumentException ignored) {
            // not registered
        }
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }
}
