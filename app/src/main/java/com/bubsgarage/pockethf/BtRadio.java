package com.bubsgarage.pockethf;

import android.annotation.SuppressLint;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.BluetoothManager;
import android.bluetooth.BluetoothSocket;
import android.content.Context;
import android.os.ParcelUuid;
import android.os.SystemClock;
import android.util.Log;

import com.bubsgarage.pockethf.core.Sbc;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Radio audio over Bluetooth for BTech UV-Pro / UV-50Pro / GMRS-Pro, Radioddity GA-5WB and Vero
 * VR-N76 (the same radio inside): the radio's own "BS AOC" audio channel, an RFCOMM socket that
 * carries SBC audio both ways. Receive audio comes in whenever the radio's squelch is open;
 * sending audio keys the radio, and the END frame unkeys it, so no VOX or PTT line is needed.
 * Channel and connect order follow HTCommander (Ylian Saint-Hilaire, Apache-2.0).
 */
final class BtRadio {
    private static final String TAG = "PocketHF";
    static final UUID AUDIO_UUID = UUID.fromString("39144315-32FA-40DB-85ED-FBFEBA2D86E6");
    static final String LINK = "btech";             // BtAudio.KEY_LINK value
    static final String KEY_ADDR = "btechAddr";
    /** Rough time from the radio's speaker-side audio to our phone (Bluetooth buffering). */
    static final int LATENCY_MS = 150;
    /** Audio held back when it starts, to ride out late packets (added to the latency below). */
    static final int JITTER_MS = 150;
    private boolean primed;

    private static final BtRadio INSTANCE = new BtRadio();

    static BtRadio get() {
        return INSTANCE;
    }

    private BtRadio() {}

