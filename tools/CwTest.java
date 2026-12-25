import com.bubsgarage.pockethf.core.*;

import java.io.*;
import java.util.Random;

/** CW decoder checks: keyer loopback in noise at several speeds and tones, and ZBM2's real 22 WPM recording. */
public class CwTest {
    static int fails = 0;

    public static void main(String[] a) throws Exception {
        String msg = "CQ CQ DE N0CALL N0CALL PSE K  N0CALL DE W1AW UR RST 579 579 NAME BOB QTH NEWINGTON CT BK";
        double[][] cases = {{20, 700, 20, 0}, {13, 600, 10, 0}, {28, 850, 10, 0}, {18, 1200, 3, 0}, {22, 500, 3, 1}, {16, 900, 6, 1}};
        for (double[] c : cases) loop(msg, c[0], c[1], c[2], c[3] > 0);
        overs();
        speedSplit();
        fm(false);
        fm(true);
        if (a.length > 0) wav(new File(a[0]));
        System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
        if (fails > 0) System.exit(1);
    }

    /** snrDb in a 500 Hz bandwidth, like ZBM2's S/N. */
    static void loop(String msg, double wpm, double hz, double snrDb, boolean tapped) {
        int fs = 12000;
        float[] s = CwKeyer.synthesize(msg + "  ", wpm, hz, fs).samples;
        Random r = new Random(7);
        // tone amplitude A: power A^2/2; noise sigma^2 over 6 kHz -> 500 Hz share = sigma^2/12
        double amp = 0.3, sigma = Math.sqrt(amp * amp / 2 / Math.pow(10, snrDb / 10) * 12);
        float[] x = new float[s.length + fs * 2];
        for (int i = 0; i < x.length; i++) x[i] = (float) ((i < s.length ? s[i] * amp : 0) + r.nextGaussian() * sigma);
        CwDecoder d = new CwDecoder(fs, 1000);   // starts off-tune: auto tone must find it
        if (tapped) d.tuneTo(hz + 30, true);      // operator tapped the waterfall, one column off
        StringBuilder got = new StringBuilder();
        d.setSink(got::append);
        // a second of band noise first, like tuning in
        float[] pre = new float[fs];
        for (int i = 0; i < pre.length; i++) pre[i] = (float) (r.nextGaussian() * sigma);
        feed(d, pre);
        feed(d, x);
        d.flush();
        String g = got.toString().trim().replaceAll(" +", " ");
        String want = msg.replaceAll(" +", " ");
        double cer = cer(want, g);
        boolean ok = cer < (snrDb >= 10 ? 0.05 : snrDb >= 0 ? 0.12 : 0.25) && Math.abs(d.wpm() - wpm) < wpm * 0.2;
        System.out.printf("  %2.0f WPM %4.0f Hz %+3.0f dB%s -> tone %4.0f, %4.1f WPM, char errors %4.1f%% %s%n    %s%n",
                wpm, hz, snrDb, tapped ? " tap" : "    ", d.tone(), d.wpm(), cer * 100, ok ? "ok" : "BAD", g);
        if (!ok) fails++;
    }

