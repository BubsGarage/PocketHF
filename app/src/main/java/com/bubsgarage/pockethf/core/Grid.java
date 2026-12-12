package com.bubsgarage.pockethf.core;

/** Maidenhead grid squares: centre point, distance and bearing. */
public final class Grid {
    private Grid() {}

    public static boolean valid(String g) {
        return g != null && g.toUpperCase().matches("[A-R]{2}[0-9]{2}([A-X]{2})?");
    }

    /** {lat, lon} of the square's centre, or null. */
    public static double[] center(String g) {
        if (!valid(g)) return null;
        g = g.toUpperCase();
        double lon = (g.charAt(0) - 'A') * 20 - 180 + (g.charAt(2) - '0') * 2;
        double lat = (g.charAt(1) - 'A') * 10 - 90 + (g.charAt(3) - '0');
        if (g.length() >= 6) {
            lon += (g.charAt(4) - 'A') * (2.0 / 24) + (1.0 / 24);
            lat += (g.charAt(5) - 'A') * (1.0 / 24) + (0.5 / 24);
        } else {
            lon += 1;
            lat += 0.5;
        }
        return new double[]{lat, lon};
    }

    /** Six-character grid of a position. */
    public static String fromLatLon(double lat, double lon) {
        lon += 180;
        lat += 90;
        char a = (char) ('A' + (int) (lon / 20));
        char b = (char) ('A' + (int) (lat / 10));
        char c = (char) ('0' + (int) ((lon % 20) / 2));
        char d = (char) ('0' + (int) (lat % 10));
        char e = (char) ('a' + (int) ((lon % 2) * 12));
        char f = (char) ('a' + (int) ((lat % 1) * 24));
        return "" + a + b + c + d + e + f;
    }

    /** Great-circle distance in km between two grids, or -1. */
    public static int km(String from, String to) {
        double[] p = center(from), q = center(to);
        if (p == null || q == null) return -1;
        double la1 = Math.toRadians(p[0]), la2 = Math.toRadians(q[0]);
        double dl = Math.toRadians(q[1] - p[1]);
        double c = Math.sin(la1) * Math.sin(la2) + Math.cos(la1) * Math.cos(la2) * Math.cos(dl);
        return (int) Math.round(6371 * Math.acos(Math.max(-1, Math.min(1, c))));
    }

    /** Great-circle distance in km between two points (haversine). */
    public static double km(double lat1, double lon1, double lat2, double lon2) {
        double la1 = Math.toRadians(lat1), la2 = Math.toRadians(lat2);
        double dla = la2 - la1, dlo = Math.toRadians(lon2 - lon1);
        double a = Math.sin(dla / 2) * Math.sin(dla / 2) + Math.cos(la1) * Math.cos(la2) * Math.sin(dlo / 2) * Math.sin(dlo / 2);
        return 2 * 6371 * Math.asin(Math.min(1, Math.sqrt(a)));
    }

    /** Initial bearing in degrees (0 = north), or -1. */
    public static int bearing(String from, String to) {
        double[] p = center(from), q = center(to);
        if (p == null || q == null) return -1;
        double la1 = Math.toRadians(p[0]), la2 = Math.toRadians(q[0]);
        double dl = Math.toRadians(q[1] - p[1]);
        double y = Math.sin(dl) * Math.cos(la2);
        double x = Math.cos(la1) * Math.sin(la2) - Math.sin(la1) * Math.cos(la2) * Math.cos(dl);
        return (int) Math.round((Math.toDegrees(Math.atan2(y, x)) + 360) % 360);
    }
}
