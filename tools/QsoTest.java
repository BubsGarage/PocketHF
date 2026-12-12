import com.bubsgarage.pockethf.core.Adif;
import com.bubsgarage.pockethf.core.FtxMessage;
import com.bubsgarage.pockethf.core.Mode;
import com.bubsgarage.pockethf.core.Sequencer;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Random;

/**
 * Plays whole FT8 contacts between two PocketHF sequencers, slot by slot, including lost
 * transmissions, and checks both sides log the contact and every message fits in FT8.
 *
 *   javac -d /tmp/hf app/src/main/java/com/bubsgarage/pockethf/core/*.java tools/QsoTest.java
 *   java -cp /tmp/hf QsoTest
 */
public class QsoTest {
    static int fails = 0;

    static void check(boolean ok, String what) {
        if (!ok) {
            fails++;
            System.out.println("FAIL: " + what);
        }
    }

    static final class Station {
        final String call;
        final Sequencer seq;
        final List<Sequencer.Qso> log = new ArrayList<>();
        final List<String> notes = new ArrayList<>();

        Station(String call, String grid) {
            this.call = call;
            seq = new Sequencer(new Sequencer.Listener() {
                @Override
                public void onLog(Sequencer.Qso q) {
                    log.add(q);
                }

                @Override
                public void onNote(String text) {
                    notes.add(text);
                }
            });
            seq.setStation(call, grid);
            seq.setRadio(Mode.FT8, "10m", 28074, 1500);
        }
    }

    /** Runs up to maxSlots; loss = chance each transmission is not heard. Returns the transcript. */
    static List<String> run(Station a, Station b, int startSlot, int maxSlots, double loss, Random rnd) {
        List<String> tr = new ArrayList<>();
        Station[] st = {a, b};
        for (int slot = startSlot; slot < startSlot + maxSlots; slot++) {
            List<String> heard = new ArrayList<>();
            List<Integer> snr = new ArrayList<>();
            for (Station s : st) {
                String m = s.seq.messageFor(slot);
                if (m == null) continue;
                int[] p = FtxMessage.pack(m, null);
                check(p != null && m.equals(FtxMessage.unpack(p, null)), "message fits FT8: " + m);
                s.seq.sent(slot, m);
                boolean lost = rnd.nextDouble() < loss;
                tr.add(slot + " " + s.call + ": " + m + (lost ? "   (lost)" : ""));
                if (!lost) {
                    heard.add(m);
                    snr.add(-12);
                }
            }
            for (Station s : st) s.seq.heard(slot, heard, snr);
            if (!a.seq.active() && !b.seq.active()) break;
            if (a.seq.cqMode() && !a.log.isEmpty() && !b.seq.active()) break;   // contact done, A back to CQ
        }
        return tr;
    }

