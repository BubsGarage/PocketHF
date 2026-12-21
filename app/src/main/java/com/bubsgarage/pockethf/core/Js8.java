package com.bubsgarage.pockethf.core;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * The JS8 physical layer: a frame of 12 characters (6 bits each) plus a 3-bit frame type, a CRC-12,
 * LDPC (174,87), and 79 8-FSK tones with three 7-symbol Costas sync blocks. Follows JS8Call-improved's
 * JS8_Mode/JS8.cpp (GPL-3.0-or-later, Jordan Sherer KN4CRD and contributors); the receive side
 * reuses PocketHF's FT8 waterfall and candidate search.
 */
public final class Js8 {
    private Js8() {}

    public static final int K = 87, N = 174, M = 87;   // information bits, codeword bits, checks

    /** Normal speed uses FT8's original Costas array three times; the others use three different ones. */
    private static final int[][] COSTAS_ORIGINAL = {{4, 2, 5, 6, 1, 3, 0}, {4, 2, 5, 6, 1, 3, 0}, {4, 2, 5, 6, 1, 3, 0}};
    private static final int[][] COSTAS_MODIFIED = {{0, 6, 2, 3, 5, 4, 1}, {1, 5, 0, 2, 3, 6, 4}, {2, 5, 0, 6, 4, 1, 3}};

    static int[][] costas(Mode m) {
        return m == Mode.JS8 ? COSTAS_ORIGINAL : COSTAS_MODIFIED;
    }

    private static final boolean[][] PARITY = new boolean[87][87];

    static {
        for (int r = 0; r < 87; r++) {
            String h = Js8Tables.PARITY_HEX[r];
            for (int c = 0; c < 87; c++) {
                int v = Character.digit(h.charAt(c / 4), 16);
                PARITY[r][c] = (v & (8 >> (c % 4))) != 0;
            }
        }
    }

    /** 6-bit value of a frame character, or -1. */
    public static int word(char c) {
        return Js8Tables.ALPHABET.indexOf(c);
    }

    public static boolean validFrame(String f) {
        if (f == null || f.length() != 12) return false;
        for (int i = 0; i < 12; i++) if (word(f.charAt(i)) < 0) return false;
        return true;
    }

    // ------------------------------------------------------------ CRC-12

    /** JS8's CRC: an augmented CRC-12 (polynomial 0xC06) over all 11 bytes, XOR 42. */
    static int crc12(byte[] b) {
        int rem = 0;
        for (byte x : b) {
            for (int i = 7; i >= 0; i--) {
                int bit = (x >> i) & 1;
                boolean top = (rem & 0x800) != 0;
                rem = ((rem << 1) | bit) & 0xFFF;
                if (top) rem ^= 0xC06;
            }
        }
        return rem ^ 42;
    }

    // ------------------------------------------------------------ encode

    /** The 79 tones (0..7) for a 12-character frame and its 3-bit frame type. */
    public static int[] tones(Mode mode, String frame, int type) {
        if (!validFrame(frame)) throw new IllegalArgumentException("not a JS8 frame: " + frame);
        byte[] bytes = new byte[11];
        for (int i = 0, j = 0; i < 12; i += 4, j += 3) {
            int w = (word(frame.charAt(i)) << 18) | (word(frame.charAt(i + 1)) << 12)
                    | (word(frame.charAt(i + 2)) << 6) | word(frame.charAt(i + 3));
            bytes[j] = (byte) (w >> 16);
            bytes[j + 1] = (byte) (w >> 8);
            bytes[j + 2] = (byte) w;
        }
        bytes[9] = (byte) ((type & 7) << 5);
        int crc = crc12(bytes);
        bytes[9] |= (byte) ((crc >> 7) & 0x1F);
        bytes[10] = (byte) ((crc & 0x7F) << 1);
        boolean[] msg = new boolean[87];
        for (int i = 0; i < 87; i++) msg[i] = (bytes[i / 8] & (0x80 >> (i % 8))) != 0;

        int[] t = new int[79];
        int[][] cs = costas(mode);
        for (int b = 0; b < 3; b++) System.arraycopy(cs[b], 0, t, 36 * b, 7);
        int pw = 0, ow = 0, nb = 0, ps = 7, os = 43;
        for (int i = 0; i < 87; i++) {
            int sum = 0;
            for (int j = 0; j < 87; j++) if (PARITY[i][j] && msg[j]) sum++;
            pw = (pw << 1) | (sum & 1);
            ow = (ow << 1) | (msg[i] ? 1 : 0);
            if (++nb == 3) {
                t[ps++] = pw;
                t[os++] = ow;
                pw = ow = nb = 0;
            }
        }
        return t;
    }

