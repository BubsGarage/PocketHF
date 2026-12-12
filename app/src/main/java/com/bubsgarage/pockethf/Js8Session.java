package com.bubsgarage.pockethf;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import com.bubsgarage.pockethf.core.Js8;
import com.bubsgarage.pockethf.core.Js8Chat;
import com.bubsgarage.pockethf.core.Js8Message;
import com.bubsgarage.pockethf.core.Jsc;
import com.bubsgarage.pockethf.core.Mode;

import java.util.List;
import java.util.Locale;

/**
 * JS8 on the phone: the band activity (Js8Chat), alerts for messages to us, AUTO answers and
 * handing typed text to the transmitter as frames.
 */
final class Js8Session {
    static final String KEY_AUTO = "js8Auto";
    static final String KEY_SPEED = "js8Speed";

    interface Listener {
        void onJs8();
    }

    private static final Js8Session INSTANCE = new Js8Session();

    static Js8Session get() {
        return INSTANCE;
    }

    final Js8Chat chat = new Js8Chat();
    private final Handler main = new Handler(Looper.getMainLooper());
    private volatile Listener listener;
    private Context app;
    /** The station picked to talk to: typed text goes to them. "" for none. */
    volatile String selected = "";
    volatile String lastNote = "";

    private Js8Session() {}

    synchronized void init(Context c) {
        if (app != null) return;
        app = c.getApplicationContext();
        Jsc.setSource(() -> app.getAssets().open("jsc.bin"));
        Thread t = new Thread(Jsc::available, "js8-words");   // load the word list now, not on the first SEND
        t.setPriority(Thread.MIN_PRIORITY);
        t.start();
    }

    void setListener(Listener l) {
        listener = l;
    }

    private SharedPreferences prefs() {
        return app.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
    }

    String me() {
        return app == null ? "" : prefs().getString(MainActivity.KEY_CALL, "").toUpperCase(Locale.US).trim();
    }

    String grid4() {
        String g = app == null ? "" : prefs().getString(MainActivity.KEY_GRID, "").trim();
        return g.length() >= 4 ? g.substring(0, 4).toUpperCase(Locale.US) : "";
    }

    boolean auto() {
        return app != null && prefs().getBoolean(KEY_AUTO, false);
    }

    static Mode speed(String name) {
        for (Mode m : Mode.values()) if (m.isJs8() && m.name().equals(name)) return m;
        return Mode.JS8;
    }

    /** Decode thread: one period's frames. */
    void onFrames(Mode mode, long slotUtc, List<Js8.Frame> frames) {
        if (app == null) return;
        String me = me();
        List<Js8Chat.Command> cmds = chat.onFrames(mode, slotUtc, frames, me);
        for (Js8Chat.Command c : cmds) {
            if (me.isEmpty() || c.group()) continue;
            Alerts.js8(c.from);
            if (!auto()) continue;
            String reply = chat.autoReply(c, me, grid4());
            if (reply == null) continue;
            if (TxEngine.get().busy()) continue;   // already sending: don't stack answers
            String err = send(mode, reply, "", TxEngine.get().txHz);
            lastNote = err == null ? "AUTO: answering " + c.from + c.cmd.toUpperCase(Locale.US) : "AUTO: " + err;
        }
        post();
    }

    /**
     * Builds the frames for typed text and queues them. Returns an error, or null when queued.
     * hz = audio frequency to send on.
     */
    String send(Mode mode, String text, String selectedCall, int hz) {
        String me = me();
        if (me.isEmpty()) return "Set your callsign first (CONFIG 1)";
        if (!Jsc.available()) return "JS8 word list missing from the app";
        List<Js8Message.TxFrame> frames;
        try {
            frames = Js8Message.buildFrames(me, grid4(), selectedCall, text, true, false, mode == Mode.JS8);
        } catch (Exception e) {
            return "Can't send that: " + e.getMessage();
        }
        if (frames.isEmpty()) return "Nothing JS8 can send in that text";
        StringBuilder shown = new StringBuilder();
        for (Js8Message.TxFrame f : frames) shown.append(Js8Message.decode(f.frame, f.bits).message);
        String show = shown.toString().trim().replaceAll(" {2,}", " ");
        if (!show.startsWith(me) && !show.contains(":")) show = me + ": " + show;
        TxEngine.get().sendJs8(mode, frames, show, hz);
        return null;
    }

    void post() {
        main.post(() -> {
            Listener l = listener;
            if (l != null) l.onJs8();
        });
    }
}
