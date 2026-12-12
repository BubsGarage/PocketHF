package com.bubsgarage.pockethf.core;

import java.util.List;
import java.util.Locale;

/**
 * Runs an FT8 / FT4 contact the WSJT-X way. Six standard messages:
 *
 *   TX1  DX MYCALL GRID      (answer a CQ)
 *   TX2  DX MYCALL -12       (signal report)
 *   TX3  DX MYCALL R-09      (roger + report)
 *   TX4  DX MYCALL RR73      (roger, best regards)
 *   TX5  DX MYCALL 73
 *   TX6  CQ MYCALL GRID
 *
 * After every receive slot it reads what the other station sent and picks the next message.
 * It only sends in one slot parity (even or odd 15 s slots) and listens in the other.
 * Android-free so whole contacts can be tested on a desktop.
 */
public final class Sequencer {

    public enum Step { NONE, TX1, TX2, TX3, TX4, TX5, TX6 }

    /** A finished contact, ready for the log. */
    public static final class Qso {
        public String call = "", grid = "", rstSent = "", rstRcvd = "";
        public long startUtc, endUtc;
        public Mode mode;
        public String band = "";
        public double dialKhz;
        public int txHz;
        public String myCall = "", myGrid = "";
        /** Set for keyboard-mode contacts: "CW", "RTTY" or "PSK31" (mode is then null). */
        public String modeName = "";
        /** POTA: the park we were in (MY_SIG_INFO) and theirs for park-to-park (SIG_INFO). */
        public String myPark = "", theirPark = "";

        public String modeLabel() {
            return !modeName.isEmpty() ? modeName : mode == null ? "?" : mode.label;
        }
    }

    public interface Listener {
        /** Contact complete (we've sent RR73 or 73). */
        void onLog(Qso qso);

        /** Something worth telling the operator ("No answer from W1AW", ...). */
        void onNote(String text);
    }

    public static final int MAX_TRIES = 6;       // same message, no progress
    public static final int MAX_CQS = 20;        // CQs with no answer before stopping

    private final Listener listener;
    private String myCall = "", myGrid4 = "";
    private Step step = Step.NONE;
    private boolean cqMode;
    private int parity = -1;                     // slot index % 2 we transmit in
    private String dx, dxGrid = "";
    private int rptSent;                         // what we tell them (their SNR at our end)
    private String rptRcvd = "";                 // what they told us
    private int tries;                           // sends of the current message
    private boolean sentThisStep;
    private long qsoStart;
    private boolean logged;
    // the last contact logged, so a station that missed our RR73 and calls again isn't logged twice
    private String lastLoggedCall = "";
    private long lastLoggedAt;
    // for the log
    private Mode mode = Mode.FT8;
    private String band = "";
    private double dialKhz;
    private int txHz;
    private String myGridFull = "";

    public Sequencer(Listener listener) {
        this.listener = listener;
    }

    public synchronized void setStation(String call, String grid) {
        myCall = call == null ? "" : call.toUpperCase(Locale.US).trim();
        myGridFull = grid == null ? "" : grid.trim();
        myGrid4 = myGridFull.length() >= 4 ? myGridFull.substring(0, 4).toUpperCase(Locale.US) : "";
    }

    public synchronized void setRadio(Mode mode, String band, double dialKhz, int txHz) {
        this.mode = mode;
        this.band = band;
        this.dialKhz = dialKhz;
        this.txHz = txHz;
    }

    public synchronized Step step() {
        return step;
    }

    public synchronized boolean active() {
        return step != Step.NONE;
    }

    public synchronized boolean cqMode() {
        return cqMode;
    }

    public synchronized int parity() {
        return parity;
    }

    public synchronized String dx() {
        return dx;
    }

    public synchronized int tries() {
        return tries;
    }

    /** Start calling CQ, sending in the parity of the given slot. */
    public synchronized void startCq(long firstTxSlot) {
        cqMode = true;
        parity = (int) (firstTxSlot & 1);
        toCq();
    }

    /** Stop transmitting. A contact in progress is dropped (nothing is logged). */
    public synchronized void halt() {
        step = Step.NONE;
        cqMode = false;
        dx = null;
        tries = 0;
        sentThisStep = false;
    }

