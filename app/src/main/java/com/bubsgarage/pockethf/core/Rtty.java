package com.bubsgarage.pockethf.core;

import java.util.Locale;

/**
 * Amateur RTTY: 45.45 baud, 170 Hz shift, 5-bit Baudot (US-TTY figures), 1 start bit, 1.5 stop bits.
 * On USB the mark tone is the higher audio tone (mark is the higher RF frequency); "reverse" swaps
 * them. tone() is the centre frequency between mark and space.
 */
public final class Rtty implements Modem {
    public static final double BAUD = 45.45;
    public static final double SHIFT = 170;

    // Baudot, indexed by 5-bit code. '\0' = nothing printable. 0x1B = FIGS, 0x1F = LTRS.
    static final char[] LTRS = {'\0', 'E', '\n', 'A', ' ', 'S', 'I', 'U', '\r', 'D', 'R', 'J', 'N', 'F', 'C', 'K',
            'T', 'Z', 'L', 'W', 'H', 'Y', 'P', 'Q', 'O', 'B', 'G', '\0', 'M', 'X', 'V', '\0'};
    static final char[] FIGS = {'\0', '3', '\n', '-', ' ', '\u0007', '8', '7', '\r', '$', '4', '\'', ',', '!', ':', '(',
            '5', '"', ')', '2', '#', '6', '0', '1', '9', '?', '&', '\0', '.', '/', ';', '\0'};
    static final int CODE_FIGS = 0x1B, CODE_LTRS = 0x1F;

    private final int fs;
    private final double bitLen;
    private double center = 1500;
    private Double lockedTo = null;
    public volatile boolean reverse = false;
    public volatile boolean squelch = true;
    private Sink sink;

    // demod state
    private double phM, phS;
    private final double[] mRe, mIm, sRe, sIm;   // boxcar delay lines
    private int idx;
    private double sumMRe, sumMIm, sumSRe, sumSIm;
    private double prevD = 1, prevMRe, prevMIm, prevSRe, prevSIm;
    private double afc;          // Hz, added to center
    private int state;           // 0 idle, 1 in a character
    private double nextSample;   // sample count of the next bit decision
    private int bitNo, code;
    private long n;
    private boolean figs;
    private double quality;      // running mean of |d| at decision points: ~0.5 noise, ~1 clean RTTY
    private long lastCharAt = -1;

    public Rtty(int fs) {
        this.fs = fs;
        bitLen = fs / BAUD;
        int L = (int) Math.round(bitLen);
        mRe = new double[L];
        mIm = new double[L];
        sRe = new double[L];
        sIm = new double[L];
    }

    @Override
    public String name() {
        return "RTTY";
    }

    @Override
    public void setSink(Sink s) {
        sink = s;
    }

    @Override
    public double tone() {
        return center + afc;
    }

    @Override
    public synchronized void tuneTo(double f, boolean lock) {
        center = f;
        afc = 0;
        lockedTo = lock ? f : null;
        state = 0;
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
        return String.format(Locale.US, "%4.0f Hz Q%3.0f%%%s", tone(), Math.max(0, (quality - 0.5) * 200), reverse ? " REV" : "");
    }

    @Override
    public boolean copying() {
        return quality > 0.72 && n - lastCharAt < fs * 2;
    }

    private double markHz() {
        return tone() + (reverse ? -SHIFT / 2 : SHIFT / 2);
    }

    private double spaceHz() {
        return tone() + (reverse ? SHIFT / 2 : -SHIFT / 2);
    }

    @Override
    public synchronized void process(float[] x, int cnt) {
        StringBuilder out = new StringBuilder();
        int L = mRe.length;
        double wM = 2 * Math.PI * markHz() / fs, wS = 2 * Math.PI * spaceHz() / fs;
        for (int i = 0; i < cnt; i++) {
            double v = x[i];
            phM += wM;
            phS += wS;
            if (phM > 2 * Math.PI) phM -= 2 * Math.PI;
            if (phS > 2 * Math.PI) phS -= 2 * Math.PI;
            double mr = v * Math.cos(phM), mi = -v * Math.sin(phM);
            double sr = v * Math.cos(phS), si = -v * Math.sin(phS);
            sumMRe += mr - mRe[idx];
            sumMIm += mi - mIm[idx];
            sumSRe += sr - sRe[idx];
            sumSIm += si - sIm[idx];
            mRe[idx] = mr;
            mIm[idx] = mi;
            sRe[idx] = sr;
            sIm[idx] = si;
            idx = (idx + 1) % L;
            n++;
            double pm = sumMRe * sumMRe + sumMIm * sumMIm, ps = sumSRe * sumSRe + sumSIm * sumSIm;
            double d = (pm - ps) / (pm + ps + 1e-20);   // +1 mark, -1 space

            // AFC: the boxcar output turns at the offset frequency; follow the dominant tone
            if ((n & 15) == 0) {
                double off;
                if (d > 0.8) off = Math.atan2(sumMIm * prevMRe - sumMRe * prevMIm, sumMRe * prevMRe + sumMIm * prevMIm);
                else if (d < -0.8) off = Math.atan2(sumSIm * prevSRe - sumSRe * prevSIm, sumSRe * prevSRe + sumSIm * prevSIm);
                else off = Double.NaN;
                if (!Double.isNaN(off) && quality > 0.75) {
                    double hz = off * fs / (2 * Math.PI * 16);
                    afc += 0.02 * hz;
                    double lim = lockedTo != null ? 40 : 60;
                    afc = Math.max(-lim, Math.min(lim, afc));
                    wM = 2 * Math.PI * markHz() / fs;
                    wS = 2 * Math.PI * spaceHz() / fs;
                }
                prevMRe = sumMRe;
                prevMIm = sumMIm;
                prevSRe = sumSRe;
                prevSIm = sumSIm;
            }

            if (state == 0) {
                if (prevD >= 0 && d < 0) {          // mark -> space: the middle of the start bit's edge
                    state = 1;
                    bitNo = 0;
                    code = 0;
                    nextSample = n + bitLen / 2;      // start bit's best sample
                }
            } else if (n >= nextSample) {
                quality += 0.05 * (Math.abs(d) - quality);
                if (bitNo == 0) {
                    if (d >= 0) state = 0;            // false start
                } else if (bitNo <= 5) {
                    if (d > 0) code |= 1 << (bitNo - 1);
                } else {
                    state = 0;
                    if (d > 0) {                      // good stop bit
                        char c = decode(code);
                        if (c != 0 && (!squelch || quality > 0.72)) {
                            out.append(c);
                            lastCharAt = n;
                        }
                    }
                }
                bitNo++;
                nextSample += bitLen;
            }
            prevD = d;
        }
        if (out.length() > 0 && sink != null) sink.onText(out.toString());
    }

