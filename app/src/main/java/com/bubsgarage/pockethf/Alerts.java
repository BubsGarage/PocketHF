package com.bubsgarage.pockethf;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.os.VibratorManager;

import com.bubsgarage.pockethf.core.FtxDecoder;

import java.util.List;
import java.util.Locale;

/**
 * "They're calling me": vibrates when a decode or copied text has your callsign in it, even with
 * the screen off. Vibration only: the phone's audio goes to the DigiRig, so a beep could end up
 * in the radio (and key it, on VOX).
 */
final class Alerts {
    static final String KEY_ALERT = "alertCalled";   // default on
    private static Context app;
    private static long lastAt;
    private static String lastWho = "";
    private static final Handler main = new Handler(Looper.getMainLooper());

    interface Listener {
        void onCalled(String who);
    }

    static volatile Listener listener;

    private Alerts() {}

    static void init(Context c) {
        if (app == null) app = c.getApplicationContext();
    }

    private static SharedPreferences prefs() {
        return app.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
    }

    private static String me() {
        return prefs().getString(MainActivity.KEY_CALL, "").toUpperCase(Locale.US);
    }

    /** FT8/FT4: a message whose first call is mine (someone answering or calling me). */
    static void ft(List<FtxDecoder.Decode> decodes) {
        if (app == null) return;
        String me = me();
        if (me.isEmpty()) return;
        for (FtxDecoder.Decode d : decodes) {
            String[] t = d.text.replace("<", "").replace(">", "").split(" ");
            if (t.length >= 2 && t[0].equals(me) && !t[1].equals(me)) {
                fire(t[1]);
                return;
            }
        }
    }

    /** JS8: a message sent to my callsign. */
    static void js8(String from) {
        if (app == null) return;
        fire(from);
    }

    private static final StringBuilder kbTail = new StringBuilder();

    /** CW / RTTY / PSK31: my call turning up in copied text. */
    static synchronized void kb(String text) {
        if (app == null) return;
        String me = me();
        if (me.isEmpty()) return;
        kbTail.append(text.toUpperCase(Locale.US));
        if (kbTail.length() > 80) kbTail.delete(0, kbTail.length() - 80);
        int i = kbTail.indexOf(me);
        if (i >= 0) {
            kbTail.setLength(0);   // one alert per mention
            fire("");
        }
    }

    private static void fire(String who) {
        if (!prefs().getBoolean(KEY_ALERT, true)) return;
        long now = SystemClock.elapsedRealtime();
        // one buzz per station per minute, and no more than one every 15 s
        if (now - lastAt < 15000 || (who.equals(lastWho) && now - lastAt < 60000)) return;
        lastAt = now;
        lastWho = who;
        try {
            Vibrator v;
            if (Build.VERSION.SDK_INT >= 31) {
                VibratorManager vm = (VibratorManager) app.getSystemService(Context.VIBRATOR_MANAGER_SERVICE);
                v = vm == null ? null : vm.getDefaultVibrator();
            } else {
                v = (Vibrator) app.getSystemService(Context.VIBRATOR_SERVICE);
            }
            if (v != null && v.hasVibrator()) v.vibrate(VibrationEffect.createWaveform(new long[]{0, 250, 150, 250}, -1));
        } catch (Exception ignored) {
        }
        main.post(() -> {
            Listener l = listener;
            if (l != null) l.onCalled(who);
        });
    }
}
