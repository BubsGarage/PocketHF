package com.bubsgarage.pockethf;

import android.Manifest;
import android.content.Context;
import android.content.pm.PackageManager;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;

import com.bubsgarage.pockethf.core.Sntp;

/**
 * FT8 and FT4 need the clock right to within about a second. This keeps a correction (ms to add
 * to the phone's clock) from GPS, internet time, or the phone as-is, plus a manual nudge that
 * can be set from the decodes' average DT.
 */
final class Clock {
    static final String GPS = "gps", NTP = "internet", PHONE = "phone", WWV = "wwv";

    private static volatile long sourceOffset = 0;      // from GPS / NTP
    private static volatile long nudge = 0;             // manual / from decodes
    private static volatile String source = PHONE;
    private static volatile String state = "phone clock as-is";
    private static volatile long lastSync = 0;          // elapsedRealtime of the last good reading
    private static volatile String gridFromGps = "";
    private static volatile double lat = Double.NaN, lon = Double.NaN;

    private static LocationListener gpsListener;
    private static final Handler main = new Handler(Looper.getMainLooper());

    private Clock() {}

    static long offsetMs() {
        return sourceOffset + nudge;
    }

    static long nudgeMs() {
        return nudge;
    }

    static void setNudge(long ms) {
        nudge = ms;
    }

    static String source() {
        return source;
    }

    static String state() {
        return state;
    }

    /** state() in 16 characters or less, for the boot check list. */
    static String shortState() {
        String st = state;
        if (st.startsWith("GPS: phone is ")) return "GPS " + st.substring(14).replace(" off", "");
        if (st.startsWith("internet: phone is ")) return "NTP " + st.substring(19).replace(" off", "");
        if (st.startsWith("WWV: phone is ")) return "WWV " + st.substring(14).replace(" off", "");
        if (st.startsWith("WWV: listening")) return "listening WWV";
        if (st.startsWith("WWV: no")) return "no WWV heard";
        switch (st) {
            case "phone clock as-is": return "phone clock";
            case "needs location permission": return "needs location";
            case "GPS is off in Android settings": return "GPS is off";
            case "waiting for a GPS fix": return "waiting for GPS";
            case "GPS was turned off": return "GPS turned off";
            case "asking internet time...": return "asking internet";
            case "no internet time (offline?)": return "no internet";
            default: return st.length() > 16 ? st.substring(0, 16) : st;
        }
    }

    /** True while GPS time is simply still coming (not a problem yet). */
    static boolean waiting() {
        String st = state;
        return st.equals("waiting for a GPS fix") || st.equals("asking internet time...");
    }

    static boolean synced() {
        if (source.equals(WWV)) return lastSync > 0 && SystemClock.elapsedRealtime() - lastSync < 6 * 3600_000L;   // the phone drifts slowly
        return source.equals(PHONE) || (lastSync > 0 && SystemClock.elapsedRealtime() - lastSync < 30 * 60_000L);
    }

    static long secondsSinceSync() {
        return lastSync == 0 ? -1 : (SystemClock.elapsedRealtime() - lastSync) / 1000;
    }

    /** Six-character grid from the last GPS fix, or "". */
    static String gpsGrid() {
        return gridFromGps;
    }

    static long utcNow() {
        return System.currentTimeMillis() + offsetMs();
    }

    static synchronized void setSource(Context ctx, String src) {
        stopGps(ctx);
        source = src;
        sourceOffset = 0;
        lastSync = 0;
        switch (src) {
            case GPS:
                startGps(ctx);
                break;
            case NTP:
                syncNtp();
                break;
            case WWV:
                startWwv(ctx);
                break;
            default:
                state = "phone clock as-is";
                break;
        }
    }

    static void resync(Context ctx) {
        if (source.equals(NTP)) syncNtp();
        else if (source.equals(GPS)) {
            stopGps(ctx);
            startGps(ctx);
        }
    }

