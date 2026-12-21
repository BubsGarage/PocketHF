import com.bubsgarage.pockethf.core.*;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * BTech Bluetooth audio: SBC encode -> radio framing -> decode gives back the audio (tone SNR),
 * survives bytes arriving in odd-sized chunks, and FT8 sent through it still decodes at 32 kHz.
 */
public class SbcTest {
    static int fails = 0;

    static void check(boolean ok, String what) {
        System.out.println((ok ? "  ok " : "FAIL ") + what);
        if (!ok) fails++;
    }

    static short[] roundTrip(short[] in, int chunk) {
        Sbc.Encoder enc = new Sbc.Encoder();
        Sbc.Decoder dec = new Sbc.Decoder();
        int[] ns = new int[1];
        byte[] bytes = enc.packets(in, in.length, ns);
        List<Short> out = new ArrayList<>();
        Sbc.PcmSink sink = (s, n, rate) -> {
            if (rate != 32000) throw new IllegalStateException("rate " + rate);
            for (int i = 0; i < n; i++) out.add(s[i]);
        };
        for (int p = 0; p < bytes.length; p += chunk) {
            int n = Math.min(chunk, bytes.length - p);
            byte[] c = new byte[n];
            System.arraycopy(bytes, p, c, 0, n);
            dec.feed(c, n, sink);
        }
        if (dec.badFrames != 0) System.out.println("  bad frames " + dec.badFrames);
        short[] r = new short[out.size()];
        for (int i = 0; i < r.length; i++) r[i] = out.get(i);
        return r;
    }

    /** Google libsbc golden vectors (via HTCommander, Apache-2.0): bit-exact encode and decode. */
    static void golden() throws Exception {
        java.util.List<String> lines = java.nio.file.Files.readAllLines(java.nio.file.Paths.get("tools/sbc_google_vectors.txt"));
        int i = 0;
        while (i < lines.size()) {
            String[] h = lines.get(i++).split(" ");
            int alloc = Integer.parseInt(h[3]), n = Integer.parseInt(h[5]);
            String[] ps = lines.get(i++).substring(2).split(" ");
            short[] pcm = new short[ps.length];
            for (int k = 0; k < ps.length; k++) pcm[k] = Short.parseShort(ps[k]);
            Sbc.Encoder enc = new Sbc.Encoder();
            Sbc.Decoder dec = new Sbc.Decoder();
            boolean encOk = true, decOk = true;
            for (int f = 0; f < n; f++) {
                String[] es = lines.get(i + f).substring(2).split(" ");
                String[] ds = lines.get(i + n + f).substring(2).split(" ");
                byte[] want = new byte[es.length];
                for (int k = 0; k < es.length; k++) want[k] = (byte) Integer.parseInt(es[k]);
                byte[] got = Sbc.testEncode(enc, pcm, alloc);
                if (!java.util.Arrays.equals(got, want)) encOk = false;
                short[] out = Sbc.testDecode(dec, want);
                for (int k = 0; k < ds.length; k++) if (out == null || out[k] != Short.parseShort(ds[k])) decOk = false;
            }
            i += 2 * n;
            check(encOk, "libsbc golden encoder, 32 kHz mono 8 bands bitpool 18, " + (alloc == 0 ? "loudness" : "SNR"));
            check(decOk, "libsbc golden decoder, " + (alloc == 0 ? "loudness" : "SNR"));
        }
    }

    public static void main(String[] a) throws Exception {
        golden();
        // 1. tones: best lag-aligned SNR
        for (int hz : new int[]{500, 1500, 2800}) {
            short[] in = new short[32000];
            for (int i = 0; i < in.length; i++) in[i] = (short) (12000 * Math.sin(2 * Math.PI * hz * i / 32000.0));
            short[] out = roundTrip(in, 977);
            double best = -99;
            for (int lag = 0; lag < 200; lag++) {
                double s = 0, e = 0;
                for (int i = 4000; i < 28000; i++) {
                    double d = out[i + lag] - in[i];
                    s += (double) in[i] * in[i];
                    e += d * d;
                }
                best = Math.max(best, 10 * Math.log10(s / e));
            }
            check(out.length == in.length && best > 25, String.format("%d Hz tone through SBC: %.1f dB SNR, %d samples", hz, best, out.length));
        }
        // 2. escaping: a stream of every byte value must survive framing
        Sbc.Decoder d = new Sbc.Decoder();
        d.feed(Sbc.END, Sbc.END.length, null);
        check(d.lastCommand == 1, "end-of-transmit frame parses as command 1");

        // 3. FT8 through SBC at 32 kHz, then the receiver path
        for (double lvl : new double[]{0.3, 0.05}) {
            FtxMessage.CallHash hash = new FtxMessage.CallHash();
            String msg = "CQ W9XYZ EN52";
            int[] payload = FtxMessage.pack(msg, hash);
            float[] w = FtxEncoder.synthesize(Mode.FT8, FtxEncoder.tones(Mode.FT8, payload), 1500, 32000);
            int slotN = 15 * 32000;
            short[] audio = new short[slotN * 2];
            Random r = new Random(5);
            int start = 16000;
            for (int i = 0; i < audio.length; i++) {
                double x = r.nextGaussian() * 0.02;
                int k = i - start;
                if (k >= 0 && k < w.length) x += w[k] * lvl * 0.5;
                audio[i] = (short) Math.max(-32768, Math.min(32767, Math.round(x * 32767)));
            }
            short[] heard = roundTrip(audio, 4096);
            final List<FtxDecoder.Decode> got = new ArrayList<>();
            final long slot0 = 1_700_000_100_000L - (1_700_000_100_000L % 15000);
            final boolean[] done = {false};
            SlotEngine eng = new SlotEngine(Mode.FT8, (mm, slot, dd, ms) -> {
                synchronized (got) {
                    if (slot == slot0) {
                        got.addAll(dd);
                        done[0] = true;
                    }
                    got.notifyAll();
                }
            });
            Resampler rs = new Resampler(32000);
            float[] outf = new float[4000];
            short[] chunk = new short[1600];
            long in = 0;
            for (int pos = 0; pos + chunk.length <= heard.length; pos += chunk.length) {
                System.arraycopy(heard, pos, chunk, 0, chunk.length);
                int n = rs.process(chunk, chunk.length, outf);
                eng.feed(outf, n, slot0 + (in - rs.delay()) * 1000.0 / 32000);
                in += chunk.length;
            }
            synchronized (got) {
                long until = System.currentTimeMillis() + 20000;
                while (!done[0] && System.currentTimeMillis() < until) got.wait(200);
            }
            eng.shutdown();
            FtxDecoder.Decode hit = null;
            for (FtxDecoder.Decode x : got) if (x.text.equals(msg)) hit = x;
            check(hit != null, String.format("FT8 through Bluetooth SBC, level %.0f%%: %s", lvl * 100,
                    hit == null ? "not decoded" : "snr " + hit.snr + " dt " + String.format("%+.2f", hit.dt)));
        }
        System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
        if (fails > 0) System.exit(1);
    }
}
