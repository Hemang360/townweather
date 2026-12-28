package com.example.townweather;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import java.util.List;
import java.util.function.Consumer;

/** One-shot device location. Main thread only. */
final class LocationFinder {

    static final String[] PERMISSIONS = {
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION};

    private static final long TIMEOUT_MS = 15_000;
    private static final long FRESH_NANOS = 10 * 1_000_000_000L;

    private final LocationManager manager;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private LocationListener listener;

    LocationFinder(Context context) {
        manager = (LocationManager) context.getSystemService(Context.LOCATION_SERVICE);
    }

    /** True for precise or approximate access. */
    static boolean isPermitted(Context context) {
        for (String permission : PERMISSIONS) {
            if (context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) return true;
        }
        return false;
    }

    @SuppressLint("MissingPermission") // callers check isPermitted()
    void find(Consumer<Location> found, Consumer<String> failed) {
        cancel();
        List<String> providers = manager.getProviders(true);
        providers.remove(LocationManager.PASSIVE_PROVIDER);
        if (providers.isEmpty()) {
            failed.accept("Location is off. Turn it on, or search a town.");
            return;
        }

        Location cached = newestKnown(providers);
        if (cached != null && SystemClock.elapsedRealtimeNanos() - cached.getElapsedRealtimeNanos() < FRESH_NANOS) {
            found.accept(cached);
            return;
        }

        // Not a lambda: before Android 11 the other three methods are abstract too
        listener = new LocationListener() {
            @Override public void onLocationChanged(Location location) {
                cancel();
                found.accept(location);
            }
            @Override public void onStatusChanged(String provider, int status, Bundle extras) { }
            @Override public void onProviderEnabled(String provider) { }
            @Override public void onProviderDisabled(String provider) { }
        };
        for (String provider : providers) {
            try {
                manager.requestLocationUpdates(provider, 0, 0, listener, Looper.getMainLooper());
            } catch (SecurityException ignored) {
                // before Android 12 the GPS provider refuses approximate-only access
            }
        }

        handler.postDelayed(() -> {
            cancel();
            if (cached != null) found.accept(cached);
            else failed.accept("Couldn't get your location. Try again or search a town.");
        }, TIMEOUT_MS);
    }

    void cancel() {
        handler.removeCallbacksAndMessages(null);
        if (listener != null) manager.removeUpdates(listener);
        listener = null;
    }

    @SuppressLint("MissingPermission")
    private Location newestKnown(List<String> providers) {
        Location newest = null;
        for (String provider : providers) {
            try {
                Location location = manager.getLastKnownLocation(provider);
                if (location != null && (newest == null
                        || location.getElapsedRealtimeNanos() > newest.getElapsedRealtimeNanos())) {
                    newest = location;
                }
            } catch (SecurityException ignored) {
                // same restriction as above
            }
        }
        return newest;
    }
}
