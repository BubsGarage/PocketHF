package com.bubsgarage.pockethf;

import android.content.Context;
import android.media.AudioAttributes;
import android.media.AudioDeviceInfo;
import android.media.AudioFormat;
import android.media.AudioManager;
import android.media.AudioTrack;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;

import com.bubsgarage.pockethf.core.FtxDecoder;
import com.bubsgarage.pockethf.core.FtxEncoder;
import com.bubsgarage.pockethf.core.FtxMessage;
import com.bubsgarage.pockethf.core.Mode;
import com.bubsgarage.pockethf.core.Sequencer;
import com.bubsgarage.pockethf.core.CwKeyer;
import com.bubsgarage.pockethf.core.Psk31;
import com.bubsgarage.pockethf.core.Rtty;
import com.bubsgarage.pockethf.core.TxAudio;

import java.util.ArrayList;
import java.util.List;

/**
 * FT8 / FT4 transmit: picks the message for each of our slots from the Sequencer, waits for the
 * previous slot's decodes, then keys the DigiRig (RTS) and plays the tones at 0.5 s into the slot.
 * Also the tune tone for setting the audio level.
 */
final class TxEngine implements Sequencer.Listener {
    private static final String TAG = "PocketHF-tx";
    private static final int RATE = 48000;
    /** Start the audio this much early: USB audio leaves the phone a little after play(). */
    private static final long LEAD_MS = 120;
    private static final long OUTPUT_LATENCY_MS = 60;
    static final int TUNE_SECONDS = 10;

    interface Listener {
        void onTxState(boolean keyed, String text);

        void onLogged(Sequencer.Qso q);

        void onTxNote(String text, boolean bad);
    }

    private static final TxEngine INSTANCE = new TxEngine();

