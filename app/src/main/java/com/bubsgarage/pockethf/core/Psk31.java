package com.bubsgarage.pockethf.core;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * BPSK31: 31.25 baud, a phase reversal is a 0 and no reversal is a 1, characters in Varicode
 * separated by "00". Varicode table from fldigi (pskvaricode.cxx, G3PLX's original).
 */
public final class Psk31 implements Modem {
    public static final double BAUD = 31.25;

    static final String[] VARICODE = {
            "1010101011", "1011011011", "1011101101", "1101110111", "1011101011", "1101011111", "1011101111", "1011111101",
            "1011111111", "11101111", "11101", "1101101111", "1011011101", "11111", "1101110101", "1110101011",
            "1011110111", "1011110101", "1110101101", "1110101111", "1101011011", "1101101011", "1101101101", "1101010111",
            "1101111011", "1101111101", "1110110111", "1101010101", "1101011101", "1110111011", "1011111011", "1101111111",
            "1", "111111111", "101011111", "111110101", "111011011", "1011010101", "1010111011", "101111111",
            "11111011", "11110111", "101101111", "111011111", "1110101", "110101", "1010111", "110101111",
            "10110111", "10111101", "11101101", "11111111", "101110111", "101011011", "101101011", "110101101",
            "110101011", "110110111", "11110101", "110111101", "111101101", "1010101", "111010111", "1010101111",
            "1010111101", "1111101", "11101011", "10101101", "10110101", "1110111", "11011011", "11111101",
            "101010101", "1111111", "111111101", "101111101", "11010111", "10111011", "11011101", "10101011",
            "11010101", "111011101", "10101111", "1101111", "1101101", "101010111", "110110101", "101011101",
            "101110101", "101111011", "1010101101", "111110111", "111101111", "111111011", "1010111111", "101101101",
            "1011011111", "1011", "1011111", "101111", "101101", "11", "111101", "1011011",
            "101011", "1101", "111101011", "10111111", "11011", "111011", "1111", "111",
            "111111", "110111111", "10101", "10111", "101", "110111", "1111011", "1101011",
            "11011111", "1011101", "111010101", "1010110111", "110111011", "1010110101", "1011010111", "1110110101",
    };
    private static final Map<Integer, Character> DECODE = new HashMap<>();

    static {
        for (int c = 0; c < 128; c++) DECODE.put(Integer.parseInt(VARICODE[c], 2), (char) c);
    }

    private static final int SPS = 16;            // decimated samples per symbol
    private static final int FFT_LEN = 4096;
    private final Fft fft = new Fft(FFT_LEN);
    private final float[] ring = new float[FFT_LEN], fre = new float[FFT_LEN], fim = new float[FFT_LEN];
    private int ringPos, ringCount, sinceAcq;

    private final int fs;
    private final int ns;                         // samples per symbol at fs
    private final int dec;                        // input samples per decimated sample
    private final float[] taps;                   // matched filter, 2 symbols long
    private final float[] bufRe, bufIm;
    private int bp, sinceOut;
    private double freq = 1000, ph;
    private Double lockedTo = null;
    public volatile boolean squelch = true;
    private Sink sink;

    // symbol timing
    private final double[] ampAvg = new double[SPS];
    private int phaseIdx, best;
    private double prevRe = 1, prevIm, quality;
    private int shreg;
    private long symbols, lastCharSym = -1000, heldAt = -1000;
    private final StringBuilder held = new StringBuilder();
    private boolean open;

    public Psk31(int fs) {
        this.fs = fs;
        ns = (int) Math.round(fs / BAUD);
        dec = ns / SPS;
        int L = 2 * ns;
        taps = new float[L];
        double sum = 0;
        for (int i = 0; i < L; i++) {
            taps[i] = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * (i + 0.5) / L));
            sum += taps[i];
        }
        for (int i = 0; i < L; i++) taps[i] = (float) (taps[i] / sum);
        bufRe = new float[L];
        bufIm = new float[L];
    }

    @Override
    public String name() {
        return "PSK31";
    }

    @Override
    public void setSink(Sink s) {
        sink = s;
    }

    @Override
    public double tone() {
        return freq;
    }

    @Override
    public synchronized void tuneTo(double f, boolean lock) {
        freq = f;
        lockedTo = lock ? f : null;
        quality = 0;
        open = false;
    }

    @Override
    public boolean locked() {
        return lockedTo != null;
    }

    @Override
    public synchronized void unlock() {
        lockedTo = null;
    }

    @Override
    public synchronized String status() {
        return String.format(Locale.US, "%6.1f Hz Q%3.0f%%", freq, Math.max(0, quality) * 100);
    }

    @Override
    public boolean copying() {
        return open;
    }

    @Override
    public synchronized void process(float[] x, int cnt) {
        StringBuilder out = new StringBuilder();
        int L = taps.length;
        for (int i = 0; i < cnt; i++) {
            ring[ringPos] = x[i];
            ringPos = (ringPos + 1) % FFT_LEN;
            if (ringCount < FFT_LEN) ringCount++;
            if (++sinceAcq >= fs / 2) {
                sinceAcq = 0;
                if (!open && ringCount == FFT_LEN) acquire();
            }
            double w = 2 * Math.PI * freq / fs;
            ph += w;
            if (ph > 2 * Math.PI) ph -= 2 * Math.PI;
            bufRe[bp] = (float) (x[i] * Math.cos(ph));
            bufIm[bp] = (float) (-x[i] * Math.sin(ph));
            bp = (bp + 1) % L;
            if (++sinceOut < dec) continue;
            sinceOut = 0;
            double re = 0, im = 0;
            for (int k = 0; k < L; k++) {
                int j = (bp + k) % L;
                re += bufRe[j] * taps[k];
                im += bufIm[j] * taps[k];
            }
            // symbol timing: the amplitude peaks at symbol centres (and dips at reversals between them)
            double amp = Math.hypot(re, im);
            ampAvg[phaseIdx] += (open ? 0.015 : 0.06) * (amp - ampAvg[phaseIdx]);   // slow once copying: the clock is steady
            if (phaseIdx == best) symbol(re, im, out);
            phaseIdx = (phaseIdx + 1) % SPS;
            if (phaseIdx == 0) {
                int b = best;
                for (int k = 0; k < SPS; k++) if (ampAvg[k] > ampAvg[b] * (open ? 1.08 : 1.03)) b = k;
                // move one step at a time so a symbol is never skipped or doubled by much
                if (b != best) {
                    int diff = ((b - best) + SPS) % SPS;
                    best = (best + (diff < SPS / 2 ? 1 : SPS - 1)) % SPS;
                }
            }
        }
        if (out.length() > 0 && sink != null) sink.onText(out.toString());
    }

    /** Not copying yet: centre on the signal's energy within 25 Hz of where it was tapped (or is now). */
    private void acquire() {
        for (int i = 0; i < FFT_LEN; i++) {
            double w = 0.5 - 0.5 * Math.cos(2 * Math.PI * i / (FFT_LEN - 1));
            fre[i] = (float) (ring[(ringPos + i) % FFT_LEN] * w);
            fim[i] = 0;
        }
        fft.forward(fre, fim);
        double bin = (double) fs / FFT_LEN;
        double c = lockedTo != null ? lockedTo : freq;
        int k0 = (int) Math.floor((c - 25) / bin), k1 = (int) Math.ceil((c + 25) / bin);
        // noise floor: median power in the 200 Hz around it
        int n0 = Math.max(1, (int) ((c - 200) / bin)), n1 = Math.min(FFT_LEN / 2 - 1, (int) ((c + 200) / bin));
        double[] p = new double[n1 - n0 + 1];
        for (int k = n0; k <= n1; k++) p[k - n0] = fre[k] * fre[k] + fim[k] * fim[k];
        double[] sorted = p.clone();
        java.util.Arrays.sort(sorted);
        double floor = sorted[sorted.length / 2];
        double sw = 0, swf = 0, peak = 0;
        for (int k = Math.max(n0, k0); k <= Math.min(n1, k1); k++) {
            double e = Math.max(0, p[k - n0] - floor);
            sw += e;
            swf += e * k * bin;
            peak = Math.max(peak, p[k - n0]);
        }
        if (sw <= 0 || peak < 6 * floor) return;     // nothing there
        double f = swf / sw;
        if (Math.abs(f - freq) > 1.0) freq = f;
    }

    private void symbol(double re, double im, StringBuilder out) {
        symbols++;
        double dr = re * prevRe + im * prevIm, di = im * prevRe - re * prevIm;   // z * conj(prev)
        prevRe = re;
        prevIm = im;
        double mag2 = dr * dr + di * di;
        if (mag2 < 1e-30) return;
        // BPSK: d is ideally +/- real, so d^2 is real and positive. Its angle is twice the error.
        double q = (dr * dr - di * di) / mag2;
        quality += 0.1 * (q - quality);
        double err = 0.5 * Math.atan2(2 * dr * di, dr * dr - di * di);   // radians per symbol
        // AFC fine tracking, only while actually copying (noise would walk it off); acquire() pulls in
        double gq = Math.max(0, Math.min(1, quality * 1.5));   // ~0 on noise, so it can't wander off
        if (gq > 0) {
            freq += 0.12 * gq * err * BAUD / (2 * Math.PI);
            if (lockedTo != null) freq = Math.max(lockedTo - 30, Math.min(lockedTo + 30, freq));
        }
        if (!open && quality > 0.38) {
            open = true;
            // characters decoded just before the squelch opened are the start of the message
            if (squelch && symbols - heldAt < 14) out.append(held);
            held.setLength(0);
        } else if (open && quality < 0.18) {
            open = false;
        }
        int bit = dr > 0 ? 1 : 0;
        shreg = (shreg << 1) | bit;
        if ((shreg & 3) == 0) {
            int code = shreg >>> 2;
            shreg = 0;
            if (code != 0) {
                Character c = DECODE.get(code);
                if (c != null) {
                    char ch = c;
                    if (ch == '\n' || (ch >= 32 && ch < 127)) {
                        if (!squelch || open) {
                            out.append(ch);
                            lastCharSym = symbols;
                        } else {
                            if (symbols - heldAt > 14) held.setLength(0);
                            held.append(ch);
                            if (held.length() > 2) held.deleteCharAt(0);
                            heldAt = symbols;
                        }
                    }
                }
            }
        } else if (shreg > (1 << 12)) {
            shreg = 0;                                // longer than any code: noise
        }
    }

    // ------------------------------------------------------------ transmit

    /** Text to BPSK31 audio: reversal preamble, the text, then steady carrier postamble. */
    public static TxAudio synthesize(String text, double hz, int rate) {
        StringBuilder bits = new StringBuilder();
        int[] charBit = new int[text.length()];
        for (int k = 0; k < 32; k++) bits.append('0');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '\r') {
                charBit[i] = -1;
                continue;
            }
            if (c >= 128) c = '?';
            charBit[i] = bits.length();
            bits.append(VARICODE[c]).append("00");
        }
        for (int k = 0; k < 32; k++) bits.append('1');
        int ns = (int) Math.round(rate / BAUD);
        int total = (bits.length() + 1) * ns;
        float[] out = new float[total];
        double w = 2 * Math.PI * hz / rate;
        double sign = 1;
        int pos = 0;
        for (int b = 0; b < bits.length(); b++) {
            boolean rev = bits.charAt(b) == '0';
            for (int k = 0; k < ns; k++) {
                double a;
                if (rev) a = sign * Math.cos(Math.PI * k / ns);
                else a = sign;
                out[pos + k] = (float) (a * Math.sin(w * (pos + k)));
            }
            if (rev) sign = -sign;
            pos += ns;
        }
        // last symbol: fade the carrier out
        for (int k = 0; k < ns; k++) out[pos + k] = (float) (sign * Math.cos(0.5 * Math.PI * k / ns) * Math.sin(w * (pos + k)));
        int[] cs = new int[text.length()];
        for (int i = 0; i < cs.length; i++) cs[i] = charBit[i] < 0 ? -1 : charBit[i] * ns;
        return new TxAudio(out, cs);
    }
}
