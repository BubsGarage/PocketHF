package com.bubsgarage.pockethf.core;

/**
 * The scrolling waterfall picture: a 2048-point FFT of the 12 kHz audio every 1024 samples
 * (about 12 rows a second), 0..3000 Hz in 5.86 Hz bins. Values are dB.
 */
public final class Spectrum {
    public static final int N = 2048;
    public static final int HOP = 1024;
    public static final float MAX_HZ = 3000f;
    public static final int BINS = (int) (MAX_HZ * N / Waterfall.SAMPLE_RATE);   // 512

    public interface Sink {
        void onRow(float[] db);
    }

    private final Fft fft = new Fft(N);
    private final float[] ring = new float[N];
    private final float[] win = new float[N];
    private final float[] re = new float[N], im = new float[N];
    private int fill = 0, sinceHop = 0;
    private final Sink sink;

    public Spectrum(Sink sink) {
        this.sink = sink;
        for (int i = 0; i < N; i++) {
            double x = Math.sin(Math.PI * i / N);
            win[i] = (float) (x * x);
        }
    }

    public void feed(float[] s, int n) {
        for (int i = 0; i < n; i++) {
            ring[fill] = s[i];
            fill = (fill + 1) % N;
            if (++sinceHop >= HOP) {
                sinceHop = 0;
                row();
            }
        }
    }

    private void row() {
        for (int i = 0; i < N; i++) {
            re[i] = ring[(fill + i) % N] * win[i];
            im[i] = 0;
        }
        fft.forward(re, im);
        float[] db = new float[BINS];
        for (int k = 0; k < BINS; k++) {
            float p = re[k] * re[k] + im[k] * im[k];
            db[k] = (float) (10 * Math.log10(p + 1e-12));
        }
        sink.onRow(db);
    }
}