    /**
     * The operator tapped a decoded message to answer it. heardSlot is the slot it was heard in.
     * Returns false if there's nothing to answer (no callsign we can use).
     */
    public synchronized boolean replyTo(String text, int snr, long heardSlot) {
        String[] t = tokens(text);
        if (t.length < 2) return false;
        parity = (int) ((heardSlot + 1) & 1);
        cqMode = false;
        dxGrid = "";
        rptRcvd = "";
        logged = false;
        rptSent = snr;
        if (t[0].equals("CQ")) {
            // CQ DX / CQ POTA modifiers: the call is the token before the grid, or the last one
            String call = t.length >= 3 && isGrid(t[t.length - 1]) ? t[t.length - 2] : t[t.length - 1];
            if (isGrid(t[t.length - 1])) dxGrid = t[t.length - 1];
            if (!looksLikeCall(call)) return false;
            dx = call;
            setStep(Step.TX1);
            qsoStart = 0;
            return true;
        }
        if (t[0].equals(myCall)) {
            // someone is already working us: pick up where they are
            dx = t[1];
            String x = t.length >= 3 ? t[2] : "";
            if (isGrid(x)) dxGrid = x;
            if (x.isEmpty() || isGrid(x)) setStep(Step.TX2);
            else if (isReport(x)) { rptRcvd = x; setStep(Step.TX3); }
            else if (isRReport(x)) { rptRcvd = x.substring(1); setStep(Step.TX4); }
            else if (x.equals("RRR") || x.equals("RR73")) setStep(Step.TX5);
            else setStep(Step.TX2);
            qsoStart = System.currentTimeMillis();
            return true;
        }
        // a message between two other stations: call the second one (the one who sent it)
        String call = t[1];
        if (!looksLikeCall(call)) return false;
        dx = call;
        if (t.length >= 3 && isGrid(t[2])) dxGrid = t[2];
        setStep(Step.TX1);
        qsoStart = 0;
        return true;
    }

    /** The message to send in this slot, or null if we don't transmit in it. */
    public synchronized String messageFor(long slot) {
        if (step == Step.NONE || parity < 0 || (slot & 1) != parity || myCall.isEmpty()) return null;
        return message(step);
    }

    /** What the current step would send (for the screen). */
    public synchronized String currentMessage() {
        return step == Step.NONE ? "" : message(step);
    }

    private String message(Step s) {
        String grid = myGrid4.isEmpty() ? "" : " " + myGrid4;
        switch (s) {
            case TX1: return dx + " " + myCall + grid;
            case TX2: return dx + " " + myCall + " " + report(rptSent);
            case TX3: return dx + " " + myCall + " R" + report(rptSent);
            case TX4: return dx + " " + myCall + " RR73";
            case TX5: return dx + " " + myCall + " 73";
            case TX6: return "CQ " + myCall + grid;
            default: return null;
        }
    }

    /** The transmitter calls this when a message has actually gone out. */
    public synchronized void sent(long slot, String text) {
        if (step == Step.NONE || !text.equals(message(step))) return;
        tries++;
        sentThisStep = true;
        if (step == Step.TX4 || step == Step.TX5) logOnce(slot);
    }

