package com.bubsgarage.pockethf.core;

/**
 * Converts the phone's capture rate (48000, 44100, 22050 or 16000 Hz, or 8000 Hz from Bluetooth)
 * to the 12000 Hz the decoders use: a windowed-sinc low-pass at 4.8 kHz, then linear interpolation at the new rate.
 * After the low-pass the signal has nothing near 6 kHz, so the interpolation adds no aliasing
 * that matters for FT8/FT4 (all of it lives below 3 kHz).
 */
public final class Resampler {
    public static final int OUT_RATE = 12000;
    private static final int TAPS = 63;

    private final int inRate;
    private final double step;          // input samples per output sample
    private final float[] taps = new float[TAPS];
    private final float[] hist = new float[TAPS];
    private int histPos = 0;
    private double nextOut = 0;          // position of the next output sample, in input samples
    private long inCount = 0;            // input samples seen
    private float prevFiltered = 0, lastFiltered = 0;

    public Resampler(int inRate) {
        this.inRate = inRate;
        this.step = inRate / (double) OUT_RATE;
        double fc = Math.min(4800.0, 0.45 * inRate) / inRate;   // cutoff as a fraction of the input rate (8 kHz Bluetooth: 3.6 kHz)
        double sum = 0;
        for (int i = 0; i < TAPS; i++) {
            int m = i - (TAPS - 1) / 2;
            double sinc = m == 0 ? 2 * Math.PI * fc : Math.sin(2 * Math.PI * fc * m) / m;
            double w = 0.42 - 0.5 * Math.cos(2 * Math.PI * i / (TAPS - 1)) + 0.08 * Math.cos(4 * Math.PI * i / (TAPS - 1));
            taps[i] = (float) (sinc * w);
            sum += taps[i];
        }
        for (int i = 0; i < TAPS; i++) taps[i] /= (float) sum;
    }

    public int inRate() {
        return inRate;
    }

    /** Filter delay in input samples (the 12 kHz output lags the input by this much). */
    public int delay() {
        return (TAPS - 1) / 2;
    }

    /**
     * Feeds n 16-bit samples; writes 12 kHz floats (about -1..1) to out and returns how many.
     * out must hold at least n * 12000 / inRate + 2.
     */
    public int process(short[] in, int n, float[] out) {
        int w = 0;
        for (int i = 0; i < n; i++) {
            hist[histPos] = in[i] / 32768f;
            histPos = (histPos + 1) % TAPS;
            float acc = 0;
            int p = histPos;
            for (int k = 0; k < TAPS; k++) {
                acc += taps[k] * hist[p];
                p = p + 1 == TAPS ? 0 : p + 1;
            }
            prevFiltered = lastFiltered;
            lastFiltered = acc;
            // output samples that fall between input samples inCount-1 and inCount
            while (nextOut <= inCount) {
                double frac = nextOut - (inCount - 1);
                out[w++] = (float) (prevFiltered + (lastFiltered - prevFiltered) * Math.max(0, Math.min(1, frac)));
                nextOut += step;
            }
            inCount++;
        }
        return w;
    }
}
