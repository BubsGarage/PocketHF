import com.bubsgarage.pockethf.core.*;

import java.util.List;
import java.util.Random;

/**
 * JS8 physical layer: encoder against JS8Call's parity-check graph, then on-air loopback for each
 * speed (several stations at once, noise at a given SNR in 2500 Hz) through the real waterfall.
 */
public class Js8Test {
    static int fails = 0;

    public static void main(String[] a) {
        String[] frames = {"N0CALLQ8w4Ab", "0123456789AB", "abcdefghijkl", "+-+-zzzzZZZZ", "000000000000"};
        for (Mode m : new Mode[]{Mode.JS8, Mode.JS8_FAST, Mode.JS8_TURBO, Mode.JS8_SLOW}) {
            for (String f : frames) for (int type = 0; type < 8; type++) checkCode(m, f, type);
        }
        if (a.length > 0) System.out.println("tones " + toneString(Js8.tones(Mode.JS8, a[0], Integer.parseInt(a[1]))));
        for (Mode m : new Mode[]{Mode.JS8, Mode.JS8_FAST, Mode.JS8_TURBO, Mode.JS8_SLOW}) {
            loop(m, 0, 3);     // strong
            loop(m, target(m), 3);
        }
        // sensitivity sweep (informative)
        for (Mode m : new Mode[]{Mode.JS8, Mode.JS8_FAST, Mode.JS8_TURBO, Mode.JS8_SLOW}) {
            StringBuilder sb = new StringBuilder(String.format("  %-9s", m.label));
            for (int snr = -14; snr >= -28; snr -= 2) {
                int ok = 0, n = 6;
                for (int t = 0; t < n; t++) ok += quiet(m, snr, 1000 + t) ? 1 : 0;
                sb.append(String.format(" %d:%d/%d", snr, ok, n));
            }
            System.out.println(sb);
        }
        System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
        if (fails > 0) System.exit(1);
    }

    /**
     * Levels every station must decode at, about 2-3 dB above where this decoder starts missing
     * (measured: Normal ~-19, Fast ~-17, Turbo ~-13, Slow ~-22). JS8Call's own decoder goes deeper.
     */
    static int target(Mode m) {
        switch (m) {
            case JS8_FAST: return -14;
            case JS8_TURBO: return -10;
            case JS8_SLOW: return -19;
            default: return -16;
        }
    }

    static String toneString(int[] t) {
        StringBuilder sb = new StringBuilder();
        for (int x : t) sb.append(x);
        return sb.toString();
    }

    /** Rebuild the codeword from the tones and check every parity equation of JS8Call's Nm table. */
    static void checkCode(Mode m, String f, int type) {
        int[] t = Js8.tones(m, f, type);
        byte[] cw = new byte[174];
        for (int k = 0; k < 29; k++) for (int b = 0; b < 3; b++) {
            cw[3 * k + b] = (byte) ((t[7 + k] >> (2 - b)) & 1);
            cw[87 + 3 * k + b] = (byte) ((t[43 + k] >> (2 - b)) & 1);
        }
        int bad = Js8.syndrome(cw);
        String[] back = Js8.extract(cw);
        if (bad != 0 || back == null || !back[0].equals(f) || Integer.parseInt(back[1]) != type) {
            System.out.println("FAIL code " + m + " " + f + "/" + type + " checks " + bad + " back " + (back == null ? null : back[0]));
            fails++;
        }
    }

    static final int RATE = Waterfall.SAMPLE_RATE;

    static List<Js8.Frame> air(Mode m, String[] fs, int[] types, int[] hz, double snr, long seed) {
        int n = (int) (m.slotTime * RATE);
        float[] x = new float[n];
        Random r = new Random(seed);
        double noiseRms = 0.05;
        double noiseIn2500 = noiseRms * noiseRms * 2500.0 / (RATE / 2.0);
        double amp = Math.sqrt(2 * noiseIn2500 * Math.pow(10, snr / 10));
        for (int i = 0; i < n; i++) x[i] = (float) (r.nextGaussian() * noiseRms);
        for (int k = 0; k < fs.length; k++) {
            float[] s = Js8.synthesize(m, Js8.tones(m, fs[k], types[k]), hz[k], RATE);
            int start = (int) (m.txDelay() * RATE) + k * (int) (0.02 * RATE);
            for (int i = 0; i < s.length && start + i < n; i++) x[start + i] += (float) (s[i] * amp);
        }
        Waterfall wf = new Waterfall(m);
        int bs = wf.blockSize();
        for (int off = 0; off + bs <= n && !wf.full(); off += bs) wf.process(x, off);
        return Js8.decode(wf);
    }

    static void loop(Mode m, int snr, int stations) {
        String[] fs = {"N0CALLQ8w4Ab", "K1ABC+HELLO-", "W9XYZ0ab1cd2"};
        int[] types = {0, 3, 7};
        int[] hz = {700, 1300, 1900};
        List<Js8.Frame> got = air(m, fs, types, hz, snr, m.ordinal() * 31L + snr);
        for (int k = 0; k < stations; k++) {
            Js8.Frame hit = null;
            for (Js8.Frame f : got) if (f.text.equals(fs[k]) && f.type == types[k]) hit = f;
            boolean ok = hit != null && Math.abs(hit.freqHz - hz[k]) < m.toneSpacing() && Math.abs(hit.dt - k * 0.02) < 0.25
                    && Math.abs(hit.snr - snr) <= 6;
            if (!ok) {
                System.out.println("FAIL " + m.label + " snr " + snr + " " + fs[k] + " got " + got);
                fails++;
            } else {
                System.out.println("  ok " + m.label + " snr " + snr + " -> " + hit);
            }
        }
        if (got.size() != stations) {
            System.out.println("FAIL " + m.label + " extra decodes " + got);
            fails++;
        }
    }

    static boolean quiet(Mode m, int snr, long seed) {
        List<Js8.Frame> got = air(m, new String[]{"N0CALLQ8w4Ab"}, new int[]{1}, new int[]{1200}, snr, seed);
        for (Js8.Frame f : got) if (f.text.equals("N0CALLQ8w4Ab")) return true;
        return false;
    }
}
