package com.bubsgarage.pockethf;

import android.content.Context;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioRecord;
import android.media.AudioTimestamp;
import android.media.MediaRecorder;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import com.bubsgarage.pockethf.core.FtxDecoder;
import com.bubsgarage.pockethf.core.Mode;
import com.bubsgarage.pockethf.core.Resampler;
import com.bubsgarage.pockethf.core.SlotEngine;
import com.bubsgarage.pockethf.core.Spectrum;

import java.util.ArrayList;
import java.util.List;

/**
 * The receiver: DigiRig audio in, resampled to 12 kHz, cut into UTC slots and decoded.
 * One instance for the app; the activity listens while it's on screen.
 */
final class Receiver implements SlotEngine.Listener, Spectrum.Sink {
    private static final String TAG = "PocketHF";
    private static final int[] RATES = {48000, 44100, 22050, 16000};
    private static final int[] BT_RATES = {16000, 8000};   // Bluetooth headset audio
    static final int MAX_HISTORY = 400;

    interface Listener {
        void onDecodes(Slot slot);

        void onSpectrumRow(float[] db);

        void onLevel(int percent, boolean clip);

        void onStatus(String status, boolean running);
    }

    /** One slot's worth of decodes, or (txText set) one of our own transmissions. */
    static final class Slot {
        final Mode mode;
        final long startUtc;
        final List<FtxDecoder.Decode> decodes;
        final long decodeMs;
        final String band;
        String txText;
        String txTag = "";
        int txHz;

        Slot(Mode mode, long startUtc, List<FtxDecoder.Decode> decodes, long decodeMs, String band) {
            this.mode = mode;
            this.startUtc = startUtc;
            this.decodes = decodes;
            this.decodeMs = decodeMs;
            this.band = band;
        }
    }

    private static final Receiver INSTANCE = new Receiver();

