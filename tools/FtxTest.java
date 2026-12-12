import com.bubsgarage.pockethf.core.FtxDecoder;
import com.bubsgarage.pockethf.core.FtxEncoder;
import com.bubsgarage.pockethf.core.FtxMessage;
import com.bubsgarage.pockethf.core.Mode;
import com.bubsgarage.pockethf.core.Bands;
import com.bubsgarage.pockethf.core.Grid;
import com.bubsgarage.pockethf.core.Resampler;
import com.bubsgarage.pockethf.core.SlotEngine;
import com.bubsgarage.pockethf.core.Waterfall;

import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;

/**
 * Desktop test for PocketHF's FT8/FT4 core (no Android needed).
 *
 *   javac -d /tmp/hf app/src/main/java/com/bubsgarage/pockethf/core/*.java tools/FtxTest.java
 *   java -cp /tmp/hf FtxTest [path/to/ft8_lib/test/wav]
 *
 * 1. Pack/unpack round trips for the usual QSO messages.
 * 2. Encode -> GFSK audio -> noise -> decode, for FT8 and FT4, at several signal levels.
 * 3. If given ft8_lib's folder of real WSJT-X recordings, decodes each one and scores the
 *    result against WSJT-X's own decodes (the .txt next to each .wav).
 */
public class FtxTest {
    static int fails = 0;

    public static void main(String[] args) throws Exception {
        roundTrips();
        tonesMatchFt8Lib();
        synthetic(Mode.FT8);
        synthetic(Mode.FT4);
        if (args.length > 0) {
            realRecordings(new File(args[0]));
            pipeline(new File(args[0], "191111_110615.wav"));
        }
        grids();
        System.out.println(fails == 0 ? "ALL PASSED" : (fails + " FAILED"));
        System.exit(fails == 0 ? 0 : 1);
    }

    static void check(boolean ok, String what) {
        if (!ok) {
            fails++;
            System.out.println("FAIL: " + what);
        }
    }

    static void roundTrips() {
        String[] msgs = {
                "CQ W9XYZ EN52", "CQ DX R6WA LN32", "CQ POTA W9XYZ EN52", "W9XYZ W1AW -12", "W1AW W9XYZ R-07",
                "W9XYZ W1AW RRR", "W1AW W9XYZ RR73", "W9XYZ W1AW 73", "W1AW W9XYZ FN31", "W1AW/R W9XYZ R FN31",
                "CQ PJ4/K1ABC", "W9XYZ PJ4/K1ABC RR73", "TNX BOB 73 GL", "HELLO WORLD",
                "CQ 3DA0XYZ KG53", "OH3NIV ZS6S -03",
        };
        FtxMessage.CallHash hash = new FtxMessage.CallHash();
        for (String m : msgs) {
            int[] p = FtxMessage.pack(m, hash);
            check(p != null, "pack " + m);
            if (p == null) continue;
            String back = FtxMessage.unpack(p, hash);
            String want = m;
            if (m.equals("W9XYZ PJ4/K1ABC RR73")) want = "W9XYZ <PJ4/K1ABC> RR73";   // a non-standard call goes as a hash, shown in brackets
            check(want.equals(back), "round trip '" + m + "' -> '" + back + "'");
        }
        System.out.println("round trips: " + msgs.length + " messages");
    }

    /** Same tones as ft8_lib's gen_ft8 for "CQ W9XYZ EN52" (captured from the C program). */
    static void tonesMatchFt8Lib() {
        int[] p = FtxMessage.pack("CQ W9XYZ EN52", null);
        int[] t = FtxEncoder.tones(Mode.FT8, p);
        StringBuilder sb = new StringBuilder();
        for (int x : t) sb.append(x);
        String want = "3140652000000001004061147005123037703140652026512461367266246234522565033140652";
        check(sb.toString().equals(want), "FT8 tones match ft8_lib\n  got  " + sb + "\n  want " + want);
        System.out.println("tones match ft8_lib: " + sb.toString().equals(want));
    }

