package com.bubsgarage.pockethf.core;

import static com.bubsgarage.pockethf.core.FtxTables.FT4_COSTAS;
import static com.bubsgarage.pockethf.core.FtxTables.FT4_GRAY;
import static com.bubsgarage.pockethf.core.FtxTables.FT4_XOR;
import static com.bubsgarage.pockethf.core.FtxTables.FT8_COSTAS;
import static com.bubsgarage.pockethf.core.FtxTables.FT8_GRAY;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Finds and decodes every FT8 or FT4 signal in one slot's waterfall.
 * Ported from ft8_lib ft8/decode.c and demo/decode_ft8.c (MIT License, Copyright (c) 2018 Karlis Goba).
 * The SNR estimate is PocketHF's own (ft8_lib leaves it as a TODO).
 */
public final class FtxDecoder {
    public static final int MIN_SCORE = 10;
    public static final int MAX_CANDIDATES = 140;
    public static final int LDPC_ITERATIONS = 25;
    public static final int MAX_DECODED = 50;

    /** One decoded message. */
    public static final class Decode {
        public final Mode mode;
        public final String text;
        public final float freqHz;      // audio frequency of the lowest tone
        public final float dt;          // seconds, WSJT-X style (0 = on time)
        public final int snr;           // dB in 2500 Hz, WSJT-X style
        public final int[] payload;     // 10 bytes, for re-encoding
        final int score;

        Decode(Mode mode, String text, float freqHz, float dt, int snr, int[] payload, int score) {
            this.mode = mode;
            this.text = text;
            this.freqHz = freqHz;
            this.dt = dt;
            this.snr = snr;
            this.payload = payload;
            this.score = score;
        }

        @Override
        public String toString() {
            return String.format("%+3d %+4.1f %4.0f %s", snr, dt, freqHz, text);
        }
    }

    static final class Candidate {
        int score, timeOffset, freqOffset, timeSub, freqSub;

        Candidate copy() {
            Candidate c = new Candidate();
            c.score = score;
            c.timeOffset = timeOffset;
            c.freqOffset = freqOffset;
            c.timeSub = timeSub;
            c.freqSub = freqSub;
            return c;
        }
    }

    /** Offset of DT so that a signal starting 0.5 s into the slot reads 0.0 (WSJT-X convention). */
    static final float DT_FT8 = 0.5f + 0.16f, DT_FT4 = 0.5f + 0.048f;
    /**
     * Calibrates our SNR estimate to WSJT-X's: a straight-line fit against WSJT-X's reports for 268
     * signals in ft8_lib's set of real recordings (mean difference about 3 dB after the fit).
     */
    static float SNR_SLOPE = 0.77f, snrOffsetDb = -2.3f;

    private FtxDecoder() {}

    public static List<Decode> decode(Waterfall wf, FtxMessage.CallHash hash) {
        List<Candidate> cands = findCandidates(wf, MAX_CANDIDATES, MIN_SCORE);
        List<Decode> out = new ArrayList<>();
        Set<String> seen = new HashSet<>();
        float sp = wf.mode.symbolPeriod;
        float[] log174 = new float[Ldpc.N];
        byte[] plain = new byte[Ldpc.N];
        double[] baseline = null;
        for (Candidate c : cands) {
            int[] payload = decodeCandidate(wf, c, log174, plain);
            if (payload == null) continue;
            String key = Arrays.toString(payload);
            if (!seen.add(key)) continue;
            if (out.size() >= MAX_DECODED) break;
            String text = FtxMessage.unpack(payload, hash);
            if (text == null) continue;
            float freq = (wf.minBin + c.freqOffset + (float) c.freqSub / Waterfall.FREQ_OSR) / sp;
            float time = (c.timeOffset + (float) c.timeSub / Waterfall.TIME_OSR) * sp;
            float dt = time - (wf.mode == Mode.FT8 ? DT_FT8 : DT_FT4);
            if (baseline == null) baseline = noiseBaseline(wf);
            int snr = estimateSnr(wf, c, payload, baseline);
            out.add(new Decode(wf.mode, text, freq, dt, snr, payload, c.score));
        }
        return out;
    }

