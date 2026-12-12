package com.bubsgarage.pockethf.core;

/**
 * Mixed-radix complex FFT for any size made of small factors (FT8 at 12 kHz uses 3840 = 2^8 x 3 x 5).
 * Recursive decimation in time with a shared twiddle table. Not the fastest possible, but a
 * 3840-point transform takes well under a millisecond and FT8 needs about 12 a second.
 */
final class Fft {
    final int n;
    private final int[] factors;
    private final double[] cos, sin;
    private final float[] tmpRe, tmpIm;
    private final float[] scratchRe = new float[16], scratchIm = new float[16];

    Fft(int n) {
        this.n = n;
        int[] f = new int[32];
        int nf = 0, rest = n;
        for (int p : new int[]{4, 2, 3, 5}) {
            while (rest % p == 0) {
                f[nf++] = p;
                rest /= p;
            }
        }
        for (int p = 7; rest > 1; p += 2) {
            while (rest % p == 0) {
                f[nf++] = p;
                rest /= p;
            }
        }
        factors = new int[nf];
        System.arraycopy(f, 0, factors, 0, nf);
        cos = new double[n];
        sin = new double[n];
        for (int i = 0; i < n; i++) {
            double a = -2 * Math.PI * i / n;
            cos[i] = Math.cos(a);
            sin[i] = Math.sin(a);
        }
        tmpRe = new float[n];
        tmpIm = new float[n];
    }

    /** Forward transform of (re, im) in place: X[k] = sum x[t] e^(-2 pi i k t / n). */
    void forward(float[] re, float[] im) {
        rec(re, im, 0, 1, tmpRe, tmpIm, 0, n, 0);
        System.arraycopy(tmpRe, 0, re, 0, n);
        System.arraycopy(tmpIm, 0, im, 0, n);
    }

    private void rec(float[] inRe, float[] inIm, int inOff, int stride,
                     float[] outRe, float[] outIm, int outOff, int len, int fi) {
        if (len == 1) {
            outRe[outOff] = inRe[inOff];
            outIm[outOff] = inIm[inOff];
            return;
        }
        int p = factors[fi];
        int m = len / p;
        for (int q = 0; q < p; q++) {
            rec(inRe, inIm, inOff + q * stride, stride * p, outRe, outIm, outOff + q * m, m, fi + 1);
        }
        int step = n / len;   // twiddle index step for this stage
        float[] sr = p <= 16 ? scratchRe : new float[p], si = p <= 16 ? scratchIm : new float[p];
        for (int k = 0; k < m; k++) {
            // gather the p sub-results for this k, multiplied by their twiddles
            for (int q = 0; q < p; q++) {
                float yr = outRe[outOff + q * m + k], yi = outIm[outOff + q * m + k];
                int t = (q * k * step) % n;
                double c = cos[t], s = sin[t];
                sr[q] = (float) (yr * c - yi * s);
                si[q] = (float) (yr * s + yi * c);
            }
            // small DFT of size p across them
            for (int s = 0; s < p; s++) {
                double accR = 0, accI = 0;
                for (int q = 0; q < p; q++) {
                    int t = (int) (((long) q * s * m * step) % n);
                    double c = cos[t], sn = sin[t];
                    accR += sr[q] * c - si[q] * sn;
                    accI += sr[q] * sn + si[q] * c;
                }
                outRe[outOff + s * m + k] = (float) accR;
                outIm[outOff + s * m + k] = (float) accI;
            }
        }
    }
}
