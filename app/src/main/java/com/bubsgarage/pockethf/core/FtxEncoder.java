package com.bubsgarage.pockethf.core;

import static com.bubsgarage.pockethf.core.FtxTables.FT4_COSTAS;
import static com.bubsgarage.pockethf.core.FtxTables.FT4_GRAY;
import static com.bubsgarage.pockethf.core.FtxTables.FT4_XOR;
import static com.bubsgarage.pockethf.core.FtxTables.FT8_COSTAS;
import static com.bubsgarage.pockethf.core.FtxTables.FT8_GRAY;
import static com.bubsgarage.pockethf.core.FtxTables.LDPC_GENERATOR;

/**
 * Turns a 77-bit payload into FT8 / FT4 channel tones, and tones into GFSK audio.
 * Ported from ft8_lib ft8/encode.c and demo/gen_ft8.c (MIT License, Copyright (c) 2018 Karlis Goba).
 */
public final class FtxEncoder {
    private FtxEncoder() {}

    private static final float GFSK_CONST_K = 5.336446f;   // pi * sqrt(2 / ln 2)

    private static int parity8(int x) {
        x ^= x >> 4;
        x ^= x >> 2;
        x ^= x >> 1;
        return x & 1;
    }

    /** 91 bits (12 bytes) -> 174-bit codeword (22 bytes). */
    private static int[] encode174(int[] message) {
        int[] codeword = new int[22];
        for (int j = 0; j < 22; ++j) codeword[j] = j < 12 ? message[j] : 0;
        int colMask = 0x80 >> (Ldpc.K % 8);
        int colIdx = 11;
        for (int i = 0; i < Ldpc.M; ++i) {
            int nsum = 0;
            for (int j = 0; j < 12; ++j) nsum ^= parity8(message[j] & LDPC_GENERATOR[i][j]);
            if ((nsum & 1) != 0) codeword[colIdx] |= colMask;
            colMask >>= 1;
            if (colMask == 0) {
                colMask = 0x80;
                ++colIdx;
            }
        }
        return codeword;
    }

    /** Channel tones (0..7 for FT8, 0..3 for FT4) for a payload. */
    public static int[] tones(Mode mode, int[] payload) {
        int[] p = payload.clone();
        if (mode == Mode.FT4) for (int i = 0; i < 10; i++) p[i] ^= FT4_XOR[i];
        int[] codeword = encode174(Ldpc.addCrc(p));
        int[] bit = {0x80, 0};   // mask, byte index
        int[] tones = new int[mode.numSymbols];
        if (mode == Mode.FT8) {
            for (int t = 0; t < 79; ++t) {
                if (t < 7) tones[t] = FT8_COSTAS[t];
                else if (t >= 36 && t < 43) tones[t] = FT8_COSTAS[t - 36];
                else if (t >= 72) tones[t] = FT8_COSTAS[t - 72];
                else tones[t] = FT8_GRAY[(nextBit(codeword, bit) << 2) | (nextBit(codeword, bit) << 1) | nextBit(codeword, bit)];
            }
        } else {
            for (int t = 0; t < 105; ++t) {
                if (t == 0 || t == 104) tones[t] = 0;
                else if (t < 5) tones[t] = FT4_COSTAS[0][t - 1];
                else if (t >= 34 && t < 38) tones[t] = FT4_COSTAS[1][t - 34];
                else if (t >= 67 && t < 71) tones[t] = FT4_COSTAS[2][t - 67];
                else if (t >= 100 && t < 104) tones[t] = FT4_COSTAS[3][t - 100];
                else tones[t] = FT4_GRAY[(nextBit(codeword, bit) << 1) | nextBit(codeword, bit)];
            }
        }
        return tones;
    }

    private static int nextBit(int[] codeword, int[] st) {
        int b = (codeword[st[1]] & st[0]) != 0 ? 1 : 0;
        st[0] >>= 1;
        if (st[0] == 0) {
            st[0] = 0x80;
            st[1]++;
        }
        return b;
    }

    /**
     * GFSK audio for a tone sequence: f0 is the audio frequency of tone 0 (Hz).
     * Output is amplitude 1.0 with short raised-cosine ramps at both ends.
     */
    public static float[] synthesize(Mode mode, int[] tones, float f0, int sampleRate) {
        float symbolBt = mode == Mode.FT4 ? 1.0f : 2.0f;
        int nSpsym = (int) (0.5f + sampleRate * mode.symbolPeriod);
        int nSym = tones.length;
        int nWave = nSym * nSpsym;
        double dphiPeak = 2 * Math.PI / nSpsym;
        double[] dphi = new double[nWave + 2 * nSpsym];
        double base = 2 * Math.PI * f0 / sampleRate;
        java.util.Arrays.fill(dphi, base);
        double[] pulse = new double[3 * nSpsym];
        for (int i = 0; i < 3 * nSpsym; ++i) {
            double t = i / (double) nSpsym - 1.5;
            double a1 = GFSK_CONST_K * symbolBt * (t + 0.5);
            double a2 = GFSK_CONST_K * symbolBt * (t - 0.5);
            pulse[i] = (erf(a1) - erf(a2)) / 2;
        }
        for (int i = 0; i < nSym; ++i) {
            int ib = i * nSpsym;
            for (int j = 0; j < 3 * nSpsym; ++j) dphi[j + ib] += dphiPeak * tones[i] * pulse[j];
        }
        for (int j = 0; j < 2 * nSpsym; ++j) {
            dphi[j] += dphiPeak * pulse[j + nSpsym] * tones[0];
            dphi[j + nSym * nSpsym] += dphiPeak * pulse[j] * tones[nSym - 1];
        }
        float[] signal = new float[nWave];
        double phi = 0;
        for (int k = 0; k < nWave; ++k) {
            signal[k] = (float) Math.sin(phi);
            phi = (phi + dphi[k + nSpsym]) % (2 * Math.PI);
        }
        int nRamp = nSpsym / 8;
        for (int i = 0; i < nRamp; ++i) {
            float env = (float) ((1 - Math.cos(2 * Math.PI * i / (2 * nRamp))) / 2);
            signal[i] *= env;
            signal[nWave - 1 - i] *= env;
        }
        return signal;
    }

    /** Abramowitz & Stegun 7.1.26 (error below 1.5e-7, far finer than 16-bit audio). */
    static double erf(double x) {
        double sign = x < 0 ? -1 : 1;
        x = Math.abs(x);
        double t = 1.0 / (1.0 + 0.3275911 * x);
        double y = 1.0 - (((((1.061405429 * t - 1.453152027) * t) + 1.421413741) * t - 0.284496736) * t + 0.254829592) * t * Math.exp(-x * x);
        return sign * y;
    }
}