    /**
     * Everything decoded in a receive slot. Slots of our own transmit parity are ignored.
     * Each entry: message text and its SNR.
     */
    public synchronized void heard(long slot, List<String> texts, List<Integer> snrs) {
        if (step == Step.NONE || (slot & 1) == parity) return;
        Step before = step;
        String msgFromDx = null;
        int snrFromDx = 0;
        for (int i = 0; i < texts.size(); i++) {
            String[] t = tokens(texts.get(i));
            if (t.length < 2 || !t[0].equals(myCall)) continue;
            if (dx == null || step == Step.TX6) {
                // calling CQ: the first station to answer us gets the contact
                if (step != Step.TX6 || !looksLikeCall(t[1])) continue;
                dx = t[1];
                dxGrid = "";
                rptRcvd = "";
                logged = false;
                qsoStart = 0;
            }
            if (!t[1].equals(dx)) continue;
            msgFromDx = texts.get(i);
            snrFromDx = snrs.get(i);
            break;
        }

        if (msgFromDx == null) {
            // nothing for us this time
            if (step == Step.TX4 && sentThisStep) {
                finish();   // sent RR73 and they've gone quiet: they got it
                return;
            }
            if (step == Step.TX5 && sentThisStep) {
                finish();
                return;
            }
            giveUpIfStuck();
            return;
        }

        String[] t = tokens(msgFromDx);
        String x = t.length >= 3 ? t[2] : "";
        rptSent = snrFromDx;
        if (qsoStart == 0) qsoStart = System.currentTimeMillis();
        if (isGrid(x)) dxGrid = x;

        switch (step) {
            case TX6:
            case TX1:
                if (x.isEmpty() || isGrid(x)) setStep(step == Step.TX6 ? Step.TX2 : Step.TX1);
                else if (isReport(x)) { rptRcvd = x; setStep(Step.TX3); }
                else if (isRReport(x)) { rptRcvd = x.substring(1); setStep(Step.TX4); }
                else if (x.equals("RRR") || x.equals("RR73")) setStep(Step.TX5);
                else if (x.equals("73")) finish();
                break;
            case TX2:
                if (isRReport(x)) { rptRcvd = x.substring(1); setStep(Step.TX4); }
                else if (isReport(x)) { rptRcvd = x; setStep(Step.TX3); }   // they missed ours and sent theirs
                else if (x.equals("RRR") || x.equals("RR73")) setStep(Step.TX5);
                else if (x.equals("73")) finish();
                break;
            case TX3:
                if (x.equals("RRR") || x.equals("RR73")) setStep(Step.TX5);
                else if (x.equals("73")) { logOnce(slot); finish(); }
                else if (isReport(x)) rptRcvd = x;                              // still waiting for the roger
                break;
            case TX4:
                if (x.equals("73")) finish();
                else if (isRReport(x)) rptRcvd = x.substring(1);               // they didn't get RR73: send again
                else if (x.equals("RRR") || x.equals("RR73")) finish();
                break;
            case TX5:
                finish();
                break;
            default:
                break;
        }
        if (step == before && step != Step.NONE) giveUpIfStuck();
    }

    private void giveUpIfStuck() {
        int limit = step == Step.TX6 ? MAX_CQS : MAX_TRIES;
        if (tries < limit) return;
        if (step == Step.TX6) {
            listener.onNote("No answers to " + MAX_CQS + " CQs: transmit stopped");
            halt();
        } else {
            listener.onNote("No reply from " + dx + " after " + tries + " tries");
            if (cqMode) toCq();
            else halt();
        }
    }

    private void finish() {
        if (cqMode) toCq();
        else {
            step = Step.NONE;
            dx = null;
            tries = 0;
            sentThisStep = false;
        }
    }

    private void toCq() {
        dx = null;
        dxGrid = "";
        rptRcvd = "";
        logged = false;
        setStep(Step.TX6);
    }

    private void setStep(Step s) {
        if (s != step) {
            tries = 0;
            sentThisStep = false;
        }
        step = s;
    }

    private void logOnce(long slot) {
        if (logged || dx == null) return;
        logged = true;
        long nowMs = System.currentTimeMillis();
        if (dx.equals(lastLoggedCall) && nowMs - lastLoggedAt < 10 * 60_000L) return;   // same contact, repeated
        lastLoggedCall = dx;
        lastLoggedAt = nowMs;
        Qso q = new Qso();
        q.call = dx;
        q.grid = dxGrid;
        q.rstSent = report(rptSent);
        q.rstRcvd = rptRcvd;
        long now = System.currentTimeMillis();
        q.startUtc = qsoStart == 0 ? now : qsoStart;
        q.endUtc = now;
        q.mode = mode;
        q.band = band;
        q.dialKhz = dialKhz;
        q.txHz = txHz;
        q.myCall = myCall;
        q.myGrid = myGridFull;
        listener.onLog(q);
    }

    // ------------------------------------------------------------ message pieces

    public static String report(int snr) {
        int v = Math.max(-30, Math.min(49, snr));
        return String.format(Locale.US, "%+03d", v);
    }

    static String[] tokens(String text) {
        String[] t = text.trim().toUpperCase(Locale.US).split("\\s+");
        for (int i = 0; i < t.length; i++) t[i] = t[i].replace("<", "").replace(">", "");
        return t;
    }

    static boolean isGrid(String s) {
        return s.matches("[A-R]{2}[0-9]{2}") && !s.equals("RR73");
    }

    static boolean isReport(String s) {
        return s.matches("[+-][0-9]{2}");
    }

    static boolean isRReport(String s) {
        return s.matches("R[+-][0-9]{2}");
    }

    static boolean looksLikeCall(String s) {
        return s.matches("[A-Z0-9/]{3,11}") && s.matches(".*[0-9].*") && s.matches(".*[A-Z].*");
    }
}
