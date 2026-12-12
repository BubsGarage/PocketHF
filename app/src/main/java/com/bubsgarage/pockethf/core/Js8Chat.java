package com.bubsgarage.pockethf.core;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * What the JS8 screen shows, built from decoded frames: messages put back together by audio
 * frequency (a message spans several 15 s periods), the stations heard, and commands sent to us.
 * Follows how JS8Call reads its band (first/last frame bits, directed frames, checksummed MSG).
 * Android-free so it can be tested on a desktop.
 */
public final class Js8Chat {
    /** Frames this close in audio frequency belong to the same transmission. */
    static final int SAME_HZ = 10;

    /** One message on the band (or one of ours). */
    public static final class Line {
        public final Mode mode;
        public final long utc;
        public int hz, snr;
        public final boolean tx;
        public final StringBuilder text = new StringBuilder();
        public boolean done, partial, toMe, group;
        public String from = "", to = "", cmd = "", num = "";
        int payloadStart = -1;
        boolean directedJustSet;
        long lastSlot;

        Line(Mode mode, long utc, int hz, int snr, boolean tx) {
            this.mode = mode;
            this.utc = utc;
            this.hz = hz;
            this.snr = snr;
            this.tx = tx;
        }

        public String text() {
            return text.toString().trim().replaceAll(" {2,}", " ");
        }

        /** Text after the directed command (a MSG body, a GRID value...). */
        public String payload() {
            if (payloadStart < 0 || payloadStart > text.length()) return "";
            return text.substring(payloadStart).trim();
        }
    }

    /** A station heard, newest first. */
    public static final class Station {
        public final String call;
        public int snr, hz;
        public long utc;
        public String grid = "";
        public String reportOfMe = "";   // the SNR they last sent us
        public Mode mode;

        Station(String call) {
            this.call = call;
        }
    }

    /** A command sent to us (or a group), ready to answer. */
    public static final class Command {
        public final String from, to, cmd, num, payload;
        public final int snr, hz;
        public final boolean checksumOk;

        Command(String from, String to, String cmd, String num, String payload, int snr, int hz, boolean checksumOk) {
            this.from = from;
            this.to = to;
            this.cmd = cmd;
            this.num = num;
            this.payload = payload;
            this.snr = snr;
            this.hz = hz;
            this.checksumOk = checksumOk;
        }

        public boolean group() {
            return to.startsWith("@");
        }
    }

    public static final int MAX_LINES = 300;
    private final List<Line> lines = new ArrayList<>();
    private final LinkedHashMap<String, Station> heard = new LinkedHashMap<>();
    private final List<Line> inbox = new ArrayList<>();
    private int totalFrames;
    private volatile java.util.Set<String> groups = java.util.Collections.emptySet();

    /** Groups we're in (like @GHOSTNET): their traffic is highlighted like ours. */
    public void setGroups(java.util.Set<String> g) {
        groups = g;
    }

    public synchronized List<Line> lines() {
        return new ArrayList<>(lines);
    }

    public synchronized List<Line> inbox() {
        return new ArrayList<>(inbox);
    }

    public synchronized int totalFrames() {
        return totalFrames;
    }

    /** Stations heard, most recent first. */
    public synchronized List<Station> stations() {
        List<Station> s = new ArrayList<>(heard.values());
        s.sort((a, b) -> Long.compare(b.utc, a.utc));
        return s;
    }

    public synchronized Station station(String call) {
        return heard.get(call);
    }

    public synchronized void clear() {
        lines.clear();
        heard.clear();
    }

    /** Calls heard most recently (for a HEARING reply), skipping one. */
    public synchronized List<String> recentCalls(int max, String skip) {
        List<String> out = new ArrayList<>();
        for (Station s : stations()) {
            if (out.size() >= max) break;
            if (s.call.equals(skip)) continue;
            out.add(s.call);
        }
        return out;
    }

    static String base(String call) {
        String c = call.toUpperCase(Locale.US).trim();
        if (c.endsWith("/P")) c = c.substring(0, c.length() - 2);
        return c;
    }

    static boolean same(String a, String b) {
        return !a.isEmpty() && base(a).equals(base(b));
    }

