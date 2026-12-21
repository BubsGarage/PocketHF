import com.bubsgarage.pockethf.core.WwvDecoder;

import java.util.Random;

/** WWV clock decoder on simulated WWV audio: ticks, the minute tone, noise, and a wrong phone clock. */
public class WwvTest {
    static int fails = 0;
    static final int RATE = 12000;

    public static void main(String[] a) {
        // phone error (s, + = fast), seconds of audio, start second of the minute, tick SNR-ish amplitude
        check(0.237, 90, 40, 0.3, true);
        check(-0.4123, 90, 5, 0.3, true);
        check(7.3, 100, 50, 0.3, true);
        check(-12.05, 100, 20, 0.15, true);
        check(0.0, 40, 10, 0.3, false);       // no minute tone heard: fraction of a second only
        noise();
        System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
        if (fails > 0) System.exit(1);
    }

    /** startSec: the UTC second within the minute when listening starts. */
    static void check(double errS, int seconds, int startSec, double amp, boolean wantMinute) {
        Random r = new Random((long) (errS * 1000) + seconds);
        double utc0 = 1_766_000_000L - (1_766_000_000L % 60) + startSec + 0.123;   // a UTC time, s
        WwvDecoder d = new WwvDecoder(RATE, 200);
        int block = RATE / 20;
        float[] buf = new float[block];
        for (int b = 0; b < seconds * 20; b++) {
            for (int i = 0; i < block; i++) {
                double t = utc0 + (b * block + i) / (double) RATE;
                buf[i] = (float) (wwv(t) * amp + r.nextGaussian() * 0.2);
            }
            double firstUtc = utc0 + b * block / (double) RATE;
            d.add(buf, block, (firstUtc + errS) * 1000 + r.nextGaussian() * 3);   // timestamps with 3 ms jitter
        }
        WwvDecoder.Result res = d.analyse("", 0);
        double want = wantMinute ? errS : wrapped(errS);
        boolean ok = res.ok && res.minuteFound == wantMinute && Math.abs(res.clockErrorS - want) < 0.003;
        System.out.println((ok ? "  ok " : "FAIL ") + String.format("error %+.4f s -> %s (%+.4f)", errS, res.summary(), res.clockErrorS));
        if (!ok) fails++;
    }

    static double wrapped(double e) {
        double f = e - Math.floor(e + 0.5);
        return f;
    }

    static void noise() {
        Random r = new Random(7);
        WwvDecoder d = new WwvDecoder(RATE, 200);
        float[] buf = new float[RATE / 20];
        for (int b = 0; b < 90 * 20; b++) {
            for (int i = 0; i < buf.length; i++) buf[i] = (float) (r.nextGaussian() * 0.2);
            d.add(buf, buf.length, 1.766e12 + b * 50.0);
        }
        WwvDecoder.Result res = d.analyse("", 0);
        System.out.println((res.ok ? "FAIL " : "  ok ") + "noise only -> " + res.summary());
        if (res.ok) fails++;
    }

    /** WWV audio at UTC time t: 5 ms 1000 Hz ticks (none at :29 and :59), 800 ms tone at :00. */
    static double wwv(double t) {
        long s = (long) Math.floor(t);
        double f = t - s;
        int sec = (int) (s % 60);
        double tone = Math.sin(2 * Math.PI * 1000 * t);
        if (sec == 0) return f < 0.8 ? tone : 0;
        if (sec == 29 || sec == 59) return 0;
        return f < 0.005 ? tone : 0;
    }
}
