package com.trackr.app;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationManager;

/**
 * Where a payment happened, only if the user allowed location. Uses the last known fix (no extra
 * battery, no Play Services). If location is refused, payments are simply stored without a place.
 */
public final class Locations {
    private static final long FRESH_MS = 15 * 60 * 1000;

    private Locations() {}

    public static boolean allowed(Context c) {
        return c.checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                || c.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    /** {lat, lon} of a fix from the last 15 minutes, or null. */
    public static double[] recent(Context c) {
        if (!allowed(c)) return null;
        LocationManager lm = (LocationManager) c.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return null;
        Location best = null;
        try {
            for (String provider : lm.getProviders(true)) {
                Location l = lm.getLastKnownLocation(provider);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            }
        } catch (SecurityException e) {
            return null;
        }
        if (best == null || System.currentTimeMillis() - best.getTime() > FRESH_MS) return null;
        return new double[]{best.getLatitude(), best.getLongitude()};
    }
}