    /** Plain continuous-phase FSK (JS8 has no Gaussian shaping), started at the slot's start delay by the caller. */
    public static float[] synthesize(Mode mode, int[] tones, float f0, int rate) {
        int sps = Math.round(rate * mode.symbolPeriod);
        float[] out = new float[sps * tones.length];
        double ph = 0, spacing = mode.toneSpacing();
        int ramp = Math.max(1, sps / 16);
        for (int s = 0; s < tones.length; s++) {
            double dphi = 2 * Math.PI * (f0 + tones[s] * spacing) / rate;
            for (int k = 0; k < sps; k++) {
                int i = s * sps + k;
                double g = i < ramp ? (double) i / ramp : i >= out.length - ramp ? (double) (out.length - 1 - i) / ramp : 1;
                out[i] = (float) (g * Math.sin(ph));
                ph += dphi;
                if (ph > 2 * Math.PI) ph -= 2 * Math.PI;
            }
        }
        return out;
    }

    // ------------------------------------------------------------ decode

    /** One decoded JS8 frame. */
    public static final class Frame {
        public final Mode mode;
        public final String text;     // the 12 raw characters
        public final int type;        // 3-bit frame type
        public final float freqHz, dt;
        public final int snr;

        Frame(Mode mode, String text, int type, float freqHz, float dt, int snr) {
            this.mode = mode;
            this.text = text;
            this.type = type;
            this.freqHz = freqHz;
            this.dt = dt;
            this.snr = snr;
        }

        @Override
        public String toString() {
            return String.format(java.util.Locale.US, "%+3d %+4.1f %4.0f %s/%d", snr, dt, freqHz, text, type);
        }
    }

    /** The deeper passes below (on in the app; tests switch them off to compare). */
    public static boolean DEEP = true;
    /** Most ordered-statistics searches per slot (each is a few milliseconds). */
    static final int OSD_PER_SLOT = 40;

    /**
     * Passes after plain belief propagation fails, after js8core (Kelly-Shane Fuller, MIT):
     * more iterations, erasing either end, soft likelihoods, and last, ordered statistics
     * decoding with js8core's acceptance limits. Every answer must still pass the CRC.
     */
    static String[] deeper(Waterfall wf, FtxDecoder.Candidate c, float[] llr, byte[] cw, int[] osdBudget) {
        float[] work = new float[N];
        System.arraycopy(llr, 0, work, 0, N);
        if (bpDecode(work, 60, cw) == 0) {
            String[] r = extract(cw);
            if (r != null) return r;
        }
        for (int pass = 0; pass < 2; pass++) {
            System.arraycopy(llr, 0, work, 0, N);
            java.util.Arrays.fill(work, pass * 24, pass * 24 + 24, 0f);
            if (bpDecode(work, 60, cw) == 0) {
                String[] r = extract(cw);
                if (r != null) return r;
            }
        }
        if (softLikelihood(wf, c, work) && bpDecode(work, 60, cw) == 0) {
            String[] r = extract(cw);
            if (r != null) return r;
        }
        if (osdBudget[0] <= 0 || costasMatches(wf, c) < 9) return null;
        osdBudget[0]--;
        float evidence = 0;
        for (float v : llr) evidence += Math.abs(v);
        if (evidence <= 0) return null;
        Osd.Result o = Osd.decode(llr, Osd.refine(llr, 3, 0.6f));
        if (o == null || o.discrepancy > 0.065f * evidence || o.runnerUp - o.discrepancy < 0.0025f * evidence) return null;
        boolean zero = true;
        for (byte b : o.codeword) if (b != 0) zero = false;
        if (zero || syndrome(o.codeword) != 0) return null;
        System.arraycopy(o.codeword, 0, cw, 0, N);
        return extract(cw);
    }

