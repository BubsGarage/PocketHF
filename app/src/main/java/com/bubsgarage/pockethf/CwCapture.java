package com.bubsgarage.pockethf;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;

/**
 * Records exactly what the CW decoder hears (12 kHz mono, after the resampler) to a WAV file,
 * so a bad copy can be replayed into the decoder on the computer:
 * java -cp /tmp/hf CwReplay cw-....wav "WHAT WAS SENT".
 */
final class CwCapture {
    private static volatile CwCapture active;

    private final File file;
    private final int rate, maxSamples;
    private final FileOutputStream out;
    private final byte[] buf = new byte[8192];
    private int samples;

    private CwCapture(File file, int rate, int seconds) throws IOException {
        this.file = file;
        this.rate = rate;
        maxSamples = rate * seconds;
        out = new FileOutputStream(file);
        out.write(new byte[44]);   // header filled in at the end
    }

    /** Starts a recording; returns the file, or null if it couldn't be opened. */
    static File start(File dir, int rate, int seconds) {
        stop();
        if (dir == null) return null;
        dir.mkdirs();
        String name = "cw-" + new java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(new java.util.Date()) + ".wav";
        try {
            CwCapture c = new CwCapture(new File(dir, name), rate, seconds);
            active = c;
            return c.file;
        } catch (IOException e) {
            return null;
        }
    }

    static boolean recording() {
        return active != null;
    }

    /** From the audio thread: the samples given to the CW decoder. */
    static void feed(float[] x, int n) {
        CwCapture c = active;
        if (c == null) return;
        synchronized (c) {
            int k = 0;
            for (int i = 0; i < n && c.samples < c.maxSamples; i++, c.samples++) {
                int v = Math.round(Math.max(-1f, Math.min(1f, x[i])) * 32767);
                c.buf[k++] = (byte) v;
                c.buf[k++] = (byte) (v >> 8);
                if (k == c.buf.length) {
                    c.write(k);
                    k = 0;
                }
            }
            if (k > 0) c.write(k);
            if (c.samples >= c.maxSamples) stop();
        }
    }

    private void write(int k) {
        try {
            out.write(buf, 0, k);
        } catch (IOException e) {
            stop();
        }
    }

    /** Ends the recording (if any) and returns its file. */
    static File stop() {
        CwCapture c = active;
        active = null;
        if (c == null) return null;
        synchronized (c) {
            try {
                c.out.close();
                try (RandomAccessFile f = new RandomAccessFile(c.file, "rw")) {
                    int data = c.samples * 2;
                    f.write(header(c.rate, data));
                }
            } catch (IOException ignored) {
            }
        }
        return c.file;
    }

    static byte[] header(int rate, int dataBytes) {
        java.nio.ByteBuffer b = java.nio.ByteBuffer.allocate(44).order(java.nio.ByteOrder.LITTLE_ENDIAN);
        b.put("RIFF".getBytes()).putInt(36 + dataBytes).put("WAVE".getBytes());
        b.put("fmt ".getBytes()).putInt(16).putShort((short) 1).putShort((short) 1).putInt(rate).putInt(rate * 2)
                .putShort((short) 2).putShort((short) 16);
        b.put("data".getBytes()).putInt(dataBytes);
        return b.array();
    }
}
