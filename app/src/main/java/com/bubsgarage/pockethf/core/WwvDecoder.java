package com.bubsgarage.pockethf.core;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * WWV / WWVH time from receiver audio: finds the seconds ticks and the minute tone and works out
 * how far the phone clock is from UTC, so PocketHF can correct its own clock (never the phone's).
 * Ported from GPS UTC Clock + WWV Decoder by Robert Russo, Doodle comms (MIT,
 * github.com/doodlecomms/gps_utc_clock). The BCD time code isn't read here, so whole seconds
 * assume the phone is within 30 s.
 *
 *  - The 5 ms tick envelope is folded over the phone's own seconds in 10 s chunks; the peak of
 *    each fold says where in the phone's second the tick arrives, and a straight line through
 *    the chunks absorbs drift. That gives the fraction of a second.
 *  - The 800 ms tone marks second :00, which pins the whole seconds.
 */
public final class WwvDecoder {
    public static final double MIN_TICK_SNR = 8.0;
    static final double TICK_S = 0.005, MINUTE_TONE_S = 0.8;
    static final double WWV_HZ = 1000, WWVH_HZ = 1200, HOUR_HZ = 1500, CLICK_HZ = 1700;
    static final double MAX_CLICK_RATIO = 0.12, MAX_SPREAD_MS = 4.0;
    static final int CHUNK_S = 10, FOLD_BINS = 1000, LOW_RATE = 200;

    public enum Station {
        WWV("WWV", WWV_HZ, 40.678, -105.047), WWVH("WWVH", WWVH_HZ, 21.988, -159.763);
        public final String label;
        final double hz, lat, lon;

        Station(String l, double hz, double lat, double lon) {
            label = l;
            this.hz = hz;
            this.lat = lat;
            this.lon = lon;
        }
    }

    /** Complex demodulator at one tone with a boxcar of `window` samples; keeps |z| or |z|^2. */
    static final class Env {
        final double[] cos, sin, re, im;
        final float[] data;
        final int window, decimate;
        final boolean squared;
        int length, pos, seen, phase;
        double sr, si;

        Env(int fs, double hz, int window, int decimate, int capacity, boolean squared) {
            int f = (int) Math.round(hz), per = fs / gcd(fs, f);
            cos = new double[per];
            sin = new double[per];
            for (int n = 0; n < per; n++) {
                double a = 2 * Math.PI * hz * n / fs;
                cos[n] = Math.cos(a);
                sin[n] = -Math.sin(a);
            }
            this.window = window;
            this.decimate = decimate;
            this.squared = squared;
            re = new double[window];
            im = new double[window];
            data = new float[capacity / decimate + 1];
        }

        static int gcd(int a, int b) {
            return b == 0 ? a : gcd(b, a % b);
        }

        double centreOf(int j) {
            return j * decimate + (decimate - 1) - (window - 1) / 2.0;
        }

        void push(double x) {
            double r = x * cos[phase], i = x * sin[phase];
            phase = phase + 1 == cos.length ? 0 : phase + 1;
            sr += r - re[pos];
            si += i - im[pos];
            re[pos] = r;
            im[pos] = i;
            pos = pos + 1 == window ? 0 : pos + 1;
            seen++;
            if (seen % 65536 == 0) {
                sr = si = 0;
                for (int k = 0; k < window; k++) {
                    sr += re[k];
                    si += im[k];
                }
            }
            if (seen % decimate == 0 && length < data.length) {
                double m2 = (sr * sr + si * si) / ((double) window * window);
                data[length++] = (float) (squared ? m2 : Math.sqrt(m2));
            }
        }
    }

    public static final class Fit {
        public final Station station;
        public double snr, spreadMs = Double.NaN, clickRatio;
        double phaseAtZero = Double.NaN, slope;
        public boolean ok;

        Fit(Station s) {
            station = s;
        }

        double phaseAt(double t) {
            return phaseAtZero + slope * t;
        }

        boolean clicks() {
            return clickRatio > MAX_CLICK_RATIO;
        }
    }

    public static final class Result {
        public boolean ok, minuteFound;
        public String reason = "";
        public Station station = Station.WWV;
        public double snr, spreadMs = Double.NaN, pathDelayS, secondsHeard;
        /** Phone clock minus UTC, seconds (+ = phone fast), at the end of what was heard. */
        public double clockErrorS = Double.NaN;

        public String summary() {
            if (!ok) return "No result: " + reason;
            return String.format(java.util.Locale.US, "phone %d ms %s (%s, tick %.0f%s)", Math.round(Math.abs(clockErrorS) * 1000),
                    clockErrorS >= 0 ? "fast" : "slow", station.label, snr, minuteFound ? "" : ", fraction only");
        }
    }

    final int inputRate, fs, decim, maxSeconds;
    private final Env tickW, tickH, click, toneW, toneH, hour;
    private int n, inputCount, decimFill;
    private double decimAcc, dc, levelSq;
    private final List<double[]> anchors = new ArrayList<>();   // {sample index at fs, wall s since origin}
    private long originS = Long.MIN_VALUE;

    /** maxSeconds of audio is kept (memory: about 3 float arrays of fs * maxSeconds). */
    public WwvDecoder(int sampleRate, int maxSeconds) {
        inputRate = sampleRate;
        decim = sampleRate > 8000 ? sampleRate / 6000 : 1;
        fs = inputRate / decim;
        this.maxSeconds = maxSeconds;
        int cap = fs * maxSeconds, low = Math.max(1, fs / LOW_RATE);
        int tw = Math.max(1, (int) Math.round(TICK_S * fs)), lw = Math.max(1, (int) Math.round(0.05 * fs));
        tickW = new Env(fs, WWV_HZ, tw, 1, cap, true);
        tickH = new Env(fs, WWVH_HZ, tw, 1, cap, true);
        click = new Env(fs, CLICK_HZ, tw, 1, cap, true);
        toneW = new Env(fs, WWV_HZ, lw, low, cap, false);
        toneH = new Env(fs, WWVH_HZ, lw, low, cap, false);
        hour = new Env(fs, HOUR_HZ, lw, low, cap, false);
    }

    public boolean full() {
        return n >= fs * maxSeconds;
    }

    public double secondsHeard() {
        return n / (double) fs;
    }

    public double levelDbfs() {
        return 10 * Math.log10(levelSq + 1e-12);
    }

    /** Feeds samples (±1 nominal) whose first one was taken at phone wall-clock time firstWallMs. */
    public void add(float[] s, int len, double firstWallMs) {
        if (full() || len <= 0) return;
        if (originS == Long.MIN_VALUE) originS = (long) Math.floor(firstWallMs / 1000);
        int g0 = inputCount, m = g0 / decim;
        anchors.add(new double[]{m, (firstWallMs - originS * 1000.0) / 1000.0 + (m * decim + (decim - 1) / 2.0 - g0) / inputRate});
        double sq = 0;
        for (int i = 0; i < len; i++) {
            float x = s[i];
            inputCount++;
            sq += x * x;
            if (decim == 1) push(x);
            else {
                decimAcc += x;
                if (++decimFill == decim) {
                    push(decimAcc / decim);
                    decimAcc = 0;
                    decimFill = 0;
                }
            }
            if (full()) break;
        }
        double ms = sq / len;
        levelSq = levelSq == 0 ? ms : 0.7 * levelSq + 0.3 * ms;
    }

    private void push(double x) {
        dc += (x - dc) * 0.001;
        double v = x - dc;
        tickW.push(v);
        tickH.push(v);
        click.push(v);
        toneW.push(v);
        toneH.push(v);
        hour.push(v);
        n++;
    }

    // ------------------------------------------------------------------ timing
    /** Phone time (s after origin) = a + b * sample index, fitted to the buffer timestamps. */
    private double[] timing() {
        double nominal = 1.0 / fs;
        int k = anchors.size();
        if (k == 0) return new double[]{0, nominal};
        if (k < 3) return new double[]{anchors.get(0)[1] - anchors.get(0)[0] * nominal, nominal};
        boolean[] keep = new boolean[k];
        Arrays.fill(keep, true);
        double a = 0, b = nominal;
        double x0 = anchors.get(0)[0], y0 = anchors.get(0)[1];
        for (int pass = 0; pass < 2; pass++) {
            double sx = 0, sy = 0, sxx = 0, sxy = 0;
            int m = 0;
            for (int i = 0; i < k; i++) {
                if (!keep[i]) continue;
                double x = anchors.get(i)[0] - x0, y = anchors.get(i)[1] - y0;
                sx += x;
                sy += y;
                sxx += x * x;
                sxy += x * y;
                m++;
            }
            double den = m * sxx - sx * sx;
            if (m < 3 || den <= 0) break;
            b = (m * sxy - sx * sy) / den;
            a = y0 + (sy - b * sx) / m - b * x0;
            double ss = 0;
            double[] res = new double[k];
            for (int i = 0; i < k; i++) {
                res[i] = anchors.get(i)[1] - (a + b * anchors.get(i)[0]);
                if (keep[i]) ss += res[i] * res[i];
            }
            double limit = Math.max(3 * Math.sqrt(ss / m), 0.002);
            for (int i = 0; i < k; i++) keep[i] = Math.abs(res[i]) <= limit;
        }
        if (Math.abs(b / nominal - 1) > 0.01) {
            b = nominal;
            double s = 0;
            for (double[] an : anchors) s += an[1] - b * an[0];
            a = s / k;
        }
        return new double[]{a, b};
    }

    private int[] fullSeconds(double[] tm) {
        double t0 = tm[0], t1 = tm[0] + tm[1] * (n - 1);
        return new int[]{(int) Math.ceil(t0), (int) Math.floor(t1) - 1};
    }

    // ------------------------------------------------------------------- ticks
    private Double meanLow(Env env, double[] tm, double t0, double t1) {
        int d = env.decimate;
        double w2 = (env.window - 1) / 2.0;
        double s0 = (t0 - tm[0]) / tm[1], s1 = (t1 - tm[0]) / tm[1];
        int j0 = (int) Math.ceil((s0 - (d - 1) + w2) / d), j1 = (int) Math.floor((s1 - (d - 1) + w2) / d);
        if (j0 < 0 || j1 >= env.length || j1 < j0) return null;
        if (env.centreOf(j0) < w2) return null;
        double s = 0;
        for (int j = j0; j <= j1; j++) s += env.data[j];
        return s / (j1 - j0 + 1);
    }

    private Set<Integer> loudSeconds(Env env, double[] tm, int first, int last) {
        List<int[]> keys = new ArrayList<>();
        List<Double> vals = new ArrayList<>();
        for (int k = first; k <= last; k++) {
            Double m = meanLow(env, tm, k + 0.05, k + 0.95);
            if (m != null) {
                keys.add(new int[]{k});
                vals.add(m);
            }
        }
        Set<Integer> out = new HashSet<>();
        if (vals.size() < 5) return out;
        double[] sorted = new double[vals.size()];
        for (int i = 0; i < sorted.length; i++) sorted[i] = vals.get(i);
        Arrays.sort(sorted);
        double median = sorted[sorted.length / 2];
        for (int i = 0; i < vals.size(); i++) if (vals.get(i) > 3 * median + 1e-9) out.add(keys.get(i)[0]);
        return out;
    }

    private double[] fold(Env env, double[] tm, int first, int last, Set<Integer> skip) {
        double[] sum = new double[FOLD_BINS];
        int[] cnt = new int[FOLD_BINS];
        double w2 = (env.window - 1) / 2.0;
        int j0 = (int) Math.floor((first - tm[0]) / tm[1] + w2), j1 = (int) Math.ceil((last + 1 - tm[0]) / tm[1] + w2);
        j0 = Math.max(j0, env.window - 1);
        j1 = Math.min(j1, env.length - 1);
        for (int j = j0; j <= j1; j++) {
            double t = tm[0] + tm[1] * (j - w2);
            int k = (int) Math.floor(t);
            if (k < first || k > last || skip.contains(k)) continue;
            int bin = (int) Math.floor((t - k) * FOLD_BINS);
            if (bin >= FOLD_BINS) bin = FOLD_BINS - 1;
            sum[bin] += env.data[j];
            cnt[bin]++;
        }
        for (int i = 0; i < FOLD_BINS; i++) sum[i] = cnt[i] > 0 ? sum[i] / cnt[i] : 0;
        return sum;
    }

    /** {phase (s, tick centre), snr} of a fold. */
    private static double[] peak(double[] f) {
        int best = 0, n = f.length;
        for (int i = 1; i < n; i++) if (f[i] > f[best]) best = i;
        double a = f[(best - 1 + n) % n], b = f[best], c = f[(best + 1) % n], d = a - 2 * b + c;
        double frac = d != 0 ? 0.5 * (a - c) / d : 0;
        double phase = (best + 0.5 + frac) / n;
        double[] away = new double[n];
        int na = 0;
        for (int i = 0; i < n; i++) {
            int dist = Math.abs(i - best);
            dist = Math.min(dist, n - dist);
            if (dist > n * 0.05) away[na++] = f[i];
        }
        double[] aw = Arrays.copyOf(away, na);
        Arrays.sort(aw);
        double median = aw[na / 2], mean = 0, var = 0;
        for (double v : aw) mean += v;
        mean /= na;
        for (double v : aw) var += (v - mean) * (v - mean);
        double std = Math.sqrt(var / na);
        return new double[]{phase, std > 0 ? (b - median) / std : 0};
    }

    private static double median(double[] f) {
        double[] c = f.clone();
        Arrays.sort(c);
        return c[c.length / 2];
    }

    private static double clickRatio(double[] tick, double[] off) {
        int best = 0;
        for (int i = 1; i < tick.length; i++) if (tick[i] > tick[best]) best = i;
        double on = tick[best] - median(tick);
        if (on <= 0) return 0;
        double o = 0;
        for (int d = -2; d <= 2; d++) o = Math.max(o, off[(best + d + off.length) % off.length]);
        return Math.max(0, o - median(off)) / on;
    }

    /** {a, b, residual std} of y = a + b x. */
    private static double[] line(List<Double> x, List<Double> y) {
        int n = x.size();
        if (n == 1) return new double[]{y.get(0), 0, 0};
        double mx = 0, my = 0;
        for (int i = 0; i < n; i++) {
            mx += x.get(i);
            my += y.get(i);
        }
        mx /= n;
        my /= n;
        double sxx = 0, sxy = 0;
        for (int i = 0; i < n; i++) {
            sxx += (x.get(i) - mx) * (x.get(i) - mx);
            sxy += (x.get(i) - mx) * (y.get(i) - my);
        }
        double b = sxx > 0 ? sxy / sxx : 0, a = my - b * mx, ss = 0;
        for (int i = 0; i < n; i++) {
            double r = y.get(i) - (a + b * x.get(i));
            ss += r * r;
        }
        return new double[]{a, b, Math.sqrt(ss / n)};
    }

    static double wrap(double v, double period) {
        double r = (v + period / 2) % period;
        if (r < 0) r += period;
        return r - period / 2;
    }

    private Fit fitTicks(Station st, double[] tm) {
        Fit fit = new Fit(st);
        int[] fl = fullSeconds(tm);
        int first = fl[0], last = fl[1];
        if (last - first + 1 < CHUNK_S) return fit;
        Env tone = st == Station.WWV ? toneW : toneH, env = st == Station.WWV ? tickW : tickH;
        Set<Integer> skip = loudSeconds(tone, tm, first, last);
        double[] all = fold(env, tm, first, last, skip);
        fit.snr = peak(all)[1];
        fit.clickRatio = clickRatio(all, fold(click, tm, first, last, skip));
        List<Double> times = new ArrayList<>(), phases = new ArrayList<>();
        for (int c = first; c + CHUNK_S - 1 <= last; c += CHUNK_S) {
            double[] p = peak(fold(env, tm, c, c + CHUNK_S - 1, skip));
            if (p[1] < MIN_TICK_SNR) continue;
            times.add(c + CHUNK_S / 2.0);
            phases.add(p[0] - TICK_S / 2);
        }
        int chunks = (last - first + 1) / CHUNK_S;
        if (times.isEmpty() || times.size() < Math.max(1, chunks / 2)) return fit;
        double[] sp = new double[phases.size()];
        for (int i = 0; i < sp.length; i++) sp[i] = phases.get(i);
        Arrays.sort(sp);
        double ref = sp[sp.length / 2];
        List<Double> p = new ArrayList<>(), t = new ArrayList<>(times);
        for (double x : phases) p.add(ref + wrap(x - ref, 1));
        double[] l = line(t, p);
        if (t.size() >= 3) {
            List<Double> t2 = new ArrayList<>(), p2 = new ArrayList<>();
            for (int i = 0; i < t.size(); i++) {
                if (Math.abs(p.get(i) - (l[0] + l[1] * t.get(i))) <= Math.max(MAX_SPREAD_MS / 1000, 3 * l[2])) {
                    t2.add(t.get(i));
                    p2.add(p.get(i));
                }
            }
            if (t2.size() >= 3 && t2.size() < t.size()) {
                t = t2;
                p = p2;
                l = line(t, p);
            }
        }
        if (Math.abs(l[1]) > 50e-6) {
            double s = 0;
            for (double v : p) s += v;
            l[0] = s / p.size();
            l[1] = 0;
        }
        fit.phaseAtZero = l[0];
        fit.slope = l[1];
        fit.spreadMs = l[2] * 1000;
        fit.ok = fit.snr >= MIN_TICK_SNR && fit.spreadMs <= MAX_SPREAD_MS && !fit.clicks();
        return fit;
    }

    // -------------------------------------------------------------- minute tone
    private boolean looksLikeMinuteTone(Env env, double[] tm, double tick) {
        double[][] spans = {{0.05, 0.22}, {0.22, 0.39}, {0.39, 0.56}, {0.56, 0.75}};
        double top = 0, min = Double.MAX_VALUE, mean = 0;
        for (double[] s : spans) {
            Double m = meanLow(env, tm, tick + s[0], tick + s[1]);
            if (m == null) return false;
            top = Math.max(top, m);
            min = Math.min(min, m);
            mean += m / spans.length;
        }
        Double after = meanLow(env, tm, tick + 0.85, tick + 0.95);
        return after != null && min >= 0.4 * top && after <= 0.35 * mean;
    }

    /** {tick level, quiet level just after} near phone time t, or null. */
    private double[] tickLevel(Env env, double[] tm, double t) {
        double w2 = (env.window - 1) / 2.0;
        int a = idx(tm, t - 0.002, w2), b = idx(tm, t + 0.009, w2), q0 = idx(tm, t + 0.015, w2), q1 = idx(tm, t + 0.026, w2);
        if (a < env.window || q1 >= env.length) return null;
        double tick = 0, quiet = 0;
        for (int j = a; j <= b; j++) tick = Math.max(tick, env.data[j]);
        for (int j = q0; j <= q1; j++) quiet = Math.max(quiet, env.data[j]);
        return new double[]{tick, quiet};
    }

    private static int idx(double[] tm, double t, double w2) {
        return (int) Math.round((t - tm[0]) / tm[1] + w2);
    }

    /** False only if the ticks clearly show k can't be :00 (WWV leaves out the ticks at :59 and :29). */
    private boolean missingTicksOk(Fit fit, double[] tm, int k) {
        Env env = fit.station == Station.WWV ? tickW : tickH;
        int present = 0, absent = 0;
        for (int gap : new int[]{k - 1, k + 29}) {
            double[] here = tickLevel(env, tm, gap + fit.phaseAt(gap));
            if (here == null) continue;
            List<double[]> around = new ArrayList<>();
            for (int g : new int[]{gap - 3, gap - 2, gap + 2, gap + 3}) {
                if (g == k || g == k - 1) continue;
                double[] v = tickLevel(env, tm, g + fit.phaseAt(g));
                if (v != null) around.add(v);
            }
            if (around.size() < 2) continue;
            double[] ticks = new double[around.size()], quiets = new double[around.size()];
            for (int i = 0; i < around.size(); i++) {
                ticks[i] = around.get(i)[0];
                quiets[i] = around.get(i)[1];
            }
            Arrays.sort(ticks);
            Arrays.sort(quiets);
            double tick = ticks[ticks.length / 2], quiet = quiets[quiets.length / 2];
            if (tick < 3 * quiet) continue;
            if (here[0] > quiet + 0.5 * (tick - quiet)) present++;
            else absent++;
        }
        return !(present > 0 && absent == 0);
    }

    /** The phone second (relative to the origin) heard as :00, or null. */
    private Integer findMinute(Fit fit, double[] tm) {
        int[] fl = fullSeconds(tm);
        Env tone = fit.station == Station.WWV ? toneW : toneH;
        List<Integer> keys = new ArrayList<>();
        List<Double> minute = new ArrayList<>(), hr = new ArrayList<>();
        for (int k = fl[0]; k <= fl[1]; k++) {
            double tick = k + fit.phaseAt(k);
            Double m = meanLow(tone, tm, tick + 0.03, tick + 0.75), h = meanLow(hour, tm, tick + 0.03, tick + 0.75);
            if (m == null || h == null) continue;
            keys.add(k);
            minute.add(m);
            hr.add(h);
        }
        if (keys.size() < 3) return null;
        double bestScore = 0;
        Integer best = null;
        for (int which = 0; which < 2; which++) {
            List<Double> lv = which == 0 ? minute : hr;
            Env env = which == 0 ? tone : hour;
            double[] s = new double[lv.size()];
            for (int i = 0; i < s.length; i++) s[i] = lv.get(i);
            double floor = Math.max(median(s), 1e-12);
            Integer[] order = new Integer[s.length];
            for (int i = 0; i < s.length; i++) order[i] = i;
            Arrays.sort(order, (x, y) -> Double.compare(s[y], s[x]));
            for (int i : order) {
                double score = s[i] / floor;
                if (score < 4) break;
                int k = keys.get(i);
                if (!looksLikeMinuteTone(env, tm, k + fit.phaseAt(k))) continue;
                if (!missingTicksOk(fit, tm, k)) continue;
                if (score > bestScore) {
                    bestScore = score;
                    best = k;
                }
                break;
            }
        }
        return best;
    }

    // ------------------------------------------------------------------ result
    /** Phone clock error from everything heard so far. grid: Maidenhead square for the path delay ("" for none). */
    public Result analyse(String grid, double extraDelayS) {
        Result res = new Result();
        res.secondsHeard = secondsHeard();
        if (n < (CHUNK_S + 2) * fs) {
            res.reason = "need at least " + (CHUNK_S + 2) + " s of audio";
            return res;
        }
        double[] tm = timing();
        Fit wwv = fitTicks(Station.WWV, tm), wwvh = fitTicks(Station.WWVH, tm);
        boolean useWwv = wwv.ok ? (!wwvh.ok || wwv.snr * 4 >= wwvh.snr) : !wwvh.ok;
        Fit fit = useWwv ? wwv : wwvh;
        res.station = fit.station;
        res.snr = fit.snr;
        boolean silent = levelDbfs() < -65;
        if (!fit.ok || silent) {
            res.reason = silent ? "almost no audio: check the cable and the radio's volume"
                    : fit.snr >= MIN_TICK_SNR && fit.clicks() ? "that spike is a click, not a WWV tick"
                    : fit.snr < MIN_TICK_SNR ? String.format(java.util.Locale.US, "ticks too weak (%.1f, need %.0f)", fit.snr, MIN_TICK_SNR)
                    : String.format(java.util.Locale.US, "ticks unsteady (%.1f ms spread)", fit.spreadMs);
            return res;
        }
        res.spreadMs = fit.spreadMs;
        double path = grid == null || grid.trim().isEmpty() ? 0 : pathDelaySeconds(grid, fit.station);
        res.pathDelayS = path;
        double lag = path + extraDelayS;
        double tEnd = tm[0] + tm[1] * (n - 1), phaseEnd = fit.phaseAt(tEnd);
        res.clockErrorS = wrap(phaseEnd - lag, 1);
        Integer k0 = findMinute(fit, tm);
        if (k0 != null) {
            res.minuteFound = true;
            double phase0 = fit.phaseAt(k0);
            long mod = (((originS % 60) + 60) % 60 + k0) % 60;
            res.clockErrorS = wrap(mod + phase0 - lag, 60) + (phaseEnd - phase0);
        }
        res.ok = true;
        return res;
    }

    // ------------------------------------------------------------- path delay
    /** Centre of a 4- or 6-character Maidenhead square, or null. */
    static double[] gridToLatLon(String grid) {
        String g = grid.trim().toUpperCase(java.util.Locale.US);
        if (g.length() < 4) return null;
        char a = g.charAt(0), b = g.charAt(1), c = g.charAt(2), d = g.charAt(3);
        if (a < 'A' || a > 'R' || b < 'A' || b > 'R' || c < '0' || c > '9' || d < '0' || d > '9') return null;
        double lon = (a - 'A') * 20.0 - 180 + (c - '0') * 2, lat = (b - 'A') * 10.0 - 90 + (d - '0');
        if (g.length() >= 6 && g.charAt(4) >= 'A' && g.charAt(4) <= 'X' && g.charAt(5) >= 'A' && g.charAt(5) <= 'X') {
            lon += (g.charAt(4) - 'A') * (2 / 24.0) + 1 / 24.0;
            lat += (g.charAt(5) - 'A') * (1 / 24.0) + 1 / 48.0;
        } else {
            lon += 1;
            lat += 0.5;
        }
        return new double[]{lat, lon};
    }

    /** Rough sky-wave travel time: fewest F2 hops of at most ~4000 km, each up to a 300 km layer and back. */
    public static double pathDelaySeconds(String grid, Station st) {
        double[] here = gridToLatLon(grid);
        if (here == null) return 0;
        double R = 6371.0, r2 = R + 300.0;
        double la1 = Math.toRadians(here[0]), la2 = Math.toRadians(st.lat);
        double dLat = la2 - la1, dLon = Math.toRadians(st.lon - here[1]);
        double h = Math.pow(Math.sin(dLat / 2), 2) + Math.cos(la1) * Math.cos(la2) * Math.pow(Math.sin(dLon / 2), 2);
        double dist = 2 * R * Math.asin(Math.min(1, Math.sqrt(h)));
        int hops = Math.max(1, (int) Math.ceil(dist / 4000));
        double half = dist / hops / 2 / R;
        double leg = Math.sqrt(R * R + r2 * r2 - 2 * R * r2 * Math.cos(half));
        return 2 * hops * leg / 299792.458;
    }
}
