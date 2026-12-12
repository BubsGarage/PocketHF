import com.bubsgarage.pockethf.core.*;

import java.util.Random;

/** RTTY and PSK31 loopback: transmit audio (48 kHz) -> resample -> demod, with noise and mistuning. */
public class KbTest {
    static int fails = 0;
    static final String MSG = "CQ CQ CQ DE N0CALL N0CALL N0CALL PSE K\nUR RST 599 599 QTH NEWINGTON, CT - FN31 73!";

    public static void main(String[] a) throws Exception {
        // snr in a 3 kHz bandwidth (what the radio passes), tuning error in Hz
        rtty(1500, 20, 0, false);
        rtty(2125, 0, 12, false);
        rtty(1000, -5, -15, false);
        rtty(1500, 5, 0, true);
        psk(1000, 10, 0);
        psk(1500, -5, 6);
        psk(800, -10, -8);
        psk(2000, -12, 3);
        psk(1200, -14, 0);
        // noise alone must not print (squelch)
        noiseOnly(new Rtty(12000));
        noiseOnly(new Psk31(12000));
        adif();
        System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
        if (fails > 0) System.exit(1);
    }

    static void rtty(double hz, double snr, double mistune, boolean rev) {
        TxAudio t = Rtty.synthesize(MSG, hz, rev, 48000);
        Rtty d = new Rtty(12000);
        d.reverse = rev;
        d.tuneTo(hz + mistune, true);
        String got = run(t, d, snr);
        check("RTTY", hz, snr, mistune, rev ? " rev" : "", got, d.status(), snr >= 0 ? 0.03 : 0.12);
    }

    static void psk(double hz, double snr, double mistune) {
        TxAudio t = Psk31.synthesize(MSG, hz, 48000);
        Psk31 d = new Psk31(12000);
        d.tuneTo(hz + mistune, true);
        String got = run(t, d, snr);
        check("PSK31", hz, snr, mistune, "", got, d.status(), snr >= -5 ? 0.04 : snr >= -10 ? 0.12 : snr >= -12 ? 0.25 : 0.6);   // measured over 8 runs: ~0% at -8 dB, ~7% at -10, ~19% at -12
    }

    static String run(TxAudio t, Modem d, double snr) {
        // 48k -> 12k like the receiver: radio passes the audio, adds noise, DigiRig samples at 48k
        float[] s = t.samples;
        // noise at a fixed level (like band noise into the DigiRig); signal scaled to give snr in 3 kHz
        double sigma = 0.08, amp = Math.min(0.6, Math.sqrt(2 * Math.pow(10, snr / 10) * sigma * sigma * 3000 / 24000));
        Random r = new Random(11);
        int pre = 48000, n = s.length + pre + 48000;
        short[] pcm = new short[n];
        for (int i = 0; i < n; i++) {
            int k = i - pre;
            double v = (k >= 0 && k < s.length ? s[k] * amp : 0) + r.nextGaussian() * sigma;
            pcm[i] = (short) Math.max(-32768, Math.min(32767, Math.round(v * 32767)));
        }
        StringBuilder got = new StringBuilder();
        d.setSink(got::append);
        Resampler rs = new Resampler(48000);
        short[] chunk = new short[2400];
        float[] out = new float[700];
        for (int p = 0; p < n; p += chunk.length) {
            int m = Math.min(chunk.length, n - p);
            System.arraycopy(pcm, p, chunk, 0, m);
            int w = rs.process(chunk, m, out);
            d.process(out, w);
        }
        return got.toString();
    }

    static void check(String mode, double hz, double snr, double mis, String extra, String got, String status, double maxCer) {
        String want = mode.equals("RTTY") ? MSG.toUpperCase() : MSG;
        String g = got.trim();
        double cer = cerFit(want, g);
        boolean ok = cer <= maxCer;
        System.out.printf("  %-5s %4.0f Hz %+4.0f dB tuned %+3.0f Hz%s -> %s, errors %4.1f%% %s%n    %s%n", mode, hz, snr, mis, extra,
                status.trim(), cer * 100, ok ? "ok" : "BAD", g.replace("\n", " | "));
        if (!ok) fails++;
    }

    static void adif() {
        StringBuilder all = new StringBuilder(Adif.header("t"));
        for (String m : new String[]{"CW", "RTTY", "PSK31"}) {
            Sequencer.Qso q = new Sequencer.Qso();
            q.call = "W1AW";
            q.modeName = m;
            q.rstSent = "599";
            q.rstRcvd = "579";
            q.startUtc = q.endUtc = 1764000000000L;
            q.band = "10m";
            q.dialKhz = 28050;
            q.txHz = 700;
            all.append(Adif.record(q));
        }
        java.util.List<Sequencer.Qso> back = Adif.parse(all.toString());
        boolean ok = back.size() == 3 && back.get(0).modeLabel().equals("CW") && back.get(1).modeLabel().equals("RTTY")
                && back.get(2).modeLabel().equals("PSK31") && all.toString().contains("<MODE:3>PSK <SUBMODE:5>PSK31");
        System.out.println("  ADIF CW / RTTY / PSK31 round trip " + (ok ? "ok" : "BAD"));
        if (!ok) fails++;
    }

    /** Character error rate of the message, not counting noise printed before or after it
     *  (semi-global edit distance: leading and trailing extra characters in got are free). */
    static double cerFit(String want, String got) {
        int n = want.length(), m = got.length();
        int[][] dp = new int[n + 1][m + 1];
        for (int i = 1; i <= n; i++) dp[i][0] = i;
        for (int i = 1; i <= n; i++)
            for (int j = 1; j <= m; j++)
                dp[i][j] = Math.min(Math.min(dp[i - 1][j] + 1, dp[i][j - 1] + 1), dp[i - 1][j - 1] + (want.charAt(i - 1) == got.charAt(j - 1) ? 0 : 1));
        int best = dp[n][0];
        for (int j = 0; j <= m; j++) best = Math.min(best, dp[n][j]);
        return (double) best / n;
    }

    static void noiseOnly(Modem d) {
        Random r = new Random(3);
        float[] x = new float[12000 * 30];
        for (int i = 0; i < x.length; i++) x[i] = (float) (r.nextGaussian() * 0.1);
        StringBuilder got = new StringBuilder();
        d.setSink(got::append);
        d.tuneTo(1200, false);
        d.process(x, x.length);
        boolean ok = got.length() <= 3;
        System.out.printf("  %-5s noise only, 30 s -> %d chars printed %s%n", d.name(), got.length(), ok ? "ok" : "BAD");
        if (!ok) fails++;
    }
}
