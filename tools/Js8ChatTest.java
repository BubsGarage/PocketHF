import com.bubsgarage.pockethf.core.*;

import java.io.FileInputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * JS8 on the air, end to end: stations' typed text -> frames -> tones in noise, one period at a
 * time -> waterfall and decoder -> Js8Chat. Checks the messages come back whole, by station and
 * frequency, and that commands to us get JS8Call's answers. Run from the project folder.
 */
public class Js8ChatTest {
    static int fails = 0;
    static final String ME = "K1ABC";

    static void check(boolean ok, String what) {
        if (!ok) {
            System.out.println("FAIL " + what);
            fails++;
        } else {
            System.out.println("  ok " + what);
        }
    }

    /** A station sending one message, a frame per period from startPeriod. */
    static final class Tx {
        final String call, grid, to, text;
        final int hz;
        final int start;
        List<Js8Message.TxFrame> frames;

        Tx(String call, String grid, String to, String text, int hz, int start) {
            this.call = call;
            this.grid = grid;
            this.to = to;
            this.text = text;
            this.hz = hz;
            this.start = start;
        }
    }

    public static void main(String[] a) throws Exception {
        Jsc.setSource(() -> new FileInputStream("app/src/main/assets/jsc.bin"));
        for (Mode m : new Mode[]{Mode.JS8, Mode.JS8_FAST}) {
            System.out.println(m.label);
            Js8Chat chat = new Js8Chat();
            chat.setGroups(java.util.Collections.singleton("@GHOSTNET"));
            List<Tx> txs = new ArrayList<>();
            txs.add(new Tx("W9XYZ", "EN52", "", "@HB HEARTBEAT EN52", 700, 0));
            txs.add(new Tx("W9XYZ", "EN52", "", ME + " SNR?", 1200, 1));
            txs.add(new Tx("W9XYZ", "EN52", "", ME + " MSG MEET AT THE PARK AT 5 PM", 1200, 2));
            txs.add(new Tx("VE3ZZZ", "FN03", ME, "HELLO FROM CANADA HOW COPY", 1800, 2));
            txs.add(new Tx("VE3ZZZ", "FN03", "", "CQ CQ CQ FN03", 2300, 0));
            txs.add(new Tx("W9XYZ", "EN52", "", ME + " GRID?", 1200, 12));
            txs.add(new Tx("N5QQQ", "EM10", "@GHOSTNET", "QRV FOR NET", 900, 12));
            txs.add(new Tx("W9XYZ", "EN52", "", ME + " HEARING?", 1200, 13));
            int last = 0;
            for (Tx t : txs) {
                t.frames = Js8Message.buildFrames(t.call, t.grid, t.to, t.text, true, false, m == Mode.JS8);
                last = Math.max(last, t.start + t.frames.size());
            }
            List<Js8Chat.Command> cmds = new ArrayList<>();
            Random r = new Random(7);
            long slot0 = 1_800_000_000_000L / m.slotMillis();
            for (int p = 0; p <= last + 2; p++) {
                List<float[]> sigs = new ArrayList<>();
                List<Integer> hzs = new ArrayList<>();
                for (Tx t : txs) {
                    int k = p - t.start;
                    if (k < 0 || k >= t.frames.size()) continue;
                    Js8Message.TxFrame f = t.frames.get(k);
                    sigs.add(Js8.synthesize(m, Js8.tones(m, f.frame, f.bits), t.hz, Waterfall.SAMPLE_RATE));
                    hzs.add(t.hz);
                }
                List<Js8.Frame> got = air(m, sigs, -10, r);
                long utc = (slot0 + p) * m.slotMillis();
                cmds.addAll(chat.onFrames(m, utc, got, ME));
            }
            for (Js8Chat.Line l : chat.lines()) System.out.println("    " + l.hz + " " + l.snr + " " + l.text() + (l.toMe ? "  <- me" : ""));

            check(find(chat, "W9XYZ: @HB HEARTBEAT EN52") != null, "heartbeat");
            check(find(chat, "VE3ZZZ: @ALLCALL CQ CQ CQ FN03") != null, "CQ");
            check(find(chat, "W9XYZ: K1ABC MSG MEET AT THE PARK AT 5 PM") != null, "MSG put back together");
            Js8Chat.Line hello = find(chat, "VE3ZZZ: K1ABC HELLO FROM CANADA HOW COPY");
            check(hello != null && hello.toMe, "directed chat to me, at the same time as the MSG");
            Js8Chat.Station w = chat.station("W9XYZ"), v = chat.station("VE3ZZZ");
            check(w != null && w.grid.equals("EN52") && v != null && v.grid.equals("FN03"), "stations and grids heard");
            check(chat.inbox().size() == 1, "MSG in the inbox");
            Js8Chat.Line gn = null;
            for (Js8Chat.Line l : chat.lines()) if (l.text().contains("@GHOSTNET QRV FOR NET")) gn = l;
            check(gn != null && gn.toMe && gn.from.equals("N5QQQ"), "@GHOSTNET traffic highlighted: " + (gn == null ? null : gn.text()));

            String[] want = {"W9XYZ SNR ", "W9XYZ ACK", "W9XYZ GRID EN34", "W9XYZ HEARING "};
            String[] cmdNames = {" SNR?", " MSG", " GRID?", " HEARING?"};
            for (int i = 0; i < want.length; i++) {
                Js8Chat.Command c = null;
                for (Js8Chat.Command x : cmds) if (x.cmd.equals(cmdNames[i]) && x.from.equals("W9XYZ")) c = x;
                String rep = c == null ? null : chat.autoReply(c, ME, "EN34");
                check(rep != null && rep.startsWith(want[i]), "AUTO answer to" + cmdNames[i] + ": " + rep);
            }
            Js8Chat.Command msg = null;
            for (Js8Chat.Command x : cmds) if (x.cmd.equals(" MSG")) msg = x;
            check(msg != null && msg.checksumOk && msg.payload.equals("MEET AT THE PARK AT 5 PM"), "MSG checksum checked and removed");
            boolean noGroupAnswer = true;
            for (Js8Chat.Command x : cmds) if (x.group() && chat.autoReply(x, ME, "EN34") != null) noGroupAnswer = false;
            check(noGroupAnswer, "no AUTO answers to groups");
        }
        System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
        if (fails > 0) System.exit(1);
    }

    static Js8Chat.Line find(Js8Chat chat, String text) {
        for (Js8Chat.Line l : chat.lines()) if (l.text().equals(text)) return l;
        return null;
    }

    static List<Js8.Frame> air(Mode m, List<float[]> sigs, double snr, Random r) {
        int rate = Waterfall.SAMPLE_RATE;
        int n = (int) (m.slotTime * rate);
        float[] x = new float[n];
        double noiseRms = 0.05;
        double amp = Math.sqrt(2 * noiseRms * noiseRms * 2500.0 / (rate / 2.0) * Math.pow(10, snr / 10));
        for (int i = 0; i < n; i++) x[i] = (float) (r.nextGaussian() * noiseRms);
        int start = (int) (m.txDelay() * rate);
        for (float[] s : sigs) for (int i = 0; i < s.length && start + i < n; i++) x[start + i] += (float) (s[i] * amp);
        Waterfall wf = new Waterfall(m);
        int bs = wf.blockSize();
        for (int off = 0; off + bs <= n && !wf.full(); off += bs) wf.process(x, off);
        return Js8.decode(wf);
    }
}
