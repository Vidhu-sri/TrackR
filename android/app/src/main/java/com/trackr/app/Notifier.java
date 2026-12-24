package com.trackr.app;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.pm.PackageManager;
import android.os.Build;

public final class Notifier {
    private Notifier() {}

    private static boolean can(Context c) {
        return Build.VERSION.SDK_INT < 33
                || c.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED;
    }

    private static Notification.Builder builder(Context c, String channel) {
        Notification.Builder b = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(c, channel) : new Notification.Builder(c);
        PendingIntent open = PendingIntent.getActivity(c, 0, Sync.openDashboard(c, null),
                PendingIntent.FLAG_IMMUTABLE | PendingIntent.FLAG_UPDATE_CURRENT);
        return b.setSmallIcon(R.drawable.ic_stat).setContentIntent(open).setAutoCancel(true);
    }

    /** Once at 80% and once at 100% of the monthly target (the alerts table decides "once"). */
    public static void targetAlert(Context c, int level) {
        if (!can(c)) return;
        String text = level >= 100 ? "You've crossed this month's target. TrackR will nudge a little harder."
                : "You've used 80% of this month's target. Open TrackR for your safe daily amount.";
        c.getSystemService(NotificationManager.class).notify(200 + level,
                builder(c, TrackRApp.CH_ALERT).setContentTitle("TrackR").setContentText(text)
                        .setStyle(new Notification.BigTextStyle().bigText(text)).build());
    }

    /** At most one a day, 20 minutes before the usual order time. */
    public static void dailyReminder(Context c, String line) {
        if (!can(c)) return;
        c.getSystemService(NotificationManager.class).notify(300,
                builder(c, TrackRApp.CH_NUDGE).setContentTitle("Before you order…").setContentText(line)
                        .setStyle(new Notification.BigTextStyle().bigText(line)).build());
    }

    static Notification monitor(Context c) {
        return builder(c, TrackRApp.CH_MONITOR).setContentTitle("TrackR is on")
                .setContentText("Ready to nudge when you open a food, grocery or UPI app").setOngoing(true).build();
    }
}