    /** One of our own transmissions (the whole message, shown once). */
    public synchronized Line addTx(Mode mode, long utc, int hz, String text) {
        Line l = new Line(mode, utc, hz, 0, true);
        l.text.append(text);
        l.done = true;
        lines.add(l);
        trim();
        return l;
    }

    /**
     * One period's decodes. Returns the commands that finished in it and were sent to mycall
     * (or a group), oldest first.
     */
    public synchronized List<Command> onFrames(Mode mode, long slotUtc, List<Js8.Frame> frames, String mycall) {
        long slot = slotUtc / mode.slotMillis();
        List<Command> out = new ArrayList<>();
        List<Js8.Frame> sorted = new ArrayList<>(frames);
        sorted.sort((a, b) -> Float.compare(a.freqHz, b.freqHz));
        for (Js8.Frame f : sorted) {
            totalFrames++;
            Js8Message.Decoded d = Js8Message.decode(f.text, f.type);
            int hz = Math.round(f.freqHz);
            Line l = open(mode, hz, slot);
            if (d.first() || l == null) {
                if (l != null) finish(l, out, mycall);
                l = new Line(mode, slotUtc, hz, f.snr, false);
                l.partial = !d.first();
                if (l.partial) l.text.append("… ");
                lines.add(l);
            }
            l.lastSlot = slot;
            l.snr = f.snr;
            read(l, d, mycall);
            l.text.append(d.message);
            if (l.directedJustSet) {
                l.payloadStart = l.text.length();
                l.directedJustSet = false;
            }
            String who = l.from.isEmpty() ? null : l.from;
            if (who != null && !who.startsWith("<")) hear(who, mode, slotUtc, f.snr, hz, d);
            if (d.last()) finish(l, out, mycall);
        }
        // anything quiet for two periods is over
        for (Line l : lines) if (!l.done && !l.tx && l.mode == mode && l.lastSlot < slot - 1) finish(l, out, mycall);
        trim();
        return out;
    }

    private Line open(Mode mode, int hz, long slot) {
        for (int i = lines.size() - 1; i >= 0; i--) {
            Line l = lines.get(i);
            if (!l.done && !l.tx && l.mode == mode && Math.abs(l.hz - hz) <= SAME_HZ && l.lastSlot >= slot - 2) return l;
        }
        return null;
    }

    /** Pull who/what out of one frame into the line it belongs to. */
    private void read(Line l, Js8Message.Decoded d, String mycall) {
        if (d.frameType == Js8Message.FRAME_HEARTBEAT) {
            l.from = d.compound;
            l.cmd = d.alt ? " CQ" : " HB";
            l.to = d.alt ? "@ALLCALL" : "@HB";
            l.group = true;
        } else if (d.frameType == Js8Message.FRAME_COMPOUND) {
            if (l.from.isEmpty()) l.from = d.compound;
        } else if (d.directed != null) {
            List<String> p = d.directed;
            String from = p.get(0);
            if (from.equals("<....>")) from = l.from;   // the compound frame before it said who
            if (d.frameType == Js8Message.FRAME_COMPOUND_DIRECTED) {
                l.to = p.get(1);
                l.cmd = p.size() > 2 ? p.get(2) : "";
                l.num = p.size() > 3 ? p.get(3) : "";
            } else {
                l.to = p.get(1);
                l.cmd = p.get(2);
                l.num = p.size() > 3 ? p.get(3) : "";
            }
            if (!from.isEmpty()) l.from = from;
            l.toMe = same(l.to, mycall) || groups.contains(l.to.toUpperCase(Locale.US));
            l.group = l.to.startsWith("@");
            l.directedJustSet = true;
        } else if (d.frameType == Js8Message.FRAME_DATA && l.from.isEmpty()) {
            // "W9XYZ: HELLO" (forced identification)
            String t = (l.text + d.message).replace("… ", "").trim();
            int c = t.indexOf(':');
            if (c > 0 && Js8Message.isValidCallsign(t.substring(0, c))) l.from = t.substring(0, c);
        }
        if (!mycall.isEmpty() && !l.toMe && d.frameType == Js8Message.FRAME_DATA) {
            String u = (" " + l.text + d.message + " ").toUpperCase(Locale.US);
            if (u.contains(" " + base(mycall) + " ") || u.contains(" " + base(mycall) + ":")) l.toMe = true;
        }
    }

