package com.bubsgarage.pockethf;

import android.graphics.Bitmap;
import android.graphics.Color;

import com.bubsgarage.pockethf.core.Spectrum;

/**
 * The scrolling waterfall picture (newest row at the top), coloured from the current HRL theme:
 * black for the noise floor rising through the theme's logo colours to its hottest colour.
 */
final class WaterfallBitmap {
    static final int W = Spectrum.BINS;      // 512 columns = 0..3000 Hz
    static final int H = 160;                // rows, about 13 seconds

    private final int[] px = new int[W * H];
    private final Bitmap bmp = Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
    private final int[] palette = new int[256];
    private String paletteFor = "";
    private float floor = Float.NaN;
    private final float[] sorted = new float[W];

    Bitmap bitmap() {
        return bmp;
    }

    void setTheme(HrlTheme t) {
        if (t.name.equals(paletteFor)) return;
        paletteFor = t.name;
        int[] stops = {Color.BLACK, t.color(HrlTheme.LOGO4), t.color(HrlTheme.LOGO2), t.color(HrlTheme.LOGO0), t.color(HrlTheme.HOT), Color.WHITE};
        float[] at = {0f, 0.25f, 0.5f, 0.72f, 0.9f, 1f};
        for (int i = 0; i < 256; i++) {
            float x = i / 255f;
            int k = 0;
            while (k < at.length - 2 && x > at[k + 1]) k++;
            float f = (x - at[k]) / (at[k + 1] - at[k]);
            palette[i] = mix(stops[k], stops[k + 1], Math.max(0, Math.min(1, f)));
        }
        java.util.Arrays.fill(px, Color.BLACK);
        bmp.setPixels(px, 0, W, 0, 0, W, H);
    }

    private static int mix(int a, int b, float f) {
        int r = (int) (Color.red(a) + (Color.red(b) - Color.red(a)) * f);
        int g = (int) (Color.green(a) + (Color.green(b) - Color.green(a)) * f);
        int bl = (int) (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * f);
        return Color.rgb(r, g, bl);
    }

    /** Adds a row (dB values) at the top. */
    void addRow(float[] db) {
        // noise floor: the 30th percentile of this row, smoothed over time
        System.arraycopy(db, 0, sorted, 0, W);
        java.util.Arrays.sort(sorted);
        float f = sorted[W * 3 / 10];
        floor = Float.isNaN(floor) ? f : floor * 0.9f + f * 0.1f;
        System.arraycopy(px, 0, px, W, W * (H - 1));
        for (int x = 0; x < W; x++) {
            float v = (db[x] - floor + 3f) / 30f;     // 0 = a little under the floor, 1 = 27 dB over it
            int i = (int) (Math.max(0f, Math.min(1f, v)) * 255);
            px[x] = palette[i];
        }
        bmp.setPixels(px, 0, W, 0, 0, W, H);
    }

    /** Clear to black (theme change or mode switch). */
    void clear() {
        java.util.Arrays.fill(px, Color.BLACK);
        bmp.setPixels(px, 0, W, 0, 0, W, H);
        floor = Float.NaN;
    }

    static int columnFor(float hz) {
        return Math.max(0, Math.min(W - 1, (int) (hz / Spectrum.MAX_HZ * W)));
    }
}