    /**
     * FM-style overs: each starts after a pause with a short burst (the squelch opening or the
     * key-up click, here a 60 ms tone at the CW pitch), then the message after a word gap or
     * just a character gap. The burst must not come out as a leading E.
     */
    static void overs() {
        int fs = 12000;
        double wpm = 16, hz = 704, amp = 0.3, sigma = 0.02;
        String[] msgs = {"CQ CQ DE N0CALL N0CALL K", "R UR RST 599 599 BK", "COPY COPY BK", "TNX FER QSO 73 SK"};
        int[] gapMs = {450, 230, 450, 230};
        Random r = new Random(11);
        java.util.List<Float> all = new java.util.ArrayList<>();
        for (int i = 0; i < fs * 2; i++) all.add((float) (r.nextGaussian() * sigma));
        for (int k = 0; k < msgs.length; k++) {
            for (int i = 0; i < fs * 3; i++) all.add((float) (r.nextGaussian() * sigma));           // pause between overs
            int burst = fs * 60 / 1000;
            for (int i = 0; i < burst; i++) all.add((float) (Math.sin(2 * Math.PI * hz * i / fs) * amp * 1.4 + r.nextGaussian() * sigma));
            for (int i = 0; i < fs * gapMs[k] / 1000; i++) all.add((float) (r.nextGaussian() * sigma));
            for (float v : CwKeyer.synthesize(msgs[k], wpm, hz, fs).samples) all.add((float) (v * amp + r.nextGaussian() * sigma));
        }
        for (int i = 0; i < fs * 2; i++) all.add((float) (r.nextGaussian() * sigma));
        float[] x = new float[all.size()];
        for (int i = 0; i < x.length; i++) x[i] = all.get(i);
        // first over again without the burst, to lock the speed like a real QSO already under way
        CwDecoder d = new CwDecoder(fs, hz);
        StringBuilder got = new StringBuilder();
        d.setSink(got::append);
        float[] warm = CwKeyer.synthesize("CQ CQ DE W1AW W1AW K  ", wpm, hz, fs).samples;
        for (int i = 0; i < warm.length; i++) warm[i] = (float) (warm[i] * amp + r.nextGaussian() * sigma);
        feed(d, warm);
        got.setLength(0);
        feed(d, x);
        d.flush();
        String g = got.toString().trim().replaceAll(" +", " ");
        String want = String.join(" ", msgs);
        boolean leadingE = g.startsWith("E") || g.contains(" E") && !want.contains(" E");
        for (String m : msgs) if (g.contains("E" + m.substring(0, 3))) leadingE = true;
        double cer = cer(want, g);
        boolean ok = !leadingE && cer < 0.05;
        System.out.printf("  overs with key-up bursts -> char errors %4.1f%%%s %s%n    %s%n", cer * 100,
                leadingE ? ", leading E" : "", ok ? "ok" : "BAD", g);
        if (!ok) fails++;
    }

    /**
     * The WABI regression message at 18 WPM over FM, from a cold start: hiss between beeps, about 1
     * in 40 10 ms blocks dropped to silence in the middle of the tone, and (blip=true) a stray 20 ms
     * tone burst in a gap before the speed has locked plus another one later. It must copy exactly.
     */
    static void fm(boolean blip) {
        int fs = 12000;
        String msg = "CQ CQ CQ DE N0CALL N0CALL N0CALL K";
        double amp = 0.3, hiss = 0.05;
        Random r = new Random(blip ? 41 : 40);
        float[] key = CwKeyer.synthesize(msg, 18, 700, fs).samples;
        float[] x = new float[fs + key.length + fs * 2];
        for (int i = 0; i < x.length; i++) x[i] = (float) (r.nextGaussian() * hiss);
        int blk = fs / 100;
        for (int b0 = 0; b0 < key.length; b0 += blk) {
            boolean drop = r.nextInt(40) == 0;
            for (int i = b0; i < Math.min(key.length, b0 + blk); i++) if (!drop) x[fs + i] += key[i] * amp;
        }
        if (blip) {
            // first gap after "CQ " (and one in the second N0CALL), in silence between characters
            for (int at : new int[]{fs + gapAfter(key, fs, 3), fs + gapAfter(key, fs, 20)}) {
                for (int i = 0; i < fs / 50; i++) x[at + i] += (float) (Math.sin(2 * Math.PI * 700 * i / fs) * amp);
            }
        }
        CwDecoder d = new CwDecoder(fs, 700);    // tuned to the station, like tapping it on the waterfall
        StringBuilder got = new StringBuilder();
        d.setSink(got::append);
        feed(d, x);
        d.flush();
        String g = got.toString().trim().replaceAll(" +", " ");
        boolean ok = g.equals(msg) && Math.abs(d.wpm() - 18) < 2;
        System.out.printf("  18 WPM over FM, dropouts%s -> %.1f WPM %s%n    %s%n", blip ? " + 20 ms blips" : "", d.wpm(), ok ? "ok" : "BAD", g);
        if (!ok) fails++;
    }

