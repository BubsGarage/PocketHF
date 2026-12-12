package com.bubsgarage.pockethf;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

import java.io.DataInputStream;
import java.io.IOException;
import java.util.List;

/**
 * Offline map of what you're hearing: country outlines bundled with the app (world.geo.json, public
 * domain, from Natural Earth) drawn flat (equirectangular), with a dot per station heard.
 */
final class WorldMap {
    static final int W = 840, H = 420;
    private static short[][] rings;

    static final class Dot {
        final double lat, lon;
        final int color;
        final boolean big;

        Dot(double lat, double lon, int color, boolean big) {
            this.lat = lat;
            this.lon = lon;
            this.color = color;
            this.big = big;
        }
    }

    private WorldMap() {}

    private static synchronized void load(Context c) {
        if (rings != null) return;
        try (DataInputStream in = new DataInputStream(c.getAssets().open("world.bin"))) {
            int n = in.readInt();
            short[][] r = new short[n][];
            for (int i = 0; i < n; i++) {
                int k = in.readShort();
                r[i] = new short[k * 2];
                for (int j = 0; j < k * 2; j++) r[i][j] = in.readShort();
            }
            rings = r;
        } catch (IOException e) {
            rings = new short[0][];
        }
    }

    /**
     * Draws the map. View: centre lat/lon and the width in degrees of longitude shown (360 = world).
     */
    static Bitmap draw(Context c, Bitmap reuse, double cLat, double cLon, double spanLon, int bg, int land, int grid,
                       List<Dot> dots, double myLat, double myLon, int meColor) {
        load(c);
        Bitmap b = reuse != null && reuse.getWidth() == W && reuse.getHeight() == H ? reuse
                : Bitmap.createBitmap(W, H, Bitmap.Config.ARGB_8888);
        Canvas cv = new Canvas(b);
        cv.drawColor(bg);
        double spanLat = spanLon / 2;
        double west = cLon - spanLon / 2, north = Math.min(90, cLat + spanLat / 2);
        if (north - spanLat < -90) north = -90 + spanLat;
        final double w0 = west, n0 = north, sx = W / spanLon, sy = H / spanLat;

        Paint gp = new Paint();
        gp.setColor(grid);
        gp.setStrokeWidth(1);
        // a graticule every 30 degrees (10 when zoomed in)
        int step = spanLon > 120 ? 30 : 10;
        for (int lo = -180; lo <= 180; lo += step) {
            float x = (float) ((lo - w0) * sx);
            if (x >= 0 && x <= W) cv.drawLine(x, 0, x, H, gp);
        }
        for (int la = -90; la <= 90; la += step) {
            float y = (float) ((n0 - la) * sy);
            if (y >= 0 && y <= H) cv.drawLine(0, y, W, y, gp);
        }

        Paint lp = new Paint(Paint.ANTI_ALIAS_FLAG);
        lp.setColor(land);
        lp.setStyle(Paint.Style.STROKE);
        lp.setStrokeWidth(spanLon > 120 ? 1.5f : 2f);
        for (short[] r : rings) {
            Path p = new Path();
            for (int i = 0; i < r.length; i += 2) {
                float x = (float) ((r[i] / 100.0 - w0) * sx), y = (float) ((n0 - r[i + 1] / 100.0) * sy);
                if (i == 0) p.moveTo(x, y);
                else p.lineTo(x, y);
            }
            p.close();
            cv.drawPath(p, lp);
        }

        Paint dp = new Paint(Paint.ANTI_ALIAS_FLAG);
        for (Dot d : dots) {
            float x = (float) ((wrap(d.lon, w0) - w0) * sx), y = (float) ((n0 - d.lat) * sy);
            if (x < -10 || x > W + 10 || y < -10 || y > H + 10) continue;
            dp.setColor(d.color);
            cv.drawCircle(x, y, d.big ? 7 : 5, dp);
        }
        if (!Double.isNaN(myLat)) {
            float x = (float) ((wrap(myLon, w0) - w0) * sx), y = (float) ((n0 - myLat) * sy);
            Paint mp = new Paint(Paint.ANTI_ALIAS_FLAG);
            mp.setColor(meColor);
            mp.setStrokeWidth(4);
            cv.drawLine(x - 11, y, x + 11, y, mp);
            cv.drawLine(x, y - 11, x, y + 11, mp);
        }
        return b;
    }

    /** Puts a longitude into the shown window (so a zoomed view across the date line still works). */
    private static double wrap(double lon, double west) {
        while (lon < west) lon += 360;
        while (lon >= west + 360) lon -= 360;
        return lon;
    }
}
