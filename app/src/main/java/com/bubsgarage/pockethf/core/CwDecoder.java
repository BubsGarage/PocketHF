package com.bubsgarage.pockethf.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/**
 * Adaptive CW decoder: audio in, characters and live WPM out. A Java port of the classic decoder
 * in ZBM2 CW Tool (decoder.py) by Deric Knight KO6EJV / ZBM2 Industries, MIT license.
 *
 * Pipeline: tone detect (windowed DFT bin, auto-tuned) -> envelope -> adaptive noise/peak
 * threshold with hysteresis -> mark/space timing -> speed tracking (2-means clustering of marks
 * and spaces) -> characters -> text gate that holds back band-noise "E E T I".
 */
public final class CwDecoder implements Modem {
    private final int fs;
    private final int hop;
    private int win;
    private final int baseWin;
    private final double hopMs;
    private final double minSnr;
    private float[] window, refRe, refIm;
    private float[] buf = new float[4096];
    private int bufLen = 0;
    public boolean autoTone = true;
    public boolean adaptive = true;
    public boolean rideDips = true;
    public boolean textgateOn = true;

    private double tone;
    private Double lockedTo = null;          // operator tapped a station: stay within 40 Hz of it
    private float lo = 250, hi = 2500;       // auto-tone search range

    // tone tracker
    private static final int FFT_LEN = 4096;
    private final Fft fft = new Fft(FFT_LEN);
    private final float[] fftRing = new float[FFT_LEN];
    private final float[] fftWin = new float[FFT_LEN];
    private final float[] fre = new float[FFT_LEN], fim = new float[FFT_LEN];
    private int fftFill = 0, fftCount = 0, sinceFft = 0;
    private Double toneCandidate = null;

    // envelope
    private Double noise = null, peak = null;
    private double env = 0;
    private int warm;

    // timing
    private double dit, t = 0, tEdge, prevEdge, lastKeyT, markMax, snr, goodT;
    private boolean locked, key, charDone, wordDone, confident, open, lastOutSpace = true;
    private final List<Double> marks = new ArrayList<>(), spaces = new ArrayList<>(), gaps = new ArrayList<>(),
            markLevels = new ArrayList<>(), cur = new ArrayList<>();
    private List<double[]> pending;           // {isMark, ms}; null once speed is locked
    private double[] pmark;                   // {start, mark, level} waiting for its gap
    private int above, dropped, noiseRun, emitted;
    private double unknown;
    private final List<Boolean> recent = new ArrayList<>();
    private final List<String> hold = new ArrayList<>();
    private Sink sink;

    private static final double MERGE = 0.3;
    /** Silence (ms) after which the next keying counts as the start of a new transmission. */
    private static final double QUIET_MS = 1500;
    /** The current character began right after a long silence (an FM squelch or key-up click lands here). */
    private boolean leadIn;
    private static final double SHORT_MAX = 0.62;
    private static final double SN_CAL = 19.0;

    public CwDecoder(int fs) {
        this(fs, 700);
    }

