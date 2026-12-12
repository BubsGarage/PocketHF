package com.bubsgarage.pockethf.core;

import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Lines 12 kHz audio up with the FT8 (15 s), FT4 (7.5 s) or JS8 (6-30 s) UTC time slots, builds each slot's
 * waterfall as the audio arrives, and decodes it on a background thread when the slot is over.
 * Android-free so it can be tested on a desktop.
 */
public final class SlotEngine {

    public interface Listener {
        /** Called on the decode thread. */
        void onDecodes(Mode mode, long slotStartUtc, List<FtxDecoder.Decode> decodes, long decodeMs);

        /** JS8 periods come here instead. Called on the decode thread. */
        default void onJs8(Mode mode, long slotStartUtc, List<Js8.Frame> frames, long decodeMs) {}
    }

    private static final int RATE = Waterfall.SAMPLE_RATE;
    /** A jump bigger than this between the audio clock and UTC re-aligns to the slot grid. */
    private static final double RESYNC_MS = 120;

    private final Listener listener;
    private final ExecutorService decoder = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "ftx-decode");
        t.setPriority(Thread.NORM_PRIORITY - 1);
        return t;
    });
    private final FtxMessage.CallHash hash = new FtxMessage.CallHash();

    private Mode mode;
    private Waterfall wf;
    private float[] block;
    private int blockFill;
    private int slotSamples;
    private long slotIndex = Long.MIN_VALUE;
    private int pos;                    // samples into the current slot
    private double expectedNextMs = Double.NaN;
    private boolean decodedThisSlot;
    private volatile boolean busy;

    public SlotEngine(Mode mode, Listener listener) {
        this.listener = listener;
        setMode(mode);
    }

    public synchronized void setMode(Mode m) {
        mode = m;
        wf = new Waterfall(m);
        block = new float[wf.blockSize()];
        slotSamples = Math.round(m.slotTime * RATE);
        slotIndex = Long.MIN_VALUE;
        expectedNextMs = Double.NaN;
    }

    public synchronized Mode mode() {
        return mode;
    }

    public FtxMessage.CallHash callHash() {
        return hash;
    }

    /** Fraction of the current slot elapsed (0..1), for a progress bar. */
    public synchronized float slotProgress() {
        return slotIndex == Long.MIN_VALUE ? 0f : Math.min(1f, pos / (float) slotSamples);
    }

    public boolean decoding() {
        return busy;
    }

    /**
     * Feed n samples at 12 kHz; utcMs is the UTC time (corrected clock) of samples[0].
     */
    public synchronized void feed(float[] samples, int n, double utcMs) {
        double slotMs = mode.slotTime * 1000.0;
        if (slotIndex == Long.MIN_VALUE || Double.isNaN(expectedNextMs) || Math.abs(utcMs - expectedNextMs) > RESYNC_MS) {
            resync(utcMs, slotMs);
        }
        expectedNextMs = utcMs + n * 1000.0 / RATE;
        int i = 0;
        while (i < n) {
            int take = Math.min(n - i, slotSamples - pos);
            push(samples, i, take);
            i += take;
            pos += take;
            if (pos >= slotSamples) endSlot();
        }
    }

    private void resync(double utcMs, double slotMs) {
        long idx = (long) Math.floor(utcMs / slotMs);
        int newPos = (int) Math.round((utcMs - idx * slotMs) * RATE / 1000.0);
        if (newPos >= slotSamples) {
            idx++;
            newPos = 0;
        }
        if (idx != slotIndex) {
            // a new slot: start its waterfall, with silence for whatever we missed at the start
            startSlot(idx);
            // joined too late in the slot for anything to decode: wait for the next one
            if (newPos > slotSamples / 5) decodedThisSlot = true;
            else fillSilence(newPos);
        } else if (newPos > pos) {
            if (!decodedThisSlot) fillSilence(newPos - pos);   // audio dropped out: keep the timing right
        } else {
            // the clock stepped back inside this slot: drop the overlap, keep going
            int back = pos - newPos;
            blockFill = Math.max(0, blockFill - back);
        }
        pos = newPos;
    }

    private void startSlot(long idx) {
        slotIndex = idx;
        wf.reset();
        blockFill = 0;
        pos = 0;
        decodedThisSlot = false;
    }

    private void fillSilence(int n) {
        while (n > 0) {
            int take = Math.min(n, block.length - blockFill);
            java.util.Arrays.fill(block, blockFill, blockFill + take, 0f);
            blockFill += take;
            n -= take;
            if (blockFill == block.length) flushBlock();
        }
    }

    private void push(float[] s, int off, int n) {
        if (decodedThisSlot) return;   // slot already decoded (or skipped): nothing more to collect
        while (n > 0) {
            int take = Math.min(n, block.length - blockFill);
            System.arraycopy(s, off, block, blockFill, take);
            blockFill += take;
            off += take;
            n -= take;
            if (blockFill == block.length) flushBlock();
        }
    }

    private void flushBlock() {
        blockFill = 0;
        if (wf.full()) return;
        wf.process(block, 0);
        if (wf.full()) decodeNow();
    }

    private void endSlot() {
        if (!decodedThisSlot && wf.numBlocks() > 0) decodeNow();
        startSlot(slotIndex + 1);
    }

    private void decodeNow() {
        if (decodedThisSlot) return;
        decodedThisSlot = true;
        final Waterfall snap = wf.snapshot();
        final long start = (long) (slotIndex * (double) mode.slotMillis());
        final Mode m = mode;
        busy = true;
        if (m.isJs8()) {
            decoder.execute(() -> {
                long t0 = System.nanoTime();
                List<Js8.Frame> f;
                try {
                    f = Js8.decode(snap);
                } catch (RuntimeException e) {
                    f = java.util.Collections.emptyList();
                }
                busy = false;
                listener.onJs8(m, start, f, (System.nanoTime() - t0) / 1000000L);
            });
            return;
        }
        decoder.execute(() -> {
            long t0 = System.nanoTime();
            List<FtxDecoder.Decode> d;
            try {
                d = FtxDecoder.decode(snap, hash);
            } catch (RuntimeException e) {
                d = java.util.Collections.emptyList();
            }
            hash.tick(20);
            busy = false;
            listener.onDecodes(m, start, d, (System.nanoTime() - t0) / 1000000L);
        });
    }

    public void shutdown() {
        decoder.shutdownNow();
    }
}
