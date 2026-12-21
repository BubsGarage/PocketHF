package com.bubsgarage.pockethf;

import com.bubsgarage.pockethf.core.Resampler;
import com.bubsgarage.pockethf.core.WwvDecoder;

import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * One "set the clock from WWV" listen: the receiver feeds it 12 kHz audio with the phone's own
 * timestamps, and every few seconds the decoder looks for the ticks and the minute tone. On a
 * good reading it sets PocketHF's clock offset (the phone's clock is left alone) and ends.
 * Decoder from GPS UTC Clock by Robert Russo, Doodle comms (MIT).
 */
final class WwvSync {
    static final int MAX_SECONDS = 150, FRACTION_OK_AFTER_S = 75;
    private static final ExecutorService worker = Executors.newSingleThreadExecutor(r -> new Thread(r, "pockethf-wwv"));

    private final WwvDecoder dec = new WwvDecoder(Resampler.OUT_RATE, MAX_SECONDS);
    private final String grid;
    private final AtomicBoolean busy = new AtomicBoolean();
    private volatile boolean done;
    private long sinceCheck;

    WwvSync(String grid) {
        this.grid = grid == null ? "" : grid;
    }

    boolean done() {
        return done;
    }

    /** From the audio thread: samples and the phone wall-clock time (ms, no PocketHF offset) of the first. */
    void feed(float[] s, int n, double phoneMs) {
        if (done) return;
        dec.add(s, n, phoneMs);
        sinceCheck += n;
        if (sinceCheck < 5L * Resampler.OUT_RATE && !dec.full()) return;
        sinceCheck = 0;
        if (!busy.compareAndSet(false, true)) return;
        final boolean last = dec.full();
        worker.execute(() -> {
            try {
                WwvDecoder.Result r = dec.analyse(grid, 0);
                if (done) return;
                int heard = (int) dec.secondsHeard();
                if (r.ok && (r.minuteFound || heard >= FRACTION_OK_AFTER_S)) {
                    done = true;
                    Clock.wwvResult(r);
                } else if (last) {
                    done = true;
                    Clock.wwvFailed(r.ok ? "no minute tone heard" : r.reason);
                } else {
                    Clock.wwvProgress(heard, r.ok ? "ticks found, waiting for the minute tone" : r.reason);
                }
            } finally {
                busy.set(false);
            }
        });
    }
}