    static void synthetic(Mode mode) {
        String[] msgs = {"CQ W9XYZ EN52", "W1AW W9XYZ -15", "W9XYZ W1AW R-09", "K1ABC W9XYZ RR73"};
        float[] freqs = {600, 1100, 1650, 2300};
        Random rnd = new Random(1);
        for (double snrDb : new double[]{0, -10, -15, -18}) {
            int n = (int) (mode.slotTime * Waterfall.SAMPLE_RATE);
            float[] audio = new float[n];
            // noise: unit-variance white noise; in 2500 Hz, noise power = 2500/6000 of the total
            double noiseRms = 0.1;
            for (int i = 0; i < n; i++) audio[i] = (float) (rnd.nextGaussian() * noiseRms);
            double noiseIn2500 = noiseRms * noiseRms * 2500.0 / (Waterfall.SAMPLE_RATE / 2.0);
            double sigAmp = Math.sqrt(2 * noiseIn2500 * Math.pow(10, snrDb / 10));
            for (int k = 0; k < msgs.length; k++) {
                int[] tones = FtxEncoder.tones(mode, FtxMessage.pack(msgs[k], null));
                float[] s = FtxEncoder.synthesize(mode, tones, freqs[k], Waterfall.SAMPLE_RATE);
                int start = (int) (0.5 * Waterfall.SAMPLE_RATE) + k * 600;   // DT 0.0 .. +0.15
                for (int i = 0; i < s.length && start + i < n; i++) audio[start + i] += (float) (sigAmp * s[i]);
            }
            List<FtxDecoder.Decode> d = decodeSlot(mode, audio, new FtxMessage.CallHash());
            Set<String> got = new HashSet<>();
            StringBuilder sb = new StringBuilder();
            for (FtxDecoder.Decode x : d) {
                got.add(x.text);
                sb.append("\n    ").append(x);
            }
            int found = 0;
            for (String m : msgs) if (got.contains(m)) found++;
            System.out.printf("%s synthetic at %+.0f dB: %d/%d decoded%s%n", mode.label, snrDb, found, msgs.length, sb);
            if (snrDb >= -15 && mode == Mode.FT8) check(found == msgs.length, mode + " synthetic at " + snrDb);
            if (snrDb >= -10 && mode == Mode.FT4) check(found == msgs.length, mode + " synthetic at " + snrDb);
            for (FtxDecoder.Decode x : d) check(Math.abs(x.dt) < 0.3f, "DT near 0 for " + x);
        }
    }

    /** The live path: 48 kHz 16-bit capture -> Resampler -> SlotEngine, fed in 50 ms chunks with UTC times. */
    static void pipeline(File wav) throws Exception {
        float[] a12 = readWav(wav);
        if (a12 == null) return;
        int direct = decodeSlot(Mode.FT8, a12, new FtxMessage.CallHash()).size();
        for (double startOffsetMs : new double[]{0, -3000, 400, 3500}) {
            // 48 kHz version, placed so the recording starts exactly at a slot boundary (t = 15 s * k)
            short[] a48 = new short[a12.length * 4];
            for (int i = 0; i < a48.length; i++) {
                int j = i / 4;
                float x = a12[j] + (a12[Math.min(a12.length - 1, j + 1)] - a12[j]) * (i % 4) / 4f;
                a48[i] = (short) Math.max(-32768, Math.min(32767, Math.round(x * 32767)));
            }
            final List<List<FtxDecoder.Decode>> got = new ArrayList<>();
            final double slot0 = 1_700_000_100_000.0 - (1_700_000_100_000.0 % 15000);   // a slot boundary
            SlotEngine eng = new SlotEngine(Mode.FT8, (m, slot, d, ms) -> {
                synchronized (got) {
                    if (slot == (long) slot0) got.add(d);
                    got.notifyAll();
                }
            });
            Resampler rs = new Resampler(48000);
            float[] out = new float[4000];
            double t = slot0 + startOffsetMs;
            short[] chunk = new short[2400];
            // lead-in (or skipped start) so the engine meets the recording at the right time
            int lead = (int) Math.round(-startOffsetMs * 48);
            int pos = 0;
            if (lead < 0) pos = -lead;   // started late: skip the beginning of the audio
            long inSamples = 0;
            double tStart = t;
            while (pos < Math.max(0, lead) + a48.length + 48000) {
                int n = chunk.length;
                for (int i = 0; i < n; i++) {
                    int k = pos + i - Math.max(0, lead);
                    chunk[i] = k >= 0 && k < a48.length ? a48[k] : 0;
                }
                int w = rs.process(chunk, n, out);
                double chunkT = tStart + (inSamples - rs.delay()) * 1000.0 / 48000;
                eng.feed(out, w, chunkT);
                inSamples += n;
                pos += n;
            }
            synchronized (got) {
                long until = System.currentTimeMillis() + 20000;
                while (got.isEmpty() && System.currentTimeMillis() < until) got.wait(500);
            }
            eng.shutdown();
            int best = 0;
            for (List<FtxDecoder.Decode> d : got) best = Math.max(best, d.size());
            System.out.printf("pipeline (48 kHz, engine started %+.0f ms from the slot): %d decodes vs %d direct%n", startOffsetMs, best, direct);
            if (startOffsetMs < 3000) check(best >= direct - 1, "pipeline decodes, engine started at " + startOffsetMs + " ms");
            else check(got.isEmpty(), "a slot joined 3.5 s late is skipped, not decoded");
        }
    }

