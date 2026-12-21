package com.bubsgarage.pockethf.core;

import java.util.Arrays;

/**
 * Ordered statistics decoding for JS8's (174,87) code, the last try when belief propagation
 * fails. Port of js8core's ordered_statistics_decode and refine_reliabilities (Kelly-Shane
 * Fuller, MIT), after Lin and Costello and Franke, Somerville and Taylor (QEX 2020).
 * The generator rows are reduced over the most reliable independent bits; candidates re-encode
 * those hard decisions with up to two flips (plus a filtered third), and the one closest to the
 * received soft bits wins. llr = log(p1/p0), as in Js8.bpDecode. Codeword: parity 0..86, message 87..173.
 */
final class Osd {
    static final int N = 174, K = 87;
    private static final int W = 3;   // longs per 174-bit row

    private Osd() {}

    /** Message bit r feeds parity bit p when the parity matrix says so, and its own position 87+r. */
    private static long[][] generator;

    private static synchronized long[][] generator() {
        if (generator != null) return generator;
        // Null space of H (from the NM check table): solve for parity bits given each unit message.
        // H = [A | B] over columns 0..86 (parity) and 87..173 (message); parity = A^-1 B m.
        int[][] nm = Js8Tables.NM;
        int m = nm.length;
        long[][] h = new long[m][W];
        for (int i = 0; i < m; i++) for (int b : nm[i]) flip(h[i], b);
        // Gauss-Jordan on the parity columns 0..86
        int[] pivRow = new int[K];
        int rank = 0;
        for (int col = 0; col < K; col++) {
            int f = rank;
            while (f < m && !test(h[f], col)) f++;
            if (f == m) throw new IllegalStateException("parity part not invertible");
            long[] t = h[rank]; h[rank] = h[f]; h[f] = t;
            for (int r = 0; r < m; r++) if (r != rank && test(h[r], col)) xor(h[r], h[rank]);
            pivRow[col] = rank++;
        }
        long[][] g = new long[K][W];
        for (int r = 0; r < K; r++) {
            set(g[r], K + r);
            // row pivRow[p]: parity bit p + sum(message bits in that row) = 0
            for (int p = 0; p < K; p++) if (test(h[pivRow[p]], K + r)) set(g[r], p);
        }
        generator = g;
        return g;
    }

    static final class Result {
        final byte[] codeword = new byte[N];
        float discrepancy, runnerUp;
    }

    /**
     * Closest codeword to llr, searching in the order of reliability (refined values if given).
     * Returns null if the ordered positions don't span the code.
     */
    static Result decode(float[] llr, float[] orderBy) {
        long[][] gen = generator();
        float[] rel = orderBy != null ? orderBy : llr;
        Integer[] idx = new Integer[N];
        for (int i = 0; i < N; i++) idx[i] = i;
        Arrays.sort(idx, (a, b) -> Float.compare(Math.abs(rel[b]), Math.abs(rel[a])));
        long[] hard = new long[W], received = new long[W];
        for (int k = 0; k < N; k++) {
            if (rel[k] > 0) set(hard, k);
            if (llr[k] > 0) set(received, k);
        }
        long[][] rows = new long[K][];
        for (int r = 0; r < K; r++) rows[r] = gen[r].clone();
        int[] pivot = new int[K];
        int rank = 0;
        for (int position : idx) {
            if (rank == K) break;
            int f = rank;
            while (f < K && !test(rows[f], position)) f++;
            if (f == K) continue;
            long[] t = rows[rank]; rows[rank] = rows[f]; rows[f] = t;
            for (int r = 0; r < K; r++) if (r != rank && test(rows[r], position)) xor(rows[r], rows[rank]);
            pivot[rank++] = position;
        }
        if (rank != K) return null;

        long[] base = new long[W];
        for (int r = 0; r < K; r++) if (test(hard, pivot[r])) xor(base, rows[r]);

        float[] absL = new float[N];
        for (int k = 0; k < N; k++) absL[k] = Math.abs(llr[k]);
        long[] best = base.clone(), cand = new long[W], one = new long[W];
        float bestCost = cost(base, received, absL), second = Float.MAX_VALUE;

        for (int a = 0; a < K; a++) {
            for (int w = 0; w < W; w++) one[w] = base[w] ^ rows[a][w];
            float c1 = cost(one, received, absL);
            if (c1 < bestCost) { second = bestCost; bestCost = c1; System.arraycopy(one, 0, best, 0, W); }
            else if (c1 < second && !Arrays.equals(one, best)) second = c1;
            for (int b = a + 1; b < K; b++) {
                for (int w = 0; w < W; w++) cand[w] = one[w] ^ rows[b][w];
                float c2 = cost(cand, received, absL);
                if (c2 < bestCost) { second = bestCost; bestCost = c2; System.arraycopy(cand, 0, best, 0, W); }
                else if (c2 < second && !Arrays.equals(cand, best)) second = c2;
            }
        }

        // Order 3, filtered (Wu and Hadjicostis 2007, Theorem 2; t = 43, theta = 10):
        // only cost triples that disagree with the hard decisions on few reliable non-pivot bits.
        final int T = 43, THETA = 10;
        long[] isPivot = new long[W];
        for (int p : pivot) set(isPivot, p);
        int[] reliable = new int[T];
        int found = 0;
        for (int position : idx) {
            if (found == T) break;
            if (!test(isPivot, position)) reliable[found++] = position;
        }
        long[] packed = new long[K];
        for (int r = 0; r < K; r++) packed[r] = pack(rows[r], reliable, found);
        long[] mis = new long[W];
        for (int w = 0; w < W; w++) mis[w] = base[w] ^ hard[w];
        long pm = pack(mis, reliable, found);
        for (int a = 0; a < K; a++) {
            for (int b = a + 1; b < K; b++) {
                long ab = pm ^ packed[a] ^ packed[b];
                for (int c = b + 1; c < K; c++) {
                    if (Long.bitCount(ab ^ packed[c]) > THETA - 3) continue;
                    for (int w = 0; w < W; w++) cand[w] = base[w] ^ rows[a][w] ^ rows[b][w] ^ rows[c][w];
                    float c3 = cost(cand, received, absL);
                    if (c3 < bestCost) { second = bestCost; bestCost = c3; System.arraycopy(cand, 0, best, 0, W); }
                    else if (c3 < second && !Arrays.equals(cand, best)) second = c3;
                }
            }
        }

        Result res = new Result();
        for (int k = 0; k < N; k++) res.codeword[k] = (byte) (test(best, k) ? 1 : 0);
        res.discrepancy = bestCost;
        res.runnerUp = second;
        return res;
    }

