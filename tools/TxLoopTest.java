import com.bubsgarage.pockethf.core.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Loopback of the transmit path: the same steps TxEngine takes (pack, tones, 48 kHz audio at a
 * level, started 0.5 s into the slot), then the receiver's path (Resampler, SlotEngine) with noise.
 * Checks each message comes back with the right text, frequency and a DT near zero.
 */
public class TxLoopTest {
    static int fails = 0;

    public static void main(String[] a) throws Exception {
        String[] msgs = {"CQ W9XYZ EN52", "K1ABC W9XYZ EN52", "W9XYZ K1ABC -12", "K1ABC W9XYZ R-09",
                "W9XYZ K1ABC RR73", "K1ABC W9XYZ 73", "CQ PJ4/K1ABC"};
        for (Mode m : new Mode[]{Mode.FT8, Mode.FT4}) {
            for (int i = 0; i < msgs.length; i++) {
                int hz = 750 + i * 250;
                run(m, msgs[i], hz, 0.30, 0.0);
            }
            run(m, "CQ W9XYZ EN52", 1500, 0.30, -150);   // our clock 150 ms behind
            run(m, "CQ W9XYZ EN52", 1500, 0.05, 0);       // very low level still decodes (no noise floor issue)
        }
        System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
        if (fails > 0) System.exit(1);
    }

    static void run(Mode m, String msg, int hz, double level, double clockErrMs) throws Exception {
        FtxMessage.CallHash hash = new FtxMessage.CallHash();
        int[] payload = FtxMessage.pack(msg, hash);
        if (payload == null) {
            System.out.println("  can't pack " + msg);
            fails++;
            return;
        }
        float[] w = FtxEncoder.synthesize(m, FtxEncoder.tones(m, payload), hz, 48000);
        int slotN = (int) (m.slotMillis() * 48);
        int start = (int) Math.round((500 + clockErrMs) * 48);
        Random r = new Random(msg.hashCode() ^ hz);
        short[] audio = new short[slotN * 2];
        for (int i = 0; i < audio.length; i++) {
            double x = r.nextGaussian() * 0.02;   // band noise
            int k = i - start;
            if (k >= 0 && k < w.length) x += w[k] * level * 0.5;   // radio round trip halves it
            audio[i] = (short) Math.max(-32768, Math.min(32767, Math.round(x * 32767)));
        }
        final List<FtxDecoder.Decode> got = new ArrayList<>();
        final long slot0 = 1_700_000_100_000L - (1_700_000_100_000L % 15000);
        final boolean[] done = {false};
        SlotEngine eng = new SlotEngine(m, (mm, slot, d, ms) -> {
            synchronized (got) {
                if (slot == slot0) {
                    got.addAll(d);
                    done[0] = true;
                }
                got.notifyAll();
            }
        });
        Resampler rs = new Resampler(48000);
        float[] out = new float[4000];
        short[] chunk = new short[2400];
        long in = 0;
        for (int pos = 0; pos < audio.length; pos += chunk.length) {
            System.arraycopy(audio, pos, chunk, 0, chunk.length);
            int n = rs.process(chunk, chunk.length, out);
            eng.feed(out, n, slot0 + (in - rs.delay()) * 1000.0 / 48000);
            in += chunk.length;
        }
        synchronized (got) {
            long until = System.currentTimeMillis() + 20000;
            while (!done[0] && System.currentTimeMillis() < until) got.wait(200);
        }
        eng.shutdown();
        FtxDecoder.Decode hit = null;
        for (FtxDecoder.Decode d : got) if (d.text.equals(msg)) hit = d;
        boolean ok = hit != null && Math.abs(hit.freqHz - hz) < 8 && Math.abs(hit.dt - clockErrMs / 1000.0) < 0.15;
        System.out.printf("  %s %-22s %4d Hz lvl %3.0f%% clk %+4.0f ms -> %s%n", m.label, msg, hz, level * 100, clockErrMs,
                hit == null ? "NOT DECODED " + got.size() : String.format("%.1f Hz dt %+.2f snr %d %s", hit.freqHz, hit.dt, hit.snr, ok ? "ok" : "BAD"));
        if (!ok) fails++;
    }
}
