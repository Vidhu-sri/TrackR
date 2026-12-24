package com.trackr.app;

import android.app.Application;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.os.Build;

public class TrackRApp extends Application {
    public static final String CH_MONITOR = "monitor";
    public static final String CH_NUDGE = "nudge";
    public static final String CH_ALERT = "alert";

    @Override
    public void onCreate() {
        super.onCreate();
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            NotificationManager nm = getSystemService(NotificationManager.class);
            nm.createNotificationChannel(new NotificationChannel(CH_MONITOR, "TrackR is watching for food apps",
                    NotificationManager.IMPORTANCE_MIN));
            nm.createNotificationChannel(new NotificationChannel(CH_NUDGE, "Daily reminder",
                    NotificationManager.IMPORTANCE_DEFAULT));
            nm.createNotificationChannel(new NotificationChannel(CH_ALERT, "Target alerts",
                    NotificationManager.IMPORTANCE_DEFAULT));
        }
    }
}