    static void grids() {
        check(Grid.km("EN34", "FN31") > 1550 && Grid.km("EN34", "FN31") < 1750, "EN34-FN31 distance " + Grid.km("EN34", "FN31"));
        int b = Grid.bearing("EN34", "FN31");
        check(b > 80 && b < 100, "EN34-FN31 bearing " + b);
        check(Grid.fromLatLon(41.71, -72.73).startsWith("FN31"), "Newington CT grid " + Grid.fromLatLon(41.71, -72.73));
        check(Bands.dialText(Mode.FT8, Bands.index("10m")).equals("28.074"), "10m dial " + Bands.dialText(Mode.FT8, 9));
        check(Bands.dialText(Mode.FT4, Bands.index("40m")).equals("7.0475"), "40m FT4 dial " + Bands.dialText(Mode.FT4, 3));
        System.out.println("grids and bands checked");
    }

    static List<FtxDecoder.Decode> decodeSlot(Mode mode, float[] audio, FtxMessage.CallHash hash) {
        Waterfall wf = new Waterfall(mode);
        int bs = wf.blockSize();
        for (int off = 0; off + bs <= audio.length && !wf.full(); off += bs) wf.process(audio, off);
        return FtxDecoder.decode(wf, hash);
    }

    static void realRecordings(File dir) throws IOException {
        File[] files = dir.listFiles((d, name) -> name.endsWith(".wav"));
        if (files == null) return;
        java.util.Arrays.sort(files);
        int totalRef = 0, totalHit = 0, totalOurs = 0, totalExtra = 0;
        double snrErrSum = 0, dtErrSum = 0;
        int snrN = 0;
        for (File f : files) {
            File txt = new File(f.getPath().replace(".wav", ".txt"));
            if (!txt.exists()) continue;
            float[] audio = readWav(f);
            if (audio == null) continue;
            List<FtxDecoder.Decode> d = decodeSlot(Mode.FT8, audio, new FtxMessage.CallHash());
            List<String[]> ref = new ArrayList<>();
            for (String line : Files.readAllLines(txt.toPath())) {
                // 110130  -6  0.7  683 ~  CQ TA6CQ KN70      AS Turkey
                int tilde = line.indexOf('~');
                if (tilde < 0) continue;
                String[] head = line.substring(0, tilde).trim().split("\\s+");
                String msg = line.substring(tilde + 1).trim().split("\\s{2,}")[0].trim();
                ref.add(new String[]{msg, head[1], head[2], head[3]});
            }
            int hit = 0;
            for (String[] r : ref) {
                for (FtxDecoder.Decode x : d) {
                    if (x.text.equals(r[0])) {
                        hit++;
                        snrErrSum += x.snr - Integer.parseInt(r[1]);
                        dtErrSum += Math.abs(x.dt - Float.parseFloat(r[2]));
                        snrN++;
                        break;
                    }
                }
            }
            Set<String> refSet = new HashSet<>();
            for (String[] r : ref) refSet.add(r[0]);
            int extra = 0;
            for (FtxDecoder.Decode x : d) if (!refSet.contains(x.text)) extra++;
            totalRef += ref.size();
            totalHit += hit;
            totalOurs += d.size();
            totalExtra += extra;
            System.out.printf("%-24s WSJT-X %2d  ours %2d  matched %2d  extra %d%n", f.getName(), ref.size(), d.size(), hit, extra);
        }
        System.out.printf("REAL RECORDINGS: matched %d of %d WSJT-X decodes (%.0f%%), %d decodes total, %d not in WSJT-X's list%n",
                totalHit, totalRef, 100.0 * totalHit / Math.max(1, totalRef), totalOurs, totalExtra);
        if (snrN > 0) System.out.printf("  mean SNR difference vs WSJT-X: %+.1f dB, mean |DT| difference: %.2f s%n", snrErrSum / snrN, dtErrSum / snrN);
    }

    /** 16-bit PCM mono WAV at 12 kHz -> floats, or null if another format. */
    static float[] readWav(File f) throws IOException {
        byte[] all = Files.readAllBytes(f.toPath());
        ByteBuffer b = ByteBuffer.wrap(all).order(ByteOrder.LITTLE_ENDIAN);
        int pos = 12, rate = 0, channels = 0, bits = 0;
        while (pos + 8 <= all.length) {
            String id = new String(all, pos, 4, "US-ASCII");
            int len = b.getInt(pos + 4);
            if (id.equals("fmt ")) {
                channels = b.getShort(pos + 10);
                rate = b.getInt(pos + 12);
                bits = b.getShort(pos + 22);
            } else if (id.equals("data")) {
                if (rate != 12000 || channels != 1 || bits != 16) return null;
                int n = Math.min(len, all.length - pos - 8) / 2;
                float[] out = new float[n];
                for (int i = 0; i < n; i++) out[i] = b.getShort(pos + 8 + 2 * i) / 32768f;
                return out;
            }
            pos += 8 + len + (len & 1);
        }
        return null;
    }
}
