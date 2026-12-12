package com.bubsgarage.pockethf;

import android.os.Handler;
import android.os.Looper;

import com.bubsgarage.pockethf.core.CwDecoder;
import com.bubsgarage.pockethf.core.Modem;
import com.bubsgarage.pockethf.core.Psk31;
import com.bubsgarage.pockethf.core.Resampler;
import com.bubsgarage.pockethf.core.Rtty;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** The keyboard modes (CW, RTTY, PSK31): one decoder each, and the conversation text. */
final class KbSession {
    static final String[] KINDS = {"CW", "RTTY", "PSK31"};
    private static final int MAX_CHARS = 12000;

    interface Listener {
        void onKbText();
    }

    static final class Seg {
        final boolean tx;
        final StringBuilder text = new StringBuilder();

        Seg(boolean tx) {
            this.tx = tx;
        }
    }

    private static final KbSession INSTANCE = new KbSession();

    static KbSession get() {
        return INSTANCE;
    }

    private final Handler main = new Handler(Looper.getMainLooper());
    final CwDecoder cw = new CwDecoder(Resampler.OUT_RATE);
    final Rtty rtty = new Rtty(Resampler.OUT_RATE);
    final Psk31 psk = new Psk31(Resampler.OUT_RATE);
    private final List<Seg> segs = new ArrayList<>();
    private int chars;
    private volatile Listener listener;
    private volatile String kind = "CW";
    private boolean posted;

    private KbSession() {
        cw.setSink(t -> rx("CW", t));
        rtty.setSink(t -> rx("RTTY", t));
        psk.setSink(t -> rx("PSK31", t));
        psk.tuneTo(1000, false);
        rtty.tuneTo(1500, false);
    }

    void setListener(Listener l) {
        listener = l;
    }

    String kind() {
        return kind;
    }

    void setKind(String k) {
        kind = k;
    }

    Modem modem() {
        return modem(kind);
    }

    Modem modem(String k) {
        return k.equals("CW") ? cw : k.equals("RTTY") ? rtty : psk;
    }

    private void rx(String from, String text) {
        if (!from.equals(kind)) return;
        add(false, text);
        Alerts.kb(text);
    }

    /** Our own transmission, shown in the conversation. */
    void tx(String text) {
        add(true, text.endsWith("\n") ? text : text + "\n");
    }

    private void add(boolean tx, String text) {
        synchronized (this) {
            Seg last = segs.isEmpty() ? null : segs.get(segs.size() - 1);
            if (last == null || last.tx != tx) {
                if (tx && last != null && last.text.length() > 0 && last.text.charAt(last.text.length() - 1) != '\n') last.text.append('\n');
                last = new Seg(tx);
                segs.add(last);
            }
            last.text.append(text);
            chars += text.length();
            while (chars > MAX_CHARS && segs.size() > 1) chars -= segs.remove(0).text.length();
            if (posted) return;
            posted = true;
        }
        // throttle screen updates: CW arrives a character at a time
        main.postDelayed(() -> {
            synchronized (this) {
                posted = false;
            }
            Listener l = listener;
            if (l != null) l.onKbText();
        }, 250);
    }

    synchronized List<Seg> segments() {
        List<Seg> out = new ArrayList<>();
        for (Seg s : segs) {
            Seg c = new Seg(s.tx);
            c.text.append(s.text);
            out.add(c);
        }
        return out;
    }

    synchronized void clear() {
        segs.clear();
        chars = 0;
    }

    private static final Pattern CALL = Pattern.compile("\\b([A-Z0-9]{1,3}[0-9][A-Z0-9]{0,3}[A-Z])\\b");

    /** Best guess at the other station's call: the last call heard after "DE", else the last call heard. */
    synchronized String theirCall(String me) {
        StringBuilder rx = new StringBuilder();
        for (Seg s : segs) if (!s.tx) rx.append(s.text).append(' ');
        String t = rx.toString().toUpperCase(Locale.US);
        if (t.length() > 600) t = t.substring(t.length() - 600);
        String afterDe = null, any = null;
        Matcher m = CALL.matcher(t);
        while (m.find()) {
            String c = m.group(1);
            if (c.equals(me) || !c.matches(".*[A-Z].*[0-9].*|.*[0-9].*[A-Z].*")) continue;
            any = c;
            int s = m.start();
            if (s >= 3 && t.substring(Math.max(0, s - 3), s).trim().equals("DE")) afterDe = c;
        }
        return afterDe != null ? afterDe : any != null ? any : "";
    }
}