    public CwDecoder(int fs, double tone) {
        this.fs = fs;
        hop = fs * 4 / 1000;
        win = fs * 12 / 1000;
        baseWin = win;
        hopMs = hop * 1000.0 / fs;
        minSnr = Math.pow(10, 10.0 / 20);
        window = hann(win);
        for (int i = 0; i < FFT_LEN; i++) fftWin[i] = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * i / (FFT_LEN - 1)));
        setTone(tone, true);
        resetTiming();
    }

    @Override
    public String name() {
        return "CW";
    }

    @Override
    public void setSink(Sink s) {
        sink = s;
    }

    private static float[] hann(int n) {
        float[] w = new float[n];
        for (int i = 0; i < n; i++) w[i] = (float) (0.5 - 0.5 * Math.cos(2 * Math.PI * i / (n - 1)));
        return w;
    }

    // ------------------------------------------------------------ config

    @Override
    public double tone() {
        return tone;
    }

    /** Tune to f. lock=true (operator tapped): stay within 40 Hz of it; false: free auto-tuning. */
    @Override
    public synchronized void tuneTo(double f, boolean lock) {
        lockedTo = lock ? f : null;
        setTone(f, true);
        toneCandidate = null;
        resetTimingFull();
    }

    @Override
    public boolean locked() {
        return lockedTo != null;
    }

    @Override
    public synchronized void unlock() {
        lockedTo = null;
    }

    public void setRange(float lo, float hi) {
        this.lo = lo;
        this.hi = hi;
    }

    private void setTone(double f, boolean reset) {
        tone = f;
        buildRef();
        if (reset || noise == null) {
            noise = null;
            peak = null;
            env = 0;
            warm = (int) (300 / hopMs);
        }
    }

    private void buildRef() {
        refRe = new float[win];
        refIm = new float[win];
        for (int n = 0; n < win; n++) {
            double a = -2 * Math.PI * tone * n / fs;
            refRe[n] = (float) (window[n] * Math.cos(a));
            refIm[n] = (float) (window[n] * Math.sin(a));
        }
    }

    private void adaptWindow() {
        if (!adaptive) return;
        double ms = Math.min(Math.max(0.65 * dit, baseWin * 1000.0 / fs), 55.0);
        int w = (int) (fs * ms / 1000);
        if (Math.abs(w - win) > 0.15 * win) {
            win = w;
            window = hann(w);
            buildRef();
        }
    }

    private void resetTimingFull() {
        recent.clear();
        hold.clear();
        noiseRun = 0;
        open = false;
        lastOutSpace = true;
        goodT = -1e9;
        resetTiming();
    }

    private void resetTiming() {
        if (win != baseWin) {
            win = baseWin;
            window = hann(win);
            buildRef();
        }
        dit = 60.0;
        locked = false;
        key = false;
        tEdge = t;
        prevEdge = t;
        marks.clear();
        spaces.clear();
        gaps.clear();
        pending = new ArrayList<>();
        pmark = null;
        markLevels.clear();
        markMax = 0;
        unknown = 0;
        emitted = 0;
        lastKeyT = -1e9;
        above = 0;
        cur.clear();
        charDone = true;
        wordDone = true;
        snr = 0;
        confident = false;
        dropped = 0;
    }

    // ------------------------------------------------------------ status

    public double wpm() {
        return 1200.0 / dit;
    }

    public boolean speedLocked() {
        return locked;
    }

    public boolean keyingRecent() {
        return t - lastKeyT < 3000;
    }

    /** S/N of the station being copied in dB (500 Hz), or NaN when nothing keyed is being copied. */
    public double sn() {
        if (!locked || markLevels.size() < 6 || !keyingRecent()) return Double.NaN;
        if (textgateOn && !open) return Double.NaN;
        List<Double> l = markLevels.subList(Math.max(0, markLevels.size() - 12), markLevels.size());
        return 20 * Math.log10(median(l) / Math.max(noise, 1e-12)) - SN_CAL;
    }

    @Override
    public synchronized String status() {
        StringBuilder s = new StringBuilder();
        s.append(String.format(java.util.Locale.US, "%.0f Hz", tone));
        if (locked) s.append(String.format(java.util.Locale.US, " · %.0f WPM", wpm()));
        else s.append(" · listening");
        double sn = sn();
        if (!Double.isNaN(sn)) s.append(String.format(java.util.Locale.US, " · %+.0f dB", sn));
        return s.toString();
    }

    @Override
    public boolean copying() {
        return open && keyingRecent();
    }

    public boolean keyDown() {
        return key;
    }

    // ------------------------------------------------------------ main entry

    /** Feed mono float samples at fs. Decoded text goes to the sink. */
    @Override
    public synchronized void process(float[] x, int n) {
        List<String> out = new ArrayList<>();
        if (autoTone) trackTone(x, n);
        if (bufLen + n > buf.length) buf = Arrays.copyOf(buf, Math.max(buf.length * 2, bufLen + n));
        System.arraycopy(x, 0, buf, bufLen, n);
        bufLen += n;
        int pos = 0;
        while (bufLen - pos >= win) {
            double re = 0, im = 0;
            for (int k = 0; k < win; k++) {
                float v = buf[pos + k];
                re += v * refRe[k];
                im += v * refIm[k];
            }
            double mag = Math.sqrt(re * re + im * im) / win;
            if (!Double.isFinite(mag)) mag = env;     // impossible reading: hold the last level, keep the clock going
            step(mag, out);
            pos += hop;
        }
        System.arraycopy(buf, pos, buf, 0, bufLen - pos);
        bufLen -= pos;
        emit(textgate(out));
    }

    private void emit(List<String> out) {
        if (out.isEmpty() || sink == null) return;
        StringBuilder sb = new StringBuilder();
        for (String s : out) sb.append(s);
        sink.onText(sb.toString());
    }

    public synchronized void flush() {
        emit(textgate(flushRaw()));
    }

    private void count(String ch) {
        emitted++;
        if (ch.equals("*")) unknown++;
        if (emitted > 40) {
            unknown *= 40.0 / emitted;
            emitted = 40;
        }
    }

    private String classify(List<Double> m) {
        StringBuilder p = new StringBuilder();
        for (double d : m) p.append(d < 2 * dit ? '.' : '-');
        String c = Morse.DECODE.get(p.toString());
        return c == null ? "*" : c;
    }

    private void replay(List<String> out) {
        List<Double> mk = new ArrayList<>();
        for (double[] e : pending) {
            if (e[0] > 0) {
                mk.add(e[1]);
            } else if (e[1] > 2 * dit) {
                if (!mk.isEmpty()) {
                    out.add(classify(mk));
                    mk = new ArrayList<>();
                }
                if (e[1] > wordThresh() && !out.isEmpty() && !out.get(out.size() - 1).equals(" ")) out.add(" ");
            }
        }
        cur.clear();
        cur.addAll(mk);
        pending = null;
    }

    // ------------------------------------------------------------ text gate

    private List<String> textgate(List<String> out) {
        if (!textgateOn) return out;
        if (open && t - lastKeyT > 20000) {
            open = false;
            recent.clear();
            hold.clear();
        }
        if (out.isEmpty()) return out;
        List<String> rel = new ArrayList<>();
        for (String tok : out) {
            if (!tok.equals(" ")) {
                int n = Morse.elements(tok).length();
                recent.add(n <= 2);
                while (recent.size() > 12) recent.remove(0);
            }
            int k = recent.size();
            int nshort = 0;
            for (boolean b : recent) if (b) nshort++;
            double frac = k > 0 ? (double) nshort / k : 1.0;
            if (open) {
                if (!tok.equals(" ") && recent.size() >= 6) {
                    int s6 = 0;
                    for (int i = recent.size() - 6; i < recent.size(); i++) if (recent.get(i)) s6++;
                    if (s6 <= 3) goodT = t;
                }
                if (t - goodT > 6000) {
                    open = false;
                    hold.clear();
                    noiseRun++;
                    continue;
                }
                rel.add(tok);
                noiseRun = 0;
                continue;
            }
            hold.add(tok);
            if ((k >= 5 && nshort == 0) || (k >= 6 && nshort <= 1) || (k >= 8 && frac <= SHORT_MAX)) {
                rel.addAll(hold);
                hold.clear();
                open = true;
                goodT = t;
                noiseRun = 0;
            } else {
                while (hold.size() > 12) hold.remove(0);
                if (!tok.equals(" ")) noiseRun++;
            }
        }
        if (noiseRun >= 24) {
            noiseRun = 0;
            recent.clear();
            hold.clear();
            resetTiming();
        }
        while (!rel.isEmpty() && rel.get(0).equals(" ") && lastOutSpace) rel.remove(0);
        if (!rel.isEmpty()) lastOutSpace = rel.get(rel.size() - 1).equals(" ");
        return rel;
    }

    private List<String> flushRaw() {
        List<String> out = new ArrayList<>();
        if (key) keyUp(out);
        commitMark(out);
        if (pending != null && !pending.isEmpty()) replay(out);
        emitChar(out);
        return out;
    }

    // ------------------------------------------------------------ tone tracking

    private void trackTone(float[] x, int n) {
        for (int i = 0; i < n; i++) {
            fftRing[fftFill] = x[i];
            fftFill = (fftFill + 1) % FFT_LEN;
        }
        fftCount = Math.min(FFT_LEN, fftCount + n);
        sinceFft += n;
        if (sinceFft < fs / 2 || fftCount < FFT_LEN) return;
        sinceFft = 0;
        for (int i = 0; i < FFT_LEN; i++) {
            fre[i] = fftRing[(fftFill + i) % FFT_LEN] * fftWin[i];
            fim[i] = 0;
        }
        fft.forward(fre, fim);
        double binHz = (double) fs / FFT_LEN;
        double flo = lo, fhi = hi;
        if (lockedTo != null) {
            flo = lockedTo - 40;
            fhi = lockedTo + 40;
        }
        int k0 = Math.max(1, (int) Math.ceil(flo / binHz)), k1 = Math.min(FFT_LEN / 2 - 2, (int) Math.floor(fhi / binHz));
        // floor from the whole receive passband (median), peak from the search window
        int b0 = (int) Math.ceil(250 / binHz), b1 = (int) Math.floor(Math.min(2800, fs / 2.0 - 100) / binHz);
        double[] all = new double[b1 - b0 + 1];
        for (int k = b0; k <= b1; k++) all[k - b0] = Math.hypot(fre[k], fim[k]);
        double[] sorted = all.clone();
        Arrays.sort(sorted);
        double med = sorted[sorted.length / 2];
        int best = -1;
        double bestV = 0;
        for (int k = k0; k <= k1; k++) {
            double v = Math.hypot(fre[k], fim[k]);
            if (v > bestV) {
                bestV = v;
                best = k;
            }
        }
        if (best < 0 || bestV < (lockedTo != null ? 4 : 12) * med) return;   // tapped: the operator says there's a signal
        double a = Math.hypot(fre[best - 1], fim[best - 1]), b = bestV, c = Math.hypot(fre[best + 1], fim[best + 1]);
        double p = 0.5 * (a - c) / (a - 2 * b + c + 1e-12);
        double fpk = (best + p) * binHz;
        if (Math.abs(fpk - tone) < 20) {
            toneCandidate = null;
            return;
        }
        if (open && t - goodT < 15000) {     // mid-contact: stay on this station
            toneCandidate = null;
            return;
        }
        if (toneCandidate != null && Math.abs(toneCandidate - fpk) < 20) {
            setTone(fpk, false);
            toneCandidate = null;
        } else {
            toneCandidate = fpk;
        }
    }

    // ------------------------------------------------------------ envelope / keying

    private void step(double mag, List<String> out) {
        t += hopMs;
        env = 0.5 * env + 0.5 * mag;
        double m = env;
        if (noise == null) {
            noise = m + 1e-9;
            peak = m * 1.5 + 1e-9;
        }
        if (warm > 0) {
            noise += 0.1 * (m - noise);
            peak = noise * 1.5;
            warm--;
            tEdge = t;
            return;
        }
        if (!key) {
            double a = m < noise ? 0.05 : 0.02;
            if (m < noise + 0.3 * (peak - noise)) noise += a * (m - noise);
        }
        if (m > peak) peak += (key ? 0.5 : 0.25) * (m - peak);
        else peak += 0.002 * (m - peak);
        peak = Math.max(peak, noise * 1.01);
        snr = 20 * Math.log10(peak / noise);

        double span = peak - noise;
        double hiT = noise + 0.55 * span;
        double loT = noise + 0.40 * span;
        if (rideDips && locked && open) loT = Math.min(loT, noise * Math.pow(peak / noise, 0.30));
        boolean squelched = peak < noise * minSnr;
        if (key && m > markMax) markMax = m;

        if (!key && m > hiT && !squelched) {
            above++;
            if (above >= 2) {
                t -= hopMs;
                keyDown(out);
                t += hopMs;
            }
            return;
        }
        above = 0;
        if (key && (m < loT || squelched)) keyUp(out);
        else if (!key) checkSpace(out, false);
    }

    private void keyDown(List<String> out) {
        double space = t - tEdge;
        if (pmark != null && space < Math.max(8.0, MERGE * dit)) {
            key = true;
            tEdge = pmark[0];
            markMax = Math.max(markMax, pmark[2]);
            pmark = null;
            return;
        }
        commitMark(out);
        if (space > QUIET_MS && cur.isEmpty()) leadIn = true;
        if (!charDone && space < 2 * dit) {
            spaces.add(space);
            trim(spaces, 24);
        } else if (2 * dit < space && space < 12 * dit) {
            gaps.add(space / dit);
            trim(gaps, 20);
        }
        if (pending != null) pending.add(new double[]{0, space});
        checkSpace(out, true);
        key = true;
        markMax = 0;
        lastKeyT = t;
        prevEdge = tEdge;
        tEdge = t;
    }

    private void keyUp(List<String> out) {
        double mark = t - tEdge;
        key = false;
        // glitch: much shorter than a dit (once the speed is known, under half of one up to 40 ms, and always under 40%)
        // (before then, under a third of the guessed dot and under 40 ms); its time goes back to the gap
        double glitch = locked ? Math.max(0.4 * dit, Math.min(0.5 * dit, 40.0)) : Math.min(dit / 3, 40.0);
        if (mark < Math.max(10.0, glitch) && pmark == null) {
            tEdge = prevEdge;
            if (pending != null && !pending.isEmpty() && pending.get(pending.size() - 1)[0] == 0) pending.remove(pending.size() - 1);
            return;
        }
        pmark = new double[]{tEdge, mark, markMax};
        tEdge = t;
    }

    private void commitMark(List<String> out) {
        if (pmark == null) return;
        double mark = pmark[1], level = pmark[2];
        pmark = null;
        markLevels.add(level);
        trim(markLevels, 16);
        cur.add(mark);
        marks.add(mark);
        trim(marks, 24);
        if (pending != null) {
            pending.add(new double[]{1, mark});
            while (pending.size() > 80) pending.remove(0);
        }
        charDone = false;
        wordDone = false;
        updateSpeed(out);
    }

    private void checkSpace(List<String> out, boolean fin) {
        double space = t - tEdge;
        if (pmark != null && space >= Math.max(8.0, MERGE * dit)) commitMark(out);
        if (!charDone && space > 2.0 * dit) emitChar(out);
        if (!wordDone && charDone && space > wordThresh()) {
            if (pending == null) out.add(" ");
            wordDone = true;
        }
    }

    private void emitChar(List<String> out) {
        boolean lead = leadIn;
        leadIn = false;
        if (lead && locked && cur.size() == 1 && cur.get(0) < 2 * dit) {
            // A lone dit right after silence: the other station's key-up click or the FM squelch
            // opening, not an E. Overs start with CQ, a call or R, almost never with E.
            cur.clear();
            charDone = true;
            wordDone = true;    // and no space after it
            return;
        }
        if (!cur.isEmpty() && pending == null) {
            if (confident || marks.size() < 8 || open) {
                String ch = classify(cur);
                out.add(ch);
                count(ch);
                dropped = 0;
            } else {
                dropped++;
                if (dropped >= 6) {
                    cur.clear();
                    resetTiming();
                    return;
                }
            }
        }
        cur.clear();
        charDone = true;
    }

    private double wordThresh() {
        double th = 5.0;
        if (gaps.size() >= 4) {
            double cg = percentile(gaps, 35);
            th = Math.max(5.0, Math.min(1.7 * cg, 14.0));
        }
        if (gaps.size() >= 8) {
            double[] c = twoMeans(gaps);
            if (c[1] / c[0] > 1.3) th = Math.max(1.15 * c[0], Math.min(Math.pow(c[0], 0.35) * Math.pow(c[1], 0.65), 14.0));
        }
        return th * dit;
    }

    // ------------------------------------------------------------ speed tracking

    private boolean marksKeyed(List<Double> mk) {
        if (mk.size() < 8) return false;
        List<Double> last = mk.subList(Math.max(0, mk.size() - 16), mk.size());
        double[] v = new double[last.size()];
        double mn = 1e9, mx = -1e9;
        for (int i = 0; i < v.length; i++) {
            v[i] = Math.log(last.get(i));
            mn = Math.min(mn, v[i]);
            mx = Math.max(mx, v[i]);
        }
        double mid = (mn + mx) / 2;
        double am = 0, bm = 0;
        for (int it = 0; it < 9; it++) {
            double sa = 0, sb = 0;
            int na = 0, nb = 0;
            for (double x : v) {
                if (x <= mid) {
                    sa += x;
                    na++;
                } else {
                    sb += x;
                    nb++;
                }
            }
            if (na == 0 || nb == 0) return false;
            am = sa / na;
            bm = sb / nb;
            if (it < 8) mid = (am + bm) / 2;
        }
        double va = 0, vb = 0;
        int na = 0, nb = 0;
        for (double x : v) {
            if (x <= mid) {
                va += (x - am) * (x - am);
                na++;
            } else {
                vb += (x - bm) * (x - bm);
                nb++;
            }
        }
        double spread = Math.max(Math.sqrt(va / na), Math.sqrt(vb / nb));
        double ratio = Math.exp(bm - am);
        double frac = (double) nb / v.length;
        return 2.0 < ratio && ratio < 4.8 && 0.12 <= frac && frac <= 0.8 && spread < 0.35;
    }

    private boolean looksKeyed(List<Double> mk) {
        if (!marksKeyed(mk)) return false;
        List<Double> sp = spaces.subList(Math.max(0, spaces.size() - 12), spaces.size());
        if (sp.size() < 4) return true;
        double d = percentile(mk.subList(Math.max(0, mk.size() - 16), mk.size()), 25);
        double[] v = new double[sp.size()];
        double mean = 0;
        for (int i = 0; i < v.length; i++) {
            v[i] = Math.log(sp.get(i) / d);
            mean += v[i];
        }
        mean /= v.length;
        double var = 0;
        for (double x : v) var += (x - mean) * (x - mean);
        double[] s = v.clone();
        Arrays.sort(s);
        double med = s.length % 2 == 1 ? s[s.length / 2] : (s[s.length / 2 - 1] + s[s.length / 2]) / 2;
        return Math.abs(med) < 0.55 && Math.sqrt(var / v.length) < 0.45;
    }

    private void updateSpeed(List<String> out) {
        if (marks.size() < 4) return;
        double[] c = twoMeans(marks.subList(Math.max(0, marks.size() - 16), marks.size()));
        double shortM = c[0], longM = c[1];
        double est;
        if (2.0 < longM / shortM && longM / shortM < 5.0) {
            est = (shortM + longM / 3) / 2;
            if (locked && spaces.size() >= 4) {
                double sp = median(spaces.subList(Math.max(0, spaces.size() - 12), spaces.size()));
                if (0.4 * est < sp && sp < 1.6 * est) est = (est + sp) / 2;
            }
        } else if (locked && spaces.size() >= 3) {
            est = median(spaces.subList(Math.max(0, spaces.size() - 12), spaces.size()));
        } else {
            return;
        }
        est = Math.min(Math.max(est, 1200.0 / 60), 1200.0 / 5);
        confident = looksKeyed(marks);
        if (!locked && !confident) return;
        if (!locked) {
            dit = est;
            locked = marks.size() >= 8;
            if (locked && pending != null) replay(out);
        } else {
            dit += 0.3 * (est - dit);
        }
        if (locked) adaptWindow();
    }

    // ------------------------------------------------------------ helpers

    private static void trim(List<Double> l, int n) {
        while (l.size() > n) l.remove(0);
    }

    /**
     * Short and long cluster centres. With 6 or more values each cluster must hold at least two,
     * so one stray blip can't become the whole "short" group (or one long squelch tail the whole
     * "long" group): a lone outlier is left out and the rest clustered again.
     */
    public static double[] twoMeans(List<Double> vals) {
        double[] c = twoMeansRaw(vals);
        if (vals.size() < 6) return c;
        double mid = Math.sqrt(c[0] * c[1]);
        int nShort = 0, nLong = 0;
        double lo = Double.MAX_VALUE, hi = 0;
        for (double x : vals) {
            if (x <= mid) nShort++;
            else nLong++;
            lo = Math.min(lo, x);
            hi = Math.max(hi, x);
        }
        if (nShort >= 2 && nLong >= 2) return c;
        List<Double> rest = new ArrayList<>(vals);
        rest.remove(nShort < 2 ? lo : hi);
        return twoMeansRaw(rest);
    }

    private static double[] twoMeansRaw(List<Double> vals) {
        double[] v = new double[vals.size()];
        double c1 = 1e9, c2 = -1e9;
        for (int i = 0; i < v.length; i++) {
            v[i] = Math.log(vals.get(i));
            c1 = Math.min(c1, v[i]);
            c2 = Math.max(c2, v[i]);
        }
        for (int it = 0; it < 8; it++) {
            double mid = (c1 + c2) / 2, sa = 0, sb = 0;
            int na = 0, nb = 0;
            for (double x : v) {
                if (x <= mid) {
                    sa += x;
                    na++;
                } else {
                    sb += x;
                    nb++;
                }
            }
            if (na == 0 || nb == 0) break;
            c1 = sa / na;
            c2 = sb / nb;
        }
        return new double[]{Math.exp(c1), Math.exp(c2)};
    }

    /** numpy-style percentile with linear interpolation. */
    static double percentile(List<Double> vals, double pct) {
        double[] s = new double[vals.size()];
        for (int i = 0; i < s.length; i++) s[i] = vals.get(i);
        Arrays.sort(s);
        double pos = pct / 100.0 * (s.length - 1);
        int i = (int) Math.floor(pos);
        if (i >= s.length - 1) return s[s.length - 1];
        return s[i] + (pos - i) * (s[i + 1] - s[i]);
    }

    static double median(List<Double> vals) {
        return percentile(vals, 50);
    }
}