    static Receiver get() {
        return INSTANCE;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile Listener listener;
    private volatile boolean running;
    private Thread thread;
    private final SlotEngine engine = new SlotEngine(Mode.FT8, this);
    private final List<Slot> history = new ArrayList<>();
    private volatile String input = "";
    private volatile int sampleRate;
    private volatile boolean silent;
    private volatile String rxSource = "raw";
    private volatile String band = "10m";
    private volatile String lastDecodeText = "";
    private volatile long lastDecodeAt;
    private volatile int totalDecodes;

    private Receiver() {}

    void setListener(Listener l) {
        listener = l;
    }

    boolean isRunning() {
        return running;
    }

    String input() {
        return input;
    }

    int sampleRate() {
        return sampleRate;
    }

    boolean silent() {
        return silent;
    }

    Mode mode() {
        return engine.mode();
    }

    private volatile com.bubsgarage.pockethf.core.Modem modem;
    /** A WWV clock listen in progress, fed alongside the normal decoding (null when none). */
    private volatile WwvSync wwv;

    void startWwv(WwvSync s) {
        wwv = s;
    }

    private void feedWwv(float[] out, int w, double utc) {
        WwvSync s = wwv;
        if (s == null) return;
        if (s.done()) {
            wwv = null;
            return;
        }
        s.feed(out, w, utc - Clock.offsetMs());
    }
    private float[] avgDb;

    /** Keyboard mode (CW, RTTY, PSK31) to feed instead of the FT8/FT4 engine; null for FT8/FT4. */
    void setModem(com.bubsgarage.pockethf.core.Modem m) {
        modem = m;
    }

    com.bubsgarage.pockethf.core.Modem modem() {
        return modem;
    }

    /** What the receiver is doing, for the notification and status: "FT8", "CW", ... */
    String label() {
        com.bubsgarage.pockethf.core.Modem m = modem;
        return m != null ? m.name() : engine.mode().label;
    }

    /** The last few seconds of waterfall rows averaged (dB per 5.86 Hz bin), for tap-to-tune. */
    synchronized float[] spectrumAvg() {
        return avgDb == null ? null : avgDb.clone();
    }

    void setMode(Mode m) {
        if (m != engine.mode()) engine.setMode(m);
    }

    void setBand(String b) {
        band = b;
    }

    void setRxSource(String s) {
        rxSource = s;
    }

    com.bubsgarage.pockethf.core.FtxMessage.CallHash callHash() {
        return engine.callHash();
    }

    /** Shows one of our transmissions in the decode list. */
    void addTx(Mode mode, long slotStartUtc, String text, int hz, String tag) {
        Slot s = new Slot(mode, slotStartUtc, new ArrayList<>(), 0, band);
        s.txText = text;
        s.txTag = tag == null ? "" : tag;
        s.txHz = hz;
        synchronized (this) {
            history.add(s);
            while (history.size() > MAX_HISTORY) history.remove(0);
        }
        main.post(() -> {
            Listener l = listener;
            if (l != null) l.onDecodes(s);
        });
    }

    float slotProgress() {
        return engine.slotProgress();
    }

    boolean decoding() {
        return engine.decoding();
    }

    int totalDecodes() {
        return totalDecodes;
    }

    String lastDecodeText() {
        return lastDecodeText;
    }

    long lastDecodeAt() {
        return lastDecodeAt;
    }

    synchronized List<Slot> history() {
        return new ArrayList<>(history);
    }

    synchronized void clearHistory() {
        history.clear();
        totalDecodes = 0;
        lastDecodeText = "";
    }

    /**
     * Average DT of the last few slots' decodes since a UTC time (how far off the clock seems), or NaN.
     * Slots from before the last clock adjustment are left out.
     */
    synchronized float averageDt(long sinceUtc) {
        double sum = 0;
        int n = 0;
        for (int i = history.size() - 1; i >= 0 && i >= history.size() - 8; i--) {
            if (history.get(i).startUtc < sinceUtc) break;
            for (FtxDecoder.Decode d : history.get(i).decodes) {
                if (d.snr < -18) continue;   // weak ones wander
                sum += d.dt;
                n++;
            }
        }
        return n < 3 ? Float.NaN : (float) (sum / n);
    }

    static AudioDeviceInfo findUsbInput(Context ctx) {
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_INPUTS)) {
            int t = d.getType();
            if (t == AudioDeviceInfo.TYPE_USB_DEVICE || t == AudioDeviceInfo.TYPE_USB_HEADSET) return d;
        }
        return null;
    }

    synchronized void start(Context ctx) {
        if (running) return;
        running = true;
        final Context app = ctx.getApplicationContext();
        thread = new Thread(() -> runCapture(app), "pockethf-audio");
        thread.setPriority(Thread.MAX_PRIORITY);
        thread.start();
    }

    synchronized void stop() {
        running = false;
        if (thread != null) thread.interrupt();
        thread = null;
    }

    /**
     * BTech / Radioddity / Vero radios over Bluetooth: SBC audio on the radio's own channel,
     * 32 kHz, paced by the wall clock (silence while the squelch is closed).
     */
    private void runBtRadio(Context ctx) {
        BtRadio radio = BtRadio.get();
        String err = radio.acquire(ctx);
        if (err != null) {
            running = false;
            postStatus(err, false);
            return;
        }
        int rate = com.bubsgarage.pockethf.core.Sbc.RATE;
        input = "Bluetooth radio (" + radio.name() + ")";
        postStatus("Listening: " + radio.name() + " over Bluetooth. Open the radio's squelch (0) so audio flows.", true);
        Resampler rs = new Resampler(rate);
        Spectrum spec = new Spectrum(this);
        short[] buf = new short[rate / 20];          // 50 ms
        float[] out = new float[(int) ((long) buf.length * Resampler.OUT_RATE / rate) + 8];
        int levelTick = 0, peak = 0, clipped = 0;
        boolean warned = false;
        long startedAt = SystemClock.elapsedRealtime();
        silent = false;
        radio.resetPacing();
        while (running) {
            int n = radio.read(buf, buf.length);
            if (n < 0) {
                postStatus("Lost the Bluetooth link to " + radio.name(), false);
                break;
            }
            double firstMs = radio.firstMsOfLast(n);
            for (int i = 0; i < n; i++) {
                int v = Math.abs(buf[i]);
                if (v > peak) peak = v;
                if (v >= 32000) clipped++;
            }
            boolean quiet = !radio.hearing();
            if (quiet && !warned && SystemClock.elapsedRealtime() - startedAt > 8000) {
                warned = true;
                silent = true;
                postStatus("Connected, but the radio isn't sending audio. Set its squelch to 0 (open).", true);
            } else if (!quiet && silent) {
                silent = false;
                warned = false;
            }
            int w = rs.process(buf, n, out);
            double utc = firstMs - rs.delay() * 1000.0 / rate + Clock.offsetMs();
            feedWwv(out, w, utc);
            com.bubsgarage.pockethf.core.Modem md = modem;
            if (md != null) {
                if (md instanceof com.bubsgarage.pockethf.core.CwDecoder) CwCapture.feed(out, w);
                if (!TxEngine.get().rxMuted()) md.process(out, w);
            } else engine.feed(out, w, utc);
            spec.feed(out, w);
            if (++levelTick >= 4) {
                double dbfs = peak <= 0 ? -99 : 20 * Math.log10(peak / 32767.0);
                final int pct = (int) Math.max(0, Math.min(100, Math.round((dbfs + 60) * 100 / 60)));
                final boolean clip = clipped > (buf.length * 4) / 200;
                main.post(() -> {
                    Listener l = listener;
                    if (l != null) l.onLevel(pct, clip);
                });
                levelTick = 0;
                peak = 0;
                clipped = 0;
            }
        }
        radio.release();
        running = false;
        input = "";
        postStatus("Stopped", false);
    }

    private void runCapture(Context ctx) {
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        if (BtRadio.selected(ctx)) {
            runBtRadio(ctx);
            return;
        }
        int source;
        switch (rxSource) {
            case "mic": source = MediaRecorder.AudioSource.MIC; break;
            case "voice": source = MediaRecorder.AudioSource.VOICE_RECOGNITION; break;
            default:
                source = "true".equals(am.getProperty(AudioManager.PROPERTY_SUPPORT_AUDIO_SOURCE_UNPROCESSED))
                        ? MediaRecorder.AudioSource.UNPROCESSED : MediaRecorder.AudioSource.VOICE_RECOGNITION;
                break;
        }
        boolean bt = BtAudio.selected(ctx);
        AudioDeviceInfo usb = bt ? null : findUsbInput(ctx);
        AudioDeviceInfo sco = null;
        if (bt) {
            String err = BtAudio.acquire(ctx);
            if (err != null) {
                running = false;
                postStatus(err, false);
                return;
            }
            sco = BtAudio.find(am, AudioManager.GET_DEVICES_INPUTS);
            // VOICE_RECOGNITION gets the least call processing; the link still routes to it
            source = MediaRecorder.AudioSource.VOICE_RECOGNITION;
        }
        AudioRecord rec = null;
        int rate = 0;
        for (int r : bt ? BT_RATES : RATES) {
            int min = AudioRecord.getMinBufferSize(r, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
            if (min <= 0) continue;
            try {
                AudioRecord a = new AudioRecord(source, r, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, Math.max(min * 4, r));
                if (a.getState() == AudioRecord.STATE_INITIALIZED) {
                    rec = a;
                    rate = r;
                    break;
                }
                a.release();
            } catch (Exception e) {
                Log.w(TAG, "rate " + r + " failed", e);
            }
        }
        if (rec == null) {
            running = false;
            if (bt) BtAudio.release(ctx);
            postStatus("Could not open the audio input. Is the audio permission allowed?", false);
            return;
        }
        if (usb != null) rec.setPreferredDevice(usb);
        if (sco != null) rec.setPreferredDevice(sco);
        String stuck = bt ? BtAudio.disableCallProcessing(rec.getAudioSessionId()) : "";
        try {
            rec.startRecording();
        } catch (Exception e) {
            running = false;
            rec.release();
            if (bt) {
                BtAudio.releaseEffects();
                BtAudio.release(ctx);
            }
            postStatus("Audio start failed: " + e.getMessage(), false);
            return;
        }
        AudioDeviceInfo routed = rec.getRoutedDevice();
        if (bt) {
            boolean onSco = routed != null && routed.getType() == AudioDeviceInfo.TYPE_BLUETOOTH_SCO;
            input = onSco ? "Bluetooth (" + routed.getProductName() + ")" : "Bluetooth asked, got " + (routed == null ? "?" : routed.getProductName());
        } else if (routed != null && (routed.getType() == AudioDeviceInfo.TYPE_USB_DEVICE
                || routed.getType() == AudioDeviceInfo.TYPE_USB_HEADSET)) {
            input = "DigiRig (" + routed.getProductName() + ")";
        } else if (usb != null) {
            input = "USB requested, got " + (routed == null ? "?" : routed.getProductName());
        } else {
            input = "Phone mic (no DigiRig)";
        }
        sampleRate = rate;
        postStatus("Listening: " + input + ", " + rate + " Hz"
                + (stuck.isEmpty() ? "" : ". This phone keeps " + stuck + " on: weak signals may suffer"), true);

        Resampler rs = new Resampler(rate);
        Spectrum spec = new Spectrum(this);
        short[] buf = new short[rate / 20];          // 50 ms
        float[] out = new float[(int) ((long) buf.length * Resampler.OUT_RATE / rate) + 8];
        AudioTimestamp ts = new AudioTimestamp();
        long framesRead = 0;
        // map from frame number to wall-clock time, refreshed from the audio hardware's timestamps
        long refFrame = -1;
        double refWallMs = 0;
        long lastTsCheck = 0;
        int levelTick = 0, peak = 0, clipped = 0;
        long zeroSince = -1;
        silent = false;
        while (running) {
            int n = rec.read(buf, 0, buf.length);
            if (n < 0) {
                postStatus("Audio read error " + n + " (DigiRig unplugged?)", false);
                break;
            }
            if (n == 0) continue;
            long nowElapsed = SystemClock.elapsedRealtime();
            // When did the first sample of this block arrive at the converter?
            if (nowElapsed - lastTsCheck > 2000) {
                lastTsCheck = nowElapsed;
                if (rec.getTimestamp(ts, AudioTimestamp.TIMEBASE_MONOTONIC) == AudioRecord.SUCCESS) {
                    double ageMs = (System.nanoTime() - ts.nanoTime) / 1e6;
                    refFrame = ts.framePosition;
                    refWallMs = System.currentTimeMillis() - ageMs;
                }
            }
            double firstMs;
            if (refFrame >= 0) {
                firstMs = refWallMs + (framesRead - refFrame) * 1000.0 / rate;
            } else {
                firstMs = System.currentTimeMillis() - (n * 1000.0 / rate) - 20;   // rough until timestamps arrive
            }
            framesRead += n;

            boolean allZero = true;
            for (int i = 0; i < n; i++) {
                int v = Math.abs(buf[i]);
                if (v > peak) peak = v;
                if (v >= 32000) clipped++;
                if (v != 0) allZero = false;
            }
            if (allZero) {
                if (zeroSince < 0) zeroSince = nowElapsed;
                if (!silent && nowElapsed - zeroSince > 4000) {
                    silent = true;
                    postStatus("No audio coming in. Another app (a recorder, PocketPacket, a call) may have the input.", true);
                }
            } else {
                zeroSince = -1;
                silent = false;
            }

            int w = rs.process(buf, n, out);
            double utc = firstMs - rs.delay() * 1000.0 / rate + Clock.offsetMs();
            feedWwv(out, w, utc);
            com.bubsgarage.pockethf.core.Modem md = modem;
            if (md != null) {
                if (md instanceof com.bubsgarage.pockethf.core.CwDecoder) CwCapture.feed(out, w);
                if (!TxEngine.get().rxMuted()) md.process(out, w);   // don't print our own signal
            }
            else engine.feed(out, w, utc);
            spec.feed(out, w);

            if (++levelTick >= 4) {
                // meter on a dB scale: 0 = -60 dBFS or below, 100 = full scale (peak)
                double dbfs = peak <= 0 ? -99 : 20 * Math.log10(peak / 32767.0);
                final int pct = (int) Math.max(0, Math.min(100, Math.round((dbfs + 60) * 100 / 60)));
                final boolean clip = clipped > (buf.length * 4) / 200;
                main.post(() -> {
                    Listener l = listener;
                    if (l != null) l.onLevel(pct, clip);
                });
                levelTick = 0;
                peak = 0;
                clipped = 0;
            }
        }
        try {
            rec.stop();
        } catch (Exception ignored) {
        }
        rec.release();
        if (bt) {
            BtAudio.releaseEffects();
            BtAudio.release(ctx);
        }
        running = false;
        input = "";
        postStatus("Stopped", false);
    }

    private void postStatus(String s, boolean run) {
        main.post(() -> {
            Listener l = listener;
            if (l != null) l.onStatus(s, run);
        });
    }

    @Override
    public void onDecodes(Mode mode, long slotStartUtc, List<FtxDecoder.Decode> decodes, long decodeMs) {
        TxEngine.get().heard(mode, slotStartUtc, decodes);
        Alerts.ft(decodes);
        final Slot slot = new Slot(mode, slotStartUtc, decodes, decodeMs, band);
        synchronized (this) {
            history.add(slot);
            while (history.size() > MAX_HISTORY) history.remove(0);
            totalDecodes += decodes.size();
            if (!decodes.isEmpty()) {
                lastDecodeText = decodes.get(0).text;
                lastDecodeAt = System.currentTimeMillis();
            }
        }
        main.post(() -> {
            Listener l = listener;
            if (l != null) l.onDecodes(slot);
        });
    }

    @Override
    public void onJs8(Mode mode, long slotStartUtc, List<com.bubsgarage.pockethf.core.Js8.Frame> frames, long decodeMs) {
        synchronized (this) {
            totalDecodes += frames.size();
            if (!frames.isEmpty()) {
                lastDecodeText = com.bubsgarage.pockethf.core.Js8Message.decode(frames.get(0).text, frames.get(0).type).message.trim();
                lastDecodeAt = System.currentTimeMillis();
            }
        }
        Js8Session.get().onFrames(mode, slotStartUtc, frames);
    }

    @Override
    public void onRow(float[] db) {
        synchronized (this) {
            if (avgDb == null || avgDb.length != db.length) avgDb = db.clone();
            else for (int i = 0; i < db.length; i++) avgDb[i] += 0.15f * (db[i] - avgDb[i]);
        }
        main.post(() -> {
            Listener l = listener;
            if (l != null) l.onSpectrumRow(db);
        });
    }
}
