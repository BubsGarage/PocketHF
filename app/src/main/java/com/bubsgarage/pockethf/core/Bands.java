package com.bubsgarage.pockethf.core;

/** Standard dial frequencies (USB): FT8 / FT4 as WSJT-X uses them, JS8 as JS8Call does. */
public final class Bands {
    private Bands() {}

    public static final String[] NAMES = {"160m", "80m", "60m", "40m", "30m", "20m", "17m", "15m", "12m", "10m", "6m", "2m"};
    /** kHz; 0 = no standard frequency for that mode. */
    private static final double[] FT8 = {1840, 3573, 5357, 7074, 10136, 14074, 18100, 21074, 24915, 28074, 50313, 144174};
    private static final double[] FT4 = {0, 3575, 0, 7047.5, 10140, 14080, 18104, 21140, 24919, 28180, 50318, 144170};

    private static final double[] JS8 = {1843.5, 3578, 5353, 7078, 10130, 14078, 18104, 21078, 24922, 28078, 50318, 144178};

    /**
     * GhostNet (S2 Underground's JS8 nets, GhostNet plan v1.5): not the usual JS8 spots.
     * 80m 3.575, 40m 7.107 (the main net), 20m 14.107 (data bridges). USB dial, kHz.
     */
    public static final String[] GHOSTNET_BANDS = {"80m", "40m", "20m"};
    private static final double[] GHOSTNET_KHZ = {3575, 7107, 14107};

    /** GhostNet dial for this band, or 0 if GhostNet doesn't use it. */
    public static double ghostnetKhz(int band) {
        for (int i = 0; i < GHOSTNET_BANDS.length; i++) if (NAMES[band].equals(GHOSTNET_BANDS[i])) return GHOSTNET_KHZ[i];
        return 0;
    }

    public static int index(String name) {
        for (int i = 0; i < NAMES.length; i++) if (NAMES[i].equals(name)) return i;
        return 9;   // 10m
    }

    public static double dialKhz(Mode mode, int band) {
        if (mode.isJs8()) return JS8[band];
        double f = (mode == Mode.FT4 ? FT4 : FT8)[band];
        return f > 0 ? f : FT8[band];
    }

    /** "28.074" */
    public static String dialText(Mode mode, int band) {
        double mhz = dialKhz(mode, band) / 1000.0;
        String s = String.format(java.util.Locale.US, "%.4f", mhz);
        while (s.endsWith("0") && s.indexOf('.') < s.length() - 4) s = s.substring(0, s.length() - 1);
        return s;
    }

    // keyboard modes: common dial frequencies (USB); signals sit 300-2500 Hz above the dial
    private static final double[] CW = {1810, 3530, 0, 7030, 10110, 14050, 18080, 21050, 24900, 28050, 50090, 144050};
    private static final double[] RTTY = {0, 3580, 0, 7080, 10140, 14080, 18100, 21080, 24920, 28080, 0, 0};
    private static final double[] PSK = {1838, 3580, 0, 7070, 10142, 14070, 18100, 21070, 24920, 28120, 50290, 0};

    /** kind: "CW", "RTTY" or "PSK31". 0 = no usual frequency on that band. */
    public static double kbDialKhz(String kind, int band) {
        double[] t = kind.equals("CW") ? CW : kind.equals("RTTY") ? RTTY : PSK;
        return t[band];
    }

    public static String kbDialText(String kind, int band) {
        double k = kbDialKhz(kind, band);
        if (k <= 0) return "-";
        String s = String.format(java.util.Locale.US, "%.3f", k / 1000.0);
        return s;
    }

    public static boolean hasFt4(int band) {
        return FT4[band] > 0;
    }
}
