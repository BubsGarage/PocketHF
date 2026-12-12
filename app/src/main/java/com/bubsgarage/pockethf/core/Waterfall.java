package com.bubsgarage.pockethf.core;

/**
 * Turns one slot of 12 kHz audio into the time/frequency power map the FT8 and FT4 decoders search.
 * Ported from ft8_lib common/monitor.c (MIT License, Copyright (c) 2018 Karlis Goba).
 *
 * The map is oversampled 2x in time and 2x in frequency, and stored as half-dB steps in bytes
 * (0..255 = -120..+7.5 dB), exactly as ft8_lib keeps it.
 */
public final class Waterfall {
    public static final int SAMPLE_RATE = 12000;
    public static final float F_MIN = 200f, F_MAX = 3000f;
    static final int TIME_OSR = 2, FREQ_OSR = 2;

    public final Mode mode;
    final int blockSize;       // samples per symbol
    final int subblockSize;
    final int nfft;
    final int minBin, maxBin;  // in units of the tone spacing
    final int numBins;
    final int maxBlocks;
    final int blockStride;
    final byte[] mag;          // [block][timeSub][freqSub][bin]
    int numBlocks;

    private final float[] window;
    private final float[] lastFrame;
    private final float[] re, im;
    private final Fft fft;

    public Waterfall(Mode mode) {
        this.mode = mode;
        blockSize = (int) (SAMPLE_RATE * mode.symbolPeriod);
        subblockSize = blockSize / TIME_OSR;
        nfft = blockSize * FREQ_OSR;
        float fftNorm = 2.0f / nfft;
        window = new float[nfft];
        for (int i = 0; i < nfft; ++i) {
            float x = (float) Math.sin(Math.PI * i / nfft);
            window[i] = fftNorm * x * x;
        }
        lastFrame = new float[nfft];
        re = new float[nfft];
        im = new float[nfft];
        fft = new Fft(nfft);
        maxBlocks = (int) (mode.slotTime / mode.symbolPeriod);
        minBin = (int) (F_MIN * mode.symbolPeriod);
        maxBin = (int) (F_MAX * mode.symbolPeriod) + 1;
        numBins = maxBin - minBin;
        blockStride = TIME_OSR * FREQ_OSR * numBins;
        mag = new byte[maxBlocks * blockStride];
    }

    public int blockSize() {
        return blockSize;
    }

    public int numBlocks() {
        return numBlocks;
    }

    public boolean full() {
        return numBlocks >= maxBlocks;
    }

    /** Start a new slot. */
    public void reset() {
        numBlocks = 0;
        java.util.Arrays.fill(lastFrame, 0f);
    }

    /** Feed exactly blockSize() samples (12 kHz, roughly -1..1). */
    public void process(float[] frame, int off) {
        if (numBlocks >= maxBlocks) return;
        int offset = numBlocks * blockStride;
        int framePos = off;
        for (int timeSub = 0; timeSub < TIME_OSR; ++timeSub) {
            System.arraycopy(lastFrame, subblockSize, lastFrame, 0, nfft - subblockSize);
            for (int pos = nfft - subblockSize; pos < nfft; ++pos) lastFrame[pos] = frame[framePos++];
            for (int pos = 0; pos < nfft; ++pos) {
                re[pos] = window[pos] * lastFrame[pos];
                im[pos] = 0f;
            }
            fft.forward(re, im);
            for (int freqSub = 0; freqSub < FREQ_OSR; ++freqSub) {
                for (int bin = minBin; bin < maxBin; ++bin) {
                    int src = bin * FREQ_OSR + freqSub;
                    float mag2 = re[src] * re[src] + im[src] * im[src];
                    float db = 10.0f * (float) Math.log10(1e-12f + mag2);
                    int scaled = (int) (2 * db + 240);
                    mag[offset++] = (byte) (scaled < 0 ? 0 : (scaled > 255 ? 255 : scaled));
                }
            }
        }
        ++numBlocks;
    }

    /** Copy for decoding on another thread while this one keeps filling. */
    public Waterfall snapshot() {
        Waterfall w = new Waterfall(mode, this);
        return w;
    }

    private Waterfall(Mode mode, Waterfall src) {
        this.mode = mode;
        blockSize = src.blockSize;
        subblockSize = src.subblockSize;
        nfft = src.nfft;
        minBin = src.minBin;
        maxBin = src.maxBin;
        numBins = src.numBins;
        maxBlocks = src.maxBlocks;
        blockStride = src.blockStride;
        mag = src.mag.clone();
        numBlocks = src.numBlocks;
        window = null;
        lastFrame = null;
        re = im = null;
        fft = null;
    }

    int magInt(int index) {
        return mag[index] & 0xFF;
    }

    float magDb(int index) {
        return (mag[index] & 0xFF) * 0.5f - 120.0f;
    }
}
