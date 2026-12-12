package com.bubsgarage.pockethf.core;

import static com.bubsgarage.pockethf.core.FtxTables.LDPC_MN;
import static com.bubsgarage.pockethf.core.FtxTables.LDPC_NM;
import static com.bubsgarage.pockethf.core.FtxTables.LDPC_NUM_ROWS;

/**
 * LDPC(174,91) belief-propagation decoder and the FT8 CRC-14.
 * Ported from ft8_lib (ft8/ldpc.c, ft8/crc.c; MIT License, Copyright (c) 2018 Karlis Goba).
 */
final class Ldpc {
    private Ldpc() {}

    static final int N = 174;   // codeword bits
    static final int K = 91;    // payload + CRC bits
    static final int M = 83;    // parity checks

    /**
     * Belief propagation. codeword holds log likelihoods log(p1/p0); plain gets the hard bits.
     * Returns the number of parity checks still failing (0 = a valid codeword).
     */
    static int bpDecode(float[] codeword, int maxIters, byte[] plain) {
        float[][] tov = new float[N][3];
        float[][] toc = new float[M][7];
        int minErrors = M;

        for (int iter = 0; iter < maxIters; ++iter) {
            int plainSum = 0;
            for (int n = 0; n < N; ++n) {
                plain[n] = (byte) ((codeword[n] + tov[n][0] + tov[n][1] + tov[n][2]) > 0 ? 1 : 0);
                plainSum += plain[n];
            }
            if (plainSum == 0) break;   // all zeros: nothing to find

            int errors = check(plain);
            if (errors < minErrors) {
                minErrors = errors;
                if (errors == 0) break;
            }

            for (int m = 0; m < M; ++m) {
                for (int nIdx = 0; nIdx < LDPC_NUM_ROWS[m]; ++nIdx) {
                    int n = LDPC_NM[m][nIdx] - 1;
                    float tnm = codeword[n];
                    for (int mIdx = 0; mIdx < 3; ++mIdx) {
                        if ((LDPC_MN[n][mIdx] - 1) != m) tnm += tov[n][mIdx];
                    }
                    toc[m][nIdx] = fastTanh(-tnm / 2);
                }
            }

            for (int n = 0; n < N; ++n) {
                for (int mIdx = 0; mIdx < 3; ++mIdx) {
                    int m = LDPC_MN[n][mIdx] - 1;
                    float tmn = 1.0f;
                    for (int nIdx = 0; nIdx < LDPC_NUM_ROWS[m]; ++nIdx) {
                        if ((LDPC_NM[m][nIdx] - 1) != n) tmn *= toc[m][nIdx];
                    }
                    tov[n][mIdx] = -2 * fastAtanh(tmn);
                }
            }
        }
        return minErrors;
    }

    static int check(byte[] codeword) {
        int errors = 0;
        for (int m = 0; m < M; ++m) {
            int x = 0;
            for (int i = 0; i < LDPC_NUM_ROWS[m]; ++i) x ^= codeword[LDPC_NM[m][i] - 1];
            if (x != 0) ++errors;
        }
        return errors;
    }

    private static float fastTanh(float x) {
        if (x < -4.97f) return -1.0f;
        if (x > 4.97f) return 1.0f;
        float x2 = x * x;
        float a = x * (945.0f + x2 * (105.0f + x2));
        float b = 945.0f + x2 * (420.0f + x2 * 15.0f);
        return a / b;
    }

    private static float fastAtanh(float x) {
        float x2 = x * x;
        float a = x * (945.0f + x2 * (-735.0f + x2 * 64.0f));
        float b = 945.0f + x2 * (-1050.0f + x2 * 225.0f);
        return a / b;
    }

    // ---------------------------------------------------------------- CRC-14

    private static final int CRC_POLY = 0x2757;
    private static final int CRC_WIDTH = 14;
    private static final int TOPBIT = 1 << (CRC_WIDTH - 1);

    /** CRC-14 over the first numBits bits of message (bytes, MSB first). */
    static int crc(int[] message, int numBits) {
        int rem = 0;
        int idxByte = 0;
        for (int idxBit = 0; idxBit < numBits; ++idxBit) {
            if (idxBit % 8 == 0) {
                rem ^= (message[idxByte] & 0xFF) << (CRC_WIDTH - 8);
                ++idxByte;
            }
            if ((rem & TOPBIT) != 0) rem = (rem << 1) ^ CRC_POLY;
            else rem = rem << 1;
        }
        return rem & ((TOPBIT << 1) - 1);
    }

    /** The 14 CRC bits stored after the 77 payload bits of a 91-bit block. */
    static int extractCrc(int[] a91) {
        return ((a91[9] & 0x07) << 11) | ((a91[10] & 0xFF) << 3) | ((a91[11] & 0xFF) >> 5);
    }

    /** 77-bit payload (10 bytes) -> 91-bit block with CRC (12 bytes). */
    static int[] addCrc(int[] payload) {
        int[] a91 = new int[12];
        for (int i = 0; i < 10; i++) a91[i] = payload[i] & 0xFF;
        a91[9] &= 0xF8;
        a91[10] = 0;
        int checksum = crc(a91, 96 - 14);
        a91[9] |= (checksum >> 11) & 0xFF;
        a91[10] = (checksum >> 3) & 0xFF;
        a91[11] = (checksum << 5) & 0xFF;
        return a91;
    }
}
