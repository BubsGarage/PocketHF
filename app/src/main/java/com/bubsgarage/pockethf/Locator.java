package com.bubsgarage.pockethf;

import android.content.Context;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Looper;

import com.bubsgarage.pockethf.core.Grid;

/**
 * Keeps "my grid" filled in from the phone's location while the app is on screen.
 * Takes the newest last-known fix right away, then GPS (and network, when there is one)
 * every few minutes. Only the 6-character grid square leaves this class, apart from lastKnown(),
 * which "find parks near me" uses on the phone to sort POTA's park list (nothing is sent anywhere).
 */
final class Locator {

    interface Listener {
        void onGrid(String grid6);
    }

    private static final long EVERY_MS = 5 * 60_000L;
    private static final float MIN_METERS = 200f;

    private final Context ctx;
    private final Listener listener;
    private LocationListener ll;

    Locator(Context ctx, Listener listener) {
        this.ctx = ctx.getApplicationContext();
        this.listener = listener;
    }

    boolean running() {
        return ll != null;
    }

    /** Starts listening. Returns false if location permission is missing. */
    boolean start() {
        if (ll != null) return true;
        if (!Clock.locationPermitted(ctx)) return false;
        LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        if (lm == null) return false;
        try {
            Location best = null;
            for (String p : new String[]{LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER,
                    LocationManager.PASSIVE_PROVIDER}) {
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            }
            if (best != null) report(best);
            ll = new LocationListener() {
                @Override
                public void onLocationChanged(Location loc) {
                    report(loc);
                }

                @Override
                public void onStatusChanged(String p, int s, Bundle b) {
                }

                @Override
                public void onProviderEnabled(String p) {
                }

                @Override
                public void onProviderDisabled(String p) {
                }
            };
            if (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, EVERY_MS, MIN_METERS, ll, Looper.getMainLooper());
            }
            if (lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) {
                lm.requestLocationUpdates(LocationManager.NETWORK_PROVIDER, EVERY_MS, MIN_METERS, ll, Looper.getMainLooper());
            }
            return true;
        } catch (SecurityException e) {
            ll = null;
            return false;
        }
    }

    void stop() {
        if (ll == null) return;
        LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        if (lm != null) lm.removeUpdates(ll);
        ll = null;
    }

    /** Whether any location provider is switched on in Android settings. */
    boolean locationOn() {
        LocationManager lm = (LocationManager) ctx.getSystemService(Context.LOCATION_SERVICE);
        return lm != null && (lm.isProviderEnabled(LocationManager.GPS_PROVIDER)
                || lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER));
    }

    /** Newest location the phone already has (GPS or network), or null. For "find parks near me". */
    static Location lastKnown(android.content.Context c) {
        try {
            LocationManager lm = (LocationManager) c.getSystemService(android.content.Context.LOCATION_SERVICE);
            Location best = null;
            for (String p : lm.getProviders(true)) {
                Location l = lm.getLastKnownLocation(p);
                if (l != null && (best == null || l.getTime() > best.getTime())) best = l;
            }
            return best;
        } catch (SecurityException e) {
            return null;
        }
    }

    private void report(Location loc) {
        // ignore coarse fixes worse than about a grid subsquare (5 km)
        if (loc.hasAccuracy() && loc.getAccuracy() > 5000) return;
        listener.onGrid(Grid.fromLatLon(loc.getLatitude(), loc.getLongitude()));
    }
}
