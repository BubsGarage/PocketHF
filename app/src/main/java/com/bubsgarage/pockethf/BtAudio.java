package com.bubsgarage.pockethf;

import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioManager;
import android.media.audiofx.AcousticEchoCanceler;
import android.media.audiofx.AutomaticGainControl;
import android.media.audiofx.NoiseSuppressor;
import android.os.Build;
import android.os.SystemClock;
import android.util.Log;

import java.util.List;

/**
 * Radio audio over Bluetooth (EXPERIMENTAL): the radio pairs with the phone as a headset, and
 * PocketHF opens the headset (SCO) link for receive and transmit audio. That link is phone-call
 * audio, 16 kHz (or 8 kHz on older phones), so it covers the FT8 / JS8 / CW passband but not much
 * more. PTT is the radio's VOX: Bluetooth audio doesn't key the radio.
 */
final class BtAudio {
    private static final String TAG = "PocketHF";
    static final String KEY_LINK = "radioLink";   // "usb" (DigiRig / USB audio) or "bt"

    private BtAudio() {}

    private static int users;
    private static int oldMode = AudioManager.MODE_NORMAL;

    static boolean selected(Context c) {
        return "bt".equals(c.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE).getString(KEY_LINK, "usb"));
    }

    static AudioDeviceInfo find(AudioManager am, int flag) {
        for (AudioDeviceInfo d : am.getDevices(flag)) {
            if (d.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) return d;
        }
        return null;
    }

    /** Name of the paired headset-style device, or null if none is connected. */
    static String deviceName(Context c) {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        AudioDeviceInfo d = find(am, AudioManager.GET_DEVICES_OUTPUTS);
        if (d == null) return null;
        CharSequence n = d.getProductName();
        return n == null || n.length() == 0 ? "Bluetooth radio" : n.toString();
    }

    /**
     * Opens the headset audio link (counted: receive and transmit can both hold it).
     * Returns null when the link is up, or what went wrong.
     */
    static synchronized String acquire(Context c) {
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        if (users > 0) {
            users++;
            return null;
        }
        if (find(am, AudioManager.GET_DEVICES_OUTPUTS) == null) {
            return "No Bluetooth radio connected. Pair the radio in Android's Bluetooth settings (as audio / headset) first.";
        }
        oldMode = am.getMode();
        try {
            am.setMode(AudioManager.MODE_IN_COMMUNICATION);
            if (Build.VERSION.SDK_INT >= 31) {
                AudioDeviceInfo sco = null;
                List<AudioDeviceInfo> devs = am.getAvailableCommunicationDevices();
                for (AudioDeviceInfo d : devs) if (d.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO) sco = d;
                if (sco == null || !am.setCommunicationDevice(sco)) {
                    am.setMode(oldMode);
                    return "Android wouldn't route audio to the Bluetooth radio";
                }
            } else {
                am.startBluetoothSco();
                am.setBluetoothScoOn(true);
                long until = SystemClock.elapsedRealtime() + 4000;
                while (!am.isBluetoothScoOn() && SystemClock.elapsedRealtime() < until) SystemClock.sleep(100);
                if (!am.isBluetoothScoOn()) {
                    am.stopBluetoothSco();
                    am.setMode(oldMode);
                    return "The Bluetooth audio link didn't open (is the radio set to Bluetooth audio?)";
                }
            }
        } catch (SecurityException e) {
            return "Allow Nearby devices (Bluetooth) for PocketHF, then try again";
        } catch (RuntimeException e) {
            Log.w(TAG, "SCO start", e);
            return "Bluetooth audio failed: " + e.getMessage();
        }
        SystemClock.sleep(400);   // the link takes a moment to carry audio
        users = 1;
        return null;
    }

    static synchronized void release(Context c) {
        if (users == 0) return;
        if (--users > 0) return;
        AudioManager am = (AudioManager) c.getSystemService(Context.AUDIO_SERVICE);
        try {
            if (Build.VERSION.SDK_INT >= 31) am.clearCommunicationDevice();
            else {
                am.setBluetoothScoOn(false);
                am.stopBluetoothSco();
            }
            am.setMode(oldMode);
        } catch (RuntimeException e) {
            Log.w(TAG, "SCO stop", e);
        }
    }

    /**
     * Turns off the phone-call clean-up Android may put on this input (echo cancel, noise
     * suppression, auto volume): it eats weak FT8 / JS8 signals. Returns what couldn't be turned off.
     */
    static synchronized String disableCallProcessing(int session) {
        releaseEffects();
        StringBuilder stuck = new StringBuilder();
        try {
            if (NoiseSuppressor.isAvailable()) off(NoiseSuppressor.create(session), "noise suppression ", stuck);
            if (AcousticEchoCanceler.isAvailable()) off(AcousticEchoCanceler.create(session), "echo cancel ", stuck);
            if (AutomaticGainControl.isAvailable()) off(AutomaticGainControl.create(session), "auto volume ", stuck);
        } catch (RuntimeException e) {
            Log.w(TAG, "effects", e);
        }
        return stuck.toString().trim();
    }

    // held while recording: a released effect object can come back on
    private static final java.util.List<android.media.audiofx.AudioEffect> held = new java.util.ArrayList<>();

    private static void off(android.media.audiofx.AudioEffect fx, String name, StringBuilder stuck) {
        if (fx == null) return;
        held.add(fx);
        fx.setEnabled(false);
        if (fx.getEnabled()) stuck.append(name);
    }

    static synchronized void releaseEffects() {
        for (android.media.audiofx.AudioEffect fx : held) {
            try {
                fx.release();
            } catch (RuntimeException ignored) {
            }
        }
        held.clear();
    }
}