    /** How many of the 21 Costas symbols have their strongest bin on the right tone. */
    static int costasMatches(Waterfall wf, FtxDecoder.Candidate c) {
        int[][] cs = costas(wf.mode);
        int base = FtxDecoder.candBase(wf, c), n = 0;
        for (int m = 0; m < 3; ++m) for (int k = 0; k < 7; ++k) {
            int sym = 36 * m + k, block = c.timeOffset + sym;
            if (block < 0 || block >= wf.numBlocks) continue;
            int p = base + sym * wf.blockStride, bestJ = 0;
            for (int j = 1; j < 8; ++j) if (wf.magInt(p + j) > wf.magInt(p + bestJ)) bestJ = j;
            if (bestJ == cs[m][k]) n++;
        }
        return n;
    }

    static int syncScore(Waterfall wf, FtxDecoder.Candidate c) {
        int[][] cs = costas(wf.mode);
        int score = 0, numAverage = 0;
        int base = FtxDecoder.candBase(wf, c);
        for (int m = 0; m < 3; ++m) {
            for (int k = 0; k < 7; ++k) {
                int block = 36 * m + k;
                int blockAbs = c.timeOffset + block;
                if (blockAbs < 0) continue;
                if (blockAbs >= wf.numBlocks) break;
                int p8 = base + block * wf.blockStride;
                int sm = cs[m][k];
                int v = wf.magInt(p8 + sm);
                if (sm > 0) {
                    score += v - wf.magInt(p8 + sm - 1);
                    ++numAverage;
                }
                if (sm < 7) {
                    score += v - wf.magInt(p8 + sm + 1);
                    ++numAverage;
                }
                if (k > 0 && blockAbs > 0) {
                    score += v - wf.magInt(p8 + sm - wf.blockStride);
                    ++numAverage;
                }
                if (k + 1 < 7 && blockAbs + 1 < wf.numBlocks) {
                    score += v - wf.magInt(p8 + sm + wf.blockStride);
                    ++numAverage;
                }
            }
        }
        if (numAverage > 0) score /= numAverage;
        return score;
    }

    public static List<Frame> decode(Waterfall wf) {
        List<FtxDecoder.Candidate> cands = FtxDecoder.findCandidates(wf, FtxDecoder.MAX_CANDIDATES, FtxDecoder.MIN_SCORE);
        List<Frame> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        float sp = wf.mode.symbolPeriod;
        float[] llr = new float[N];
        byte[] cw = new byte[N];
        double[] baseline = null;
        int[] osdBudget = {OSD_PER_SLOT};
        for (FtxDecoder.Candidate c : cands) {
            likelihood(wf, c, llr);
            FtxDecoder.normalize(llr);
            String[] res = null;
            if (bpDecode(llr, FtxDecoder.LDPC_ITERATIONS, cw) == 0) res = extract(cw);
            if (res == null && DEEP) res = deeper(wf, c, llr, cw, osdBudget);
            if (res == null) continue;
            String key = res[0] + "/" + res[1];
            if (!seen.add(key)) continue;
            if (out.size() >= FtxDecoder.MAX_DECODED) break;
            float freq = (wf.minBin + c.freqOffset + (float) c.freqSub / Waterfall.FREQ_OSR) / sp;
            float time = (c.timeOffset + (float) c.timeSub / Waterfall.TIME_OSR) * sp;
            float dt = time - (wf.mode.txDelay() + sp);
            if (baseline == null) baseline = FtxDecoder.noiseBaseline(wf);
            int type = Integer.parseInt(res[1]);
            int snr = FtxDecoder.snrFromTones(wf, c, tones(wf.mode, res[0], type), baseline);
            out.add(new Frame(wf.mode, res[0], type, freq, dt, snr));
        }
        return out;
    }