    static boolean locationPermitted(Context ctx) {
        return ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private static void startGps(Context ctx) {
        if (!locationPermitted(ctx)) {
            state = "needs location permission";
            return;
        }
        LocationManager lm = (LocationManager) ctx.getApplicationContext().getSystemService(Context.LOCATION_SERVICE);
        if (lm == null || !lm.isProviderEnabled(LocationManager.GPS_PROVIDER)) {
            state = "GPS is off in Android settings";
            return;
        }
        state = "waiting for a GPS fix";
        gpsListener = new LocationListener() {
            @Override
            public void onLocationChanged(Location loc) {
                // GPS time of the fix, aged to now with the monotonic clock
                long ageMs = (SystemClock.elapsedRealtimeNanos() - loc.getElapsedRealtimeNanos()) / 1_000_000L;
                long gpsNow = loc.getTime() + ageMs;
                sourceOffset = gpsNow - System.currentTimeMillis();
                lastSync = SystemClock.elapsedRealtime();
                lat = loc.getLatitude();
                lon = loc.getLongitude();
                gridFromGps = com.bubsgarage.pockethf.core.Grid.fromLatLon(lat, lon);
                state = String.format(java.util.Locale.US, "GPS: phone is %+.2f s off", -sourceOffset / 1000.0);
            }

            @Override
            public void onStatusChanged(String p, int s, Bundle b) {
            }

            @Override
            public void onProviderEnabled(String p) {
            }

            @Override
            public void onProviderDisabled(String p) {
                state = "GPS was turned off";
            }
        };
        try {
            lm.requestLocationUpdates(LocationManager.GPS_PROVIDER, 30_000L, 0f, gpsListener, Looper.getMainLooper());
        } catch (SecurityException e) {
            state = "needs location permission";
        }
    }

    private static void stopGps(Context ctx) {
        if (gpsListener == null) return;
        LocationManager lm = (LocationManager) ctx.getApplicationContext().getSystemService(Context.LOCATION_SERVICE);
        if (lm != null) lm.removeUpdates(gpsListener);
        gpsListener = null;
    }

    private static void syncNtp() {
        state = "asking internet time...";
        new Thread(() -> {
            String[] hosts = {"time.google.com", "pool.ntp.org", "time.nist.gov"};
            for (String h : hosts) {
                try {
                    long off = Sntp.offsetMs(h, 3000);
                    sourceOffset = off;
                    lastSync = SystemClock.elapsedRealtime();
                    state = String.format(java.util.Locale.US, "internet: phone is %+.2f s off", -off / 1000.0);
                    return;
                } catch (Exception ignored) {
                }
            }
            state = "no internet time (offline?)";
        }, "sntp").start();
    }

    /** Listen for WWV / WWVH on the receiver's audio (up to about 2.5 minutes). WWV is never resynced on its own. */
    static void startWwv(Context ctx) {
        String grid = ctx.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE).getString(MainActivity.KEY_GRID, "");
        state = "WWV: listening (tune to WWV)";
        Receiver.get().startWwv(new WwvSync(grid));
    }

    static void wwvProgress(int seconds, String why) {
        if (!source.equals(WWV)) return;
        state = "WWV: listening " + seconds + "s: " + why;
    }

    static void wwvResult(com.bubsgarage.pockethf.core.WwvDecoder.Result r) {
        if (!source.equals(WWV)) return;
        sourceOffset = Math.round(-r.clockErrorS * 1000);
        lastSync = SystemClock.elapsedRealtime();
        state = String.format(java.util.Locale.US, "WWV: phone is %+.2f s off", r.clockErrorS)
                + (r.minuteFound ? "" : " (to the second only)");
    }

    static void wwvFailed(String why) {
        if (!source.equals(WWV)) return;
        state = "WWV: not heard: " + why;
    }

    static void refreshLater(Context ctx, long ms) {
        main.postDelayed(() -> resync(ctx), ms);
    }
}