    private char decode(int c) {
        if (c == CODE_FIGS) {
            figs = true;
            return 0;
        }
        if (c == CODE_LTRS) {
            figs = false;
            return 0;
        }
        char ch = figs ? FIGS[c] : LTRS[c];
        if (ch == ' ') figs = false;                  // unshift on space
        if (ch == '\r' || ch == '\u0007') return 0;
        return ch;
    }

    // ------------------------------------------------------------ transmit

    /** Text to AFSK audio (phase continuous), with LTRS idle before and a CR LF and idle after. */
    public static TxAudio synthesize(String text, double centerHz, boolean reverse, int rate) {
        String up = text.toUpperCase(Locale.US).replace("\r", "");
        java.util.List<int[]> codes = new java.util.ArrayList<>();   // {code, textIndex}
        for (int k = 0; k < 4; k++) codes.add(new int[]{CODE_LTRS, -1});
        boolean figs = false;
        for (int i = 0; i < up.length(); i++) {
            char c = up.charAt(i);
            if (c == '\n') {
                codes.add(new int[]{8, i});            // CR
                codes.add(new int[]{2, -1});           // LF
                continue;
            }
            int l = indexOf(LTRS, c), f = indexOf(FIGS, c);
            if (c == ' ') {
                codes.add(new int[]{4, i});
                figs = false;                          // receivers unshift on space
                continue;
            }
            if (l >= 0) {
                if (figs) codes.add(new int[]{CODE_LTRS, -1});
                figs = false;
                codes.add(new int[]{l, i});
            } else if (f >= 0) {
                if (!figs) codes.add(new int[]{CODE_FIGS, -1});
                figs = true;
                codes.add(new int[]{f, i});
            }
        }
        codes.add(new int[]{8, -1});
        codes.add(new int[]{2, -1});
        codes.add(new int[]{CODE_LTRS, -1});
        codes.add(new int[]{CODE_LTRS, -1});

        double bit = rate / BAUD;
        int lead = (int) (0.25 * rate), tail = (int) (0.15 * rate);
        int total = lead + (int) Math.ceil(codes.size() * 7.5 * bit) + tail;
        float[] out = new float[total];
        int[] charStart = new int[text.length()];
        java.util.Arrays.fill(charStart, -1);
        double mark = centerHz + (reverse ? -SHIFT / 2 : SHIFT / 2), space = centerHz + (reverse ? SHIFT / 2 : -SHIFT / 2);
        double ph = 0;
        int pos = 0;
        // levels: true = mark
        java.util.List<double[]> segs = new java.util.ArrayList<>();   // {isMark, durationSamples}
        segs.add(new double[]{1, lead});
        double t = lead;
        for (int[] cd : codes) {
            if (cd[1] >= 0) charStart[cd[1]] = (int) t;
            segs.add(new double[]{0, bit});
            for (int b = 0; b < 5; b++) segs.add(new double[]{((cd[0] >> b) & 1) == 1 ? 1 : 0, bit});
            segs.add(new double[]{1, 1.5 * bit});
            t += 7.5 * bit;
        }
        segs.add(new double[]{1, tail});
        double acc = 0;
        int ramp = (int) (0.005 * rate);
        for (double[] sgm : segs) {
            acc += sgm[1];
            int end = Math.min(total, (int) Math.round(acc));
            double w = 2 * Math.PI * (sgm[0] > 0 ? mark : space) / rate;
            for (; pos < end; pos++) {
                ph += w;
                double g = pos < ramp ? (double) pos / ramp : pos > total - ramp ? (double) (total - pos) / ramp : 1;
                out[pos] = (float) (g * Math.sin(ph));
            }
        }
        return new TxAudio(out, charStart);
    }

    private static int indexOf(char[] t, char c) {
        for (int i = 0; i < t.length; i++) if (t[i] == c && c != '\0') return i;
        return -1;
    }
}