    /** Soft bits for the 58 data symbols; tone value = 3 bits MSB first (no Gray code in JS8). */
    static void likelihoodForTest(Waterfall wf, FtxDecoder.Candidate c, float[] llr) {
        likelihood(wf, c, llr);
    }

    private static void likelihood(Waterfall wf, FtxDecoder.Candidate c, float[] llr) {
        int base = FtxDecoder.candBase(wf, c);
        float[] s = new float[8];
        for (int k = 0; k < 58; ++k) {
            int symIdx = k + (k < 29 ? 7 : 14);
            int bitIdx = 3 * k;
            int block = c.timeOffset + symIdx;
            if (block < 0 || block >= wf.numBlocks) {
                llr[bitIdx] = llr[bitIdx + 1] = llr[bitIdx + 2] = 0;
                continue;
            }
            int p = base + symIdx * wf.blockStride;
            for (int j = 0; j < 8; ++j) s[j] = wf.magDb(p + j);
            llr[bitIdx] = max4(s[4], s[5], s[6], s[7]) - max4(s[0], s[1], s[2], s[3]);
            llr[bitIdx + 1] = max4(s[2], s[3], s[6], s[7]) - max4(s[0], s[1], s[4], s[5]);
            llr[bitIdx + 2] = max4(s[1], s[3], s[5], s[7]) - max4(s[0], s[2], s[4], s[6]);
        }
    }

    /**
     * Noncoherent soft demapper, after js8core's soft_likelihoods (Kelly-Shane Fuller, MIT).
     * Bin energies are scored against noise and signal-plus-noise levels estimated from the
     * Costas symbols, and each bit is log-sum-exp over all four tones on each side instead of the
     * strongest one. Returns false when the levels can't be estimated (then use the plain metric).
     */
    static boolean softLikelihood(Waterfall wf, FtxDecoder.Candidate c, float[] llr) {
        int[][] cs = costas(wf.mode);
        int base = FtxDecoder.candBase(wf, c);
        double[] act = new double[21], inact = new double[21 * 7];
        int na = 0, ni = 0;
        for (int m = 0; m < 3; ++m) {
            for (int k = 0; k < 7; ++k) {
                int sym = 36 * m + k, block = c.timeOffset + sym;
                if (block < 0 || block >= wf.numBlocks) continue;
                int p = base + sym * wf.blockStride;
                for (int j = 0; j < 8; ++j) {
                    double e = energy(wf, p + j);
                    if (j == cs[m][k]) act[na++] = e;
                    else if (j < 8) inact[ni++] = e;
                }
            }
        }
        if (na < 14) return false;
        double ln2 = Math.log(2);
        double n0 = median(inact, ni) / ln2, ns = median(act, na) / ln2;
        if (!(n0 > 0) || !(ns > n0)) return false;
        double sig = ns - n0, scale = sig / (n0 + sig) / n0;
        double[] sc = new double[8];
        for (int k = 0; k < 58; ++k) {
            int symIdx = k + (k < 29 ? 7 : 14);
            int bitIdx = 3 * k;
            int block = c.timeOffset + symIdx;
            if (block < 0 || block >= wf.numBlocks) {
                llr[bitIdx] = llr[bitIdx + 1] = llr[bitIdx + 2] = 0;
                continue;
            }
            int p = base + symIdx * wf.blockStride;
            for (int j = 0; j < 8; ++j) sc[j] = energy(wf, p + j) * scale;
            for (int b = 0; b < 3; ++b) {
                int mask = 4 >> b;
                double v = logSum(sc, mask, true) - logSum(sc, mask, false);
                llr[bitIdx + b] = (float) Math.max(-12, Math.min(12, v));
            }
        }
        return true;
    }

    private static double energy(Waterfall wf, int i) {
        return Math.pow(10, wf.magDb(i) / 10.0);
    }

    private static double logSum(double[] sc, int mask, boolean set) {
        double mx = Double.NEGATIVE_INFINITY;
        for (int j = 0; j < 8; ++j) if (((j & mask) != 0) == set) mx = Math.max(mx, sc[j]);
        double sum = 0;
        for (int j = 0; j < 8; ++j) if (((j & mask) != 0) == set) sum += Math.exp(sc[j] - mx);
        return mx + Math.log(sum);
    }