    private void hear(String call, Mode mode, long utc, int snr, int hz, Js8Message.Decoded d) {
        Station s = heard.remove(call);
        if (s == null) s = new Station(call);
        s.snr = snr;
        s.hz = hz;
        s.utc = utc;
        s.mode = mode;
        if ((d.frameType == Js8Message.FRAME_HEARTBEAT || d.frameType == Js8Message.FRAME_COMPOUND)) {
            String g = d.extra.trim();
            if (g.length() >= 4 && Grid.valid(g)) s.grid = g;
        }
        heard.put(call, s);
        while (heard.size() > 200) heard.remove(heard.keySet().iterator().next());
    }

    private void finish(Line l, List<Command> out, String mycall) {
        if (l.done) return;
        l.done = true;
        if (l.cmd.isEmpty() || l.from.isEmpty()) return;
        String payload = l.payload();
        boolean ok = true;
        int bits = Js8Message.isCommandChecksumed(l.cmd);
        if (bits == 16 && !(l.to.equalsIgnoreCase("@APRSIS"))) {
            int sp = payload.lastIndexOf(' ');
            if (sp > 0) {
                String body = payload.substring(0, sp), sum = payload.substring(sp + 1);
                ok = Js8Message.checksum16(body).equals(sum);
                if (ok) {
                    payload = body;
                    // checked: no need to show the 3 checksum characters
                    String t = l.text.toString().replaceAll("\\s+$", "");
                    if (t.endsWith(" " + sum)) l.text.setLength(t.length() - sum.length() - 1);
                } else {
                    l.text.append(" (garbled: checksum wrong)");
                }
            } else {
                ok = false;
            }
        }
        Station s = heard.get(l.from);
        if (s != null && same(l.to, mycall) && (l.cmd.equals(" SNR") || l.cmd.equals(" HEARTBEAT SNR")) && !l.num.isEmpty()) {
            s.reportOfMe = l.num;
        }
        if (s != null && l.cmd.equals(" GRID") && Grid.valid(payload)) s.grid = payload;
        if (!same(l.to, mycall) && !l.to.startsWith("@")) return;
        if (l.cmd.equals(" MSG") && same(l.to, mycall) && ok) inbox.add(l);
        out.add(new Command(l.from, l.to, l.cmd, l.num, payload, l.snr, l.hz, ok));
    }

    private void trim() {
        while (lines.size() > MAX_LINES) lines.remove(0);
    }

    // ------------------------------------------------------------ answers

    /**
     * What JS8Call's AUTO answers to a command sent to us, or null for none. Groups (@ALLCALL...)
     * never get an automatic answer.
     */
    public String autoReply(Command c, String mycall, String mygrid) {
        if (c.group() || !same(c.to, mycall)) return null;
        switch (c.cmd) {
            case " SNR?":
            case "?":
                return c.from + " SNR " + Js8Message.formatSnr(c.snr);
            case " GRID?":
                return mygrid.isEmpty() ? null : c.from + " GRID " + mygrid.toUpperCase(Locale.US);
            case " HEARING?": {
                List<String> calls = recentCalls(4, c.from);
                StringBuilder sb = new StringBuilder(c.from + " HEARING");
                for (String x : calls) sb.append(' ').append(x);
                return sb.toString();
            }
            case " MSG":
                return c.checksumOk ? c.from + " ACK" : null;
            default:
                return null;
        }
    }

    /** For the station list: "-12 1500 EN52 3m". */
    public static Map<String, String> describe(Station s, long now) {
        Map<String, String> m = new LinkedHashMap<>();
        m.put("snr", String.format(Locale.US, "%+d", s.snr));
        m.put("hz", String.valueOf(s.hz));
        m.put("grid", s.grid);
        long min = Math.max(0, (now - s.utc) / 60000);
        m.put("age", min < 60 ? min + "m" : (min / 60) + "h");
        return m;
    }
}