    // ------------------------------------------------------------ candidates

    static int candBase(Waterfall wf, Candidate c) {
        int offset = c.timeOffset;
        offset = offset * Waterfall.TIME_OSR + c.timeSub;
        offset = offset * Waterfall.FREQ_OSR + c.freqSub;
        offset = offset * wf.numBins + c.freqOffset;
        return offset;
    }

    private static int ft8SyncScore(Waterfall wf, Candidate c) {
        int score = 0, numAverage = 0;
        int base = candBase(wf, c);
        for (int m = 0; m < 3; ++m) {
            for (int k = 0; k < 7; ++k) {
                int block = 36 * m + k;
                int blockAbs = c.timeOffset + block;
                if (blockAbs < 0) continue;
                if (blockAbs >= wf.numBlocks) break;
                int p8 = base + block * wf.blockStride;
                int sm = FT8_COSTAS[k];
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

    private static int ft4SyncScore(Waterfall wf, Candidate c) {
        int score = 0, numAverage = 0;
        int base = candBase(wf, c);
        for (int m = 0; m < 4; ++m) {
            for (int k = 0; k < 4; ++k) {
                int block = 1 + 33 * m + k;
                int blockAbs = c.timeOffset + block;
                if (blockAbs < 0) continue;
                if (blockAbs >= wf.numBlocks) break;
                int p4 = base + block * wf.blockStride;
                int sm = FT4_COSTAS[m][k];
                int v = wf.magInt(p4 + sm);
                if (sm > 0) {
                    score += v - wf.magInt(p4 + sm - 1);
                    ++numAverage;
                }
                if (sm < 3) {
                    score += v - wf.magInt(p4 + sm + 1);
                    ++numAverage;
                }
                if (k > 0 && blockAbs > 0) {
                    score += v - wf.magInt(p4 + sm - wf.blockStride);
                    ++numAverage;
                }
                if (k + 1 < 4 && blockAbs + 1 < wf.numBlocks) {
                    score += v - wf.magInt(p4 + sm + wf.blockStride);
                    ++numAverage;
                }
            }
        }
        if (numAverage > 0) score /= numAverage;
        return score;
    }

    static List<Candidate> findCandidates(Waterfall wf, int numCandidates, int minScore) {
        boolean ft4 = wf.mode == Mode.FT4, js8 = wf.mode.isJs8();
        int numTones = wf.mode.numTones;
        Candidate[] heap = new Candidate[numCandidates];
        int heapSize = 0;
        Candidate c = new Candidate();
        for (c.timeSub = 0; c.timeSub < Waterfall.TIME_OSR; ++c.timeSub) {
            for (c.freqSub = 0; c.freqSub < Waterfall.FREQ_OSR; ++c.freqSub) {
                for (c.timeOffset = -10; c.timeOffset < 20; ++c.timeOffset) {
                    for (c.freqOffset = 0; c.freqOffset + numTones - 1 < wf.numBins; ++c.freqOffset) {
                        c.score = ft4 ? ft4SyncScore(wf, c) : js8 ? Js8.syncScore(wf, c) : ft8SyncScore(wf, c);
                        if (c.score < minScore) continue;
                        if (heapSize == numCandidates && c.score > heap[0].score) {
                            --heapSize;
                            heap[0] = heap[heapSize];
                            heapifyDown(heap, heapSize);
                        }
                        if (heapSize < numCandidates) {
                            heap[heapSize] = c.copy();
                            ++heapSize;
                            heapifyUp(heap, heapSize);
                        }
                    }
                }
            }
        }
        int lenUnsorted = heapSize;
        while (lenUnsorted > 1) {
            Candidate tmp = heap[lenUnsorted - 1];
            heap[lenUnsorted - 1] = heap[0];
            heap[0] = tmp;
            lenUnsorted--;
            heapifyDown(heap, lenUnsorted);
        }
        List<Candidate> list = new ArrayList<>(heapSize);
        for (int i = 0; i < heapSize; i++) list.add(heap[i]);
        return list;
    }

    private static void heapifyDown(Candidate[] heap, int heapSize) {
        int current = 0;
        while (true) {
            int left = 2 * current + 1, right = left + 1, smallest = current;
            if (left < heapSize && heap[left].score < heap[smallest].score) smallest = left;
            if (right < heapSize && heap[right].score < heap[smallest].score) smallest = right;
            if (smallest == current) break;
            Candidate tmp = heap[smallest];
            heap[smallest] = heap[current];
            heap[current] = tmp;
            current = smallest;
        }
    }

    private static void heapifyUp(Candidate[] heap, int heapSize) {
        int current = heapSize - 1;
        while (current > 0) {
            int parent = (current - 1) / 2;
            if (!(heap[current].score < heap[parent].score)) break;
            Candidate tmp = heap[parent];
            heap[parent] = heap[current];
            heap[current] = tmp;
            current = parent;
        }
    }

    // ------------------------------------------------------------ decoding one candidate

    private static int[] decodeCandidate(Waterfall wf, Candidate c, float[] log174, byte[] plain) {
        if (wf.mode == Mode.FT4) ft4Likelihood(wf, c, log174);
        else ft8Likelihood(wf, c, log174);
        normalize(log174);
        int errors = Ldpc.bpDecode(log174, LDPC_ITERATIONS, plain);
        if (errors > 0) return null;
        int[] a91 = new int[12];
        for (int i = 0; i < Ldpc.K; ++i) {
            if (plain[i] != 0) a91[i / 8] |= 0x80 >> (i % 8);
        }
        int crcExtracted = Ldpc.extractCrc(a91);
        a91[9] &= 0xF8;
        a91[10] = 0;
        int crcCalculated = Ldpc.crc(a91, 96 - 14);
        if (crcExtracted != crcCalculated) return null;
        int[] payload = new int[10];
        for (int i = 0; i < 10; ++i) payload[i] = wf.mode == Mode.FT4 ? a91[i] ^ FT4_XOR[i] : a91[i];
        return payload;
    }

    private static void ft8Likelihood(Waterfall wf, Candidate c, float[] log174) {
        int base = candBase(wf, c);
        float[] s2 = new float[8];
        for (int k = 0; k < 58; ++k) {
            int symIdx = k + (k < 29 ? 7 : 14);
            int bitIdx = 3 * k;
            int block = c.timeOffset + symIdx;
            if (block < 0 || block >= wf.numBlocks) {
                log174[bitIdx] = log174[bitIdx + 1] = log174[bitIdx + 2] = 0;
                continue;
            }
            int p = base + symIdx * wf.blockStride;
            for (int j = 0; j < 8; ++j) s2[j] = wf.magDb(p + FT8_GRAY[j]);
            log174[bitIdx] = max4(s2[4], s2[5], s2[6], s2[7]) - max4(s2[0], s2[1], s2[2], s2[3]);
            log174[bitIdx + 1] = max4(s2[2], s2[3], s2[6], s2[7]) - max4(s2[0], s2[1], s2[4], s2[5]);
            log174[bitIdx + 2] = max4(s2[1], s2[3], s2[5], s2[7]) - max4(s2[0], s2[2], s2[4], s2[6]);
        }
    }

    private static void ft4Likelihood(Waterfall wf, Candidate c, float[] log174) {
        int base = candBase(wf, c);
        float[] s2 = new float[4];
        for (int k = 0; k < 87; ++k) {
            int symIdx = k + (k < 29 ? 5 : (k < 58 ? 9 : 13));
            int bitIdx = 2 * k;
            int block = c.timeOffset + symIdx;
            if (block < 0 || block >= wf.numBlocks) {
                log174[bitIdx] = log174[bitIdx + 1] = 0;
                continue;
            }
            int p = base + symIdx * wf.blockStride;
            for (int j = 0; j < 4; ++j) s2[j] = wf.magDb(p + FT4_GRAY[j]);
            log174[bitIdx] = Math.max(s2[2], s2[3]) - Math.max(s2[0], s2[1]);
            log174[bitIdx + 1] = Math.max(s2[1], s2[3]) - Math.max(s2[0], s2[2]);
        }
    }

    private static float max4(float a, float b, float c, float d) {
        return Math.max(Math.max(a, b), Math.max(c, d));
    }

    static void normalize(float[] log174) {
        float sum = 0, sum2 = 0;
        for (int i = 0; i < Ldpc.N; ++i) {
            sum += log174[i];
            sum2 += log174[i] * log174[i];
        }
        float invN = 1.0f / Ldpc.N;
        float variance = (sum2 - (sum * sum * invN)) * invN;
        float norm = (float) Math.sqrt(24.0f / variance);
        for (int i = 0; i < Ldpc.N; ++i) log174[i] *= norm;
    }

    // ------------------------------------------------------------ SNR

    /**
     * Signal power from the tones we now know were sent, noise from the other tones in the same
     * symbols, scaled to WSJT-X's 2500 Hz reference bandwidth.
     */
    private static int estimateSnr(Waterfall wf, Candidate c, int[] payload, double[] baseline) {
        return snrFromTones(wf, c, FtxEncoder.tones(wf.mode, payload), baseline);
    }

    static int snrFromTones(Waterfall wf, Candidate c, int[] tones, double[] baseline) {
        int base = candBase(wf, c);
        double sig = 0;
        int ns = 0;
        for (int s = 0; s < tones.length; s++) {
            int block = c.timeOffset + s;
            if (block < 0 || block >= wf.numBlocks) continue;
            sig += Math.pow(10, wf.magDb(base + s * wf.blockStride + tones[s]) / 10.0);
            ns++;
        }
        int bin = Math.min(baseline.length - 1, Math.max(0, c.freqOffset + wf.mode.numTones / 2));
        double nb = baseline[bin];
        if (ns == 0 || nb <= 0) return -30;
        double ratio = Math.max(sig / ns / nb - 1, 1e-4);
        // Hann window noise bandwidth = 1.5 bins of (tone spacing / 2) Hz
        double binBw = 1.5 * (wf.mode.toneSpacing() / Waterfall.FREQ_OSR);
        double snr = SNR_SLOPE * (10 * Math.log10(ratio) + 10 * Math.log10(binBw / 2500.0)) + snrOffsetDb;
        return (int) Math.round(Math.max(-30, Math.min(49, snr)));
    }

    /**
     * Noise floor per tone bin: the average power of each bin over the slot, then the 20th percentile
     * of those averages within +-250 Hz (signals are sparse enough that the low end is noise).
     */
    static double[] noiseBaseline(Waterfall wf) {
        int nb = wf.numBins;
        double[] avg = new double[nb];
        int count = 0;
        for (int b = 0; b < wf.numBlocks; b++) {
            for (int ts = 0; ts < Waterfall.TIME_OSR; ts++) {
                int row = b * wf.blockStride + ts * Waterfall.FREQ_OSR * nb;   // freqSub 0
                for (int k = 0; k < nb; k++) avg[k] += Math.pow(10, wf.magDb(row + k) / 10.0);
                count++;
            }
        }
        if (count > 0) for (int k = 0; k < nb; k++) avg[k] /= count;
        int half = Math.max(4, (int) (250 * wf.mode.symbolPeriod));
        double[] out = new double[nb];
        double[] win = new double[2 * half + 1];
        for (int k = 0; k < nb; k++) {
            int lo = Math.max(0, k - half), hi = Math.min(nb - 1, k + half), n = 0;
            for (int j = lo; j <= hi; j++) win[n++] = avg[j];
            Arrays.sort(win, 0, n);
            out[k] = win[n / 5];
        }
        return out;
    }
}