    private static double median(double[] v, int n) {
        double[] c = java.util.Arrays.copyOf(v, n);
        java.util.Arrays.sort(c);
        return n % 2 == 1 ? c[n / 2] : 0.5 * (c[n / 2 - 1] + c[n / 2]);
    }

    private static float max4(float a, float b, float c, float d) {
        return Math.max(Math.max(a, b), Math.max(c, d));
    }

    /** Message bits are the last 87 of the codeword. Returns {frame, type} if the CRC checks out. */
    public static String[] extract(byte[] cw) {
        byte[] b = new byte[11];
        for (int i = 0; i < 87; i++) if (cw[87 + i] != 0) b[i / 8] |= (byte) (0x80 >> (i % 8));
        int got = ((b[9] & 0x1F) << 7) | ((b[10] & 0xFF) >> 1);
        b[9] &= (byte) 0xE0;
        b[10] = 0;
        if (got != crc12(b)) return null;
        StringBuilder f = new StringBuilder(12);
        for (int i = 0; i < 12; i++) {
            int w = 0;
            for (int k = 0; k < 6; k++) w = (w << 1) | cw[87 + i * 6 + k];
            f.append(Js8Tables.ALPHABET.charAt(w));
        }
        int type = (cw[87 + 72] << 2) | (cw[87 + 73] << 1) | cw[87 + 74];
        return new String[]{f.toString(), String.valueOf(type)};
    }

    /** Failing parity checks of a hard codeword (0 = valid). */
    public static int syndrome(byte[] cw) {
        int errors = 0;
        for (int[] row : Js8Tables.NM) {
            int x = 0;
            for (int b : row) x ^= cw[b];
            if (x != 0) errors++;
        }
        return errors;
    }

    /** Belief propagation over JS8's (174,87) graph; llr = log(p1/p0). Returns failing checks (0 = valid). */
    static int bpDecode(float[] llr, int maxIters, byte[] cw) {
        int[][] nm = Js8Tables.NM, mn = Js8Tables.MN;
        float[][] tov = new float[N][3];
        float[][] toc = new float[M][7];
        int minErrors = M;
        for (int iter = 0; iter < maxIters; ++iter) {
            int sum = 0;
            for (int n = 0; n < N; ++n) {
                cw[n] = (byte) ((llr[n] + tov[n][0] + tov[n][1] + tov[n][2]) > 0 ? 1 : 0);
                sum += cw[n];
            }
            if (sum == 0) break;
            int errors = 0;
            for (int m = 0; m < M; ++m) {
                int x = 0;
                for (int b : nm[m]) x ^= cw[b];
                if (x != 0) ++errors;
            }
            if (errors < minErrors) {
                minErrors = errors;
                if (errors == 0) break;
            }
            for (int m = 0; m < M; ++m) {
                for (int i = 0; i < nm[m].length; ++i) {
                    int n = nm[m][i];
                    float t = llr[n];
                    for (int j = 0; j < 3; ++j) if (mn[n][j] != m) t += tov[n][j];
                    toc[m][i] = tanh(-t / 2);
                }
            }
            for (int n = 0; n < N; ++n) {
                for (int j = 0; j < 3; ++j) {
                    int m = mn[n][j];
                    float t = 1.0f;
                    for (int i = 0; i < nm[m].length; ++i) if (nm[m][i] != n) t *= toc[m][i];
                    tov[n][j] = -2 * atanh(t);
                }
            }
        }
        return minErrors;
    }

    private static float tanh(float x) {
        if (x < -4.97f) return -1.0f;
        if (x > 4.97f) return 1.0f;
        float x2 = x * x;
        return x * (945.0f + x2 * (105.0f + x2)) / (945.0f + x2 * (420.0f + x2 * 15.0f));
    }

    private static float atanh(float x) {
        float x2 = x * x;
        return x * (945.0f + x2 * (-735.0f + x2 * 64.0f)) / (945.0f + x2 * (-1050.0f + x2 * 225.0f));
    }
}
