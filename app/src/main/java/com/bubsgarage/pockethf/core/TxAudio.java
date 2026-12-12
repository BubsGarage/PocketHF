package com.bubsgarage.pockethf.core;

/** Transmit audio for a keyboard mode, plus where each character starts (for showing progress). */
public final class TxAudio {
    public final float[] samples;
    /** Sample index where each character of the text starts; -1 for characters that aren't sent. */
    public final int[] charStart;

    public TxAudio(float[] samples, int[] charStart) {
        this.samples = samples;
        this.charStart = charStart;
    }
}