    static TxEngine get() {
        return INSTANCE;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Sequencer seq = new Sequencer(this);
    private final UsbPtt ptt = new UsbPtt();
    private volatile Listener listener;
    private Context ctx;
    private Thread thread;
    private volatile boolean running;
    private volatile boolean keyed;
    private volatile String keyedText = "";
    private volatile AudioTrack track;
    private volatile boolean tuneRequested, abort;
    private volatile long lastTxSlot = Long.MIN_VALUE;
    private volatile long lastHeardSlot = Long.MIN_VALUE;
    private volatile String[] kbJob;              // {kind, text, hz} waiting to be sent
    private volatile float kbProgress = -1;       // 0..1 while a keyboard-mode message is going out
    volatile int cwWpm = 18;
    /** POTA park we're activating ("" at home): stamped on every contact logged. */
    volatile String myPark = "";
    private volatile String[] freeJob;           // {text, parity} FT8/FT4 free text waiting for its slot
    private final java.util.ArrayDeque<com.bubsgarage.pockethf.core.Js8Message.TxFrame> js8Queue = new java.util.ArrayDeque<>();
    private volatile Mode js8Mode;
    private volatile String js8Text = "";
    private volatile int js8Total, js8Sent, js8Hz = 1500;
    private volatile String curTag = "";         // what step the transmission in progress is
    private volatile long unkeyedAt;
    /** Steps of a contact, as shown on screen. */
    static String stepTag(Sequencer.Step s) {
        switch (s) {
            case TX6: return "CQ";
            case TX1: return "CALL";
            case TX2: return "RPT";
            case TX3: return "R-RPT";
            case TX4: return "RR73";
            case TX5: return "73";
            default: return "";
        }
    }

    /** Free text (FT8/FT4, up to 13 characters) sent once in the next slot of the given parity. */
    void sendFree(String text, int parity) {
        freeJob = new String[]{text, String.valueOf(parity)};
    }

    /** JS8: send these frames, one per period, starting with the next one. Replaces anything queued. */
    void sendJs8(Mode mode, List<com.bubsgarage.pockethf.core.Js8Message.TxFrame> frames, String text, int hz) {
        synchronized (js8Queue) {
            js8Hz = hz;
            js8Queue.clear();
            js8Queue.addAll(frames);
            js8Mode = mode;
            js8Text = text;
            js8Total = frames.size();
            js8Sent = 0;
        }
    }

    /** {sent, total} while a JS8 message is queued or going out, else null. */
    int[] js8Progress() {
        synchronized (js8Queue) {
            if (js8Queue.isEmpty() && !keyed) return null;
            if (js8Total == 0) return null;
            return new int[]{js8Sent, js8Total};
        }
    }

    String js8Text() {
        return js8Text;
    }

    String pendingFree() {
        String[] f = freeJob;
        return f == null ? null : f[0];
    }

    /** True while transmitting and for a moment after: the receiver ignores its own signal. */
    boolean rxMuted() {
        return keyed || SystemClock.elapsedRealtime() - unkeyedAt < 400;
    }

    volatile boolean rttyReverse = false;

    // settings
    volatile int levelPercent = 30;
    volatile int txHz = 1500;
    volatile boolean useRts = true;

    private TxEngine() {}

    Sequencer seq() {
        return seq;
    }

    void setListener(Listener l) {
        listener = l;
    }

    boolean keyed() {
        return keyed;
    }

    String keyedText() {
        return keyedText;
    }

    synchronized void init(Context c) {
        if (ctx == null) ctx = c.getApplicationContext();
        if (running) return;
        running = true;
        thread = new Thread(this::loop, "pockethf-tx");
        thread.setPriority(Thread.MAX_PRIORITY);
        thread.start();
    }

    /** Stop sending now: ends the sequence and cuts a transmission in progress. */
    void halt() {
        seq.halt();
        tuneRequested = false;
        kbJob = null;
        freeJob = null;
        synchronized (js8Queue) {
            js8Queue.clear();
            js8Total = 0;
        }
        abort = true;
        AudioTrack t = track;
        if (t != null) {
            try {
                t.pause();
            } catch (Exception ignored) {
            }
        }
    }

    /** Send text in a keyboard mode at audio frequency hz (the station we're copying). */
    void sendText(String kind, String text, double hz) {
        if (keyed) return;
        kbJob = new String[]{kind, text, String.valueOf(hz)};
    }

    /** 0..1 while sending keyboard text, else -1. */
    float kbProgress() {
        return kbProgress;
    }

    boolean busy() {
        boolean js8;
        synchronized (js8Queue) {
            js8 = !js8Queue.isEmpty();
        }
        return keyed || kbJob != null || tuneRequested || js8;
    }

    void tune() {
        if (keyed) return;
        tuneRequested = true;
    }

    /** Called by the receiver with each slot's decodes (decode thread). */
    void heard(Mode mode, long slotStartUtc, List<FtxDecoder.Decode> decodes) {
        long slot = slotStartUtc / mode.slotMillis();
        lastHeardSlot = slot;
        if (slot == lastTxSlot) return;   // our own transmit slot
        List<String> texts = new ArrayList<>();
        List<Integer> snrs = new ArrayList<>();
        for (FtxDecoder.Decode d : decodes) {
            texts.add(d.text);
            snrs.add(d.snr);
        }
        seq.heard(slot, texts, snrs);
    }

    /** Opens the DigiRig's serial chip for PTT. Returns an error message or null. */
    String preparePtt() {
        if (!rts()) return null;
        return ptt.open(ctx);
    }

    // ------------------------------------------------------------ the transmit loop

    private void loop() {
        while (running) {
            try {
                if (tuneRequested) {
                    tuneRequested = false;
                    sendTune();
                    continue;
                }
                String[] job = kbJob;
                if (job != null) {
                    sendKb(job[0], job[1], Double.parseDouble(job[2]));
                    kbJob = null;
                    continue;
                }
                Mode mode = Receiver.get().mode();
                long slotMs = mode.slotMillis();
                long utc = Clock.utcNow();
                long slot = Math.floorDiv(utc, slotMs);
                long pos = utc - slot * slotMs;
                if (mode.isJs8()) {
                    if (js8Due(mode, slot, pos)) continue;
                    Thread.sleep(20);
                    continue;
                }
                long startAt = 500 - LEAD_MS;
                long latest = mode == Mode.FT8 ? 1700 : 1000;  // later than this and the far end may not decode it
                long waitUntil = mode == Mode.FT8 ? 1400 : 900;
                String[] fj = freeJob;
                if (fj != null && slot != lastTxSlot && pos >= startAt && pos <= latest && (slot & 1) == Integer.parseInt(fj[1])) {
                    freeJob = null;
                    lastTxSlot = slot;
                    sendFreeNow(mode, slot, fj[0]);
                    continue;
                }
                if (slot != lastTxSlot && pos >= startAt && pos <= latest && seq.active()) {
                    // give the previous slot's decode a moment to arrive, so we answer what was just heard
                    boolean rx = Receiver.get().isRunning();
                    if (rx && lastHeardSlot < slot - 1 && pos < waitUntil) {
                        Thread.sleep(20);
                        continue;
                    }
                    String msg = seq.messageFor(slot);
                    if (msg != null) {
                        lastTxSlot = slot;
                        sendMessage(mode, slot, msg, pos - (500 - LEAD_MS));
                        continue;
                    }
                }
                Thread.sleep(20);
            } catch (InterruptedException e) {
                return;
            } catch (Exception e) {
                Log.e(TAG, "tx loop", e);
                note("Transmit failed: " + e.getMessage(), true);
                seq.halt();
            }
        }
    }

    /** JS8: if a frame is waiting and this period's start window is open, send it. */
    private boolean js8Due(Mode mode, long slot, long pos) throws InterruptedException {
        com.bubsgarage.pockethf.core.Js8Message.TxFrame f;
        boolean firstFrame;
        synchronized (js8Queue) {
            if (js8Queue.isEmpty()) return false;
            if (js8Mode != mode) {      // speed changed under it: drop the message
                js8Queue.clear();
                js8Total = 0;
                note("JS8 speed changed: message not sent", true);
                return false;
            }
            long startAt = Math.round(mode.txDelay() * 1000) - LEAD_MS;
            long latest = startAt + Math.min(1000, mode.slotMillis() / 10);
            if (slot == lastTxSlot || pos < startAt || pos > latest) return false;
            f = js8Queue.poll();
            firstFrame = js8Sent == 0;
        }
        lastTxSlot = slot;
        curTag = "JS8";
        if (firstFrame) Js8Session.get().chat.addTx(mode, slot * mode.slotMillis(), js8Hz, js8Text);
        Js8Session.get().post();
        int[] tones = com.bubsgarage.pockethf.core.Js8.tones(mode, f.frame, f.bits);
        float[] wave = com.bubsgarage.pockethf.core.Js8.synthesize(mode, tones, js8Hz, RATE);
        boolean done = play(toPcm(wave), "JS8: " + js8Text, null, slot);
        synchronized (js8Queue) {
            if (done) js8Sent++;
            else {
                js8Queue.clear();   // cut short (HALT): the rest of the message would make no sense
                js8Total = 0;
            }
            if (js8Queue.isEmpty()) js8Total = 0;   // message finished
        }
        Js8Session.get().post();
        return true;
    }

    private void sendFreeNow(Mode mode, long slot, String text) throws InterruptedException {
        int[] payload = FtxMessage.pack(text, Receiver.get().callHash());
        if (payload == null) {
            note("Can't send \"" + text + "\" in " + mode.label, true);
            return;
        }
        curTag = "FREE";
        play(toPcm(FtxEncoder.synthesize(mode, FtxEncoder.tones(mode, payload), txHz, RATE)), text, mode, slot);
    }

    private void sendMessage(Mode mode, long slot, String msg, long lateMs) throws InterruptedException {
        curTag = stepTag(seq.step());
        int[] payload = FtxMessage.pack(msg, Receiver.get().callHash());
        if (payload == null) {
            note("Can't send \"" + msg + "\" in " + mode.label, true);
            seq.halt();
            return;
        }
        int[] tones = FtxEncoder.tones(mode, payload);
        float[] wave = FtxEncoder.synthesize(mode, tones, txHz, RATE);
        short[] pcm = toPcm(wave);
        if (play(pcm, msg, mode, slot)) seq.sent(slot, msg);
        if (lateMs > 400) note(String.format(java.util.Locale.US, "Sent %.1f s late (decoding was slow)", lateMs / 1000.0), false);
    }

    private void sendKb(String kind, String text, double hz) throws InterruptedException {
        TxAudio a;
        String label;
        if (kind.equals("CW")) {
            a = CwKeyer.synthesize(text, cwWpm, hz, RATE);
            label = "CW " + cwWpm + " WPM";
        } else if (kind.equals("RTTY")) {
            a = Rtty.synthesize(text, hz, rttyReverse, RATE);
            label = "RTTY";
        } else {
            a = Psk31.synthesize(text, hz, RATE);
            label = "PSK31";
        }
        if (a.samples.length > RATE * 300) {
            note("Message too long (over 5 minutes on the air)", true);
            return;
        }
        KbSession.get().tx(text);
        kbProgress = 0;
        try {
            playStream(toPcm(a.samples), label + ": " + text.replace('\n', ' '));
        } finally {
            kbProgress = -1;
        }
    }

    /** Like play() but streams the audio, for keyboard-mode messages that can run for minutes. */
    private void playStream(short[] pcm, String text) throws InterruptedException {
        if (btRadio()) {
            playRadio(pcm, text, null, -1);
            return;
        }
        final boolean rts = rts(), bt = bluetooth();
        if (rts) {
            String err = ptt.open(ctx);
            if (err != null) {
                note(err, true);
                return;
            }
        }
        if (bt) {
            String err = BtAudio.acquire(ctx);
            if (err != null) {
                note(err, true);
                return;
            }
        }
        int minBuf = AudioTrack.getMinBufferSize(RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT);
        AudioTrack t = new AudioTrack.Builder()
                .setAudioAttributes(attributes())
                .setAudioFormat(new AudioFormat.Builder()
                        .setSampleRate(RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build())
                .setTransferMode(AudioTrack.MODE_STREAM)
                .setBufferSizeInBytes(Math.max(minBuf, RATE / 5 * 2))
                .build();
        route(t, bt);
        abort = false;
        track = t;
        keyed = true;
        keyedText = text;
        post(() -> {
            Listener l = listener;
            if (l != null) l.onTxState(true, text);
        });
        try {
            if (rts) ptt.set(true);
            Thread.sleep(bt ? 150 : 30);   // Bluetooth: give VOX and the link a moment
            t.play();
            int pos = 0, chunk = RATE / 20;
            long lastPost = 0;
            while (pos < pcm.length && !abort) {
                int n = Math.min(chunk, pcm.length - pos);
                int w = t.write(pcm, pos, n);
                if (w < 0) break;
                pos += w;
                long now = SystemClock.elapsedRealtime();
                kbProgress = Math.min(1f, Math.max(0, t.getPlaybackHeadPosition()) / (float) pcm.length);
                if (now - lastPost > 500) {
                    lastPost = now;
                    post(() -> {
                        Listener l = listener;
                        if (l != null) l.onTxState(true, text);
                    });
                }
            }
            // let the buffer drain
            long until = SystemClock.elapsedRealtime() + 2000;
            while (!abort && t.getPlaybackHeadPosition() < pcm.length && SystemClock.elapsedRealtime() < until) {
                kbProgress = Math.min(1f, t.getPlaybackHeadPosition() / (float) pcm.length);
                Thread.sleep(10);
            }
            Thread.sleep(OUTPUT_LATENCY_MS);
        } finally {
            if (rts) ptt.set(false);
            if (bt) BtAudio.release(ctx);
            try {
                t.pause();
                t.flush();
                t.stop();
            } catch (Exception ignored) {
            }
            t.release();
            track = null;
            keyed = false;
            unkeyedAt = SystemClock.elapsedRealtime();
            keyedText = "";
            post(() -> {
                Listener l = listener;
                if (l != null) l.onTxState(false, "");
            });
        }
    }

    private void sendTune() throws InterruptedException {
        int n = RATE * TUNE_SECONDS;
        float[] w = new float[n];
        double step = 2 * Math.PI * txHz / RATE;
        for (int i = 0; i < n; i++) w[i] = (float) Math.sin(step * i);
        play(toPcm(w), "TUNE " + txHz + " Hz", null, Long.MIN_VALUE);
    }

    private short[] toPcm(float[] w) {
        double amp = 32767 * Math.max(0.01, Math.min(1.0, levelPercent / 100.0));
        short[] pcm = new short[w.length];
        for (int i = 0; i < w.length; i++) pcm[i] = (short) Math.round(w[i] * amp);
        return pcm;
    }

    /** Keys up, plays, unkeys. Returns true if it played to the end. */
    private boolean play(short[] pcm, String text, Mode mode, long slot) throws InterruptedException {
        if (btRadio()) return playRadio(pcm, text, mode, slot);
        final boolean rts = rts(), bt = bluetooth();
        if (rts) {
            String err = ptt.open(ctx);
            if (err != null) {
                note(err, true);
                seq.halt();
                return false;
            }
        }
        if (bt) {
            String err = BtAudio.acquire(ctx);
            if (err != null) {
                note(err, true);
                seq.halt();
                return false;
            }
        }
        AudioTrack t = new AudioTrack.Builder()
                .setAudioAttributes(attributes())
                .setAudioFormat(new AudioFormat.Builder()
                        .setSampleRate(RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build())
                .setTransferMode(AudioTrack.MODE_STATIC)
                .setBufferSizeInBytes(pcm.length * 2)
                .build();
        route(t, bt);
        t.write(pcm, 0, pcm.length);
        long durMs = pcm.length * 1000L / RATE;
        abort = false;
        track = t;
        keyed = true;
        keyedText = text;
        post(() -> {
            Listener l = listener;
            if (l != null) l.onTxState(true, text);
        });
        if (mode != null) Receiver.get().addTx(mode, slot * mode.slotMillis(), text, txHz, curTag);
        boolean complete = false;
        try {
            if (rts) ptt.set(true);
            Thread.sleep(20);
            t.play();
            long start = SystemClock.elapsedRealtime();
            AudioDeviceInfo out = t.getRoutedDevice();
            if (bt) {
                if (out == null || out.getType() != AudioDeviceInfo.TYPE_BLUETOOTH_SCO) {
                    note("Transmit audio is going to the phone, not the Bluetooth radio", true);
                }
            } else if (out == null || (out.getType() != AudioDeviceInfo.TYPE_USB_DEVICE && out.getType() != AudioDeviceInfo.TYPE_USB_HEADSET)) {
                note("Transmit audio is going to the phone, not the DigiRig", true);
            }
            long end = start + durMs + OUTPUT_LATENCY_MS;
            while (SystemClock.elapsedRealtime() < end && !abort) {
                if (t.getPlaybackHeadPosition() >= pcm.length && SystemClock.elapsedRealtime() >= start + durMs) break;
                Thread.sleep(5);
            }
            complete = !abort;
        } finally {
            if (rts) ptt.set(false);
            if (bt) BtAudio.release(ctx);
            try {
                t.stop();
            } catch (Exception ignored) {
            }
            t.release();
            track = null;
            keyed = false;
            unkeyedAt = SystemClock.elapsedRealtime();
            keyedText = "";
            post(() -> {
                Listener l = listener;
                if (l != null) l.onTxState(false, "");
            });
        }
        return complete;
    }

    /** Radio audio over Bluetooth (CONFIG: Radio link). PTT is then the radio's VOX. */
    boolean bluetooth() {
        return ctx != null && BtAudio.selected(ctx);
    }

    /** Key the radio with the DigiRig's RTS line? Never over Bluetooth. */
    private boolean rts() {
        return useRts && !bluetooth() && !btRadio();
    }

    /** BTech / Radioddity / Vero radio over its own Bluetooth audio channel: sending audio keys it. */
    boolean btRadio() {
        return ctx != null && BtRadio.selected(ctx);
    }

    /** 48 kHz -> 32 kHz for the radio (2 out for every 3 in; the audio is all below 3 kHz). */
    static short[] to32k(short[] p) {
        int n = (int) ((long) p.length * 2 / 3);
        short[] out = new short[n];
        for (int i = 0; i < n; i++) {
            double x = i * 1.5;
            int k = (int) x;
            double f = x - k;
            int a = p[Math.min(k, p.length - 1)], b = p[Math.min(k + 1, p.length - 1)];
            out[i] = (short) Math.round(a + (b - a) * f);
        }
        return out;
    }

    private boolean playRadio(short[] pcm, String text, Mode mode, long slot) {
        BtRadio radio = BtRadio.get();
        String err = radio.acquire(ctx);
        if (err != null) {
            note(err, true);
            seq.halt();
            return false;
        }
        short[] p32 = to32k(pcm);
        abort = false;
        keyed = true;
        keyedText = text;
        post(() -> {
            Listener l = listener;
            if (l != null) l.onTxState(true, text);
        });
        if (mode != null) Receiver.get().addTx(mode, slot * mode.slotMillis(), text, txHz, curTag);
        boolean ok;
        try {
            ok = radio.transmit(p32, 1000, () -> abort);
            if (!ok) note("Bluetooth link to the radio dropped while sending", true);
        } finally {
            radio.release();
            keyed = false;
            unkeyedAt = SystemClock.elapsedRealtime();
            keyedText = "";
            post(() -> {
                Listener l = listener;
                if (l != null) l.onTxState(false, "");
            });
        }
        return ok && !abort;
    }

    private AudioAttributes attributes() {
        if (bluetooth()) {
            return new AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build();
        }
        return new AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                .build();
    }

    private void route(AudioTrack t, boolean bt) {
        AudioDeviceInfo d;
        if (bt) d = BtAudio.find((AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE), AudioManager.GET_DEVICES_OUTPUTS);
        else d = findUsbOutput();
        if (d != null) t.setPreferredDevice(d);
    }

    private AudioDeviceInfo findUsbOutput() {
        AudioManager am = (AudioManager) ctx.getSystemService(Context.AUDIO_SERVICE);
        for (AudioDeviceInfo d : am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)) {
            int t = d.getType();
            if (t == AudioDeviceInfo.TYPE_USB_DEVICE || t == AudioDeviceInfo.TYPE_USB_HEADSET) return d;
        }
        return null;
    }

    private void note(String text, boolean bad) {
        post(() -> {
            Listener l = listener;
            if (l != null) l.onTxNote(text, bad);
        });
    }

    private void post(Runnable r) {
        main.post(r);
    }

    // ------------------------------------------------------------ Sequencer.Listener

    @Override
    public void onLog(Sequencer.Qso q) {
        if (q.myPark.isEmpty()) q.myPark = myPark;
        QsoLog.append(ctx, q);
        post(() -> {
            Listener l = listener;
            if (l != null) l.onLogged(q);
        });
    }

    @Override
    public void onNote(String text) {
        note(text, false);
    }
}