    /** A short, damped belief propagation pass whose output orders the search (Zhang et al. 2023). */
    static float[] refine(float[] llr, int rounds, float feedback) {
        int[][] nm = Js8Tables.NM, mn = Js8Tables.MN;
        int m = nm.length;
        // incoming[bit][k] from the bit's k-th check
        float[][] incoming = new float[N][mn[0].length];
        float[][] checkTanh = new float[m][];
        for (int i = 0; i < m; i++) checkTanh[i] = new float[nm[i].length];
        for (int round = 0; round < rounds; round++) {
            for (int chk = 0; chk < m; chk++) {
                int[] bits = nm[chk];
                for (int j = 0; j < bits.length; j++) {
                    int bit = bits[j];
                    float others = 0;
                    for (int k = 0; k < mn[bit].length; k++) if (mn[bit][k] != chk) others += incoming[bit][k];
                    checkTanh[chk][j] = (float) Math.tanh(-(llr[bit] + feedback * others) / 2.0);
                }
            }
            for (int bit = 0; bit < N; bit++) {
                for (int k = 0; k < mn[bit].length; k++) {
                    int chk = mn[bit][k];
                    float prod = 1;
                    int[] bits = nm[chk];
                    for (int j = 0; j < bits.length; j++) if (bits[j] != bit) prod *= checkTanh[chk][j];
                    float lim = 1 - 1e-6f;
                    prod = Math.max(-lim, Math.min(lim, prod));
                    incoming[bit][k] = (float) (2 * atanh(-prod));
                }
            }
        }
        float[] out = new float[N];
        for (int bit = 0; bit < N; bit++) {
            float s = 0;
            for (float v : incoming[bit]) s += v;
            out[bit] = llr[bit] + feedback * s;
        }
        return out;
    }

    private static double atanh(double x) {
        return 0.5 * Math.log((1 + x) / (1 - x));
    }

    private static long pack(long[] row, int[] reliable, int n) {
        long p = 0;
        for (int i = 0; i < n; i++) if (test(row, reliable[i])) p |= 1L << i;
        return p;
    }

    private static float cost(long[] cand, long[] received, float[] absL) {
        float total = 0;
        for (int w = 0; w < W; w++) {
            long d = cand[w] ^ received[w];
            while (d != 0) {
                int k = w * 64 + Long.numberOfTrailingZeros(d);
                total += absL[k];
                d &= d - 1;
            }
        }
        return total;
    }

    private static boolean test(long[] r, int k) {
        return ((r[k >> 6] >>> (k & 63)) & 1L) != 0;
    }

    private static void set(long[] r, int k) {
        r[k >> 6] |= 1L << (k & 63);
    }

    private static void flip(long[] r, int k) {
        r[k >> 6] ^= 1L << (k & 63);
    }

    private static void xor(long[] a, long[] b) {
        for (int w = 0; w < W; w++) a[w] ^= b[w];
    }
}
