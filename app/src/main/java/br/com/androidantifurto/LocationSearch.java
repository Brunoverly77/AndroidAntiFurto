package br.com.androidantifurto;

import android.annotation.SuppressLint;
import android.location.Location;
import android.location.LocationManager;
import android.os.CancellationSignal;
import android.os.SystemClock;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

final class LocationSearch {
    private Location best;

    @SuppressLint("MissingPermission")
    static Location lastKnown(LocationManager manager) {
        if (!manager.isLocationEnabled()) return null;
        Location latest = null;
        for (String provider : List.of("fused", LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            if (!manager.isProviderEnabled(provider)) continue;
            try {
                Location candidate = manager.getLastKnownLocation(provider);
                if (usable(candidate, 120) && (latest == null || score(candidate) < score(latest))) {
                    latest = candidate;
                }
            } catch (IllegalArgumentException | SecurityException ignored) {
                // The other providers may still have a recent reading.
            }
        }
        return latest;
    }

    @SuppressLint("MissingPermission")
    static Location find(LocationManager manager) throws InterruptedException {
        if (!manager.isLocationEnabled()) return null;
        List<String> providers = new ArrayList<>();
        for (String provider : List.of("fused", LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)) {
            if (manager.isProviderEnabled(provider)) providers.add(provider);
        }
        if (providers.isEmpty()) return null;
        LocationSearch search = new LocationSearch();
        List<CancellationSignal> requests = new ArrayList<>();
        CountDownLatch done = new CountDownLatch(1);
        AtomicInteger remaining = new AtomicInteger(providers.size());
        try {
            for (String provider : providers) {
                CancellationSignal signal = new CancellationSignal();
                requests.add(signal);
                try {
                    search.consider(manager.getLastKnownLocation(provider));
                    manager.getCurrentLocation(provider, signal, Runnable::run, location -> {
                        boolean accurate = search.consider(location);
                        if (remaining.decrementAndGet() == 0 || accurate) done.countDown();
                    });
                } catch (IllegalArgumentException | SecurityException ignored) {
                    if (remaining.decrementAndGet() == 0) done.countDown();
                }
            }
            done.await(12, TimeUnit.SECONDS);
            return search.result();
        } finally {
            for (CancellationSignal request : requests) request.cancel();
        }
    }

    private synchronized boolean consider(Location candidate) {
        if (!usable(candidate, 30)) return false;
        if (best == null || score(candidate) < score(best)) best = candidate;
        return candidate.getAccuracy() <= 25 && ageSeconds(candidate) <= 5;
    }

    private static boolean usable(Location location, int maxAgeSeconds) {
        return location != null && location.hasAccuracy() && location.getAccuracy() > 0
                && location.getAccuracy() <= 1500 && ageSeconds(location) <= maxAgeSeconds;
    }

    private synchronized Location result() {
        return best != null && ageSeconds(best) <= 30 ? best : null;
    }

    private static double score(Location location) {
        return location.getAccuracy() + 2 * ageSeconds(location);
    }

    private static double ageSeconds(Location location) {
        return (SystemClock.elapsedRealtimeNanos() - location.getElapsedRealtimeNanos()) / 1_000_000_000.0;
    }
}