    static boolean selected(Context c) {
        return LINK.equals(c.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE).getString(BtAudio.KEY_LINK, "usb"));
    }

    // ------------------------------------------------------------ finding the radio
    static final class Found {
        final String address, name;

        Found(String address, String name) {
            this.address = address;
            this.name = name;
        }
    }

    private static BluetoothAdapter adapter(Context c) {
        BluetoothManager bm = (BluetoothManager) c.getSystemService(Context.BLUETOOTH_SERVICE);
        return bm == null ? null : bm.getAdapter();
    }

    /** Paired radios that have the audio channel (or, before Android knows their services, a radio-like name). */
    @SuppressLint("MissingPermission")
    static List<Found> paired(Context c) {
        List<Found> out = new ArrayList<>();
        BluetoothAdapter a = adapter(c);
        if (a == null) return out;
        try {
            for (BluetoothDevice d : a.getBondedDevices()) {
                String name = d.getName() == null ? d.getAddress() : d.getName();
                boolean hasAudio = false;
                ParcelUuid[] us = d.getUuids();
                if (us != null) for (ParcelUuid u : us) if (AUDIO_UUID.equals(u.getUuid())) hasAudio = true;
                String n = name.toUpperCase(Locale.US);
                boolean looksRight = n.contains("UV-P") || n.contains("UV-50") || n.contains("GMRS-P") || n.contains("GA-5")
                        || n.contains("VR-N7") || n.contains("N76") || n.contains("RADIODDITY") || n.contains("VERO");
                if (hasAudio || looksRight) out.add(new Found(d.getAddress(), name));
            }
        } catch (SecurityException e) {
            Log.w(TAG, "bonded", e);
        }
        return out;
    }

    // ------------------------------------------------------------ connection
    private volatile BluetoothSocket socket;
    private volatile boolean connecting, cancelled;
    private volatile BluetoothSocket trying;       // the attempt in progress, so a handoff can cut it short
    private volatile String address = "";
    private InputStream in;
    private OutputStream outStream;
    private Thread reader;
    private volatile boolean open;
    private String name = "";
    private final Sbc.Decoder decoder = new Sbc.Decoder();
    private final Sbc.Encoder encoder = new Sbc.Encoder();
    private int users;

    // receive ring buffer, 32 kHz
    private final short[] ring = new short[Sbc.RATE * 2];
    private int rHead, rCount;
    private final Object ringLock = new Object();
    private volatile long lastAudioAt;

    String name() {
        return name;
    }

    boolean isOpen() {
        return open;
    }

    /** Connects (counted: receive and transmit share it). Returns null or what went wrong. */
    @SuppressLint("MissingPermission")
    synchronized String acquire(Context c) {
        if (open) {
            users++;
            return null;
        }
        BluetoothAdapter a = adapter(c);
        if (a == null || !a.isEnabled()) return "Bluetooth is off";
        String addr = c.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE).getString(KEY_ADDR, "");
        if (addr.isEmpty()) {
            List<Found> f = paired(c);
            if (f.isEmpty()) return "No BTech / Radioddity / Vero radio paired. Pair it in Android's Bluetooth settings.";
            addr = f.get(0).address;
        }
        BluetoothDevice dev;
        try {
            dev = a.getRemoteDevice(addr);
            name = dev.getName() == null ? addr : dev.getName();
            address = addr;
        } catch (RuntimeException e) {
            return "Bad radio address " + addr;
        }
        try {
            a.cancelDiscovery();
        } catch (SecurityException ignored) {
        }
        String taken = RadioHandoff.claimQuietly(c, addr, name);
        if (taken != null) return taken;
        BluetoothSocket s;
        cancelled = false;
        connecting = true;
        RadioHandoff.setHolder(handoff);
        CommanderHost.radio = handoff;
        CommanderLink.watch(c);
        try {
            s = connect(dev);
            if (s != null && cancelled) {
                try {
                    s.close();
                } catch (IOException ignored) {
                }
                s = null;
            }
            socket = s;
        } finally {
            connecting = false;
        }
        if (cancelled) return "Stopped";
        if (s == null) return "Couldn't reach " + name + "'s audio channel. Is it on, in range, and not busy with another app?";
        try {
            in = s.getInputStream();
            outStream = s.getOutputStream();
        } catch (IOException e) {
            close();
            return "Bluetooth audio failed: " + e.getMessage();
        }
        open = true;
        users = 1;
        synchronized (ringLock) {
            rHead = rCount = 0;
        }
        reader = new Thread(this::readLoop, "pockethf-btradio");
        reader.start();
        return null;
    }

    /** Lets the other HRL apps take the Bluetooth radio (RadioHandoff). */
    private final RadioHandoff.Holder handoff = new RadioHandoff.Holder() {
        @Override
        public boolean holding() {
            return connecting || socket != null;
        }

        @Override
        public String address() {
            return address;
        }

        @Override
        public String name() {
            return name;
        }

        @Override
        public String busy() {
            TxEngine tx = TxEngine.get();
            if (tx.keyed()) return "transmitting";
            if (tx.seq().active()) return tx.seq().cqMode() ? "calling CQ" : "in a contact";
            return tx.busy() ? "about to transmit" : null;
        }

        @Override
        public boolean locked() {
            return false;
        }

        @Override
        public void release(Context c) {
            cancelled = true;
            BluetoothSocket t = connecting ? trying : null;
            if (t != null) {
                try {
                    t.close();
                } catch (IOException ignored) {
                }
            }
            TxEngine.get().halt();
            Receiver.get().stop();
            ReceiverService.stop(c);
        }
    };

    synchronized void release() {
        if (users == 0) return;
        if (--users > 0) return;
        close();
    }

    private synchronized void close() {
        open = false;
        try {
            if (socket != null) socket.close();
        } catch (IOException ignored) {
        }
        socket = null;
        in = null;
        outStream = null;
        users = 0;
    }

    /** SDP lookup of the audio service first (insecure, as the radio wants), then fixed channels. */
    @SuppressLint("MissingPermission")
    private BluetoothSocket connect(BluetoothDevice dev) {
        BluetoothSocket s;
        if ((s = attempt(() -> dev.createInsecureRfcommSocketToServiceRecord(AUDIO_UUID))) != null) return s;
        if (cancelled) return null;
        if ((s = attempt(() -> dev.createRfcommSocketToServiceRecord(AUDIO_UUID))) != null) return s;
        return null;
    }

    private interface SocketMaker {
        BluetoothSocket make() throws Exception;
    }

    private BluetoothSocket attempt(SocketMaker m) {
        BluetoothSocket s = null;
        try {
            s = m.make();
            trying = s;
            if (cancelled) throw new IOException("stopped");
            s.connect();
            return s;
        } catch (Exception e) {
            Log.w(TAG, "radio audio connect: " + e);
            try {
                if (s != null) s.close();
            } catch (IOException ignored) {
            }
            SystemClock.sleep(250);
            return null;
        }
    }

    private void readLoop() {
        byte[] buf = new byte[2048];
        Sbc.PcmSink sink = (pcm, n, rate) -> {
            if (rate != Sbc.RATE) return;   // the radio sends 32 kHz; anything else is unexpected
            lastAudioAt = SystemClock.elapsedRealtime();
            synchronized (ringLock) {
                for (int i = 0; i < n; i++) {
                    ring[(rHead + rCount) % ring.length] = pcm[i];
                    if (rCount < ring.length) rCount++;
                    else rHead = (rHead + 1) % ring.length;   // overflow: drop the oldest
                }
            }
        };
        try {
            InputStream is = in;
            while (open && is != null) {
                int n = is.read(buf);
                if (n < 0) break;
                decoder.feed(buf, n, sink);
            }
        } catch (IOException e) {
            if (open) Log.w(TAG, "radio audio read: " + e);
        }
        open = false;
    }

    // ------------------------------------------------------------ receive, paced by the wall clock
    private long paceStart = -1, produced;

    /**
     * Fills buf with the next n samples of receive audio at 32 kHz, returning at the pace of real
     * time. When the radio's squelch is closed it sends nothing, and this gives silence, so the
     * slot timing keeps going. Returns -1 when the link has dropped.
     */
    int read(short[] buf, int n) {
        if (paceStart < 0) {
            paceStart = SystemClock.elapsedRealtime();
            produced = 0;
        }
        long due = paceStart + (produced + n) * 1000L / Sbc.RATE;
        long wait = due - SystemClock.elapsedRealtime();
        if (wait > 0) SystemClock.sleep(wait);
        if (!open) return -1;
        synchronized (ringLock) {
            // keep the backlog short: more than ~0.4 s queued means we're behind the radio
            int max = Sbc.RATE * 2 / 5;
            if (rCount > max + n) {
                int drop = rCount - max;
                rHead = (rHead + drop) % ring.length;
                rCount -= drop;
            }
            // Jitter buffer: when audio starts after a quiet spell, hold it until JITTER_MS has
            // arrived, so a late Bluetooth packet doesn't punch a silent hole in a CW dash (or an
            // FT8 tone) and shift everything after it. Output is silence meanwhile, which it was anyway.
            if (rCount == 0) primed = false;
            else if (!primed && (rCount >= Sbc.RATE * JITTER_MS / 1000
                    || SystemClock.elapsedRealtime() - lastAudioAt > 100)) primed = true;   // a short burst that already ended
            int take = primed ? Math.min(n, rCount) : 0;
            for (int i = 0; i < take; i++) buf[i] = ring[(rHead + i) % ring.length];
            rHead = (rHead + take) % ring.length;
            rCount -= take;
            for (int i = take; i < n; i++) buf[i] = 0;
        }
        produced += n;
        return n;
    }

    /** Wall-clock time (ms) of the first sample of the block read() just gave. */
    double firstMsOfLast(int n) {
        return System.currentTimeMillis() - n * 1000.0 / Sbc.RATE - LATENCY_MS - JITTER_MS;
    }

    void resetPacing() {
        paceStart = -1;
    }

    /** True if the radio has sent audio in the last few seconds (squelch open). */
    boolean hearing() {
        return SystemClock.elapsedRealtime() - lastAudioAt < 3000;
    }

    // ------------------------------------------------------------ transmit
    /**
     * Sends 32 kHz PCM to the radio, which keys up while audio arrives. Paced to stay at most
     * leadMs ahead of real time. abort() stops it early. Always sends END afterwards.
     * Returns false if the link failed.
     */
    boolean transmit(short[] pcm, int leadMs, java.util.function.BooleanSupplier abort) {
        OutputStream os = outStream;
        if (!open || os == null) return false;
        long start = SystemClock.elapsedRealtime();
        int sent = 0, chunk = Sbc.SAMPLES_PER_FRAME * 6 * 4;   // ~96 ms per write
        int[] ns = new int[1];
        short[] part = new short[chunk];
        boolean ok = true;
        try {
            for (int off = 0; off < pcm.length && !abort.getAsBoolean(); off += chunk) {
                int n = Math.min(chunk, pcm.length - off);
                System.arraycopy(pcm, off, part, 0, n);
                if (n < chunk) java.util.Arrays.fill(part, n, chunk, (short) 0);   // pad the last frame
                long due = start + (long) sent * 1000 / Sbc.RATE - leadMs;
                long wait = due - SystemClock.elapsedRealtime();
                if (wait > 0) SystemClock.sleep(wait);
                byte[] b = encoder.packets(part, chunk, ns);
                os.write(b);
                sent += ns[0];
            }
            os.flush();
            // let the radio play out what it has buffered before telling it to stop
            long end = start + (long) sent * 1000 / Sbc.RATE;
            while (SystemClock.elapsedRealtime() < end && !abort.getAsBoolean()) SystemClock.sleep(20);
        } catch (IOException e) {
            Log.w(TAG, "radio audio write: " + e);
            ok = false;
        } finally {
            try {
                if (os != null) {
                    os.write(Sbc.END);
                    os.flush();
                    SystemClock.sleep(60);
                    os.write(Sbc.END);   // a second END, as HTCommander/benlink do: the radio doesn't ACK it
                    os.flush();
                }
            } catch (IOException ignored) {
            }
        }
        return ok;
    }
}