    /** One 20 ms blip among 67 ms dots and 200 ms dashes must not become the whole "short" group. */
    static void speedSplit() {
        java.util.List<Double> m = new java.util.ArrayList<>(java.util.Arrays.asList(20.0, 67.0, 200.0, 66.0, 201.0, 68.0, 199.0, 67.0, 65.0));
        double[] c = CwDecoder.twoMeans(m);
        boolean ok = Math.abs(c[0] - 67) < 5 && Math.abs(c[1] - 200) < 10;
        System.out.printf("  speed split with a 20 ms blip -> dot %.0f ms, dash %.0f ms %s%n", c[0], c[1], ok ? "ok" : "BAD");
        if (!ok) fails++;
    }

    /** Sample index in the middle of the n-th silent gap of 100 ms or more in keyed audio. */
    static int gapAfter(float[] k, int fs, int n) {
        int quiet = 0, found = 0;
        for (int i = 0; i < k.length; i++) {
            if (Math.abs(k[i]) > 1e-4) {
                quiet = 0;
                continue;
            }
            if (++quiet == fs / 10 && ++found == n) return i - fs / 20;
        }
        return k.length / 2;
    }

    static void feed(CwDecoder d, float[] x) {
        float[] chunk = new float[600];
        for (int p = 0; p < x.length; p += chunk.length) {
            int n = Math.min(chunk.length, x.length - p);
            System.arraycopy(x, p, chunk, 0, n);
            d.process(chunk, n);
        }
    }

    static void wav(File f) throws Exception {
        byte[] b = java.nio.file.Files.readAllBytes(f.toPath());
        int ch = (b[22] & 0xff), rate = (b[24] & 0xff) | (b[25] & 0xff) << 8 | (b[26] & 0xff) << 16, bits = b[34];
        int data = 12;
        while (!(b[data] == 'd' && b[data + 1] == 'a' && b[data + 2] == 't' && b[data + 3] == 'a')) {
            int len = (b[data + 4] & 0xff) | (b[data + 5] & 0xff) << 8 | (b[data + 6] & 0xff) << 16;
            data += 8 + len;
        }
        data += 8;
        int n = (b.length - data) / (2 * ch);
        short[] pcm = new short[n];
        for (int i = 0; i < n; i++) pcm[i] = (short) ((b[data + i * 2 * ch] & 0xff) | b[data + i * 2 * ch + 1] << 8);
        Resampler rs = new Resampler(rate);
        float[] out = new float[(int) ((long) n * 12000 / rate) + 64];
        int w = rs.process(pcm, n, out);
        CwDecoder d = new CwDecoder(12000);
        StringBuilder got = new StringBuilder();
        d.setSink(got::append);
        float[] x = java.util.Arrays.copyOf(out, w);
        feed(d, x);
        feed(d, new float[12000]);
        d.flush();
        String g = got.toString().trim();
        System.out.printf("  %s (%d Hz, %d bit): tone %.0f Hz, %.1f WPM%n    %s%n", f.getName(), rate, bits, d.tone(), d.wpm(), g);
        boolean ok = Math.abs(d.wpm() - 22) < 3 && g.length() > 20;
        if (!ok) fails++;
    }

    static double cer(String a, String b) {
        int[][] dp = new int[a.length() + 1][b.length() + 1];
        for (int i = 0; i <= a.length(); i++) dp[i][0] = i;
        for (int j = 0; j <= b.length(); j++) dp[0][j] = j;
        for (int i = 1; i <= a.length(); i++)
            for (int j = 1; j <= b.length(); j++)
                dp[i][j] = Math.min(Math.min(dp[i - 1][j] + 1, dp[i][j - 1] + 1), dp[i - 1][j - 1] + (a.charAt(i - 1) == b.charAt(j - 1) ? 0 : 1));
        return (double) dp[a.length()][b.length()] / a.length();
    }
}
