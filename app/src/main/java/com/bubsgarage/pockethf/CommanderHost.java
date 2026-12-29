package com.bubsgarage.pockethf;

import android.content.Context;
import android.os.Bundle;
import android.os.SystemClock;

/** What this app tells PocketCommander: whether it has the Bluetooth radio. */
final class CommanderHost implements CommanderLink.Host {
    /** Set next to RadioHandoff.setHolder. */
    static volatile RadioHandoff.Holder radio;

    @Override
    public void status(Context c, Bundle out) {
        RadioHandoff.Holder h = radio;
        boolean holding = h != null && h.holding();
        out.putBoolean("holding", holding);
        out.putString("radio", holding ? h.name() : null);
        out.putString("state", holding ? "on" : "off");
    }

    @Override
    public String release(Context c) {
        RadioHandoff.Holder h = radio;
        if (h == null || !h.holding()) return null;
        if (h.locked()) return "Writing to the radio. Let it finish";
        String busy = h.busy();
        if (busy != null) return "Busy: " + busy;
        h.release(c);
        long end = SystemClock.elapsedRealtime() + 6000;
        while (h.holding() && SystemClock.elapsedRealtime() < end) SystemClock.sleep(50);
        return h.holding() ? "Didn't let go. Open the app" : null;
    }

    @Override
    public boolean active() {
        RadioHandoff.Holder h = radio;
        return h != null && h.holding();
    }
}
