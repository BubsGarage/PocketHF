package com.bubsgarage.pockethf.core;

/** A keyboard-mode receiver (CW, RTTY, PSK31): 12 kHz audio in, text out. */
public interface Modem {
    interface Sink {
        void onText(String text);
    }

    String name();

    void setSink(Sink s);

    /** Feed audio. Decoded text goes to the sink, from the calling thread. */
    void process(float[] x, int n);

    /** Audio frequency being decoded (for RTTY: the centre between mark and space). */
    double tone();

    /** Tune to f. lock: the operator picked this signal, so stay near it. */
    void tuneTo(double f, boolean lock);

    boolean locked();

    void unlock();

    /** One-line status for the screen, like " 712 Hz 18 WPM +6 dB". */
    String status();

    /** True while a real signal is being copied (for the "COPY" light). */
    boolean copying();
}