    public static void main(String[] args) {
        // 1. A calls CQ, B answers it
        Station a = new Station("W9XYZ", "EN52ab"), b = new Station("W1AW", "FN31pr");
        a.seq.startCq(0);
        List<String> first = run(a, b, 0, 1, 0, new Random(1));   // A's first CQ goes out in slot 0
        check(b.seq.replyTo("CQ W9XYZ EN52", -7, 0), "B answers the CQ");
        List<String> tr = run(a, b, 1, 30, 0, new Random(1));
        first.addAll(tr);
        System.out.println("Clean contact:");
        for (String l : first) System.out.println("  " + l);
        check(a.log.size() == 1 && b.log.size() == 1, "both logged once (a=" + a.log.size() + " b=" + b.log.size() + ")");
        if (a.log.size() == 1 && b.log.size() == 1) {
            check(a.log.get(0).call.equals("W1AW") && a.log.get(0).grid.equals("FN31"), "A logged W1AW FN31");
            check(b.log.get(0).call.equals("W9XYZ") && b.log.get(0).grid.equals("EN52"), "B logged W9XYZ EN52");
            check(a.log.get(0).rstRcvd.equals("-12") && b.log.get(0).rstRcvd.equals("-12"), "reports exchanged");
            String adif = Adif.header("test") + Adif.record(a.log.get(0));
            check(adif.contains("<CALL:4>W1AW") && adif.contains("<MODE:3>FT8") && adif.contains("<BAND:3>10m")
                    && adif.contains("<FREQ:9>28.075500"), "ADIF record\n" + adif);
            List<Sequencer.Qso> back = Adif.parse(adif);
            check(back.size() == 1 && back.get(0).call.equals("W1AW") && back.get(0).rstSent.equals(a.log.get(0).rstSent),
                    "ADIF reads back");
        }
        check(a.seq.cqMode() && a.seq.step() == Sequencer.Step.TX6, "A went back to calling CQ");
        check(!b.seq.active(), "B stopped after the contact");
        check(first.size() <= 7, "clean contact in a handful of slots (" + first.size() + ")");

        // 2. Lossy band: many random runs, nobody gets stuck, logs agree most of the time
        int bothLogged = 0, oneSided = 0, neither = 0, runs = 300;
        Random rnd = new Random(42);
        for (int r = 0; r < runs; r++) {
            Station x = new Station("W9XYZ", "EN52"), y = new Station("K1ABC", "FN42");
            x.seq.startCq(0);
            run(x, y, 0, 1, 0, rnd);
            y.seq.replyTo("CQ W9XYZ EN52", -15, 0);
            run(x, y, 1, 80, 0.3, rnd);
            boolean lx = !x.log.isEmpty(), ly = !y.log.isEmpty();
            check(x.log.size() <= 1 && y.log.size() <= 1, "never logs twice");
            check(!y.seq.active(), "answering station never transmits forever");
            if (lx && ly) bothLogged++;
            else if (lx || ly) oneSided++;
            else neither++;
        }
        System.out.printf("30%% loss, %d runs: both logged %d, one side only %d, neither %d%n", runs, bothLogged, oneSided, neither);
        check(bothLogged > runs * 0.75, "most lossy contacts complete on both sides");

        // 3. Nobody answers: CQ gives up after MAX_CQS
        Station lonely = new Station("W9XYZ", "EN52");
        lonely.seq.startCq(1);
        for (int s = 1; s < 100 && lonely.seq.active(); s++) {
            String m = lonely.seq.messageFor(s);
            if (m != null) lonely.seq.sent(s, m);
            lonely.seq.heard(s, Collections.emptyList(), Collections.emptyList());
        }
        check(!lonely.seq.active() && !lonely.notes.isEmpty(), "CQ stops after " + Sequencer.MAX_CQS + " unanswered calls");

        // 4. Answering a CQ that never comes back: gives up after MAX_TRIES
        Station caller = new Station("W9XYZ", "EN52");
        caller.seq.replyTo("CQ DX JA1XYZ PM95", -18, 4);
        check(caller.seq.messageFor(5).equals("JA1XYZ W9XYZ EN52"), "answer goes in the next slot: " + caller.seq.messageFor(5));
        check(caller.seq.messageFor(4) == null, "never in the slot we heard them in");
        for (int s = 5; s < 40 && caller.seq.active(); s++) {
            String m = caller.seq.messageFor(s);
            if (m != null) caller.seq.sent(s, m);
            caller.seq.heard(s, Collections.singletonList("CQ DX JA1XYZ PM95"), Collections.singletonList(-18));
        }
        check(!caller.seq.active(), "gives up on a station that never answers");

        // 5. Tapping a message someone sent us picks up mid-contact
        Station mid = new Station("W9XYZ", "EN52");
        mid.seq.replyTo("W9XYZ W1AW R-11", -9, 2);
        check(mid.seq.currentMessage().equals("W1AW W9XYZ RR73"), "reply to R-report is RR73: " + mid.seq.currentMessage());
        mid.seq.replyTo("W9XYZ W1AW FN31", -9, 2);
        check(mid.seq.currentMessage().equals("W1AW W9XYZ -09"), "reply to a call is a report: " + mid.seq.currentMessage());

        System.out.println(fails == 0 ? "ALL PASSED" : fails + " FAILED");
        System.exit(fails == 0 ? 0 : 1);
    }
}
