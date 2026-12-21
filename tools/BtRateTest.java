import com.bubsgarage.pockethf.core.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Bluetooth radio audio: FT8 coming in at the headset link's 16 kHz or 8 kHz (instead of the
 * DigiRig's 48 kHz) still decodes through the Resampler and SlotEngine, across the passband.
 */
public class BtRateTest {
    static int fails = 0;

    public static void main(String[] a) throws Exception {
        for (int rate : new int[]{16000, 8000}) {
            for (int hz : new int[]{400, 1500, 2700}) run(rate, Mode.FT8, "CQ W9XYZ EN52", hz, 0.3, 0);
            run(rate, Mode.FT8, "K1ABC W9XYZ -11", 1200, 0.05, 150);   // weak, Bluetooth delay
        }
        System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
        if (fails > 0) System.exit(1);
    }

    static void run(int rate, Mode m, String msg, int hz, double level, double clockErrMs) throws Exception {
        FtxMessage.CallHash hash = new FtxMessage.CallHash();
        int[] payload = FtxMessage.pack(msg, hash);
        if (payload == null) {
            System.out.println("  can't pack " + msg);
            fails++;
            return;
        }
        float[] w = FtxEncoder.synthesize(m, FtxEncoder.tones(m, payload), hz, rate);
        int slotN = (int) (m.slotMillis() * rate / 1000);
        int start = (int) Math.round((500 + clockErrMs) * rate / 1000.0);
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
        Resampler rs = new Resampler(rate);
        float[] out = new float[4000];
        short[] chunk = new short[rate / 20];
        long in = 0;
        for (int pos = 0; pos < audio.length; pos += chunk.length) {
            System.arraycopy(audio, pos, chunk, 0, chunk.length);
            int n = rs.process(chunk, chunk.length, out);
            eng.feed(out, n, slot0 + (in - rs.delay()) * 1000.0 / rate);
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
        System.out.printf("  %5d Hz audio  %s %-22s %4d Hz lvl %3.0f%% clk %+4.0f ms -> %s%n", rate, m.label, msg, hz, level * 100, clockErrMs,
                hit == null ? "NOT DECODED " + got.size() : String.format("%.1f Hz dt %+.2f snr %d %s", hit.freqHz, hit.dt, hit.snr, ok ? "ok" : "BAD"));
        if (!ok) fails++;
    }
}
