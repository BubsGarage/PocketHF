package com.bubsgarage.pockethf;

import static com.bubsgarage.pockethf.HrlTheme.ALERT;
import static com.bubsgarage.pockethf.HrlTheme.DIM;
import static com.bubsgarage.pockethf.HrlTheme.FRAME;
import static com.bubsgarage.pockethf.HrlTheme.HOT;
import static com.bubsgarage.pockethf.HrlTheme.LOGO0;
import static com.bubsgarage.pockethf.HrlTheme.LOGO1;
import static com.bubsgarage.pockethf.HrlTheme.LOGO2;
import static com.bubsgarage.pockethf.HrlTheme.LOGO3;
import static com.bubsgarage.pockethf.HrlTheme.LOGO4;
import static com.bubsgarage.pockethf.HrlTheme.SEC0;
import static com.bubsgarage.pockethf.HrlTheme.STN;
import static com.bubsgarage.pockethf.HrlTheme.SUB;

import android.Manifest;
import android.app.Activity;
import android.app.Dialog;
import android.app.NotificationManager;
import android.graphics.Bitmap;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.io.IOException;
import java.io.File;
import android.content.pm.PackageInfo;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.IntentFilter;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.PowerManager;
import android.provider.Settings;
import android.text.InputFilter;
import android.text.InputType;
import android.util.TypedValue;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowInsets;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.TextView;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputMethodManager;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;

import com.bubsgarage.pockethf.core.Bands;
import com.bubsgarage.pockethf.core.FtxDecoder;
import com.bubsgarage.pockethf.core.Grid;
import com.bubsgarage.pockethf.core.Mode;
import com.bubsgarage.pockethf.core.Pota;
import com.bubsgarage.pockethf.core.Sequencer;
import com.bubsgarage.pockethf.core.UpdateCheck;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.TimeZone;

/**
 * PocketHF's screens, drawn on the HRL 44-column grid (TermView) in the same style as
 * PocketPacket, APRS2TAK and Go Bag Command.
 */
public class MainActivity extends Activity implements Receiver.Listener, TxEngine.Listener, KbSession.Listener, Js8Session.Listener {

    static final String PREFS = "pockethf";
    static final String KEY_CALL = "call";
    static final String KEY_BT_KEEP = "btKeep";         // stay on the Bluetooth radio after the app is swiped away
    static final String KEY_GRID = "grid";
    static final String KEY_THEME = "theme";
    static final String KEY_CRT = "crt";
    static final String KEY_BAND = "band";
    static final String KEY_MODE = "mode";
    static final String KEY_CLOCK = "clock";
    static final String KEY_NUDGE = "nudge";
    static final String KEY_RXSRC = "rxSource";
    static final String KEY_TX_LEVEL = "txLevel";       // % of full audio into the radio's mic input
    static final String KEY_TX_HZ = "txHz";             // audio frequency we transmit on
    static final String KEY_PTT = "ptt";                // "rts" (DigiRig) or "vox"
    private static final int REQ_EXPORT = 10;
    static final String KEY_KB = "kb";                  // last keyboard mode: CW, RTTY, PSK31
    static final String KEY_WPM = "cwWpm";
    static final String KEY_REV = "rttyRev";
    static final String KEY_GRID_AUTO = "gridAuto";     // fill "my grid" from GPS (default on)

    static final String GITHUB = "https://github.com/BubsGarage";
    static final String REPO = "BubsGarage/PocketHF";

    // update check (GitHub releases), same as PocketPacket
    static final String KEY_UPD_AUTO = "updAuto";       // check once a day when the app opens (default on)
    static final String KEY_UPD_LAST = "updLast";       // when we last asked GitHub (ms)
    static final String KEY_UPD_VER = "updVer";         // newest version GitHub has ("1.1")
    static final String KEY_UPD_APK = "updApk";         // its APK download link
    static final String KEY_UPD_PAGE = "updPage";       // its release page
    static final String KEY_UPD_NOTES = "updNotes";     // its release notes
    static final String KEY_UPD_SKIP = "updSkip";       // "Not now" hides the main-screen banner for this version
    private static final long UPD_EVERY = 24L * 3600 * 1000;
    private boolean updChecking = false;
    // in-app update download: the app fetches the APK itself, then hands it to Android's installer
    private static final int DL_IDLE = 0, DL_RUNNING = 1, DL_READY = 2, DL_FAILED = 3;
    private int dlState = DL_IDLE;
    private String dlVer = "";
    private long dlDone = 0, dlTotal = -1, dlLastDraw = 0;
    private String dlError = "";
    private File dlFile = null;
    private AtomicBoolean dlCancel = null;
    private boolean installPending = false;     // waiting for "Allow from this source"

    private static final int REQ_START = 1, REQ_LOC = 2, REQ_MIC = 3;
    private static final int COLS = TermView.COLS;
    private static final int W = COLS - 4;               // usable width inside a ║ frame ║
    private static final int WF_ROWS = 7;                 // waterfall height in text rows
    private static final int SLOTS_SHOWN = 40;            // slots drawn on the decode screen

    private static final int ST_OK = 0, ST_FAIL = 1, ST_INFO = 2;

    private static boolean booted = false;
    private static boolean clockStarted = false;

    private SharedPreferences prefs;
    private HrlTheme theme;
    private boolean crt;
    private Typeface regular, bold;
    private TermView body, top, footer;
    private ScrollView scroll;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final ArrayDeque<String> stack = new ArrayDeque<>();
    private String screen = "main";

    private String message = "";
    private int messageTok = HOT;
    private long messageUntil = 0;

    private int level = -1;
    private boolean clipping;
    private long lastLevelDraw;
    private long nudgedAt = 0;
    private int ticks = 0;

    private final WaterfallBitmap waterfall = new WaterfallBitmap();
    private Locator locator;
    private TermView.Img waterfallImg;
    /** Grids we've heard each station send, so replies can show a distance too. */
    private final Map<String, String> gridOf = new HashMap<>();

    // boot animation
    private boolean booting = false;
    private int bootPhase = 0;
    private TermView.Img splashImg;
    private final List<String> biosText = new ArrayList<>();
    private final List<String> biosTag = new ArrayList<>();
    private final List<Integer> biosTagTok = new ArrayList<>();
    private int typed = 0;

    // ================================================================ lifecycle

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        theme = HrlTheme.byName(prefs.getString(KEY_THEME, HrlTheme.DEFAULT));
        crt = prefs.getBoolean(KEY_CRT, false);
        try {
            regular = getResources().getFont(R.font.dejavu_sans_mono);
            bold = getResources().getFont(R.font.dejavu_sans_mono_bold);
        } catch (Exception e) {
            regular = Typeface.MONOSPACE;
            bold = Typeface.create(Typeface.MONOSPACE, Typeface.BOLD);
        }
        Logos.load(this);
        waterfall.setTheme(theme);
        locator = new Locator(this, this::onGpsGrid);
        Alerts.init(this);
        Js8Session.get().init(this);
        setGhostnet(prefs.getBoolean(KEY_GHOSTNET, false));
        TxEngine tx = TxEngine.get();
        tx.levelPercent = prefs.getInt(KEY_TX_LEVEL, 30);
        tx.txHz = prefs.getInt(KEY_TX_HZ, 1500);
        tx.useRts = !"vox".equals(prefs.getString(KEY_PTT, "rts"));
        tx.cwWpm = prefs.getInt(KEY_WPM, 18);
        tx.myPark = prefs.getString(KEY_PARK, "");
        tx.rttyReverse = prefs.getBoolean(KEY_REV, false);
        KbSession.get().rtty.reverse = tx.rttyReverse;
        KbSession.get().setKind(prefs.getString(KEY_KB, "CW"));
        tx.init(this);

        getWindow().setBackgroundDrawable(new ColorDrawable(Color.BLACK));
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);

        top = new TermView(this, regular, bold);
        top.setVisibility(View.GONE);
        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setOverScrollMode(View.OVER_SCROLL_NEVER);
        scroll.setBackgroundColor(Color.BLACK);
        body = new TermView(this, regular, bold);
        scroll.addView(body, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        footer = new TermView(this, regular, bold);

        root.addView(top, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        buildInputBar();
        root.addView(inputBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(footer, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        setContentView(root);
        root.setOnApplyWindowInsetsListener((v, in) -> {
            if (Build.VERSION.SDK_INT >= 30) {
                android.graphics.Insets b = in.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                android.graphics.Insets ime = in.getInsets(WindowInsets.Type.ime());
                // the keyboard: lift everything above it so the typing box stays in view
                v.setPadding(b.left, b.top, b.right, Math.max(b.bottom, ime.bottom));
                if (ime.bottom > 0 && (screen.equals("kb") || screen.equals("js8"))) scroll.post(this::scrollToBottom);
                return WindowInsets.CONSUMED;
            }
            v.setPadding(in.getSystemWindowInsetLeft(), in.getSystemWindowInsetTop(),
                    in.getSystemWindowInsetRight(), in.getSystemWindowInsetBottom());
            return in.consumeSystemWindowInsets();
        });

        Receiver.get().setMode(mode());
        Receiver.get().setBand(band());
        Receiver.get().setRxSource(prefs.getString(KEY_RXSRC, "raw"));
        Clock.setNudge(prefs.getLong(KEY_NUDGE, 0));
        if (!clockStarted) {
            clockStarted = true;
            Clock.setSource(this, prefs.getString(KEY_CLOCK, Clock.PHONE));
        }
        for (Receiver.Slot s : Receiver.get().history()) learnGrids(s);

        if (!booted) {
            booted = true;
            startBoot();
        } else {
            render(true);
        }
    }

    @Override
    public void onBackPressed() {
        if (booting) {
            finishBoot();
        } else if (!stack.isEmpty()) {
            screen = stack.pop();
            render(true);
        } else {
            super.onBackPressed();
        }
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            if (!booting) {
                if (onTopScreen()) renderTop();
                else if (screen.equals("main") || screen.equals("check")) render(false);
                renderFooter();
                // re-check GPS / internet time every 30 minutes while the app is open
                if (++ticks % 1800 == 0) Clock.resync(MainActivity.this);
            }
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onResume() {
        super.onResume();
        Receiver.get().setListener(this);
        TxEngine.get().setListener(this);
        KbSession.get().setListener(this);
        Js8Session.get().setListener(this);
        Alerts.listener = this::onCalled;
        RadioHandoff.setScreen(t -> {
            showMessage(t, ALERT);
            if (!booting) render(false);
        });
        IntentFilter usbF = new IntentFilter(UsbPtt.ACTION_PERMISSION);
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(usbReceiver, usbF, Context.RECEIVER_NOT_EXPORTED);
        else registerReceiver(usbReceiver, usbF);
        if (gridAuto()) locator.start();
        if (!booting) render(false);
        handler.removeCallbacks(tick);
        handler.postDelayed(tick, 1000);
        if (prefs.getBoolean(KEY_UPD_AUTO, true)
                && System.currentTimeMillis() - prefs.getLong(KEY_UPD_LAST, 0) > UPD_EVERY) checkForUpdates(false);
        if (installPending && dlState == DL_READY) {
            // back from Android's "Install unknown apps" screen
            if (getPackageManager().canRequestPackageInstalls()) {
                installUpdate();
            } else {
                installPending = false;
                showMessage("Installing isn't allowed yet. Tap Install to try again.", ALERT);
            }
        }
        if (dlState == DL_IDLE && updateVersion().isEmpty()) clearUpdateFiles();   // tidy up after updating
    }

    @Override
    protected void onPause() {
        RadioHandoff.setScreen(null);
        Receiver.get().setListener(null);
        TxEngine.get().setListener(null);
        KbSession.get().setListener(null);
        Js8Session.get().setListener(null);
        Alerts.listener = null;
        try {
            unregisterReceiver(usbReceiver);
        } catch (Exception ignored) {
        }
        locator.stop();
        handler.removeCallbacks(tick);
        super.onPause();
    }

    // ================================================================ transmit events

    private final BroadcastReceiver usbReceiver = new BroadcastReceiver() {
        @Override
        public void onReceive(Context c, Intent i) {
            boolean ok = UsbPtt.hasPermission(MainActivity.this);
            showMessage(ok ? "USB access for PTT allowed. Tap again to transmit." : "No USB access: PTT won't work", ok ? HOT : ALERT);
            render(false);
        }
    };

    @Override
    public void onTxState(boolean keyed, String text) {
        if (booting) return;
        if (onTopScreen()) renderTop();
        else if (screen.equals("main")) render(false);
    }

    @Override
    public void onLogged(Sequencer.Qso q) {
        String pota = q.myPark.isEmpty() ? "" : String.format(Locale.US, "  %d/%d at %s", parkToday(), Pota.ACTIVATION_QSOS, q.myPark);
        showMessage("Logged " + q.call + (q.grid.isEmpty() ? "" : " " + q.grid) + "  sent " + q.rstSent
                + " rcvd " + (q.rstRcvd.isEmpty() ? "?" : q.rstRcvd) + pota, HOT);
        if (!booting && (screen.equals("log") || screen.equals("main"))) render(false);
    }

    @Override
    public void onTxNote(String text, boolean bad) {
        showMessage(text, bad ? ALERT : HOT);
        if (!booting && onTopScreen()) renderTop();
    }

    // ================================================================ receiver events

    @Override
    public void onDecodes(Receiver.Slot slot) {
        learnGrids(slot);
        if (booting) return;
        if (screen.equals("rx")) {
            boolean atBottom = isAtBottom();
            render(false);
            if (atBottom) scrollToBottom();
        } else if (screen.equals("main")) {
            render(false);
        }
    }

    @Override
    public void onSpectrumRow(float[] db) {
        waterfall.addRow(db);
        if (!booting && onTopScreen()) top.invalidate();
    }

    @Override
    public void onLevel(int percent, boolean clip) {
        level = percent;
        clipping = clip;
        long now = System.currentTimeMillis();
        if (!booting && now - lastLevelDraw > 250) {
            lastLevelDraw = now;
            if (screen.equals("main")) render(false);
            else if (onTopScreen()) renderTop();
        }
    }

    @Override
    public void onStatus(String status, boolean running) {
        if (!running) {
            level = -1;
            if (TxEngine.get().seq().active()) TxEngine.get().halt();
            ReceiverService.stop(this);
            if (!status.equals("Stopped")) showMessage(status, ALERT);
            if (status.startsWith("Couldn't reach")) RadioHandoff.offerAppSettings(this, status);
        } else if (status.startsWith("No audio")) {
            showMessage(status, ALERT);
        }
        if (!booting) render(false);
    }

    private void learnGrids(Receiver.Slot s) {
        for (FtxDecoder.Decode d : s.decodes) {
            String[] t = d.text.split(" ");
            if (t.length >= 3 && Grid.valid(t[t.length - 1]) && !t[t.length - 1].equals("RR73")) {
                // "W1AW N0CALL R FN31": the call is before the R
                String who = t[t.length - 2].equals("R") && t.length >= 4 ? t[t.length - 3] : t[t.length - 2];
                if (gridOf.size() > 5000) gridOf.clear();   // a very long session: start over rather than grow forever
                gridOf.put(who.replace("<", "").replace(">", ""), t[t.length - 1]);
            }
        }
    }

    // ================================================================ navigation and drawing

    private void go(String s) {
        stack.push(screen);
        screen = s;
        render(true);
        if (s.equals("rx") || s.equals("kb") || s.equals("js8")) scrollToBottom();
    }

    /** Screens with the fixed waterfall pane at the top. */
    private boolean onTopScreen() {
        return screen.equals("rx") || screen.equals("kb") || screen.equals("js8");
    }

    private void render(boolean toTop) {
        List<TermView.Row> rows = new ArrayList<>();
        List<TermView.Img> imgs = new ArrayList<>();
        if (screen.equals("main")) buildMain(rows, imgs);
        else if (screen.equals("rx")) buildRx(rows);
        else if (screen.equals("kb")) buildKb(rows);
        else if (screen.equals("js8")) buildJs8(rows);
        else if (screen.equals("themes")) buildThemes(rows, imgs);
        else if (screen.equals("check")) buildCheck(rows, imgs);
        else if (screen.equals("update")) buildUpdate(rows, imgs);
        else if (screen.equals("log")) buildLog(rows, imgs);
        else if (screen.equals("map")) buildMap(rows, imgs);
        else if (screen.startsWith("help:")) buildHelp(rows, imgs, screen.substring(5));
        else buildMain(rows, imgs);
        body.setTheme(theme, crt);
        body.setContent(rows, imgs);
        updateInputBar();
        if (onTopScreen()) {
            top.setVisibility(View.VISIBLE);
            renderTop();
        } else {
            top.setVisibility(View.GONE);
        }
        if (toTop) scroll.scrollTo(0, 0);
        renderFooter();
    }

    private boolean isAtBottom() {
        return scroll.getScrollY() + scroll.getHeight() >= body.getHeight() - body.lineHeight() * 3;
    }

    private void scrollToBottom() {
        scroll.post(() -> scroll.scrollTo(0, Math.max(0, body.getHeight() - scroll.getHeight())));
    }

    private void renderFooter() {
        List<TermView.Row> f = new ArrayList<>();
        if (!message.isEmpty() && System.currentTimeMillis() < messageUntil) {
            for (String line : wrap(message, COLS - 2)) f.add(center(line, messageTok, true));
        } else {
            message = "";
            f.add(new TermView.Row());
        }
        String hint;
        if (booting) hint = "TAP TO SKIP";
        else if (screen.equals("main")) hint = "TAP AN ITEM    BACK = EXIT";
        else if (screen.equals("rx")) hint = "TAP A LINE FOR DETAILS   [ BACK = MENU ]";
        else if (screen.equals("kb")) hint = "TAP A SIGNAL TO TUNE   [ BACK = MENU ]";
        else if (screen.equals("js8")) hint = "TAP A STATION OR LINE   [ BACK = MENU ]";
        else hint = "TAP AN ITEM    [ BACK = MENU ]";
        TermView.Row h = center(hint, DIM, true);
        if (!booting && !screen.equals("main")) {
            h.tap = col -> onBackPressed();
            h.pressTok = DIM;
        } else {
            h.noPress();
        }
        f.add(h);
        footer.setTheme(theme, false);
        footer.setContent(f, null);
    }

    private void showMessage(String text, int tok) {
        message = text;
        messageTok = tok;
        messageUntil = System.currentTimeMillis() + 6000;
        renderFooter();
        handler.postDelayed(this::renderFooter, 6100);
    }

    // ================================================================ settings

    private String call() {
        return prefs.getString(KEY_CALL, "");
    }

    private String grid() {
        return prefs.getString(KEY_GRID, "");
    }

    private Mode mode() {
        String m = prefs.getString(KEY_MODE, "FT8");
        for (Mode x : Mode.values()) if (x.label.equals(m)) return x;
        return Mode.FT8;
    }

    /** The JS8 speed picked (Normal, Fast, Turbo or Slow). */
    private Mode js8Speed() {
        return Js8Session.speed(prefs.getString(Js8Session.KEY_SPEED, "JS8"));
    }

    private String band() {
        return prefs.getString(KEY_BAND, "10m");
    }

    private int bandIndex() {
        return Bands.index(band());
    }

    private String dialLine() {
        if (Receiver.get().modem() != null) {
            String k = KbSession.get().kind();
            return band() + " " + Bands.kbDialText(k, bandIndex()) + " USB (" + k + ")";
        }
        if (mode().isJs8()) return band() + " " + js8Dial(bandIndex()) + " USB" + (ghostnet() ? " (GHOSTNET)" : "");
        return band() + " " + Bands.dialText(mode(), bandIndex()) + " USB";
    }

    // ================================================================ main menu

    /** 4-wide block letters in the Go Bag Command / PocketPacket banner style. */
    private static final String[][] BANNER = {
            {"P", "███ ", "█  █", "███ ", "█   ", "█   "},
            {"O", " ██ ", "█  █", "█  █", "█  █", " ██ "},
            {"C", " ███", "█   ", "█   ", "█   ", " ███"},
            {"K", "█  █", "█ █ ", "██  ", "█ █ ", "█  █"},
            {"E", "████", "█   ", "███ ", "█   ", "████"},
            {"T", "████", " ██ ", " ██ ", " ██ ", " ██ "},
            {"H", "█  █", "█  █", "████", "█  █", "█  █"},
            {"F", "████", "█   ", "███ ", "█   ", "█   "},
    };

    private static String glyph(char c, int row) {
        for (String[] g : BANNER) if (g[0].charAt(0) == c) return g[row + 1];
        return "    ";
    }

    private void banner(List<TermView.Row> rows, String word) {
        int[] toks = {LOGO0, LOGO1, LOGO2, LOGO3, LOGO4};
        for (int i = 0; i < 5; i++) {
            StringBuilder sb = new StringBuilder();
            for (int k = 0; k < word.length(); k++) {
                if (k > 0) sb.append(' ');
                sb.append(glyph(word.charAt(k), i));
            }
            String line = sb.toString();
            int pad = Math.max(0, (COLS - line.length()) / 2);
            rows.add(new TermView.Row().add(spaces(pad), SEC0).add(line, toks[i]));
        }
    }

    private void buildMain(List<TermView.Row> rows, List<TermView.Img> imgs) {
        String call = call();
        Receiver rx = Receiver.get();
        boolean run = rx.isRunning();

        rows.add(new TermView.Row());
        imgs.add(new TermView.Img(Logos.badge(theme), 1, 1, 12, 6));
        rows.add(indent(14).add(" POCKETHF ", HOT, true, true));
        rows.add(indent(14).add("HF digital modes", SUB));
        rows.add(indent(14).add(utcClock(), HOT));
        rows.add(indent(14).add(localClock(), SUB));
        rows.add(modeLine(indent(14), call.isEmpty() ? "NO CALLSIGN" : call, 30));
        rows.add(new TermView.Row());
        rows.add(new TermView.Row());
        banner(rows, "POCKET");
        rows.add(new TermView.Row());
        banner(rows, "HF");
        rows.add(center("═══ by Hamer Radio Labs ═══", SUB, true));
        rows.add(new TermView.Row());
        String upd = updateVersion();
        if (!upd.isEmpty() && !upd.equals(prefs.getString(KEY_UPD_SKIP, ""))) {
            TermView.Row ur = center("► UPDATE v" + upd + " READY · TAP ◄", ALERT, true);
            ur.tap = c -> go("update");
            ur.pressTok = SEC0;
            rows.add(ur);
            rows.add(new TermView.Row());
        }

        // STATUS
        List<TermView.Row> st = new ArrayList<>();
        st.add(label("RECEIVER").add(run ? "[RUNNING]" : "[OFF]", run ? HOT : DIM)
                .add(run ? "  " + rx.label() : "", SEC0, false));
        if (run) {
            String in = rx.input();
            boolean good = in.startsWith("DigiRig") || in.startsWith("Bluetooth (") || in.startsWith("Bluetooth radio");
            st.add(label("INPUT").add(fit(in, W - 10), good ? SEC0 : ALERT, !good));
        } else if (link().equals("btech")) {
            String addr = prefs.getString(BtRadio.KEY_ADDR, "");
            String bn = null;
            for (BtRadio.Found f : BtRadio.paired(this)) if (f.address.equals(addr) || bn == null) bn = f.name;
            st.add(label("INPUT").add(bn != null ? fit("BT radio: " + bn, W - 10) : "no Bluetooth radio paired", bn != null ? SEC0 : DIM, bn == null));
        } else if (BtAudio.selected(this)) {
            String bn = BtAudio.deviceName(this);
            st.add(label("INPUT").add(bn != null ? fit("BT: " + bn, W - 10) : "no Bluetooth radio", bn != null ? SEC0 : DIM, bn == null));
        } else {
            boolean found = Receiver.findUsbInput(this) != null;
            st.add(label("INPUT").add(found ? "DigiRig plugged in" : "no DigiRig", found ? SEC0 : DIM, !found));
        }
        audioRow(st, run, rx);
        st.add(label("RADIO").add(dialLine(), STN));
        if (offGrid()) st.add(label("NETWORK").add("OFF-GRID", HOT, true));
        if (!park().isEmpty()) {
            int pn = parkToday();
            st.add(label("POTA").add(park(), HOT, true).add(String.format(Locale.US, "  %d of %d today", pn, Pota.ACTIVATION_QSOS),
                    pn >= Pota.ACTIVATION_QSOS ? HOT : SEC0, false));
        }
        st.add(label("CLOCK").add(fit(clockText(), W - 10), Clock.synced() ? SEC0 : ALERT, !Clock.synced()));
        st.add(label("HEARD").add(rx.totalDecodes() + " decodes", SEC0, false));
        String last = rx.lastDecodeText();
        if (!last.isEmpty()) {
            st.add(label("LAST").add(fit(last, W - 10 - 7), STN)
                    .add(" " + shortAge(System.currentTimeMillis() - rx.lastDecodeAt()), SEC0, false));
        } else {
            st.add(label("LAST").add("nothing yet", DIM));
        }
        panel(rows, "STATUS", SEC0, st);

        int s0 = HrlTheme.sec(0), sR = HrlTheme.sec(1), s1 = HrlTheme.sec(0), s2 = HrlTheme.sec(1);

        // [M] MODES
        List<TermView.Row> md = new ArrayList<>();
        Mode cur = mode();
        String act = activeMode();
        md.add(item(s0, 1, "Band", SEC0, band() + " ▼", HOT, c -> showBandMenu()));
        md.add(item(s0, 2, "Mode", SEC0, act + " ▼", HOT, c -> showModeMenu()));
        String dial = modeDial(act, bandIndex());
        String tuneTxt = dial.equals("-") ? "no " + act + " spot" : dial + " USB";
        md.add(item(s0, 3, "Tune radio to", SEC0, tuneTxt, STN,
                c -> showMessage(dial.equals("-") ? "No usual " + act + " frequency on " + band() + ". Pick another band."
                        : "Set the radio to " + dial + " MHz, USB mode", dial.equals("-") ? ALERT : HOT)));
        md.add(item(s0, 4, "Receiver", SEC0, run ? "[RUNNING]" : "[OFF]", run ? HOT : DIM, c -> toggleReceiver()));
        md.add(item(s0, 5, "Open " + act + " screen", SEC0, run ? "[ON AIR]" : "[OFF]", run ? HOT : DIM,
                c -> openAnyMode(act)));
        md.add(item(s0, 6, "Map of stations heard", SEC0, "[MAP]", SUB, c -> go("map")));
        section(rows, s0, 'M', "MODES", md);

        // [R] RADIO
        List<TermView.Row> rd = new ArrayList<>();
        rd.add(item(sR, 1, "Radio control", SEC0, "manual (no CAT)", SUB,
                c -> showMessage("CAT control comes later. For now, tune the radio by hand.", DIM)));
        rd.add(item(sR, 2, "RX audio source", SEC0, rxSource(), SUB, c -> cycleRxSource()));
        boolean btLink = !link().equals("usb");
        rd.add(item(sR, 3, "Radio link", SEC0, linkLabel(), btLink ? STN : SUB, c -> showLinkMenu()));
        rd.add(item(sR, 4, "Clear decodes", SEC0, null, HOT, c -> {
            Receiver.get().clearHistory();
            Js8Session.get().chat.clear();
            showMessage("Decodes cleared", HOT);
            render(false);
        }));
        boolean keep = prefs.getBoolean(KEY_BT_KEEP, false);
        rd.add(item(sR, 5, "Keep BT when closed", SEC0, keep ? "[ON]" : "[OFF]", keep ? HOT : DIM, c -> {
            prefs.edit().putBoolean(KEY_BT_KEEP, !keep).apply();
            showMessage(!keep ? "Swiping PocketHF away leaves the Bluetooth radio connected"
                    : "Swiping PocketHF away disconnects the Bluetooth radio", HOT);
            render(false);
        }));
        section(rows, sR, 'R', "RADIO", rd);

        // [T] TRANSMIT
        int sT = HrlTheme.sec(2);
        TxEngine tx = TxEngine.get();
        List<TermView.Row> tl = new ArrayList<>();
        String seqTag = tx.keyed() ? "[ON AIR]" : tx.seq().active() ? (tx.seq().cqMode() ? "[CQ]" : "[QSO]") : "[OFF]";
        tl.add(item(sT, 1, "Transmit", SEC0, seqTag, tx.keyed() ? ALERT : tx.seq().active() ? HOT : DIM, c -> {
            if (tx.seq().active() || tx.keyed()) {
                tx.halt();
                showMessage("Transmit stopped", DIM);
                render(false);
            } else {
                openAnyMode(activeMode());
                if (activeMode().equals("FT8") || activeMode().equals("FT4")) showMessage("Tap CQ, or tap a station's message to answer it", HOT);
            }
        }));
        boolean rts = tx.useRts && !BtAudio.selected(this);
        tl.add(item(sT, 2, "PTT", SEC0, link().equals("btech") ? "over Bluetooth" : BtAudio.selected(this) ? "radio VOX (BT)"
                : rts ? "DigiRig RTS" : "radio VOX", SUB, c -> togglePtt()));
        tl.add(item(sT, 3, "TX audio level", SEC0, tx.levelPercent + "%", SUB, c -> showLevelMenu()));
        tl.add(item(sT, 4, "TX audio freq", SEC0, tx.txHz + " Hz", SUB, c -> showTxHzMenu()));
        tl.add(item(sT, 5, "Tune (test tone)", SEC0, "[" + TxEngine.TUNE_SECONDS + "s]", HOT, c -> startTune()));
        int nq = QsoLog.read(this).size();
        tl.add(item(sT, 6, "Logbook", SEC0, nq + (nq == 1 ? " QSO" : " QSOs"), SUB, c -> go("log")));
        String pk = park();
        tl.add(item(sT, 7, "POTA park", SEC0, pk.isEmpty() ? "[OFF]" : pk, pk.isEmpty() ? DIM : HOT, c -> showParkMenu()));
        section(rows, sT, 'T', "TRANSMIT", tl);

        // [C] CONFIG
        List<TermView.Row> cf = new ArrayList<>();
        cf.add(item(s1, 1, "My callsign", SEC0, call.isEmpty() ? "none" : call, call.isEmpty() ? DIM : SUB,
                c -> editCallsign()));
        String g = grid();
        String gTag = g.isEmpty() ? (gridAuto() ? "waiting GPS" : "none") : (gridAuto() ? g + " GPS" : g);
        cf.add(item(s1, 2, "My grid", SEC0, gTag, g.isEmpty() ? DIM : SUB, c -> showGridMenu()));
        cf.add(item(s1, 3, "Clock source", SEC0, Clock.source().toUpperCase(Locale.US), SUB, c -> cycleClock()));
        long nd = Clock.nudgeMs();
        cf.add(item(s1, 4, "Line up with decodes", SEC0, nd == 0 ? "[ADJUST]" : String.format(Locale.US, "%+.1fs", nd / 1000.0),
                nd == 0 ? HOT : STN, c -> nudgeFromDecodes()));
        cf.add(item(s1, 5, "Color theme", SEC0, theme.name, SUB, c -> go("themes")));
        cf.add(item(s1, 6, "CRT scan lines", SEC0, crt ? "[ON]" : "[OFF]", crt ? HOT : DIM, c -> toggleCrt()));
        boolean batOk = batteryOk();
        cf.add(item(s1, 7, "Battery", SEC0, batOk ? "[OK]" : "[FIX]", batOk ? HOT : ALERT, c -> fixBattery()));
        String uv = updateVersion();
        cf.add(item(s1, 8, "Updates", SEC0, offGrid() ? "[OFF-GRID]" : updChecking ? "[CHECKING]" : uv.isEmpty() ? "[CHECK]" : "[v" + uv + " NEW]",
                uv.isEmpty() || offGrid() ? DIM : ALERT, c -> {
                    if (blockedOffGrid("checking for updates")) return;
                    if (updateVersion().isEmpty()) checkForUpdates(true);
                    else go("update");
                }));
        boolean ua = prefs.getBoolean(KEY_UPD_AUTO, true);
        cf.add(item(s1, 9, "Auto update check", SEC0, ua ? "[DAILY]" : "[OFF]", ua ? HOT : DIM, c -> {
            prefs.edit().putBoolean(KEY_UPD_AUTO, !prefs.getBoolean(KEY_UPD_AUTO, true)).apply();
            render(false);
        }));
        boolean og = offGrid();
        cf.add(item(s1, 10, "Off-grid mode", SEC0, og ? "[ON]" : "[OFF]", og ? HOT : DIM, c -> toggleOffGrid()));
        boolean al = prefs.getBoolean(Alerts.KEY_ALERT, true);
        cf.add(item(s1, 11, "Buzz when called", SEC0, al ? "[ON]" : "[OFF]", al ? HOT : DIM, c -> {
            prefs.edit().putBoolean(Alerts.KEY_ALERT, !prefs.getBoolean(Alerts.KEY_ALERT, true)).apply();
            showMessage(prefs.getBoolean(Alerts.KEY_ALERT, true) ? "The phone buzzes when someone calls you (no sound: it would go to the radio)"
                    : "No buzz when called", HOT);
            render(false);
        }));
        section(rows, s1, 'C', "CONFIG", cf);

        // [H] HELP
        List<TermView.Row> hl = new ArrayList<>();
        for (int i = 0; i < HelpText.IDS.length; i++) {
            final String id = HelpText.IDS[i];
            hl.add(item(s2, i + 1, HelpText.MENU[i], SEC0, null, HOT, c -> go(id.equals("check") ? "check" : "help:" + id)));
        }
        section(rows, s2, 'H', "HELP", hl);
        rows.add(new TermView.Row());
    }

    private void audioRow(List<TermView.Row> st, boolean run, Receiver rx) {
        if (run && rx.silent()) {
            st.add(label("AUDIO").add("SILENT - another app has it", ALERT));
        } else if (run && level >= 0) {
            String word;
            int tok;
            if (clipping) { word = "TOO LOUD"; tok = ALERT; }
            else if (level < 17) { word = "QUIET"; tok = DIM; }
            else if (level < 34) { word = "LOW (OK)"; tok = SEC0; }
            else if (level <= 97) { word = "GOOD"; tok = HOT; }
            else { word = "HOT"; tok = ALERT; }
            st.add(label("AUDIO").add(bar(level), clipping ? ALERT : HOT)
                    .add(String.format(Locale.US, " %3d dB ", level * 60 / 100 - 60), SEC0, false).add(word, tok));
        } else {
            st.add(label("AUDIO").add("n/a", DIM));
        }
    }

    private String clockText() {
        String s = Clock.source();
        long n = Clock.nudgeMs();
        String nudge = n == 0 ? "" : String.format(Locale.US, " (%+.1fs)", n / 1000.0);
        if (s.equals(Clock.PHONE)) return "phone clock" + nudge;
        return Clock.state() + nudge;
    }

    /** "W9XYZ  ·  [ FT8 ]  v1.0" */
    private TermView.Row modeLine(TermView.Row r, String call, int width) {
        String badge = " " + mode().label + " · " + band() + " ";
        String ver = "  v" + versionName();
        String head = call + "  ·  ";
        if (head.length() + badge.length() + ver.length() > width) head = call + " · ";
        if (head.length() + badge.length() > width) head = "";
        r.add(head, SUB).add(badge, LOGO1, true, true);
        if (head.length() + badge.length() + ver.length() <= width) r.add(ver, DIM);
        return r;
    }

    // ================================================================ the FT8 / FT4 screen

    private void openMode(Mode m) {
        if (m == Mode.FT4 && !Bands.hasFt4(bandIndex())) {
            showMessage("No FT4 frequency on " + band() + ". Pick another band.", ALERT);
            return;
        }
        leaveKb();
        leaveJs8();
        setMode(m);
        prefs.edit().putString(KEY_ACTIVE, m.label).apply();
        if (screen.equals("rx") || screen.equals("kb") || screen.equals("js8")) {
            screen = "rx";               // switching from the picker: same place in the back stack
            render(false);
        } else {
            go("rx");
        }
        scrollToBottom();
        showMessage(m.label + ": tune the radio to " + Bands.dialText(m, bandIndex()) + " MHz USB", HOT);
        if (!Receiver.get().isRunning()) startWithPermission();
    }

    private void setMode(Mode m) {
        if (m == mode()) return;
        prefs.edit().putString(KEY_MODE, m.label).apply();
        Receiver.get().setMode(m);
        waterfall.clear();
        if (Receiver.get().isRunning()) {
            ReceiverService.start(this);   // refresh the notification text
        }
    }

    /** The fixed part at the top of the receive screen: controls, clock, waterfall. */
    private void renderTop() {
        if (screen.equals("kb")) {
            renderKbTop();
            return;
        }
        if (screen.equals("js8")) {
            renderJs8Top();
            return;
        }
        List<TermView.Row> rows = new ArrayList<>();
        List<TermView.Img> imgs = new ArrayList<>();
        Receiver rx = Receiver.get();
        Mode m = mode();
        boolean run = rx.isRunning();

        // mode tabs + band stepper
        String bandTxt = band() + " " + Bands.dialText(m, bandIndex()) + " ▼";
        TermView.Row tabs = new TermView.Row().add(" ", SEC0);
        addModePicker(tabs);
        final int pickEnd = tabs.length();
        tabs.add(spaces(Math.max(1, COLS - 1 - tabs.length() - bandTxt.length())), SEC0).add(bandTxt, STN);
        final int bandStart = COLS - 1 - bandTxt.length();
        tabs.tap = col -> {
            if (col >= 1 && col < pickEnd) showModeMenu();
            else if (col >= bandStart - 1) showBandMenu();
        };
        tabs.pressTok = SEC0;
        tabs.noPress();
        rows.add(tabs);

        // clock + slot progress
        float p = rx.slotProgress();
        int cells = 10, filled = run ? Math.round(p * cells) : 0;
        int secs = run ? (int) Math.floor(p * m.slotTime) : 0;
        TermView.Row clk = new TermView.Row().add(" " + utcTime(), HOT)
                .add("  SLOT ", SUB).add(rep('█', filled), run ? HOT : DIM).add(rep('░', cells - filled), DIM)
                .add(String.format(Locale.US, " %02ds", secs), SEC0, false);
        if (rx.decoding()) clk.add(" DECODING", STN);
        clk.noPress();
        rows.add(clk);

        // the waterfall picture
        waterfall.setTheme(theme);
        waterfallImg = new TermView.Img(waterfall.bitmap(), 1, rows.size(), COLS - 2, WF_ROWS);
        imgs.add(waterfallImg);
        for (int i = 0; i < WF_ROWS; i++) {
            TermView.Row wr = new TermView.Row().noPress();
            wr.tap = this::tapToSetTx;
            rows.add(wr);
        }
        // frequency scale, 0..3000 Hz across COLS-2 columns, with ▲ where we transmit
        char[] scale = spaces(COLS).toCharArray();
        for (int hz = 500; hz < 3000; hz += 500) {
            String lab = String.valueOf(hz);
            int col = 1 + Math.round(hz / 3000f * (COLS - 2)) - lab.length() / 2;
            for (int k = 0; k < lab.length() && col + k < COLS; k++) scale[col + k] = lab.charAt(k);
        }
        int txc = 1 + (int) Math.floor(TxEngine.get().txHz / 3000.0 * (COLS - 2));
        if (txc >= 0 && txc < COLS) scale[txc] = '▲';
        TermView.Row scr = new TermView.Row();
        String scs = new String(scale);
        for (int i = 0; i < scs.length(); i++) {
            char ch = scs.charAt(i);
            scr.add(String.valueOf(ch), ch == '▲' ? ALERT : DIM, ch == '▲');
        }
        rows.add(scr.noPress());

        // start / stop + audio
        TermView.Row ctl = new TermView.Row().add(" ", SEC0);
        if (run) ctl.add("[ STOP ]", ALERT);
        else ctl.add("[ START ]", HOT, true, true);
        if (run && rx.silent()) ctl.add("  AUDIO SILENT", ALERT);
        else if (run && level >= 0) {
            ctl.add("  AUDIO ", SUB).add(bar(level), clipping ? ALERT : HOT)
                    .add(clipping ? " LOUD" : level < 17 ? " QUIET" : level > 97 ? " HOT" : " OK",
                            clipping || level > 97 ? ALERT : level < 17 ? DIM : HOT);
        } else if (!run) {
            ctl.add("  tune " + Bands.dialText(m, bandIndex()) + " USB", STN);
        }
        ctl.tap = col -> toggleReceiver();
        ctl.pressTok = SEC0;
        ctl.pressFrom = 1;
        ctl.pressTo = run ? 9 : 10;
        rows.add(ctl);
        rows.add(txRow());
        TermView.Row stepRow = ftStepRow();
        if (stepRow != null) rows.add(stepRow);
        TermView.Row pr = potaRow();
        if (pr != null) rows.add(pr);
        rows.add(new TermView.Row().add(rep('─', COLS), FRAME).noPress());

        top.setTheme(theme, crt);
        top.setContent(rows, imgs);
    }

    /** The scrolling list of decodes, one block per slot. */
    private void buildRx(List<TermView.Row> rows) {
        List<Receiver.Slot> slots = Receiver.get().history();
        String me = call();
        int from = Math.max(0, slots.size() - SLOTS_SHOWN);
        if (slots.isEmpty()) {
            rows.add(new TermView.Row().noPress());
            for (String w : wrap(Receiver.get().isRunning()
                    ? "Listening. Decodes appear at the end of each " + (mode() == Mode.FT8 ? "15" : "7.5") + "-second slot."
                    : "Tap START to listen. Set the radio to " + dialLine() + ".", COLS - 2)) {
                rows.add(new TermView.Row().add(" " + w, SUB, false).noPress());
            }
        }
        for (int i = from; i < slots.size(); i++) {
            Receiver.Slot s = slots.get(i);
            if (s.txText != null) {
                String h = pad(" TX " + slotTime(s.startUtc).substring(3), 10) + String.format(Locale.US, "%4d ", s.txHz);
                String tag = s.txTag.isEmpty() ? "" : pad(s.txTag, 6);
                rows.add(new TermView.Row().add(h, ALERT, true).add(tag, HOT, true)
                        .add(fit(s.txText, COLS - h.length() - tag.length()), ALERT, true).noPress());
                continue;
            }
            String head = " " + slotTime(s.startUtc) + " · " + s.mode.label + " · " + s.band + " · "
                    + s.decodes.size() + (s.decodes.size() == 1 ? " decode " : " decodes ");
            rows.add(new TermView.Row().add("──", FRAME).add(head, SUB, false)
                    .add(rep('─', Math.max(0, COLS - 2 - head.length())), FRAME).noPress());
            List<FtxDecoder.Decode> ds = new ArrayList<>(s.decodes);
            ds.sort((a, b) -> Float.compare(a.freqHz, b.freqHz));
            for (FtxDecoder.Decode d : ds) rows.add(decodeRow(d, me, s));
        }
        rows.add(new TermView.Row().noPress());
    }

    private TermView.Row decodeRow(final FtxDecoder.Decode d, String me, final Receiver.Slot slot) {
        String head = String.format(Locale.US, "%+3d %+4.1f %4.0f ", d.snr, d.dt, d.freqHz);
        String[] tok = d.text.split(" ");
        boolean toMe = false;
        if (!me.isEmpty()) {
            for (String t : tok) if (t.replace("<", "").replace(">", "").equals(me)) toMe = true;
        }
        boolean cq = d.text.startsWith("CQ ");
        boolean pota = d.text.startsWith("CQ POTA ");
        // who sent it, and their grid if the message has one
        String[] t = d.text.replace("<", "").replace(">", "").split(" ");
        boolean hasGrid = t.length >= 3 && Grid.valid(t[t.length - 1]) && !t[t.length - 1].equals("RR73");
        String who = t.length < 2 ? "" : t[0].equals("CQ") ? (hasGrid ? t[t.length - 2] : t[t.length - 1]) : t[1];
        boolean worked = !who.isEmpty() && QsoLog.workedCalls(this).contains(who);
        boolean newGrid = hasGrid && !QsoLog.workedGrids(this).contains(t[t.length - 1].substring(0, 4).toUpperCase(Locale.US));
        // one mark: P = CQ POTA, * = a grid you haven't worked, ✓ = a station already in your log
        String mark = pota ? "P " : newGrid && !worked ? "* " : worked ? "✓ " : "  ";
        int markTok = pota ? ALERT : newGrid && !worked ? STN : DIM;
        int msgTok = toMe ? HOT : pota ? ALERT : worked ? SUB : cq ? STN : SEC0;
        TermView.Row r = new TermView.Row().add(head, d.snr >= -10 ? SEC0 : DIM, false).add(mark, markTok, true)
                .add(fit(d.text, COLS - head.length() - 2), msgTok, toMe || cq, toMe);
        r.tap = col -> decodeMenu(d, slot);
        r.pressTok = SEC0;
        return r;
    }

    private void showDetails(FtxDecoder.Decode d) {
        String[] t = d.text.split(" ");
        String who = null, theirGrid = null;
        if (t.length >= 2) {
            if (t[0].equals("CQ")) {
                who = t.length >= 3 && !Grid.valid(t[t.length - 1]) ? t[t.length - 1]
                        : t.length >= 4 ? t[t.length - 2] : t[1];
            } else {
                who = t[1];
            }
            who = who.replace("<", "").replace(">", "");
            if (Grid.valid(t[t.length - 1]) && !t[t.length - 1].equals("RR73")) theirGrid = t[t.length - 1];
            else theirGrid = gridOf.get(who);
        }
        StringBuilder sb = new StringBuilder();
        if (who != null) sb.append(who);
        if (theirGrid != null) {
            sb.append(" · ").append(theirGrid);
            int km = Grid.km(grid(), theirGrid);
            if (km >= 0) {
                sb.append(String.format(Locale.US, " · %,d km (%,d mi) · %d°", km, Math.round(km * 0.621371),
                        Grid.bearing(grid(), theirGrid)));
            } else if (grid().isEmpty()) {
                sb.append(" · set your grid (CONFIG 2) for distance");
            }
        }
        sb.append(String.format(Locale.US, " · SNR %d dB · DT %+.1f s · %.0f Hz", d.snr, d.dt, d.freqHz));
        if (d.text.length() > COLS - 14) sb.append(" · ").append(d.text);
        showMessage(sb.toString(), HOT);
    }

    // ================================================================ band and grid menus

    /** One choice in a pop-up menu. */
    private static final class Choice {
        final String label, detail;
        final boolean current;
        final Runnable action;

        Choice(String label, String detail, boolean current, Runnable action) {
            this.label = label;
            this.detail = detail;
            this.current = current;
            this.action = action;
        }
    }

    static final String KEY_ACTIVE = "activeMode";
    static final String[] ALL_MODES = {"FT8", "FT4", "JS8", "CW", "RTTY", "PSK31"};

    /** The mode last opened: FT8, FT4, JS8, CW, RTTY or PSK31. */
    private String activeMode() {
        return prefs.getString(KEY_ACTIVE, mode().isJs8() ? "JS8" : mode().label);
    }

    /** Sets the mode without opening its screen (the main menu's picker). */
    private void selectMode(String m) {
        if (m.equals("FT4") && !Bands.hasFt4(bandIndex())) {
            showMessage("No FT4 frequency on " + band() + ". Pick another band.", ALERT);
            return;
        }
        if (m.equals(activeMode())) {
            render(false);
            return;
        }
        TxEngine tx = TxEngine.get();
        if (tx.busy() || tx.seq().active()) tx.halt();
        if (m.equals("FT8") || m.equals("FT4")) {
            leaveKb();
            setMode(m.equals("FT4") ? Mode.FT4 : Mode.FT8);
        } else if (m.equals("JS8")) {
            leaveKb();
            setMode(js8Speed());
        } else {
            KbSession kb = KbSession.get();
            kb.setKind(m);
            prefs.edit().putString(KEY_KB, m).apply();
            Receiver.get().setModem(kb.modem());
            waterfall.clear();
        }
        prefs.edit().putString(KEY_ACTIVE, m).apply();
        if (Receiver.get().isRunning()) ReceiverService.start(this);   // refresh the notification
        String dial = modeDial(m, bandIndex());
        showMessage(m + " set. Tune the radio to " + (dial.equals("-") ? "a " + m + " frequency" : dial + " MHz") + " USB, then MODES 5 to open it.", HOT);
        render(false);
    }

    private void openAnyMode(String m) {
        if (m.equals("FT8")) openMode(Mode.FT8);
        else if (m.equals("FT4")) openMode(Mode.FT4);
        else if (m.equals("JS8")) openJs8();
        else openKb(m);
    }

    static final String KEY_GHOSTNET = "js8Ghostnet";

    /** On a GhostNet frequency (JS8, 80/40/20m with GhostNet picked). */
    private boolean ghostnet() {
        return prefs.getBoolean(KEY_GHOSTNET, false) && Bands.ghostnetKhz(bandIndex()) > 0;
    }

    private double js8Khz(int band) {
        double g = Bands.ghostnetKhz(band);
        return prefs.getBoolean(KEY_GHOSTNET, false) && g > 0 ? g : Bands.dialKhz(Mode.JS8, band);
    }

    private String js8Dial(int band) {
        return String.format(Locale.US, "%.3f", js8Khz(band) / 1000.0);
    }

    private void setGhostnet(boolean on) {
        prefs.edit().putBoolean(KEY_GHOSTNET, on).apply();
        Js8Session.get().chat.setGroups(on ? java.util.Collections.singleton("@GHOSTNET") : java.util.Collections.emptySet());
    }

    private String modeDial(String m, int band) {
        if (m.equals("FT8")) return Bands.dialText(Mode.FT8, band);
        if (m.equals("FT4")) return Bands.hasFt4(band) ? Bands.dialText(Mode.FT4, band) : "-";
        if (m.equals("JS8")) return js8Dial(band);
        return Bands.kbDialText(m, band);
    }

    private void showModeMenu() {
        String[][] what = {{"FT8", "15 s slots"}, {"FT4", "7.5 s slots"}, {"JS8", "weak-sig chat"},
                {"CW", "Morse code"}, {"RTTY", "45 baud"}, {"PSK31", "keyboard chat"}};
        String act = activeMode();
        List<Choice> ch = new ArrayList<>();
        for (String[] w : what) {
            final String m = w[0];
            ch.add(new Choice(pad(m, 7) + pad(w[1], 15) + modeDial(m, bandIndex()), null, m.equals(act),
                    () -> {
                        if (onTopScreen()) openAnyMode(m);   // already on the waterfall: switch in place
                        else selectMode(m);                  // main menu: just set it
                    }));
        }
        choiceDialog("MODE", band() + " dial frequencies in MHz, USB.", pad("MODE", 7) + pad("WHAT", 15) + band(), ch);
    }

    /** "[ FT8 ▼ ]" at the top left of the receive screens; returns the columns it covers via tap. */
    private void addModePicker(TermView.Row r) {
        r.add("[ " + activeMode() + " ▼ ]", HOT, true, true);
    }

    private void showBandMenu() {
        String am = activeMode();
        if (am.equals("JS8")) {
            showJs8BandMenu();
            return;
        }
        if (!am.equals("FT8") && !am.equals("FT4")) {
            showKbBandMenu();
            return;
        }
        List<Choice> ch = new ArrayList<>();
        for (int i = 0; i < Bands.NAMES.length; i++) {
            final String b = Bands.NAMES[i];
            String ft4 = Bands.hasFt4(i) ? Bands.dialText(Mode.FT4, i) : "-";
            ch.add(new Choice(pad(b, 5) + pad(Bands.dialText(Mode.FT8, i), 10) + ft4, null,
                    b.equals(band()), () -> setBand(b)));
        }
        choiceDialog("BAND", "Frequencies in MHz. Set the radio to USB.",
                pad("BAND", 5) + pad("FT8", 10) + "FT4", ch);
    }

    private void setBand(String b) {
        prefs.edit().putString(KEY_BAND, b).apply();
        Receiver.get().setBand(b);
        if (mode() == Mode.FT4 && !Bands.hasFt4(Bands.index(b))) {
            setMode(Mode.FT8);
            showMessage(b + " has no FT4 spot: switched to FT8 " + Bands.dialText(Mode.FT8, Bands.index(b)), ALERT);
        } else {
            showMessage("Tune the radio to " + dialLine(), HOT);
        }
        render(false);
    }

    private boolean gridAuto() {
        return prefs.getBoolean(KEY_GRID_AUTO, true);
    }

    /** A fresh grid from the phone's location (only used while "from GPS" is on). */
    private void onGpsGrid(String g6) {
        if (!gridAuto() || g6.equals(grid())) return;
        prefs.edit().putString(KEY_GRID, g6).apply();
        if (!booting && (screen.equals("main") || screen.equals("check"))) render(false);
    }

    private void showGridMenu() {
        List<Choice> ch = new ArrayList<>();
        ch.add(new Choice("From GPS (automatic)", "Updates as you move. Needs location on.", gridAuto(), () -> {
            prefs.edit().putBoolean(KEY_GRID_AUTO, true).apply();
            if (!Clock.locationPermitted(this)) {
                requestLocation();
            } else if (!locator.locationOn()) {
                showMessage("Location is off in Android settings: turn it on for GPS grid", ALERT);
            } else {
                locator.start();
                showMessage(grid().isEmpty() ? "Waiting for a location fix..." : "Grid from GPS: " + grid(), HOT);
            }
            render(false);
        }));
        ch.add(new Choice("Type it in", "Stays the same until you change it.", !gridAuto(), () -> {
            prefs.edit().putBoolean(KEY_GRID_AUTO, false).apply();
            locator.stop();
            editGrid();
            render(false);
        }));
        choiceDialog("MY GRID", "Used for distance and bearing to stations" + (grid().isEmpty() ? "" : " · now " + grid()), null, ch);
    }

    /** HRL-style pop-up list: tap a choice to pick it, or CANCEL. */
    private void choiceDialog(String title, String subtitle, String columns, List<Choice> choices) {
        final Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        TermView tv = new TermView(this, regular, bold);
        List<TermView.Row> rows = new ArrayList<>();
        rows.add(new TermView.Row().add("╭─ " + title + " " + rep('─', Math.max(0, COLS - title.length() - 5)) + "╮", SEC0).noPress());
        if (subtitle != null && !subtitle.isEmpty()) {
            for (String w : wrap(subtitle, COLS - 4)) {
                rows.add(new TermView.Row().add("│ ", SEC0).add(pad(w, COLS - 4), SUB, false).add(" │", SEC0).noPress());
            }
            rows.add(new TermView.Row().add("├" + rep('─', COLS - 2) + "┤", SEC0).noPress());
        }
        if (columns != null) {
            // column headings, lined up with the choice labels (which start after "│ ► ")
            rows.add(new TermView.Row().add("│   ", SEC0).add(pad(columns, COLS - 6), HOT, true).add(" │", SEC0).noPress());
        }
        for (final Choice c : choices) {
            TermView.Row r = new TermView.Row().add("│ ", SEC0).add(c.current ? "► " : "  ", HOT)
                    .add(pad(fit(c.label, COLS - 6), COLS - 6), c.current ? HOT : SEC0, c.current)
                    .add(" │", SEC0);
            TermView.Tap pick = col -> {
                d.dismiss();
                c.action.run();
            };
            r.tap = pick;
            r.pressFrom = 1;
            r.pressTo = COLS - 1;
            r.pressTok = SEC0;
            rows.add(r);
            if (c.detail != null) {
                for (String w : wrap(c.detail, COLS - 8)) {
                    TermView.Row dr = new TermView.Row().add("│     ", SEC0).add(pad(w, COLS - 8), DIM, false).add(" │", SEC0);
                    dr.tap = pick;
                    dr.noPress();
                    rows.add(dr);
                }
            }
        }
        rows.add(new TermView.Row().add("├" + rep('─', COLS - 2) + "┤", SEC0).noPress());
        TermView.Row cancel = new TermView.Row().add("│ ", SEC0).add(pad("  [ CANCEL ]", COLS - 4), DIM).add(" │", SEC0);
        cancel.tap = col -> d.dismiss();
        cancel.pressFrom = 1;
        cancel.pressTo = COLS - 1;
        cancel.pressTok = SEC0;
        rows.add(cancel);
        rows.add(new TermView.Row().add("╰" + rep('─', COLS - 2) + "╯", SEC0).noPress());
        tv.setTheme(theme, false);
        tv.setContent(rows, null);

        ScrollView sv = new ScrollView(this);
        sv.setBackgroundColor(Color.BLACK);
        sv.addView(tv, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        int p = dp(6);
        sv.setPadding(p, p, p, p);
        d.setContentView(sv);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.BLACK));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        d.show();
    }

    // ================================================================ tool pages

    private void pageHeader(List<TermView.Row> rows, List<TermView.Img> imgs, String title, String desc) {
        String call = call();
        rows.add(new TermView.Row());
        imgs.add(new TermView.Img(Logos.badge(theme), 1, 1, 8, 4));
        rows.add(indent(10).add(" " + title + " ", HOT, true, true));
        rows.add(indent(10).add(fit(desc, COLS - 10), SUB));
        rows.add(indent(10).add(utcClock(), HOT));
        rows.add(modeLine(indent(10), call.isEmpty() ? "POCKETHF" : call, COLS - 10));
        rows.add(new TermView.Row());
    }

    private void frame(List<TermView.Row> rows, List<TermView.Row> content) {
        rows.add(new TermView.Row().add("╔═╡", FRAME).add(" HRL ", HOT, true, true).add("╞", FRAME)
                .add("▰", LOGO3).add("▰", LOGO2).add("▰", LOGO1).add(rep('═', COLS - 13) + "╗", FRAME));
        for (TermView.Row c : content) {
            TermView.Row r = new TermView.Row().add("║ ", FRAME);
            r.spans.addAll(c.spans);
            r.add(spaces(Math.max(0, COLS - 3 - c.length())), FRAME).add("║", FRAME);
            r.tap = c.tap;
            r.pressTok = c.pressTok;
            if (c.pressTo == 0) r.noPress();
            else {
                r.pressFrom = 1;
                r.pressTo = COLS - 1;
            }
            rows.add(r);
        }
        rows.add(new TermView.Row().add("╚" + rep('═', COLS - 2) + "╝", FRAME));
        rows.add(new TermView.Row());
    }

    private TermView.Row button(String label, int tok, Runnable action) {
        TermView.Row r = new TermView.Row().add(" ► ", HOT).add("[ " + fit(label, W - 8) + " ]", tok);
        r.tap = c -> action.run();
        r.pressTok = SEC0;
        return r;
    }

    private void buildThemes(List<TermView.Row> rows, List<TermView.Img> imgs) {
        pageHeader(rows, imgs, "COLOR THEME", "Pick a look. Default: dark orange");
        List<TermView.Row> c = new ArrayList<>();
        c.add(new TermView.Row());
        for (final HrlTheme t : HrlTheme.ALL) {
            boolean cur = t.name.equals(theme.name);
            TermView.Row r = new TermView.Row().add(cur ? "[x] " : "[ ] ", cur ? HOT : SEC0)
                    .addRgb("█", t.color(LOGO0)).addRgb("█", t.color(LOGO2)).addRgb("█", t.color(LOGO4))
                    .add(" " + t.name.toUpperCase(Locale.US), cur ? HOT : SEC0, cur);
            r.tap = col -> setTheme(t);
            r.pressTok = SEC0;
            c.add(r);
            TermView.Row n = new TermView.Row().add("        " + t.note, SUB, false);
            n.tap = col -> setTheme(t);
            n.pressTok = SEC0;
            c.add(n);
        }
        c.add(new TermView.Row());
        frame(rows, c);
    }

    private void setTheme(HrlTheme t) {
        theme = t;
        prefs.edit().putString(KEY_THEME, t.name).apply();
        waterfall.setTheme(t);
        render(false);
        showMessage("Theme: " + t.name, HOT);
    }

    // ---------------------------------------------------------------- help

    private void buildHelp(List<TermView.Row> rows, List<TermView.Img> imgs, String id) {
        pageHeader(rows, imgs, HelpText.title(id), HelpText.desc(id));
        frame(rows, helpRows(HelpText.page(id)));
    }

    private List<TermView.Row> helpRows(String[] lines) {
        List<TermView.Row> out = new ArrayList<>();
        out.add(new TermView.Row());
        for (String l : lines) {
            if (l.isEmpty()) {
                out.add(new TermView.Row());
            } else if (l.startsWith("# ")) {
                String t = " " + l.substring(2) + " ";
                out.add(new TermView.Row().add(spaces(Math.max(0, (W - t.length()) / 2)), SEC0).add(t, HOT, true, true));
                out.add(new TermView.Row());
            } else if (l.startsWith("@")) {
                int bar = l.indexOf('|');
                final String act = l.substring(1, bar);
                out.add(button(l.substring(bar + 1), HOT, () -> action(act)));
            } else if (l.startsWith("- ")) {
                addWrapped(out, l.substring(2), "· ", HOT, SEC0, false);
            } else if (l.startsWith("> ")) {
                addWrapped(out, l.substring(2), "► ", HOT, HOT, true);
            } else if (l.startsWith("! ")) {
                addWrapped(out, l.substring(2), "! ", ALERT, ALERT, true);
            } else if (l.length() > 2 && Character.isDigit(l.charAt(0)) && l.indexOf(". ") > 0 && l.indexOf(". ") <= 2) {
                int dot = l.indexOf(". ");
                addWrapped(out, l.substring(dot + 2), l.substring(0, dot + 1) + " ", HOT, SEC0, false);
            } else {
                for (String w : wrap(l, W)) out.add(new TermView.Row().add(w, SEC0, false));
            }
        }
        out.add(new TermView.Row());
        for (TermView.Row r : out) if (r.tap == null) r.noPress();
        return out;
    }

    private void addWrapped(List<TermView.Row> out, String text, String prefix, int prefixTok, int textTok, boolean bold) {
        List<String> lines = wrap(text, W - prefix.length());
        for (int i = 0; i < lines.size(); i++) {
            TermView.Row r = new TermView.Row();
            if (i == 0) r.add(prefix, prefixTok, true);
            else r.add(spaces(prefix.length()), prefixTok);
            r.add(lines.get(i), textTok, bold);
            out.add(r);
        }
    }

    private void action(String a) {
        switch (a) {
            case "check": go("check"); break;
            case "battery": fixBattery(); break;
            case "notif": openNotificationSettings(); break;
            case "mic": requestPermissions(new String[]{Manifest.permission.RECORD_AUDIO}, REQ_MIC); break;
            case "loc": requestLocation(); break;
            case "github": openUrl(GITHUB); break;
            case "start": toggleReceiver(); break;
            case "log": go("log"); break;
            default:
                if (a.startsWith("help:")) go(a);
                break;
        }
    }

    // ---------------------------------------------------------------- system check

    private static final class Check {
        final String label, value, fix;
        final int status;

        Check(String label, String value, int status, String fix) {
            this.label = label;
            this.value = value;
            this.status = status;
            this.fix = fix;
        }
    }

    private List<Check> runChecks() {
        List<Check> out = new ArrayList<>();
        boolean usb = Receiver.findUsbInput(this) != null;
        out.add(new Check("DigiRig", usb ? "USB audio found" : "not plugged in", usb ? ST_OK : ST_FAIL, null));
        boolean mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        out.add(new Check("Audio permission", mic ? "allowed" : "ask on start", mic ? ST_OK : ST_INFO, mic ? null : "mic"));
        boolean notif = notificationsOn();
        out.add(new Check("Notifications", notif ? "allowed" : "off", notif ? ST_OK : ST_INFO, notif ? null : "notif"));
        boolean bat = batteryOk();
        out.add(new Check("Battery", bat ? "unrestricted" : "restricted", bat ? ST_OK : ST_FAIL, bat ? null : "battery"));
        Receiver rx = Receiver.get();
        if (rx.isRunning()) {
            boolean dr = rx.input().startsWith("DigiRig");
            out.add(new Check("Listening on", dr ? "DigiRig" : "phone mic", dr ? ST_OK : ST_FAIL, null));
            out.add(new Check("Sample rate", rx.sampleRate() + " Hz", ST_INFO, null));
            out.add(new Check("RX audio", rx.silent() ? "silenced (app?)" : rxSource() + " input",
                    rx.silent() ? ST_FAIL : ST_OK, null));
        } else {
            out.add(new Check("Receiver", "stopped", ST_INFO, null));
        }
        String src = Clock.source();
        boolean locOk = !src.equals(Clock.GPS) || Clock.locationPermitted(this);
        out.add(new Check("Clock", Clock.shortState(), Clock.synced() && locOk ? ST_OK : locOk && Clock.waiting() ? ST_INFO : ST_FAIL,
                locOk ? null : "loc"));
        float dt = rx.averageDt(nudgedAt);
        if (!Float.isNaN(dt)) {
            boolean ok = Math.abs(dt) < 0.5f;
            out.add(new Check("Average DT", String.format(Locale.US, "%+.2f s", dt), ok ? ST_OK : ST_FAIL, null));
        }
        out.add(new Check("Callsign", call().isEmpty() ? "none" : call(), call().isEmpty() ? ST_INFO : ST_OK, null));
        boolean locPerm = Clock.locationPermitted(this);
        if (gridAuto()) {
            out.add(new Check("Grid (GPS)", grid().isEmpty() ? (locPerm ? "waiting for fix" : "needs location") : grid(),
                    grid().isEmpty() ? (locPerm ? ST_INFO : ST_FAIL) : ST_OK, locPerm ? null : "loc"));
        } else {
            out.add(new Check("Grid (typed)", grid().isEmpty() ? "none" : grid(), grid().isEmpty() ? ST_INFO : ST_OK, null));
        }
        out.add(new Check("Radio", Bands.dialText(mode(), bandIndex()) + " USB", ST_INFO, null));
        out.add(new Check("Decoder", "FT8 + FT4 built in", ST_OK, null));
        return out;
    }

    private void buildCheck(List<TermView.Row> rows, List<TermView.Img> imgs) {
        pageHeader(rows, imgs, "SYSTEM CHECK", "Is everything ready to decode?");
        List<TermView.Row> c = new ArrayList<>();
        c.add(new TermView.Row().noPress());
        for (Check k : runChecks()) {
            TermView.Row r = new TermView.Row().add(dots(k.label, 17) + " ", SEC0)
                    .add(pad(fit(k.value, 16), 16), k.status == ST_FAIL ? ALERT : SUB, false)
                    .add(" " + tagText(k.status), tagTok(k.status));
            if (k.fix != null) {
                final String fix = k.fix;
                r.tap = col -> action(fix);
                r.pressTok = SEC0;
            } else {
                r.noPress();
            }
            c.add(r);
        }
        c.add(new TermView.Row().noPress());
        c.add(button(Receiver.get().isRunning() ? "STOP RECEIVER" : "START RECEIVER", HOT, this::toggleReceiver));
        c.add(new TermView.Row().noPress());
        frame(rows, c);
    }

    private static String tagText(int st) {
        return st == ST_OK ? "[ OK ]" : st == ST_FAIL ? "[FAIL]" : "[ -- ]";
    }

    private static int tagTok(int st) {
        return st == ST_OK ? HOT : st == ST_FAIL ? ALERT : DIM;
    }

    private static String dots(String label, int width) {
        StringBuilder sb = new StringBuilder(fit(label, width - 1)).append(' ');
        while (sb.length() < width) sb.append('.');
        return sb.toString();
    }

    // ================================================================ boot

    private void startBoot() {
        booting = true;
        bootPhase = 0;
        List<TermView.Row> rows = new ArrayList<>();
        for (int i = 0; i < 24; i++) rows.add(skipRow());
        List<TermView.Img> imgs = new ArrayList<>();
        splashImg = new TermView.Img(Logos.logo(theme), 1, 5, COLS - 2, 13);
        splashImg.reveal = 0f;
        imgs.add(splashImg);
        body.setTheme(theme, crt);
        body.setContent(rows, imgs);
        renderFooter();
        biosText.clear();
        biosTag.clear();
        biosTagTok.clear();
        addBios("  POCKETHF  BIOS v" + versionName() + "  (c) Bub's Garage", null, 0);
        addBios("", null, 0);
        for (Check k : runChecks()) {
            addBios("  " + dots(k.label, 17) + " " + pad(fit(k.value, 16), 16), tagText(k.status), tagTok(k.status));
        }
        addBios("", null, 0);
        addBios("  Loading PocketHF...", null, 0);
        typed = 0;
        handler.postDelayed(bootTick, 70);
    }

    private void addBios(String text, String tag, int tok) {
        biosText.add(text);
        biosTag.add(tag);
        biosTagTok.add(tok);
    }

    private TermView.Row skipRow() {
        TermView.Row r = new TermView.Row();
        r.tap = col -> finishBoot();
        r.noPress();
        return r;
    }

    private final Runnable bootTick = new Runnable() {
        @Override
        public void run() {
            if (!booting) return;
            switch (bootPhase) {
                case 0:
                    splashImg.reveal = Math.min(1f, splashImg.reveal + 1f / 13f);
                    body.invalidate();
                    if (splashImg.reveal < 1f) handler.postDelayed(this, 70);
                    else {
                        bootPhase = 1;
                        handler.postDelayed(this, 1000);
                    }
                    break;
                case 1:
                    typed += 8;
                    int total = 0;
                    for (String t : biosText) total += t.length();
                    drawBios();
                    if (typed < total + 8) handler.postDelayed(this, 25);
                    else {
                        bootPhase = 2;
                        handler.postDelayed(this, 900);
                    }
                    break;
                default:
                    finishBoot();
                    break;
            }
        }
    };

    private void drawBios() {
        List<TermView.Row> rows = new ArrayList<>();
        rows.add(skipRow());
        int left = typed;
        for (int i = 0; i < biosText.size(); i++) {
            String t = biosText.get(i);
            TermView.Row r = skipRow();
            if (left <= 0) {
                rows.add(r);
                continue;
            }
            int n = Math.min(t.length(), left);
            r.add(t.substring(0, n), SEC0);
            left -= t.length();
            if (left >= 0 && biosTag.get(i) != null) r.add(biosTag.get(i), biosTagTok.get(i));
            rows.add(r);
        }
        while (rows.size() < 24) rows.add(skipRow());
        body.setContent(rows, null);
    }

    private void finishBoot() {
        if (!booting) return;
        booting = false;
        handler.removeCallbacks(bootTick);
        screen = "main";
        stack.clear();
        render(true);
    }

    // ================================================================ actions

    private void toggleReceiver() {
        if (Receiver.get().isRunning()) {
            TxEngine.get().halt();
            ReceiverService.stop(this);
            showMessage("Receiver stopped", DIM);
            handler.postDelayed(() -> render(false), 300);
        } else {
            startWithPermission();
        }
    }

    private void startWithPermission() {
        List<String> need = new ArrayList<>();
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.RECORD_AUDIO);
        }
        if (Build.VERSION.SDK_INT >= 33
                && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            need.add(Manifest.permission.POST_NOTIFICATIONS);
        }
        if (need.isEmpty()) beginReceiver();
        else requestPermissions(need.toArray(new String[0]), REQ_START);
    }

    /** The radio link: "usb" (DigiRig / USB audio), "btech" (UV-Pro family over Bluetooth) or "bt" (Bluetooth headset audio). */
    private String link() {
        return prefs.getString(BtAudio.KEY_LINK, "usb");
    }

    private String linkLabel() {
        switch (link()) {
            case "btech": return "BT radio";
            case "bt": return "BT headset (test)";
            default: return "DigiRig / USB";
        }
    }

    /** RADIO 3: how the phone gets the radio's audio. */
    private void showLinkMenu() {
        if (Build.VERSION.SDK_INT >= 31
                && checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
            pendingBt = true;
            requestPermissions(new String[]{Manifest.permission.BLUETOOTH_CONNECT}, REQ_BT);
            return;
        }
        String cur = link(), curAddr = prefs.getString(BtRadio.KEY_ADDR, "");
        List<Choice> ch = new ArrayList<>();
        ch.add(new Choice("DigiRig / USB audio", "USB sound card; DigiRig PTT or the radio's VOX", cur.equals("usb"), () -> setLink("usb", null)));
        for (BtRadio.Found f : BtRadio.paired(this)) {
            final BtRadio.Found r = f;
            ch.add(new Choice("Bluetooth: " + f.name, "BTech UV-Pro family: audio and keying over Bluetooth, no cable",
                    cur.equals("btech") && r.address.equals(curAddr), () -> setLink("btech", r.address)));
        }
        ch.add(new Choice("Bluetooth headset audio (test)", "Other radios that act as a Bluetooth headset; VOX keys them",
                cur.equals("bt"), () -> setLink("bt", null)));
        choiceDialog("RADIO LINK", "BTech UV-Pro, UV-50Pro, GMRS-Pro, Radioddity GA-5WB and Vero VR-N76 show up here once "
                + "paired in Android's Bluetooth settings.", null, ch);
    }

    private void setLink(String link, String addr) {
        String was = link();
        SharedPreferences.Editor e = prefs.edit().putString(BtAudio.KEY_LINK, link);
        if (addr != null) e.putString(BtRadio.KEY_ADDR, addr);
        e.apply();
        if ((!was.equals(link) || addr != null) && Receiver.get().isRunning()) {    // reopen audio on the new link
            Receiver.get().stop();
            handler.postDelayed(this::startWithPermission, 800);
        }
        switch (link) {
            case "btech":
                showMessage("Bluetooth radio picked. Set its squelch to 0 so FT8 audio flows. Sending keys it, no VOX needed.", HOT);
                break;
            case "bt": {
                String bn = BtAudio.deviceName(this);
                showMessage(bn == null ? "Pair the radio in Android's Bluetooth settings (as audio), then START."
                        : "Bluetooth headset: " + bn + ". Turn the radio's VOX on: it keys on PocketHF's audio.", bn == null ? ALERT : HOT);
                break;
            }
            default:
                showMessage("Radio link: DigiRig / USB audio", HOT);
        }
        render(false);
    }

    private boolean pendingBt;
    private static final int REQ_BT = 47;

    private boolean claiming;          // waiting for another HRL app to let go of the radio

    private void beginReceiver() {
        if (!link().equals("btech") || Receiver.get().isRunning()) {
            beginReceiverNow();
            return;
        }
        if (claiming) return;
        claiming = true;
        showMessage("Getting the radio...", HOT);
        String addr = prefs.getString(BtRadio.KEY_ADDR, ""), name = "";
        for (BtRadio.Found f : BtRadio.paired(this)) {
            if (addr.isEmpty()) addr = f.address;
            if (f.address.equals(addr)) name = f.name;
        }
        RadioHandoff.claim(this, addr, name, () -> {
            claiming = false;
            if (!isFinishing() && !isDestroyed()) beginReceiverNow();
        }, why -> {
            claiming = false;
            showMessage(why == null ? "Not connected" : why, why == null ? DIM : ALERT);
            render(false);
        });
    }

    private void beginReceiverNow() {
        try {
            ReceiverService.start(this);
        } catch (IllegalStateException e) {       // the app went to the background while we waited for the radio
            showMessage("Open PocketHF and start the receiver again", ALERT);
            return;
        }
        if (link().equals("btech")) {
            showMessage("Connecting to the radio over Bluetooth... Radio: " + dialLine(), HOT);
            handler.postDelayed(() -> render(false), 1500);
            return;
        }
        if (BtAudio.selected(this)) {
            String bn = BtAudio.deviceName(this);
            showMessage(bn != null ? "Listening over Bluetooth (" + bn + "). Radio: " + dialLine()
                    : "No Bluetooth radio connected. Pair it in Android's Bluetooth settings.", bn != null ? HOT : ALERT);
            handler.postDelayed(() -> render(false), 400);
            return;
        }
        boolean usb = Receiver.findUsbInput(this) != null;
        showMessage(usb ? "Listening. Radio: " + dialLine() : "No DigiRig found: listening on the phone mic", usb ? HOT : ALERT);
        handler.postDelayed(() -> render(false), 400);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        boolean mic = checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED;
        if (requestCode == REQ_START) {
            if (mic) beginReceiver();
            else showMessage("PocketHF needs audio permission to hear the radio through the DigiRig", ALERT);
        }
        if (requestCode == REQ_BT && pendingBt) {
            pendingBt = false;
            if (Build.VERSION.SDK_INT < 31 || checkSelfPermission(Manifest.permission.BLUETOOTH_CONNECT) == PackageManager.PERMISSION_GRANTED) {
                showLinkMenu();
            } else {
                showMessage("PocketHF needs Nearby devices (Bluetooth) permission to use a Bluetooth radio", ALERT);
            }
        }
        if (requestCode == REQ_LOC) {
            if (Clock.locationPermitted(this)) {
                if (Clock.GPS.equals(prefs.getString(KEY_CLOCK, Clock.PHONE))) Clock.setSource(this, Clock.GPS);
                if (gridAuto()) locator.start();
                showMessage("Location allowed", HOT);
            } else {
                showMessage("No location permission: GPS time and GPS grid can't work", ALERT);
            }
        }
        render(false);
    }

    private void requestLocation() {
        requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION}, REQ_LOC);
    }

    /** CONFIG 3: where PocketHF gets UTC from. Picking WWV again listens again. */
    private void cycleClock() {
        String cur = Clock.source();
        List<Choice> ch = new ArrayList<>();
        ch.add(new Choice("Phone clock", "as it is", cur.equals(Clock.PHONE), () -> setClock(Clock.PHONE)));
        ch.add(new Choice("GPS time", "needs a view of the sky", cur.equals(Clock.GPS), () -> setClock(Clock.GPS)));
        ch.add(new Choice("WWV / WWVH by radio", "tune 2.5-20 MHz WWV, about 2 minutes", cur.equals(Clock.WWV), () -> setClock(Clock.WWV)));
        if (!offGrid()) ch.add(new Choice("Internet time", "needs Wi-Fi or data", cur.equals(Clock.NTP), () -> setClock(Clock.NTP)));
        choiceDialog("CLOCK SOURCE", "FT8 and JS8 need the clock within about a second.", null, ch);
    }

    private void setClock(String next) {
        prefs.edit().putString(KEY_CLOCK, next).apply();
        if (next.equals(Clock.GPS) && !Clock.locationPermitted(this)) {
            requestLocation();
            return;
        }
        Clock.setSource(this, next);
        String what;
        switch (next) {
            case Clock.GPS: what = "GPS time (needs a view of the sky)"; break;
            case Clock.NTP: what = "internet time (needs Wi-Fi or data)"; break;
            case Clock.WWV: what = Receiver.get().isRunning()
                    ? "listening for WWV. Tune the radio to WWV (5, 10 or 15 MHz, USB/AM) for about 2 minutes"
                    : "WWV. Press START with the radio on WWV (5, 10 or 15 MHz)"; break;
            default: what = "the phone's own clock";
        }
        showMessage("Clock: " + what, HOT);
        render(false);
        handler.postDelayed(() -> render(false), 3500);
    }

    private void nudgeFromDecodes() {
        float dt = Receiver.get().averageDt(nudgedAt);
        if (Float.isNaN(dt)) {
            if (Clock.nudgeMs() != 0) {
                Clock.setNudge(0);
                prefs.edit().putLong(KEY_NUDGE, 0).apply();
                showMessage("Clock adjustment reset to 0", HOT);
            } else {
                showMessage("Need a few decodes first. Run FT8 for a minute, then tap again.", ALERT);
            }
            render(false);
            return;
        }
        long n = Clock.nudgeMs() - Math.round(dt * 1000);
        Clock.setNudge(n);
        nudgedAt = Clock.utcNow();
        prefs.edit().putLong(KEY_NUDGE, n).apply();
        showMessage(String.format(Locale.US, "Average DT was %+.2f s. Clock adjusted %+.1f s in total.", dt, n / 1000.0), HOT);
        render(false);
    }

    private String rxSource() {
        return prefs.getString(KEY_RXSRC, "raw");
    }

    private void cycleRxSource() {
        String cur = rxSource();
        String next = cur.equals("raw") ? "voice" : cur.equals("voice") ? "mic" : "raw";
        prefs.edit().putString(KEY_RXSRC, next).apply();
        Receiver.get().setRxSource(next);
        if (Receiver.get().isRunning()) {
            ReceiverService.stop(this);
            handler.postDelayed(() -> ReceiverService.start(this), 600);
        }
        showMessage("RX audio source: " + next + (next.equals("raw") ? " (best, no processing)" : ""), HOT);
        render(false);
    }

    private void toggleCrt() {
        crt = !crt;
        prefs.edit().putBoolean(KEY_CRT, crt).apply();
        render(false);
    }

    private void editCallsign() {
        textDialog("MY CALLSIGN", "Your callsign, for example N0CALL. Messages with it are highlighted.", call(), true, 10,
                v -> {
                    if (!v.isEmpty() && !v.matches("[A-Z0-9/]{3,10}")) {
                        showMessage("That doesn't look like a callsign", ALERT);
                        return false;
                    }
                    prefs.edit().putString(KEY_CALL, v).apply();
                    render(false);
                    return true;
                });
    }

    private void editGrid() {
        String cur = grid();
        String info = "Your Maidenhead grid square, 4 or 6 characters (FN31 or FN31pr). Used for distances.";
        textDialog("MY GRID", info, cur, false, 6, v -> {
            String g = v.trim();
            if (!g.isEmpty() && !Grid.valid(g)) {
                showMessage("A grid looks like FN31 or FN31pr", ALERT);
                return false;
            }
            if (g.length() == 6) g = g.substring(0, 4).toUpperCase(Locale.US) + g.substring(4).toLowerCase(Locale.US);
            else g = g.toUpperCase(Locale.US);
            prefs.edit().putString(KEY_GRID, g).apply();
            render(false);
            return true;
        });
    }

    interface TextResult {
        boolean onSave(String value);
    }

    /** HRL-style one-line text dialog. */
    private void textDialog(String title, String info, String initial, boolean allCaps, int maxLen, TextResult result) {
        final Dialog d = new Dialog(this);
        d.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        box.setBackgroundColor(Color.BLACK);
        int p = dp(8);
        box.setPadding(p, p, p, p);

        TermView topBox = new TermView(this, regular, bold);
        List<TermView.Row> tr = new ArrayList<>();
        tr.add(new TermView.Row().add("╭─ " + title + " " + rep('─', Math.max(0, COLS - title.length() - 5)) + "╮", SEC0));
        for (String w : wrap(info, COLS - 4)) {
            tr.add(new TermView.Row().add("│ ", SEC0).add(pad(w, COLS - 4), SEC0, false).add(" │", SEC0));
        }
        tr.add(new TermView.Row().add("╰" + rep('─', COLS - 2) + "╯", SEC0));
        topBox.setTheme(theme, false);
        topBox.setContent(tr, null);
        box.addView(topBox, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        final EditText edit = new EditText(this);
        edit.setTypeface(bold);
        edit.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        edit.setTextColor(theme.color(HOT));
        edit.setHintTextColor(theme.color(DIM));
        int type = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        if (allCaps) type |= InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS;
        edit.setInputType(type);
        if (allCaps) edit.setFilters(new InputFilter[]{new InputFilter.AllCaps(), new InputFilter.LengthFilter(maxLen)});
        else edit.setFilters(new InputFilter[]{new InputFilter.LengthFilter(maxLen)});
        edit.setSingleLine(true);
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.BLACK);
        bg.setStroke(dp(2), theme.color(SEC0));
        edit.setBackground(bg);
        edit.setPadding(dp(12), dp(10), dp(12), dp(10));
        edit.setText(initial);
        edit.setSelection(edit.getText().length());
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(dp(4), dp(10), dp(4), dp(10));
        box.addView(edit, lp);

        TermView buttons = new TermView(this, regular, bold);
        List<TermView.Row> br = new ArrayList<>();
        TermView.Row save = new TermView.Row().add(" ► ", HOT).add("[ SAVE ]", HOT);
        save.tap = c -> {
            String v = edit.getText().toString().trim();
            if (allCaps) v = v.toUpperCase(Locale.US);
            if (result.onSave(v)) d.dismiss();
        };
        TermView.Row clear = new TermView.Row().add(" ► ", HOT).add("[ CLEAR ]", SEC0);
        clear.tap = c -> edit.setText("");
        TermView.Row cancel = new TermView.Row().add(" ► ", HOT).add("[ CANCEL ]", DIM);
        cancel.tap = c -> d.dismiss();
        br.add(save);
        br.add(clear);
        br.add(cancel);
        buttons.setTheme(theme, false);
        buttons.setContent(br, null);
        box.addView(buttons, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));

        d.setContentView(box);
        Window w = d.getWindow();
        if (w != null) {
            w.setBackgroundDrawable(new ColorDrawable(Color.BLACK));
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            w.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_VISIBLE);
        }
        d.show();
        edit.requestFocus();
    }

    private boolean batteryOk() {
        PowerManager pm = (PowerManager) getSystemService(POWER_SERVICE);
        return pm != null && pm.isIgnoringBatteryOptimizations(getPackageName());
    }

    private void fixBattery() {
        if (batteryOk()) {
            showMessage("Already unrestricted", HOT);
            return;
        }
        try {
            startActivity(new Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:" + getPackageName())));
        } catch (Exception e) {
            try {
                startActivity(new Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS));
            } catch (Exception e2) {
                showMessage("Open Android Settings, Apps, PocketHF, Battery", ALERT);
            }
        }
    }

    private boolean notificationsOn() {
        NotificationManager nm = (NotificationManager) getSystemService(NOTIFICATION_SERVICE);
        return nm != null && nm.areNotificationsEnabled();
    }

    private void openNotificationSettings() {
        try {
            startActivity(new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, getPackageName()));
        } catch (Exception e) {
            showMessage("Open Android Settings, Apps, PocketHF, Notifications", ALERT);
        }
    }

    private void openUrl(String url) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
        } catch (Exception e) {
            showMessage(url, HOT);
        }
    }

    // ================================================================ transmit

    /** The transmit line on the FT8/FT4 screen: CQ / TUNE when idle, HALT and the next message when busy. */
    private TermView.Row txRow() {
        TxEngine tx = TxEngine.get();
        Sequencer sq = tx.seq();
        TermView.Row r = new TermView.Row().add(" ", SEC0);
        if (call().isEmpty()) {
            r.add("TX: set your callsign first (CONFIG 1)", DIM);
            r.noPress();
            return r;
        }
        if (tx.keyed() || sq.active()) {
            r.add("[ HALT ]", ALERT, true, true);
            String what;
            int tok;
            if (tx.keyed()) {
                what = " ● " + tx.keyedText();
                tok = ALERT;
            } else {
                what = " ► " + sq.currentMessage() + String.format(Locale.US, " (%d/%d)", sq.tries() + 1,
                        sq.step() == Sequencer.Step.TX6 ? Sequencer.MAX_CQS : Sequencer.MAX_TRIES);
                tok = HOT;
            }
            r.add(fit(what, COLS - 10), tok, true);
            r.tap = col -> {
                if (col <= 9) {
                    tx.halt();
                    showMessage("Transmit stopped", DIM);
                    renderTop();
                }
            };
            r.pressFrom = 1;
            r.pressTo = 9;
        } else {
            r.add("[ CQ ]", HOT, true, true).add(" ", SEC0).add("[ TUNE ]", SEC0).add(" ", SEC0).add("[ TEXT ]", SEC0)
                    .add(String.format(Locale.US, " %dHz %d%%", tx.txHz, tx.levelPercent), SUB, false);
            r.tap = col -> {
                if (col >= 1 && col <= 6) startCq();
                else if (col >= 8 && col <= 15) startTune();
                else if (col >= 17 && col <= 24) freeTextDialog();
                else if (col > 25) showTxHzMenu();
            };
            r.pressFrom = 1;
            r.pressTo = 24;
        }
        r.pressTok = SEC0;
        return r;
    }

    /** Checks callsign, PTT access and the receiver before any transmission. Returns true if ready. */
    private boolean readyToTransmit() {
        if (call().isEmpty()) {
            showMessage("Set your callsign first (CONFIG 1)", ALERT);
            return false;
        }
        TxEngine tx = TxEngine.get();
        if (tx.bluetooth() && BtAudio.deviceName(this) == null) {
            showMessage("No Bluetooth radio connected (RADIO 3 is set to Bluetooth)", ALERT);
            return false;
        }
        if (tx.btRadio() && BtRadio.paired(this).isEmpty()) {
            showMessage("No BTech / Radioddity / Vero radio paired (RADIO 3)", ALERT);
            return false;
        }
        if (tx.useRts && !tx.bluetooth() && !tx.btRadio()) {
            if (UsbPtt.find(this) == null) {
                showMessage("DigiRig PTT not found. Plug it in, or set PTT to radio VOX (TRANSMIT 2)", ALERT);
                return false;
            }
            if (!UsbPtt.hasPermission(this)) {
                UsbPtt.requestPermission(this);
                showMessage("Allow USB access for the DigiRig's PTT, then tap again", HOT);
                return false;
            }
            String err = tx.preparePtt();
            if (err != null) {
                showMessage(err, ALERT);
                return false;
            }
        }
        if (!Receiver.get().isRunning()) startWithPermission();
        Sequencer sq = tx.seq();
        sq.setStation(call(), grid());
        sq.setRadio(mode(), band(), Bands.dialKhz(mode(), bandIndex()), tx.txHz);
        return true;
    }

    private void startCq() {
        if (!readyToTransmit()) return;
        long slotMs = mode().slotMillis();
        long utc = Clock.utcNow();
        long cur = Math.floorDiv(utc, slotMs);
        long first = utc - cur * slotMs < 300 ? cur : cur + 1;
        TxEngine.get().seq().startCq(first);
        showMessage("Calling CQ in " + ((first & 1) == 0 ? "even" : "odd") + " slots. Power around 15-20 W.", HOT);
        renderTop();
    }

    private void startTune() {
        if (TxEngine.get().keyed()) return;
        if (!readyToTransmit()) return;
        TxEngine.get().tune();
        showMessage("Tune: " + TxEngine.TUNE_SECONDS + " s tone at " + TxEngine.get().txHz
                + " Hz. Set the level so ALC barely moves.", HOT);
    }

    private void decodeMenu(FtxDecoder.Decode d, Receiver.Slot slot) {
        String[] t = d.text.replace("<", "").replace(">", "").split(" ");
        String who;
        if (t[0].equals("CQ")) {
            who = t.length >= 3 && Grid.valid(t[t.length - 1]) && !t[t.length - 1].equals("RR73") ? t[t.length - 2] : t[t.length - 1];
        } else {
            who = t.length >= 2 ? t[1] : "";
        }
        List<Choice> ch = new ArrayList<>();
        boolean canReply = !call().isEmpty() && who.matches("[A-Z0-9/]{3,11}") && who.matches(".*[0-9].*") && !who.equals(call());
        if (canReply) {
            String label = t[0].equals(call()) ? "Answer " + who : t[0].equals("CQ") ? "Reply to " + who + "'s CQ" : "Call " + who;
            ch.add(new Choice(label, null, false, () -> {
                if (!readyToTransmit()) return;
                long heard = slot.startUtc / slot.mode.slotMillis();
                if (TxEngine.get().seq().replyTo(d.text, d.snr, heard)) {
                    showMessage("Calling " + who + " in the next " + (((heard + 1) & 1) == 0 ? "even" : "odd") + " slot", HOT);
                } else {
                    showMessage("Nothing to answer in that message", ALERT);
                }
                renderTop();
            }));
        }
        ch.add(new Choice("Station info", null, false, () -> showDetails(d)));
        choiceDialog(fit(d.text, COLS - 6), String.format(Locale.US, "SNR %d dB · DT %+.1f s · %.0f Hz", d.snr, d.dt, d.freqHz), null, ch);
    }

    private void togglePtt() {
        TxEngine tx = TxEngine.get();
        if (link().equals("btech")) {
            showMessage("The Bluetooth radio keys itself when PocketHF sends audio. Nothing to set.", HOT);
            return;
        }
        if (BtAudio.selected(this)) {
            showMessage("Over Bluetooth the radio's VOX keys it. Turn VOX on in the radio.", HOT);
            return;
        }
        tx.useRts = !tx.useRts;
        prefs.edit().putString(KEY_PTT, tx.useRts ? "rts" : "vox").apply();
        showMessage(tx.useRts ? "PTT: DigiRig keys the radio (RTS line)" : "PTT: the radio's VOX keys itself on the audio", HOT);
        render(false);
    }

    private void showLevelMenu() {
        List<Choice> ch = new ArrayList<>();
        int cur = TxEngine.get().levelPercent;
        for (int v : new int[]{5, 10, 15, 20, 30, 40, 50, 60, 80, 100}) {
            final int val = v;
            ch.add(new Choice(v + "%", null, v == cur, () -> {
                TxEngine.get().levelPercent = val;
                prefs.edit().putInt(KEY_TX_LEVEL, val).apply();
                render(false);
            }));
        }
        choiceDialog("TX AUDIO LEVEL", "Start low. Use TUNE and raise it until the radio's ALC just starts to move, then back off a step.", null, ch);
    }

    private void showTxHzMenu() {
        List<Choice> ch = new ArrayList<>();
        int cur = TxEngine.get().txHz;
        for (int v = 500; v <= 2500; v += 250) {
            final int val = v;
            ch.add(new Choice(v + " Hz", null, v == cur, () -> {
                TxEngine.get().txHz = val;
                prefs.edit().putInt(KEY_TX_HZ, val).apply();
                render(false);
            }));
        }
        choiceDialog("TX AUDIO FREQ", "Where your signal sits on the waterfall. Pick a gap with no traces.", null, ch);
    }

    // ---------------------------------------------------------------- logbook

    private void buildLog(List<TermView.Row> rows, List<TermView.Img> imgs) {
        List<Sequencer.Qso> log = QsoLog.read(this);
        pageHeader(rows, imgs, "LOGBOOK", log.size() + (log.size() == 1 ? " contact" : " contacts") + " · ADIF");
        List<TermView.Row> c = new ArrayList<>();
        c.add(new TermView.Row().noPress());
        if (log.isEmpty()) {
            for (String w : wrap("No contacts yet. Finished FT8 and FT4 contacts land here by themselves; CW, RTTY and PSK31 contacts go in with Log contact.", W)) {
                c.add(new TermView.Row().add(w, SUB, false).noPress());
            }
        } else {
            c.add(new TermView.Row().add(pad("UTC", 10) + pad("CALL", 9) + pad("GRID", 5) + pad("S/R", 8) + pad("BAND", 5) + "MODE", SUB).noPress());
            SimpleDateFormat f = new SimpleDateFormat("MMdd HHmm", Locale.US);
            f.setTimeZone(TimeZone.getTimeZone("UTC"));
            for (int i = log.size() - 1; i >= 0; i--) {
                Sequencer.Qso q = log.get(i);
                String line = pad(f.format(new Date(q.startUtc)), 10) + pad(fit(q.call, 8), 9) + pad(fit(q.grid, 4), 5)
                        + pad(fit(q.rstSent + "/" + q.rstRcvd, 7), 8) + pad(q.band, 5) + fit(q.modeLabel(), 5);
                c.add(new TermView.Row().add(fit(line, W + 1), SEC0, false).noPress());
            }
        }
        c.add(new TermView.Row().noPress());
        if (!park().isEmpty()) {
            int pn = parkToday();
            c.add(new TermView.Row().noPress());
            c.add(new TermView.Row().add("POTA " + park() + " today: ", SUB).add(pn + " of " + Pota.ACTIVATION_QSOS,
                    pn >= Pota.ACTIVATION_QSOS ? HOT : SEC0, true).add(pn >= Pota.ACTIVATION_QSOS ? "  activated" : "", HOT).noPress());
        }
        c.add(button("Export all (QRZ, LoTW)", HOT, this::exportLog));
        if (!Pota.activations(log).isEmpty()) c.add(button("Export a POTA activation", HOT, this::exportActivationMenu));
        boolean hasBackup = !prefs.getString(QsoLog.KEY_BACKUP_TREE, "").isEmpty();
        long bat = prefs.getLong(QsoLog.KEY_BACKUP_AT, 0);
        c.add(new TermView.Row().noPress());
        c.add(new TermView.Row().add("BACKUP ", SUB).add(hasBackup ? (bat > 0 ? "copied " + new SimpleDateFormat("MMM d HH:mm", Locale.US).format(new Date(bat))
                : "folder set") : "off: pick a folder (phone or SD card)", hasBackup ? SEC0 : DIM, false).noPress());
        c.add(button(hasBackup ? "Back up now" : "Pick a backup folder", hasBackup ? SEC0 : HOT, this::backupNow));
        if (hasBackup) c.add(button("Change the backup folder", DIM, this::pickBackupFolder));
        if (!log.isEmpty()) c.add(button("Clear the log", DIM, () -> {
            List<Choice> ch = new ArrayList<>();
            ch.add(new Choice("Yes, delete all " + log.size() + " contacts", "Export first if you want to keep them.", false, () -> {
                QsoLog.clear(this);
                showMessage("Log cleared", HOT);
                render(false);
            }));
            choiceDialog("CLEAR THE LOG?", null, null, ch);
        }));
        c.add(new TermView.Row().noPress());
        frame(rows, c);
    }

    private void exportLog() {
        SimpleDateFormat f = new SimpleDateFormat("yyyyMMdd", Locale.US);
        Intent i = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/octet-stream")
                .putExtra(Intent.EXTRA_TITLE, "PocketHF-log-" + f.format(new Date()) + ".adi");
        try {
            startActivityForResult(i, REQ_EXPORT);
        } catch (Exception e) {
            showMessage("No file picker on this phone", ALERT);
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (offGridResult(requestCode, resultCode, data)) return;
        if (requestCode == REQ_EXPORT_ACT) {
            List<Sequencer.Qso> list = pendingExport;
            pendingExport = null;
            if (resultCode != RESULT_OK || data == null || data.getData() == null || list == null) return;
            try (java.io.OutputStream out = getContentResolver().openOutputStream(data.getData())) {
                if (out == null) throw new IOException("can't write there");
                QsoLog.exportList(this, list, out);
                showMessage("Activation saved (" + list.size() + " contacts). Upload it on pota.app.", HOT);
            } catch (Exception e) {
                showMessage("Export failed: " + e.getMessage(), ALERT);
            }
            return;
        }
        if (requestCode != REQ_EXPORT || resultCode != RESULT_OK || data == null || data.getData() == null) return;
        try (java.io.OutputStream out = getContentResolver().openOutputStream(data.getData())) {
            if (out == null) throw new java.io.IOException("can't write there");
            QsoLog.export(this, out);
            showMessage("Log saved. Import it into QRZ, LoTW or your logger.", HOT);
        } catch (Exception e) {
            showMessage("Export failed: " + e.getMessage(), ALERT);
        }
    }

    // ================================================================ JS8

    private void openJs8() {
        TxEngine tx = TxEngine.get();
        if (tx.seq().active()) tx.halt();
        leaveKb();
        setMode(js8Speed());
        prefs.edit().putString(KEY_ACTIVE, "JS8").apply();
        if (screen.equals("rx") || screen.equals("kb") || screen.equals("js8")) {
            screen = "js8";
            render(true);
        } else {
            go("js8");
        }
        scrollToBottom();
        showMessage("JS8 " + speedName(js8Speed()) + ": tune the radio to " + js8Dial(bandIndex()) + " MHz USB", HOT);
        if (!Receiver.get().isRunning()) startWithPermission();
        else ReceiverService.start(this);
    }

    /** Leaving JS8 for another mode: drop anything still waiting to go out. */
    private void leaveJs8() {
        TxEngine tx = TxEngine.get();
        if (mode().isJs8() && tx.js8Progress() != null) tx.halt();
    }

    @Override
    public void onJs8() {
        if (booting) return;
        for (com.bubsgarage.pockethf.core.Js8Chat.Station st : Js8Session.get().chat.stations()) {
            if (!st.grid.isEmpty()) gridOf.put(st.call, st.grid);
        }
        String note = Js8Session.get().lastNote;
        if (!note.isEmpty()) {
            Js8Session.get().lastNote = "";
            showMessage(note, HOT);
        }
        if (!screen.equals("js8")) return;
        boolean atBottom = isAtBottom();
        render(false);
        if (atBottom) scrollToBottom();
    }

    private static String speedName(Mode m) {
        switch (m) {
            case JS8_FAST: return "FAST";
            case JS8_TURBO: return "TURBO";
            case JS8_SLOW: return "SLOW";
            default: return "NORMAL";
        }
    }

    private void showJs8BandMenu() {
        List<Choice> ch = new ArrayList<>();
        boolean gn = ghostnet();
        for (int i = 0; i < Bands.NAMES.length; i++) {
            final String b = Bands.NAMES[i];
            ch.add(new Choice(pad(b, 10) + Bands.dialText(Mode.JS8, i), null, !gn && b.equals(band()), () -> {
                setGhostnet(false);
                setBand(b);
            }));
        }
        for (String gb : Bands.GHOSTNET_BANDS) {
            final String b = gb;
            int i = Bands.index(b);
            ch.add(new Choice(pad("GN " + b, 10) + String.format(Locale.US, "%.3f", Bands.ghostnetKhz(i) / 1000.0), null,
                    gn && b.equals(band()), () -> {
                        setGhostnet(true);
                        setBand(b);
                    }));
        }
        choiceDialog("BAND", "JS8 dial in MHz, USB. GN = GhostNet (S2 Underground's JS8 nets).", pad("BAND", 10) + "DIAL", ch);
    }

    private void showJs8SpeedMenu() {
        Object[][] sp = {{Mode.JS8, "15 s", "the usual one"}, {Mode.JS8_FAST, "10 s", "a bit faster"},
                {Mode.JS8_TURBO, "6 s", "strong signals"}, {Mode.JS8_SLOW, "30 s", "weakest paths"}};
        List<Choice> ch = new ArrayList<>();
        Mode cur = js8Speed();
        for (Object[] e : sp) {
            final Mode m = (Mode) e[0];
            ch.add(new Choice(pad(speedName(m), 8) + pad((String) e[1], 6) + e[2], null, m == cur, () -> {
                TxEngine tx = TxEngine.get();
                if (tx.js8Progress() != null) tx.halt();
                prefs.edit().putString(Js8Session.KEY_SPEED, m.name()).apply();
                setMode(m);
                showMessage("JS8 " + speedName(m) + ". Both stations must use the same speed.", HOT);
                render(false);
            }));
        }
        choiceDialog("JS8 SPEED", "Everyone you talk to has to be on the same speed. NORMAL is where most people are.",
                pad("SPEED", 8) + pad("FRAME", 6) + "WHAT", ch);
    }

    private void renderJs8Top() {
        List<TermView.Row> rows = new ArrayList<>();
        List<TermView.Img> imgs = new ArrayList<>();
        Receiver rx = Receiver.get();
        Mode m = mode();
        boolean run = rx.isRunning();

        // mode picker, speed, band
        TermView.Row tabs = new TermView.Row().add(" ", SEC0);
        addModePicker(tabs);
        final int pickEnd = tabs.length();
        tabs.add(" ", SEC0);
        final int speedStart = tabs.length();
        tabs.add(speedName(m) + " ▼", SUB);
        final int speedEnd = tabs.length();
        String bandTxt = (ghostnet() ? "GN " : "") + band() + " " + js8Dial(bandIndex()) + " ▼";
        tabs.add(spaces(Math.max(1, COLS - 1 - tabs.length() - bandTxt.length())), SEC0).add(bandTxt, STN);
        final int bandStart = COLS - 1 - bandTxt.length();
        tabs.tap = col -> {
            if (col >= 1 && col < pickEnd) showModeMenu();
            else if (col >= speedStart && col < speedEnd) showJs8SpeedMenu();
            else if (col >= bandStart - 1) showBandMenu();
        };
        tabs.noPress();
        rows.add(tabs);

        // clock + period progress
        float p = rx.slotProgress();
        int cells = 10, filled = run ? Math.round(p * cells) : 0;
        int secs = run ? (int) Math.floor(p * m.slotTime) : 0;
        TermView.Row clk = new TermView.Row().add(" " + utcTime(), HOT)
                .add("  PERIOD ", SUB).add(rep('█', filled), run ? HOT : DIM).add(rep('░', cells - filled), DIM)
                .add(String.format(Locale.US, " %02ds", secs), SEC0, false);
        if (rx.decoding()) clk.add(" DECODING", STN);
        clk.noPress();
        rows.add(clk);

        // waterfall: tap to set where we transmit
        waterfall.setTheme(theme);
        waterfallImg = new TermView.Img(waterfall.bitmap(), 1, rows.size(), COLS - 2, WF_ROWS);
        imgs.add(waterfallImg);
        for (int i = 0; i < WF_ROWS; i++) {
            TermView.Row wr = new TermView.Row().noPress();
            wr.tap = this::tapToSetTx;
            rows.add(wr);
        }
        char[] scale = spaces(COLS).toCharArray();
        for (int hz = 500; hz < 3000; hz += 500) {
            String lab = String.valueOf(hz);
            int col = 1 + Math.round(hz / 3000f * (COLS - 2)) - lab.length() / 2;
            for (int k = 0; k < lab.length() && col + k < COLS; k++) scale[col + k] = lab.charAt(k);
        }
        int txc = 1 + (int) Math.floor(TxEngine.get().txHz / 3000.0 * (COLS - 2));
        if (txc >= 0 && txc < COLS) scale[txc] = '▲';
        TermView.Row scr = new TermView.Row();
        String scs = new String(scale);
        for (int i = 0; i < scs.length(); i++) {
            char ch = scs.charAt(i);
            scr.add(String.valueOf(ch), ch == '▲' ? ALERT : DIM, ch == '▲');
        }
        rows.add(scr.noPress());

        // start / stop + audio
        TermView.Row ctl = new TermView.Row().add(" ", SEC0);
        if (run) ctl.add("[ STOP ]", ALERT);
        else ctl.add("[ START ]", HOT, true, true);
        if (run && rx.silent()) ctl.add("  AUDIO SILENT", ALERT);
        else if (run && level >= 0) {
            ctl.add("  AUDIO ", SUB).add(bar(level), clipping ? ALERT : HOT)
                    .add(clipping ? " LOUD" : level < 17 ? " QUIET" : level > 97 ? " HOT" : " OK",
                            clipping || level > 97 ? ALERT : level < 17 ? DIM : HOT);
        } else if (!run) {
            ctl.add("  tune " + js8Dial(bandIndex()) + " USB", STN);
        }
        ctl.tap = col -> toggleReceiver();
        ctl.pressFrom = 1;
        ctl.pressTo = run ? 9 : 10;
        rows.add(ctl);
        rows.add(js8TxRow());
        rows.add(js8ToRow());
        rows.add(new TermView.Row().add(rep('─', COLS), FRAME).noPress());

        top.setTheme(theme, crt);
        top.setContent(rows, imgs);
    }

    /** [ CQ ] [ HB ] [ AUTO ], or HALT and progress while sending. */
    private TermView.Row js8TxRow() {
        TxEngine tx = TxEngine.get();
        TermView.Row r = new TermView.Row().add(" ", SEC0);
        if (call().isEmpty()) {
            r.add("TX: set your callsign first (CONFIG 1)", DIM);
            r.noPress();
            return r;
        }
        int[] pr = tx.js8Progress();
        if (tx.keyed() || pr != null) {
            r.add("[ HALT ]", ALERT, true, true);
            String what = pr == null ? " ● ON AIR"
                    : tx.keyed() ? String.format(Locale.US, " ● SENDING %d of %d", Math.min(pr[1], pr[0] + 1), pr[1])
                    : String.format(Locale.US, " ● NEXT PERIOD (%d of %d)", Math.min(pr[1], pr[0] + 1), pr[1]);
            r.add(fit(what, COLS - 10), ALERT, true);
            r.tap = col -> {
                if (col <= 9) {
                    tx.halt();
                    showMessage("Transmit stopped", DIM);
                    renderTop();
                }
            };
            r.pressFrom = 1;
            r.pressTo = 9;
            return r;
        }
        boolean auto = Js8Session.get().auto();
        r.add("[ CQ ]", HOT, true, true).add(" ", SEC0).add("[ HB ]", SEC0).add(" ", SEC0).add("[ MORE ]", SEC0)
                .add("  ", SEC0).add(auto ? "[AUTO ON]" : "[AUTO OFF]", auto ? HOT : DIM, auto);
        r.tap = col -> {
            if (col >= 1 && col <= 6) sendJs8Cq();
            else if (col >= 8 && col <= 13) sendJs8Hb();
            else if (col >= 15 && col <= 22) showJs8More();
            else if (col >= 25 && col <= 34) toggleJs8Auto();
        };
        r.pressFrom = 1;
        r.pressTo = 34;
        return r;
    }

    /** Who typed text goes to, with quick questions for them. */
    private TermView.Row js8ToRow() {
        String sel = Js8Session.get().selected;
        TermView.Row r = new TermView.Row().add(" ", SEC0);
        if (sel.isEmpty()) {
            r.add("TO: everyone   (tap a station to talk to it)", DIM);
            r.noPress();
            return r;
        }
        r.add("TO ", SUB).add(pad(sel, 10), HOT, true).add("[SNR?]", SEC0).add(" ", SEC0).add("[GRID?]", SEC0)
                .add(" ", SEC0).add("[73]", SEC0).add(" ", SEC0).add("[×]", DIM);
        final String to = sel;
        r.tap = col -> {
            if (col >= 14 && col <= 19) sendJs8(to + " SNR?", "", TxEngine.get().txHz);
            else if (col >= 21 && col <= 27) sendJs8(to + " GRID?", "", TxEngine.get().txHz);
            else if (col >= 29 && col <= 32) sendJs8(to + " 73", "", TxEngine.get().txHz);
            else if (col >= 34 && col <= 36) selectJs8("");
            else stationMenu(to);
        };
        r.pressFrom = 1;
        r.pressTo = 37;
        return r;
    }

    private void selectJs8(String call) {
        Js8Session.get().selected = call;
        showMessage(call.isEmpty() ? "Typed messages now go to everyone" : "Typed messages now go to " + call, HOT);
        render(false);
    }

    private void toggleJs8Auto() {
        boolean on = !Js8Session.get().auto();
        prefs.edit().putBoolean(Js8Session.KEY_AUTO, on).apply();
        showMessage(on ? "AUTO on: answers SNR?, GRID? and HEARING? sent to you, and ACKs messages (MSG). Stay near the radio."
                : "AUTO off: nothing is sent unless you send it", on ? HOT : DIM);
        renderTop();
    }

    /** Sends typed (or built) JS8 text. Returns true when it's queued. */
    private boolean sendJs8(String text, String to, int hz) {
        if (!js8Ready()) return false;
        String err = Js8Session.get().send(js8Speed(), text, to, hz);
        if (err != null) {
            showMessage(err, ALERT);
            return false;
        }
        showMessage(String.format(Locale.US, "Sending at %d Hz in the next %s period", hz, speedName(js8Speed())), HOT);
        renderTop();
        return true;
    }

    private boolean js8Ready() {
        if (TxEngine.get().busy()) {
            showMessage("Still sending. Tap HALT to stop.", ALERT);
            return false;
        }
        if (!mode().isJs8()) setMode(js8Speed());
        return readyToTransmitKb();
    }

    private void sendJs8Cq() {
        String g = grid().length() >= 4 ? grid().substring(0, 4).toUpperCase(Locale.US) : "";
        sendJs8(("CQ CQ CQ " + g).trim(), "", TxEngine.get().txHz);
    }

    /** Heartbeat, in the 500-1000 Hz heartbeat area like JS8Call (or at your TX if that's already there). */
    private void sendJs8Hb() {
        String g = grid().length() >= 4 ? grid().substring(0, 4).toUpperCase(Locale.US) : "";
        int tx = TxEngine.get().txHz;
        int hz = tx <= 1000 ? tx : quietHz(500, 1000);
        sendJs8(("@HB HEARTBEAT " + g).trim(), "", hz);
    }

    /** The quietest 50 Hz-wide spot between lo and hi on the waterfall. */
    private int quietHz(int lo, int hi) {
        float[] sp = Receiver.get().spectrumAvg();
        if (sp == null) return (lo + hi) / 2;
        double bin = 3000.0 / sp.length;
        int best = (lo + hi) / 2;
        double bestE = Double.MAX_VALUE;
        for (int f = lo; f + 50 <= hi; f += 10) {
            double e = 0;
            for (int k = (int) (f / bin); k <= (int) ((f + 50) / bin) && k < sp.length; k++) e += Math.pow(10, sp[k] / 10);
            if (e < bestE) {
                bestE = e;
                best = f;
            }
        }
        return best;
    }

    private void showJs8More() {
        List<Choice> ch = new ArrayList<>();
        String sel = Js8Session.get().selected;
        if (ghostnet()) {
            ch.add(new Choice("Talk to @GHOSTNET", "Typed messages go to the GhostNet group", false, () -> selectJs8("@GHOSTNET")));
        }
        ch.add(new Choice("@ALLCALL SNR?", "Ask everyone for a signal report", false,
                () -> sendJs8("@ALLCALL SNR?", "", TxEngine.get().txHz)));
        ch.add(new Choice("Who's hearing me?", "@ALLCALL HEARING? : stations list who they hear", false,
                () -> sendJs8("@ALLCALL HEARING?", "", TxEngine.get().txHz)));
        if (!sel.isEmpty()) {
            ch.add(new Choice("Send " + sel + " a message", "Stored at their station (MSG), they ACK it", false, () ->
                    textDialog("MSG TO " + sel, "Your message. It is checked (CRC) and stored at " + sel + "'s station.", "", true, 200, v -> {
                        if (v.trim().isEmpty()) return true;
                        return sendJs8(sel + " MSG " + v.trim(), "", TxEngine.get().txHz);
                    })));
            ch.add(new Choice("Log a contact with " + sel, "Save to the logbook", false, () -> logJs8Contact(sel)));
        }
        int n = Js8Session.get().chat.inbox().size();
        ch.add(new Choice("Messages for me (" + n + ")", "MSGs other stations sent you", false, this::showJs8Inbox));
        ch.add(new Choice("JS8 speed: " + speedName(js8Speed()), "NORMAL, FAST, TURBO or SLOW", false, this::showJs8SpeedMenu));
        ch.add(new Choice("Clear the screen", null, false, () -> {
            Js8Session.get().chat.clear();
            render(false);
        }));
        choiceDialog("JS8", "Sent at " + TxEngine.get().txHz + " Hz. Tap the waterfall to move it.", null, ch);
    }

    private void showJs8Inbox() {
        List<com.bubsgarage.pockethf.core.Js8Chat.Line> in = Js8Session.get().chat.inbox();
        if (in.isEmpty()) {
            showMessage("No messages yet. With AUTO on, MSGs sent to you are ACKed.", DIM);
            return;
        }
        List<Choice> ch = new ArrayList<>();
        for (int i = in.size() - 1; i >= 0; i--) {
            com.bubsgarage.pockethf.core.Js8Chat.Line l = in.get(i);
            final String from = l.from;
            String body = l.payload();   // checksum already checked and removed
            ch.add(new Choice(slotTime(l.utc) + " " + from, fit(body, 120), false, () -> selectJs8(from)));
        }
        choiceDialog("MESSAGES FOR ME", "Tap one to reply to that station.", null, ch);
    }

    private void logJs8Contact(String who) {
        com.bubsgarage.pockethf.core.Js8Chat.Station st = Js8Session.get().chat.station(who);
        String sent = st == null ? "" : String.format(Locale.US, "%+03d", st.snr);
        String rcvd = st == null ? "" : st.reportOfMe;
        textDialog("LOG: REPORTS", "Report you sent, then the one you got (dB), like -12 -08.", (sent + " " + rcvd).trim(), true, 12, r -> {
            String[] p = r.trim().split("\\s+");
            Sequencer.Qso q = new Sequencer.Qso();
            q.call = who;
            q.grid = st == null ? "" : st.grid;
            q.modeName = "JS8";
            q.rstSent = p.length > 0 ? p[0] : "";
            q.rstRcvd = p.length > 1 ? p[1] : "";
            q.startUtc = q.endUtc = Clock.utcNow();
            q.band = band();
            q.dialKhz = js8Khz(bandIndex());
            q.txHz = TxEngine.get().txHz;
            q.myCall = call();
            q.myGrid = grid();
            q.myPark = park();
            QsoLog.append(this, q);
            String pota = park().isEmpty() ? "" : String.format(Locale.US, " · %d/%d at %s", parkToday(), Pota.ACTIVATION_QSOS, park());
            showMessage("Logged " + who + " (JS8 " + q.rstSent + "/" + q.rstRcvd + ")" + pota, HOT);
            return true;
        });
    }

    private void stationMenu(String who) {
        String g = gridOf.get(who);
        String dist = "";
        if (g != null) {
            int km = Grid.km(grid(), g);
            if (km >= 0) dist = String.format(Locale.US, " · %,d km (%,d mi)", km, Math.round(km * 0.621371));
        }
        List<Choice> ch = new ArrayList<>();
        boolean isSel = who.equals(Js8Session.get().selected);
        ch.add(new Choice(isSel ? "Stop talking to " + who : "Talk to " + who, "Typed messages go to them", false,
                () -> selectJs8(isSel ? "" : who)));
        int hz = TxEngine.get().txHz;
        ch.add(new Choice("Ask: SNR?", "How do they hear you", false, () -> sendJs8(who + " SNR?", "", hz)));
        ch.add(new Choice("Ask: GRID?", "Where are they", false, () -> sendJs8(who + " GRID?", "", hz)));
        ch.add(new Choice("Ask: HEARING?", "Who do they hear", false, () -> sendJs8(who + " HEARING?", "", hz)));
        com.bubsgarage.pockethf.core.Js8Chat.Station st = Js8Session.get().chat.station(who);
        if (st != null) {
            ch.add(new Choice("Send their report: SNR " + com.bubsgarage.pockethf.core.Js8Message.formatSnr(st.snr), null, false,
                    () -> sendJs8(who + " SNR " + com.bubsgarage.pockethf.core.Js8Message.formatSnr(st.snr), "", hz)));
        }
        ch.add(new Choice("ACK", "Got it", false, () -> sendJs8(who + " ACK", "", hz)));
        ch.add(new Choice("73", "Signing off", false, () -> sendJs8(who + " 73", "", hz)));
        ch.add(new Choice("Log a contact with " + who, null, false, () -> logJs8Contact(who)));
        choiceDialog(who, (g == null ? "" : g) + dist, null, ch);
    }

    /** Stations heard, then the band's messages (newest at the bottom). */
    private void buildJs8(List<TermView.Row> rows) {
        com.bubsgarage.pockethf.core.Js8Chat chat = Js8Session.get().chat;
        String me = call();
        long now = Clock.utcNow();
        List<com.bubsgarage.pockethf.core.Js8Chat.Station> sts = chat.stations();
        String head = " HEARD · " + sts.size() + " ";
        rows.add(new TermView.Row().add("──", FRAME).add(head, SUB, false).add(rep('─', Math.max(0, COLS - 2 - head.length())), FRAME).noPress());
        if (sts.isEmpty()) {
            rows.add(new TermView.Row().add(" nobody yet", DIM).noPress());
        }
        java.util.Set<String> worked = QsoLog.workedCalls(this);
        String sel = Js8Session.get().selected;
        for (int i = 0; i < Math.min(8, sts.size()); i++) {
            com.bubsgarage.pockethf.core.Js8Chat.Station st = sts.get(i);
            java.util.Map<String, String> d = com.bubsgarage.pockethf.core.Js8Chat.describe(st, now);
            boolean isSel = st.call.equals(sel);
            String mark = isSel ? "▶ " : worked.contains(st.call) ? "✓ " : "  ";
            TermView.Row r = new TermView.Row().add(mark, isSel ? HOT : DIM, true).add(pad(st.call, 11), isSel ? HOT : STN, true)
                    .add(String.format(Locale.US, "%4s %5s ", d.get("snr"), d.get("hz")), SEC0, false)
                    .add(pad(d.get("grid"), 7), SUB).add(d.get("age"), DIM);
            final String who = st.call;
            r.tap = col -> stationMenu(who);
            rows.add(r);
        }
        List<com.bubsgarage.pockethf.core.Js8Chat.Line> lines = chat.lines();
        String h2 = " BAND · " + speedName(mode()) + " · " + band() + " ";
        rows.add(new TermView.Row().noPress());
        rows.add(new TermView.Row().add("──", FRAME).add(h2, SUB, false).add(rep('─', Math.max(0, COLS - 2 - h2.length())), FRAME).noPress());
        if (lines.isEmpty()) {
            String hint = Receiver.get().isRunning()
                    ? "Listening. JS8 messages show up at the end of each " + Math.round(mode().slotTime) + "-second period, and longer ones grow as more arrives."
                    : "Tap START to listen. Set the radio to " + js8Dial(bandIndex()) + " MHz USB.";
            for (String w : wrap(hint, COLS - 2)) rows.add(new TermView.Row().add(" " + w, SUB, false).noPress());
        }
        int from = Math.max(0, lines.size() - 120);
        for (int i = from; i < lines.size(); i++) {
            com.bubsgarage.pockethf.core.Js8Chat.Line l = lines.get(i);
            String hdr = l.tx ? String.format(Locale.US, " TX %s %4d ", slotTime(l.utc).substring(0, 5), l.hz)
                    : String.format(Locale.US, " %s %+3d %4d ", slotTime(l.utc).substring(0, 5), l.snr, l.hz);
            String txt = l.text() + (l.done ? "" : " ▌");
            int tok = l.tx ? ALERT : l.toMe ? HOT : l.group ? STN : SEC0;
            List<String> parts = wrapHard(txt, COLS - hdr.length());
            for (int k = 0; k < parts.size(); k++) {
                TermView.Row r = new TermView.Row();
                if (k == 0) r.add(hdr, l.tx ? ALERT : DIM, l.tx);
                else r.add(spaces(hdr.length()), DIM);
                r.add(parts.get(k), tok, l.tx || l.toMe, l.toMe && !me.isEmpty());
                final com.bubsgarage.pockethf.core.Js8Chat.Line line = l;
                if (!l.tx && !l.from.isEmpty() && !l.from.startsWith("<")) r.tap = col -> stationMenu(line.from);
                else r.noPress();
                rows.add(r);
            }
        }
        rows.add(new TermView.Row().noPress());
    }

    // ================================================================ CW / RTTY / PSK31

    private void openKb(String kind) {
        TxEngine tx = TxEngine.get();
        if (tx.seq().active()) tx.halt();
        KbSession kb = KbSession.get();
        if (!kind.equals(kb.kind()) && tx.keyed()) tx.halt();
        kb.setKind(kind);
        prefs.edit().putString(KEY_KB, kind).putString(KEY_ACTIVE, kind).apply();
        leaveJs8();
        Receiver.get().setModem(kb.modem());
        waterfall.clear();
        if (screen.equals("kb")) render(false);
        else if (screen.equals("rx") || screen.equals("js8")) {
            screen = "kb";
            render(true);
        } else go("kb");
        scrollToBottom();
        if (!Receiver.get().isRunning()) startWithPermission();
        else ReceiverService.start(this);
        String dial = Bands.kbDialText(kind, bandIndex());
        showMessage(kind + ": tune the radio to " + (dial.equals("-") ? "a " + kind + " frequency" : dial + " MHz") + " USB, then tap a signal", HOT);
    }

    /** Back to FT8/FT4 decoding. */
    private void leaveKb() {
        if (Receiver.get().modem() == null) return;
        if (TxEngine.get().kbProgress() >= 0 || TxEngine.get().busy()) TxEngine.get().halt();
        Receiver.get().setModem(null);
        waterfall.clear();
    }

    @Override
    public void onKbText() {
        if (booting || !screen.equals("kb")) return;
        boolean atBottom = isAtBottom();
        render(false);
        if (atBottom) scrollToBottom();
    }

    private void showKbBandMenu() {
        String k = KbSession.get().kind();
        List<Choice> ch = new ArrayList<>();
        for (int i = 0; i < Bands.NAMES.length; i++) {
            final String b = Bands.NAMES[i];
            ch.add(new Choice(pad(b, 6) + Bands.kbDialText(k, i), null, b.equals(band()), () -> setBand(b)));
        }
        choiceDialog("BAND", "Usual " + k + " dial frequencies in MHz, USB. Signals show up 300-2500 Hz above the dial.",
                pad("BAND", 6) + k, ch);
    }

    private void renderKbTop() {
        List<TermView.Row> rows = new ArrayList<>();
        List<TermView.Img> imgs = new ArrayList<>();
        Receiver rx = Receiver.get();
        KbSession kb = KbSession.get();
        String kind = kb.kind();
        com.bubsgarage.pockethf.core.Modem md = kb.modem();
        boolean run = rx.isRunning();

        // mode tabs + band
        TermView.Row tabs = new TermView.Row().add(" ", SEC0);
        addModePicker(tabs);
        final int pickEnd = tabs.length();
        String bandTxt = band() + " " + Bands.kbDialText(kind, bandIndex()) + " ▼";
        tabs.add(spaces(Math.max(1, COLS - 1 - tabs.length() - bandTxt.length())), SEC0).add(bandTxt, STN);
        final int bandStart = COLS - 1 - bandTxt.length();
        tabs.tap = col -> {
            if (col >= 1 && col < pickEnd) showModeMenu();
            else if (col >= bandStart - 1) showBandMenu();
        };
        tabs.pressTok = SEC0;
        tabs.noPress();
        rows.add(tabs);

        // decoder status: tone, speed / quality, AUTO or LOCK, COPY light
        boolean copy = run && md.copying();
        TermView.Row st = new TermView.Row().add(" ", SEC0).add(fit(md.status(), 26), HOT, false);
        st.add(spaces(Math.max(1, 28 - st.length())), SEC0);
        st.add(md.locked() ? "[LOCK]" : "[AUTO]", md.locked() ? STN : SUB);
        st.add(copy ? " ●COPY" : "      ", copy ? HOT : DIM, true);
        st.tap = col -> {
            if (col >= 27 && col <= 34) {
                if (md.locked()) {
                    md.unlock();
                    showMessage(kind.equals("CW") ? "AUTO: follows the strongest CW signal" : "AUTO: follows the signal it's on", HOT);
                } else {
                    showMessage("Tap a signal on the waterfall to lock onto it", HOT);
                }
                renderTop();
            } else if (kind.equals("RTTY") && col < 27) {
                toggleRttyReverse();
            }
        };
        st.pressTok = SEC0;
        st.noPress();
        rows.add(st);

        // waterfall: tap to tune
        waterfall.setTheme(theme);
        waterfallImg = new TermView.Img(waterfall.bitmap(), 1, rows.size(), COLS - 2, WF_ROWS);
        imgs.add(waterfallImg);
        for (int i = 0; i < WF_ROWS; i++) {
            TermView.Row wr = new TermView.Row().noPress();
            wr.tap = this::tapToTune;
            rows.add(wr);
        }
        // scale with a marker where the decoder is listening
        char[] scale = spaces(COLS).toCharArray();
        for (int hz = 500; hz < 3000; hz += 500) {
            String lab = String.valueOf(hz);
            int col = 1 + Math.round(hz / 3000f * (COLS - 2)) - lab.length() / 2;
            for (int k = 0; k < lab.length() && col + k < COLS; k++) scale[col + k] = lab.charAt(k);
        }
        double tone = md.tone();
        if (kind.equals("RTTY")) {
            for (double f : new double[]{tone - 85, tone + 85}) {
                int c = 1 + (int) Math.floor(f / 3000.0 * (COLS - 2));
                if (c >= 0 && c < COLS) scale[c] = '▲';
            }
        } else {
            int c = 1 + (int) Math.floor(tone / 3000.0 * (COLS - 2));
            if (c >= 0 && c < COLS) scale[c] = '▲';
        }
        TermView.Row sc = new TermView.Row();
        String sStr = new String(scale);
        for (int i = 0; i < sStr.length(); i++) {
            char ch = sStr.charAt(i);
            sc.add(String.valueOf(ch), ch == '▲' ? ALERT : DIM, ch == '▲');
        }
        sc.noPress();
        rows.add(sc);

        // start / stop + audio
        TermView.Row ctl = new TermView.Row().add(" ", SEC0);
        if (run) ctl.add("[ STOP ]", ALERT);
        else ctl.add("[ START ]", HOT, true, true);
        if (run && rx.silent()) ctl.add("  AUDIO SILENT", ALERT);
        else if (run && level >= 0) {
            ctl.add("  AUDIO ", SUB).add(bar(level), clipping ? ALERT : HOT)
                    .add(clipping ? " LOUD" : level < 17 ? " QUIET" : level > 97 ? " HOT" : " OK",
                            clipping || level > 97 ? ALERT : level < 17 ? DIM : HOT);
        } else if (!run) {
            ctl.add("  tune " + Bands.kbDialText(kind, bandIndex()) + " USB", STN);
        }
        ctl.tap = col -> toggleReceiver();
        ctl.pressTok = SEC0;
        ctl.pressFrom = 1;
        ctl.pressTo = run ? 9 : 10;
        rows.add(ctl);
        rows.add(kbTxRow());
        TermView.Row kpr = potaRow();
        if (kpr != null) rows.add(kpr);
        rows.add(new TermView.Row().add(rep('─', COLS), FRAME).noPress());

        top.setTheme(theme, crt);
        top.setContent(rows, imgs);
    }

    /** Transmit controls for the keyboard modes. */
    private TermView.Row kbTxRow() {
        TxEngine tx = TxEngine.get();
        String kind = KbSession.get().kind();
        TermView.Row r = new TermView.Row().add(" ", SEC0);
        if (call().isEmpty()) {
            r.add("TX: set your callsign first (CONFIG 1)", DIM);
            r.noPress();
            return r;
        }
        float p = tx.kbProgress();
        if (tx.keyed() || p >= 0) {
            r.add("[ HALT ]", ALERT, true, true);
            String what = tx.keyed() ? String.format(Locale.US, " ● SENDING %d%%", Math.round(Math.max(0, p) * 100)) : " ● TUNE";
            r.add(fit(what, COLS - 10), ALERT, true);
            r.tap = col -> {
                if (col <= 9) {
                    tx.halt();
                    showMessage("Transmit stopped", DIM);
                    renderTop();
                }
            };
            r.pressFrom = 1;
            r.pressTo = 9;
        } else {
            r.add("[ SEND ]", HOT, true, true).add(" ", SEC0).add("[ CQ ]", SEC0).add(" ", SEC0).add("[ MSGS ]", SEC0);
            String extra = kind.equals("CW") ? String.format(Locale.US, " %dWPM", tx.cwWpm)
                    : kind.equals("RTTY") ? (tx.rttyReverse ? " REV" : " NOR") : "";
            r.add(extra, SUB, false);
            r.tap = col -> {
                if (col >= 1 && col <= 8) sendFromBar();
                else if (col >= 10 && col <= 15) sendMacro(macroCq());
                else if (col >= 17 && col <= 24) showMacros();
                else if (col > 24 && kind.equals("CW")) showWpmMenu();
                else if (col > 24 && kind.equals("RTTY")) toggleRttyReverse();
            };
            r.pressFrom = 1;
            r.pressTo = 24;
        }
        r.pressTok = SEC0;
        return r;
    }

    /** FT8/FT4: tap a clear spot on the waterfall to transmit there. */
    private void tapToSetTx(int col) {
        int hz = (int) Math.round((col - 1 + 0.5) / (COLS - 2) * 3000.0 / 10) * 10;
        hz = Math.max(200, Math.min(2900, hz));
        TxEngine.get().txHz = hz;
        prefs.edit().putInt(KEY_TX_HZ, hz).apply();
        showMessage("Transmitting at " + hz + " Hz (▲ under the waterfall). Pick a gap with no traces.", HOT);
        renderTop();
    }

    /** Tap on the waterfall: find the signal near that spot and lock the decoder onto it. */
    private void tapToTune(int col) {
        double hz = (col - 1 + 0.5) / (COLS - 2) * 3000.0;
        KbSession kb = KbSession.get();
        String kind = kb.kind();
        float[] sp = Receiver.get().spectrumAvg();
        double f = hz;
        if (sp != null) {
            double bin = 3000.0 / sp.length;
            if (kind.equals("RTTY")) {
                // centre between two peaks 170 Hz apart
                double best = -1e9;
                for (double c = hz - 70; c <= hz + 70; c += 2) {
                    double v = peakDb(sp, (c - 85) / bin, 3) + peakDb(sp, (c + 85) / bin, 3);
                    if (v > best) {
                        best = v;
                        f = c;
                    }
                }
            } else {
                // strongest spot within 45 Hz, then the energy centre around it (PSK31 has two humps)
                int k0 = Math.max(0, (int) ((hz - 45) / bin)), k1 = Math.min(sp.length - 1, (int) ((hz + 45) / bin));
                int pk = k0;
                for (int k = k0; k <= k1; k++) if (sp[k] > sp[pk]) pk = k;
                double sw = 0, swf = 0;
                float floor = median(sp);
                int span = kind.equals("PSK31") ? 4 : 1;
                for (int k = Math.max(0, pk - span); k <= Math.min(sp.length - 1, pk + span); k++) {
                    double e = Math.max(0, Math.pow(10, (sp[k] - floor) / 10) - 1);
                    sw += e;
                    swf += e * (k + 0.5) * bin;
                }
                f = sw > 0 ? swf / sw : (pk + 0.5) * bin;
            }
        }
        kb.modem().tuneTo(f, true);
        showMessage(String.format(Locale.US, "%s locked on %.0f Hz. Tap [LOCK] to let it roam.", kind, f), HOT);
        renderTop();
    }

    private static double peakDb(float[] sp, double k, int w) {
        int c = (int) Math.round(k);
        double m = -1e9;
        for (int i = Math.max(0, c - w); i <= Math.min(sp.length - 1, c + w); i++) m = Math.max(m, sp[i]);
        return m;
    }

    private static float median(float[] a) {
        float[] s = a.clone();
        java.util.Arrays.sort(s);
        return s[s.length / 2];
    }

    private void toggleRttyReverse() {
        TxEngine tx = TxEngine.get();
        tx.rttyReverse = !tx.rttyReverse;
        KbSession.get().rtty.reverse = tx.rttyReverse;
        prefs.edit().putBoolean(KEY_REV, tx.rttyReverse).apply();
        showMessage(tx.rttyReverse ? "RTTY reversed (mark low). Use if you only get garbage." : "RTTY normal (mark high, the USB standard)", HOT);
        renderTop();
    }

    private void showWpmMenu() {
        List<Choice> ch = new ArrayList<>();
        int cur = TxEngine.get().cwWpm;
        for (int v : new int[]{8, 10, 12, 13, 15, 18, 20, 22, 25, 28, 30}) {
            final int val = v;
            ch.add(new Choice(v + " WPM", null, v == cur, () -> {
                TxEngine.get().cwWpm = val;
                prefs.edit().putInt(KEY_WPM, val).apply();
                renderTop();
            }));
        }
        if (CwCapture.recording()) {
            ch.add(new Choice("Stop recording CW audio", "saves what's been heard so far", false, () -> {
                java.io.File f = CwCapture.stop();
                showMessage(f == null ? "Not recording" : "Saved " + f.getName() + " (Android/data/com.bubsgarage.pockethf/files/cw)", HOT);
            }));
        } else {
            ch.add(new Choice("Record CW audio (60 s)", "what the decoder hears, to replay on a computer", false, () -> {
                java.io.File f = CwCapture.start(new java.io.File(getExternalFilesDir(null), "cw"), com.bubsgarage.pockethf.core.Resampler.OUT_RATE, 60);
                showMessage(f == null ? "Couldn't start recording" : "Recording 60 s of CW to " + f.getName() + ". Have the other station send a known message.", f == null ? ALERT : HOT);
            }));
        }
        double rxWpm = KbSession.get().cw.wpm();
        choiceDialog("CW SEND SPEED", KbSession.get().cw.speedLocked()
                ? String.format(Locale.US, "The station you're copying is sending about %.0f WPM. Match it or go slower.", rxWpm)
                : "Send at the speed you can copy, or slower.", null, ch);
    }

    // ---------------------------------------------------------------- messages

    private boolean kbReady() {
        if (TxEngine.get().busy()) {
            showMessage("Still sending. Tap HALT to stop.", ALERT);
            return false;
        }
        return readyToTransmitKb();
    }

    /** Same checks as FT8 (callsign, PTT) without touching the FT8 sequencer. */
    private boolean readyToTransmitKb() {
        if (call().isEmpty()) {
            showMessage("Set your callsign first (CONFIG 1)", ALERT);
            return false;
        }
        TxEngine tx = TxEngine.get();
        if (tx.bluetooth() && BtAudio.deviceName(this) == null) {
            showMessage("No Bluetooth radio connected (RADIO 3 is set to Bluetooth)", ALERT);
            return false;
        }
        if (tx.btRadio() && BtRadio.paired(this).isEmpty()) {
            showMessage("No BTech / Radioddity / Vero radio paired (RADIO 3)", ALERT);
            return false;
        }
        if (tx.useRts && !tx.bluetooth() && !tx.btRadio()) {
            if (UsbPtt.find(this) == null) {
                showMessage("DigiRig PTT not found. Plug it in, or set PTT to radio VOX (TRANSMIT 2)", ALERT);
                return false;
            }
            if (!UsbPtt.hasPermission(this)) {
                UsbPtt.requestPermission(this);
                showMessage("Allow USB access for the DigiRig's PTT, then tap again", HOT);
                return false;
            }
            String err = tx.preparePtt();
            if (err != null) {
                showMessage(err, ALERT);
                return false;
            }
        }
        if (!Receiver.get().isRunning()) startWithPermission();
        return true;
    }

    private void sendMacro(String text) {
        if (!kbReady()) return;
        KbSession kb = KbSession.get();
        double hz = kb.modem().tone();
        TxEngine.get().sendText(kb.kind(), text, hz);
        showMessage(String.format(Locale.US, "Sending on %.0f Hz (the tone you're copying)", hz), HOT);
        renderTop();
        maybeOfferLog(text);
    }

    private String them() {
        String t = prefs.getString("kbThem", "");
        String heard = KbSession.get().theirCall(call());
        return !t.isEmpty() ? t : heard.isEmpty() ? "?" : heard;
    }

    private String macroCq() {
        String me = call();
        if (KbSession.get().kind().equals("CW")) return "CQ CQ CQ DE " + me + " " + me + " " + me + " K";
        return "CQ CQ CQ de " + me + " " + me + " " + me + " pse k";
    }

    private void showMacros() {
        String k = KbSession.get().kind();
        boolean cw = k.equals("CW");
        String me = call(), them = them(), g = grid().length() >= 4 ? grid().substring(0, 4).toUpperCase(Locale.US) : "";
        String rst = cw ? "599" : "599";
        List<Choice> ch = new ArrayList<>();
        String[][] m = cw ? new String[][]{
                {"Call CQ", macroCq()},
                {"Answer " + them, them + " DE " + me + " " + me + " K"},
                {"Report", "R " + them + " DE " + me + " GM TNX FER CALL UR RST " + rst + " " + rst + (g.isEmpty() ? "" : " QTH " + g + " " + g) + " HW? " + them + " DE " + me + " K"},
                {"Thanks and 73", "R TNX FER QSO 73 " + them + " DE " + me + " <SK>"},
                {"Repeat please", "AGN AGN? " + them + " DE " + me + " K"},
                {"Slower please", "QRS PSE " + them + " DE " + me + " K"},
        } : new String[][]{
                {"Call CQ", macroCq()},
                {"Answer " + them, them + " " + them + " de " + me + " " + me + " " + me + " k"},
                {"Report", them + " de " + me + " - Thanks for the call. Your RST " + rst + " " + rst + (g.isEmpty() ? "" : ", grid " + g) + ". " + them + " de " + me + " k"},
                {"Thanks and 73", them + " de " + me + " - Thanks for the QSO, 73! " + them + " de " + me + " sk"},
                {"Repeat please", them + " de " + me + " - Sorry, please repeat. " + them + " de " + me + " k"},
        };
        for (String[] e : m) {
            final String text = k.equals("PSK31") ? e[1] : e[1].toUpperCase(Locale.US);
            ch.add(new Choice(e[0], fit(text, 60), false, () -> sendMacro(text)));
        }
        ch.add(new Choice("Their call: " + them, "Change who the messages are for", false, () ->
                textDialog("THEIR CALL", "The station you're working. Leave empty to use the last call heard.",
                        prefs.getString("kbThem", ""), true, 12, v -> {
                            prefs.edit().putString("kbThem", v.trim().toUpperCase(Locale.US)).apply();
                            return true;
                        })));
        ch.add(new Choice("Log this contact", "Save " + them + " to the logbook", false, this::logKbContact));
        ch.add(new Choice("Clear the text", null, false, () -> {
            KbSession.get().clear();
            prefs.edit().putString("kbThem", "").apply();
            render(false);
        }));
        choiceDialog(k + " MESSAGES", "Sent at the tone you're copying (" + Math.round(KbSession.get().modem().tone()) + " Hz).", null, ch);
    }

    private void logKbContact() {
        String them = them().equals("?") ? "" : them();
        textDialog("LOG: CALL", "Their callsign.", them, true, 12, c -> {
            String call = c.trim().toUpperCase(Locale.US);
            if (!call.matches("[A-Z0-9/]{3,12}")) return false;
            textDialog("LOG: REPORTS", "Report you sent, then the one you got, like 599 579.", "599 599", true, 12, r -> {
                String[] p = r.trim().split("\\s+");
                final String sent = p.length > 0 ? p[0] : "", rcvd = p.length > 1 ? p[1] : "";
                textDialog("LOG: THEIR PARK", "Park-to-park? Their park, like US-1234. Leave empty if they're not in a park.", "", true, 9, tp -> {
                    String ref = tp.trim().isEmpty() ? "" : Pota.cleanRef(tp);
                    if (!tp.trim().isEmpty() && ref.isEmpty()) {
                        showMessage("That isn't a park reference (like US-1234)", ALERT);
                        return false;
                    }
                    saveKbQso(call, sent, rcvd, ref);
                    return true;
                });
                return true;
            });
            return true;
        });
    }

    /** The conversation: what's been copied, and what we sent (in the alert colour). */
    private void buildKb(List<TermView.Row> rows) {
        List<KbSession.Seg> segs = KbSession.get().segments();
        String kind = KbSession.get().kind();
        rows.add(new TermView.Row().add(" » ", ALERT).add("you sent", ALERT).add("   ", SEC0).add("copied", SEC0)
                .add("   * = couldn't read", DIM).noPress());
        rows.add(new TermView.Row().noPress());
        if (segs.isEmpty()) {
            String hint = Receiver.get().isRunning()
                    ? "Listening for " + kind + ". Tap a signal on the waterfall to tune to it" + (kind.equals("CW") ? ", or leave it on AUTO and it finds the strongest one." : ".")
                    : "Tap START to listen. Set the radio to " + Bands.kbDialText(kind, bandIndex()) + " MHz USB.";
            for (String w : wrap(hint, COLS - 2)) rows.add(new TermView.Row().add(" " + w, SUB, false).noPress());
            return;
        }
        for (KbSession.Seg sg : segs) {
            String[] lines = sg.text.toString().split("\n", -1);
            for (int li = 0; li < lines.length; li++) {
                String line = lines[li];
                if (li == lines.length - 1 && line.isEmpty()) break;
                List<String> parts = wrapHard(line, COLS - 3);
                for (String w : parts) {
                    TermView.Row r = new TermView.Row();
                    if (sg.tx) r.add(" » ", ALERT).add(w, ALERT, true);
                    else colorWords(r.add("   ", SEC0), w);
                    rows.add(r.noPress());
                }
            }
        }
        rows.add(new TermView.Row().noPress());
    }

    /** Copied text, word by word: your call stands out, POTA is marked, calls already in the log are dimmer. */
    private void colorWords(TermView.Row r, String line) {
        String me = call();
        Set<String> worked = QsoLog.workedCalls(this);
        java.util.regex.Matcher m = java.util.regex.Pattern.compile("[^ ]+| +").matcher(line);
        while (m.find()) {
            String w = m.group();
            String u = w.toUpperCase(Locale.US).replaceAll("[^A-Z0-9/]", "");
            if (!me.isEmpty() && u.equals(me)) r.add(w, HOT, true, true);
            else if (u.equals("POTA")) r.add(w, ALERT, true);
            else if (u.length() >= 3 && worked.contains(u)) r.add(w, SUB, false);
            else r.add(w, SEC0, false);
        }
    }

    /** Word wrap that keeps long runs (CW garble) instead of dropping them. */
    private static List<String> wrapHard(String text, int width) {
        List<String> out = new ArrayList<>();
        if (text.isEmpty()) {
            out.add("");
            return out;
        }
        int i = 0;
        while (i < text.length()) {
            int end = Math.min(text.length(), i + width);
            if (end < text.length()) {
                int sp = text.lastIndexOf(' ', end);
                if (sp > i + width / 2) end = sp + 1;
            }
            out.add(text.substring(i, end));
            i = end;
        }
        return out;
    }

    // ================================================================ typing bar

    private LinearLayout inputBar;
    private EditText input;
    private TextView inputSend;
    private String inputModeShown = "";

    /** One-line box under the text on the waterfall screens: type, then SEND (or the keyboard's send key). */
    private void buildInputBar() {
        inputBar = new LinearLayout(this);
        inputBar.setOrientation(LinearLayout.HORIZONTAL);
        inputBar.setBackgroundColor(Color.BLACK);
        inputBar.setPadding(dp(6), dp(4), dp(6), dp(4));
        input = new EditText(this);
        input.setTypeface(bold);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        input.setSingleLine(true);
        input.setImeOptions(EditorInfo.IME_ACTION_SEND);
        input.setPadding(dp(10), dp(8), dp(10), dp(8));
        input.setOnEditorActionListener((v, actionId, ev) -> {
            if (actionId == EditorInfo.IME_ACTION_SEND || actionId == EditorInfo.IME_ACTION_DONE) {
                sendFromBar();
                return true;
            }
            return false;
        });
        inputSend = new TextView(this);
        inputSend.setTypeface(bold);
        inputSend.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        inputSend.setText("[ SEND ]");
        inputSend.setPadding(dp(10), dp(8), dp(4), dp(8));
        inputSend.setOnClickListener(v -> sendFromBar());
        inputBar.addView(input, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        inputBar.addView(inputSend, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        inputBar.setVisibility(View.GONE);
    }

    private boolean ftScreen() {
        return false;   // the typing box is only on the CW / RTTY / PSK31 screen
    }

    private void updateInputBar() {
        if (inputBar == null) return;
        boolean show = (screen.equals("kb") || screen.equals("js8")) && !call().isEmpty();
        inputBar.setVisibility(show ? View.VISIBLE : View.GONE);
        if (!show) {
            hideKeyboard();
            return;
        }
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(Color.BLACK);
        bg.setStroke(dp(2), theme.color(SEC0));
        input.setBackground(bg);
        input.setTextColor(theme.color(HOT));
        input.setHintTextColor(theme.color(DIM));
        inputSend.setTextColor(theme.color(HOT));
        String m = screen.equals("js8") ? "JS8" + Js8Session.get().selected : ftScreen() ? "FT" : KbSession.get().kind();
        if (m.equals(inputModeShown)) return;
        inputModeShown = m;
        int type = InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS;
        if (m.startsWith("JS8")) {
            String sel = Js8Session.get().selected;
            input.setHint(sel.isEmpty() ? "Type a message (pick a station to send it to them)" : "Message to " + sel);
            input.setFilters(new InputFilter[]{new InputFilter.AllCaps(), new InputFilter.LengthFilter(500)});
            type |= InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS;
        } else if (m.equals("FT")) {
            input.setHint("Free text, 13 letters max");
            input.setFilters(new InputFilter[]{new InputFilter.AllCaps(), new InputFilter.LengthFilter(13)});
            type |= InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS;
        } else if (m.equals("PSK31")) {
            input.setHint("Type a message to send");
            input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(300)});
        } else {
            input.setHint("Type a message to send");
            input.setFilters(new InputFilter[]{new InputFilter.AllCaps(), new InputFilter.LengthFilter(300)});
            type |= InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS;
        }
        input.setInputType(type);
        input.setText(input.getText().toString());   // re-run the filters on what's there
    }

    private void hideKeyboard() {
        InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
        if (imm != null && input != null) imm.hideSoftInputFromWindow(input.getWindowToken(), 0);
    }

    /** SEND: sends what's typed, or opens the keyboard if the box is empty. */
    private void sendFromBar() {
        String t = input.getText().toString().trim();
        if (t.isEmpty()) {
            input.requestFocus();
            InputMethodManager imm = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (imm != null) imm.showSoftInput(input, InputMethodManager.SHOW_IMPLICIT);
            showMessage(ftScreen() ? "Type up to 13 letters, then SEND" : "Type your message, then SEND", HOT);
            return;
        }
        boolean ok;
        if (screen.equals("js8")) {
            ok = sendJs8(t.toUpperCase(Locale.US), Js8Session.get().selected, TxEngine.get().txHz);
        } else if (ftScreen()) {
            ok = sendFreeText(t.toUpperCase(Locale.US));
        } else {
            if (!kbReady()) return;
            sendMacro(KbSession.get().kind().equals("PSK31") ? t : t.toUpperCase(Locale.US));
            ok = true;
        }
        if (ok) {
            input.setText("");
            hideKeyboard();
        }
    }

    private void freeTextDialog() {
        textDialog("FREE TEXT", "Up to 13 of A-Z 0-9 space + - . / ?  Like TNX 73 GL. Sent once, in your next transmit slot.",
                "", true, 13, v -> v.trim().isEmpty() || sendFreeText(v.trim().toUpperCase(Locale.US)));
    }

    /** FT8/FT4 free text: once, in your next transmit slot (the station you're working sets which one). */
    private boolean sendFreeText(String t) {
        if (!t.matches("[A-Z0-9 +\\-./?]{1,13}")) {
            showMessage("FT free text: up to 13 of A-Z 0-9 space + - . / ?", ALERT);
            return false;
        }
        if (com.bubsgarage.pockethf.core.FtxMessage.pack(t, Receiver.get().callHash()) == null) {
            showMessage("That can't be sent in " + mode().label, ALERT);
            return false;
        }
        if (TxEngine.get().busy() && TxEngine.get().kbProgress() >= 0) {
            showMessage("Still sending. Tap HALT to stop.", ALERT);
            return false;
        }
        if (!readyToTransmitKb()) return false;
        TxEngine tx = TxEngine.get();
        Sequencer sq = tx.seq();
        int parity;
        if (sq.active() && sq.parity() >= 0) {
            parity = sq.parity();
        } else {
            long slotMs = mode().slotMillis();
            long utc = Clock.utcNow();
            long cur = Math.floorDiv(utc, slotMs);
            parity = (int) ((utc - cur * slotMs < 300 ? cur : cur + 1) & 1);
        }
        tx.sendFree(t, parity);
        showMessage("\"" + t + "\" goes out in the next " + (parity == 0 ? "even" : "odd") + " slot", HOT);
        renderTop();
        return true;
    }

    /** "STEP 2/3 CALL › R-RPT › 73  wait: RR73": where an FT8/FT4 contact is. */
    private TermView.Row ftStepRow() {
        TxEngine tx = TxEngine.get();
        Sequencer sq = tx.seq();
        String free = tx.pendingFree();
        if (!sq.active()) {
            if (free == null) return null;
            return new TermView.Row().add(" ", SEC0).add(fit("FREE TEXT next slot: " + free, COLS - 2), HOT, true).noPress();
        }
        Sequencer.Step st = sq.step();
        boolean cqPath = st == Sequencer.Step.TX6 || st == Sequencer.Step.TX2 || st == Sequencer.Step.TX4;
        Sequencer.Step[] path = cqPath ? new Sequencer.Step[]{Sequencer.Step.TX6, Sequencer.Step.TX2, Sequencer.Step.TX4}
                : new Sequencer.Step[]{Sequencer.Step.TX1, Sequencer.Step.TX3, Sequencer.Step.TX5};
        int idx = 0;
        for (int i = 0; i < path.length; i++) if (path[i] == st) idx = i;
        TermView.Row r = new TermView.Row().add(String.format(Locale.US, " STEP %d/3 ", idx + 1), SUB, true);
        for (int i = 0; i < path.length; i++) {
            if (i > 0) r.add(" › ", DIM);
            r.add(TxEngine.stepTag(path[i]), i == idx ? HOT : i < idx ? SUB : DIM, i == idx, i == idx);
        }
        String wait;
        switch (st) {
            case TX6: wait = "wait: an answer"; break;
            case TX1: wait = "wait: their report"; break;
            case TX2: wait = "wait: R-report"; break;
            case TX3: wait = "wait: RR73"; break;
            case TX4: wait = "logged · wait: 73"; break;
            case TX5: wait = "logged"; break;
            default: wait = "";
        }
        r.add("  " + fit(wait, Math.max(0, COLS - r.length() - 2)), STN, false);
        r.noPress();
        return r;
    }

    // ================================================================ POTA

    static final String KEY_PARK = "potaPark";            // park being activated, "" at home
    static final String KEY_SPOT_LAST = "potaSpotLast";   // when we last spotted (ms)
    static final String KEY_SPOT_COMMENT = "potaComment";
    private static final int REQ_EXPORT_ACT = 11;
    private List<Sequencer.Qso> pendingExport;
    private String spotKhzKey = "";                       // band+mode the frequency override belongs to
    private double spotKhzOverride = -1;
    private String lastKbLogCall = "";
    private long lastKbLogAt;

    private String park() {
        return prefs.getString(KEY_PARK, "");
    }

    private void setPark(String ref) {
        prefs.edit().putString(KEY_PARK, ref).apply();
        TxEngine.get().myPark = ref;
        showMessage(ref.isEmpty() ? "POTA off: contacts log without a park" : "Activating " + ref
                + ". Every contact logs with it until you turn it off.", HOT);
        render(false);
    }

    private int parkToday() {
        String p = park();
        return p.isEmpty() ? 0 : Pota.todayCount(QsoLog.read(this), p, Clock.utcNow());
    }

    private void showParkMenu() {
        String p = park();
        List<Choice> ch = new ArrayList<>();
        ch.add(new Choice("Type a park reference", "Like US-1234", false, () ->
                textDialog("POTA PARK", "The park you're activating, like US-1234. Find it on pota.app.", p, true, 9, v -> {
                    String r = Pota.cleanRef(v);
                    if (r.isEmpty()) {
                        showMessage("That isn't a park reference (like US-1234)", ALERT);
                        return false;
                    }
                    setPark(r);
                    return true;
                })));
        ch.add(new Choice("Find parks near me", "Uses GPS and POTA's park list", false, this::findParks));
        if (!p.isEmpty()) ch.add(new Choice("Done: not in a park", "Contacts log without a park again", false, () -> setPark("")));
        File list = parkFile();
        String age = list.exists() ? (System.currentTimeMillis() - list.lastModified()) / 86400000L + " days old"
                : haveParkList() ? "built-in list" : "none yet";
        ch.add(new Choice("Load park list from a file", "all_parks_ext.csv from pota.app, copied to the phone · works offline", false, this::pickParkFile));
        if (!offGrid()) ch.add(new Choice("Download the park list", "A few MB, best on Wi-Fi · " + age, false, () -> downloadParks(null)));
        choiceDialog("POTA PARK", p.isEmpty() ? "Set this when you're activating a park." : "Activating " + p + ".", null, ch);
    }

    private File parkFile() {
        return new File(getFilesDir(), "pota_parks.csv");
    }

    private void findParks() {
        if (!Clock.locationPermitted(this)) {
            showMessage("PocketHF needs location permission to find parks (CONFIG 2 > From GPS asks for it)", ALERT);
            return;
        }
        android.location.Location loc = Locator.lastKnown(this);
        if (loc == null) {
            showMessage("No location yet. Turn on location, wait for a fix, then try again.", ALERT);
            return;
        }
        if (haveParkList()) {
            searchParks(loc);
        } else if (offGrid()) {
            showMessage("No park list on the phone yet: TRANSMIT 7 > Load park list from a file", ALERT);
        } else {
            downloadParks(() -> searchParks(loc));
        }
    }

    private void downloadParks(Runnable then) {
        if (blockedOffGrid("downloading the park list (Load park list from a file works offline)")) return;
        showMessage("Downloading POTA's park list…", HOT);
        final String ua = "PocketHF/" + versionName() + " (Android)";
        new Thread(() -> {
            String err = null;
            File part = new File(getFilesDir(), "pota_parks.csv.part");
            try {
                java.net.HttpURLConnection c = (java.net.HttpURLConnection) new java.net.URL(Pota.PARKS_URL).openConnection();
                c.setConnectTimeout(15000);
                c.setReadTimeout(30000);
                c.setRequestProperty("User-Agent", ua);
                if (c.getResponseCode() != 200) throw new IOException("POTA answered " + c.getResponseCode());
                try (java.io.InputStream in = c.getInputStream(); java.io.FileOutputStream out = new java.io.FileOutputStream(part)) {
                    byte[] b = new byte[65536];
                    int n;
                    while ((n = in.read(b)) > 0) out.write(b, 0, n);
                }
                if (part.length() < 1000 || !part.renameTo(parkFile())) throw new IOException("the download came up short");
            } catch (IOException e) {
                err = e.getMessage() == null ? "no internet?" : e.getMessage();
                //noinspection ResultOfMethodCallIgnored
                part.delete();
            }
            final String error = err;
            runOnUiThread(() -> {
                if (error != null) {
                    showMessage("Couldn't get the park list: " + error + ". Type the park in instead.", ALERT);
                    return;
                }
                showMessage("Park list updated", HOT);
                if (then != null) then.run();
            });
        }, "pota-parks").start();
    }

    private void searchParks(android.location.Location loc) {
        final double lat = loc.getLatitude(), lon = loc.getLongitude();
        new Thread(() -> {
            List<Pota.Park> near;
            String err = null;
            try (java.io.InputStream in = parkStream()) {
                if (in == null) throw new IOException("no park list");
                near = Pota.nearest(in, lat, lon, 8);
            } catch (IOException e) {
                near = new ArrayList<>();
                err = e.getMessage();
            }
            final List<Pota.Park> res = near;
            final String error = err;
            runOnUiThread(() -> {
                if (res.isEmpty()) {
                    showMessage("No parks found" + (error == null ? "" : ": " + error) + ". Type the park in instead.", ALERT);
                    return;
                }
                List<Choice> ch = new ArrayList<>();
                for (Pota.Park p : res) {
                    String km = p.km < 10 ? String.format(Locale.US, "%.1f km", p.km) : String.format(Locale.US, "%.0f km", p.km);
                    ch.add(new Choice(pad(p.ref, 9) + km, fit(p.name, 60), p.ref.equals(park()), () -> setPark(p.ref)));
                }
                choiceDialog("PARKS NEAR YOU", "Closest first. Make sure you're inside the park's boundary.", null, ch);
            });
        }, "pota-search").start();
    }

    /** " POTA US-1234 3/10 [ SPOT ME ] 12m": on the waterfall screens while activating. */
    private TermView.Row potaRow() {
        String p = park();
        if (p.isEmpty() || call().isEmpty()) return null;
        int n = parkToday();
        TermView.Row r = new TermView.Row().add(" POTA ", SUB, true).add(p, HOT, true)
                .add(String.format(Locale.US, " %d/%d ", n, Pota.ACTIVATION_QSOS), n >= Pota.ACTIVATION_QSOS ? HOT : SEC0, false);
        if (offGrid()) {
            r.add("off-grid", DIM);
            r.tap = col -> showParkMenu();
            r.noPress();
            return r;
        }
        final int from = r.length();
        r.add("[ SPOT ME ]", HOT, true, true);
        final int to = r.length() - 1;
        long last = prefs.getLong(KEY_SPOT_LAST, 0);
        if (last > 0) {
            long m = (System.currentTimeMillis() - last) / 60000L;
            r.add(m < 60 ? " " + m + "m ago" : m < 1440 ? " " + (m / 60) + "h ago" : "", DIM);
        }
        r.tap = col -> {
            if (col >= from && col <= to) spotMe();
            else showParkMenu();
        };
        r.pressFrom = from;
        r.pressTo = to;
        r.pressTok = SEC0;
        return r;
    }

    /** The mode a spot goes out as, and its frequency in kHz (dial for FT8/FT4; dial + tone otherwise). */
    private String spotMode() {
        return screen.equals("kb") || (Receiver.get().modem() != null && !screen.equals("rx")) ? KbSession.get().kind() : mode().label;
    }

    private double spotKhz(String m) {
        String key = band() + "|" + m;
        if (key.equals(spotKhzKey) && spotKhzOverride > 0) return spotKhzOverride;
        if (m.equals("FT8") || m.equals("FT4")) return Bands.dialKhz(m.equals("FT4") ? Mode.FT4 : Mode.FT8, bandIndex());
        double dial = Bands.kbDialKhz(m, bandIndex());
        if (dial <= 0) return -1;
        return Math.round((dial + KbSession.get().modem(m).tone() / 1000.0) * 10) / 10.0;
    }

    private void spotMe() {
        if (blockedOffGrid("SPOT ME")) return;
        String p = park();
        if (p.isEmpty()) {
            showParkMenu();
            return;
        }
        final String m = spotMode();
        final double khz = spotKhz(m);
        String defComment = m.equals("RTTY") || m.equals("PSK31") ? m + " via PocketHF" : "via PocketHF";
        final String comment = prefs.getString(KEY_SPOT_COMMENT + m, defComment);
        List<Choice> ch = new ArrayList<>();
        if (khz > 0) ch.add(new Choice("Send the spot", null, false, () -> sendSpot(p, khz, m, comment)));
        ch.add(new Choice("Change the frequency", khz > 0 ? "If the radio isn't on " + fmtKhz(khz) : "No usual " + m + " frequency on " + band(),
                false, () -> textDialog("SPOT FREQUENCY", "Your frequency in kHz, like 28074 or 28050.7.",
                        khz > 0 ? fmtKhz(khz) : "", false, 9, v -> {
                            try {
                                double k = Double.parseDouble(v.trim());
                                if (k < 1800 || k > 450000) throw new NumberFormatException();
                                spotKhzKey = band() + "|" + m;
                                spotKhzOverride = k;
                                spotMe();
                                return true;
                            } catch (NumberFormatException e) {
                                showMessage("Type the frequency in kHz, like 28074", ALERT);
                                return false;
                            }
                        })));
        ch.add(new Choice("Change the comment", "\"" + comment + "\"", false, () ->
                textDialog("SPOT COMMENT", "Shown to hunters with your spot, like CQ POTA or QRP 10W.", comment, false, 40, v -> {
                    prefs.edit().putString(KEY_SPOT_COMMENT + m, v.trim()).apply();
                    spotMe();
                    return true;
                })));
        choiceDialog("SPOT ME", call() + " at " + p + " · " + (khz > 0 ? fmtKhz(khz) + " kHz " : "") + Pota.spotMode(m)
                + (Pota.spotMode(m).equals(m) ? "" : " (" + m + ")"), null, ch);
    }

    private static String fmtKhz(double k) {
        return k == Math.rint(k) ? String.format(Locale.US, "%.0f", k) : String.format(Locale.US, "%.1f", k);
    }

    private void sendSpot(String p, double khz, String m, String comment) {
        showMessage("Spotting " + call() + " at " + p + "…", HOT);
        final String me = call(), ua = "PocketHF/" + versionName() + " (Android)";
        new Thread(() -> {
            String err = Pota.postSpot(me, p, khz, m, comment, ua);
            runOnUiThread(() -> {
                if (err == null) {
                    prefs.edit().putLong(KEY_SPOT_LAST, System.currentTimeMillis()).apply();
                    showMessage("Spotted on pota.app: " + p + " " + fmtKhz(khz) + " " + Pota.spotMode(m), HOT);
                } else {
                    showMessage("Spot failed: " + err + ". Try again when you have signal.", ALERT);
                }
                if (onTopScreen()) renderTop();
            });
        }, "pota-spot").start();
    }

    // ---------------------------------------------------------------- one-tap logging for CW / RTTY / PSK31

    /** After you send 73 or SK, offers to log the station you were working. */
    private void maybeOfferLog(String text) {
        String t = " " + text.toUpperCase(Locale.US).replaceAll("[^A-Z0-9<>]+", " ") + " ";
        if (!(t.contains(" 73 ") || t.contains("<SK>") || t.contains(" SK "))) return;
        String them = them();
        if (them.equals("?") || them.isEmpty()) return;
        if (them.equals(lastKbLogCall) && System.currentTimeMillis() - lastKbLogAt < 15 * 60000L) return;
        String kind = KbSession.get().kind();
        List<Choice> ch = new ArrayList<>();
        ch.add(new Choice("Log " + them + " (599 / 599)", band() + " " + kind + (park().isEmpty() ? "" : " · from " + park()), false,
                () -> saveKbQso(them, "599", "599", "")));
        ch.add(new Choice("Change the details first", "Call, reports, their park", false, this::logKbContact));
        ch.add(new Choice("Not now", null, false, () -> { }));
        choiceDialog("LOG THIS CONTACT?", "You sent 73 to " + them + ".", null, ch);
    }

    private void saveKbQso(String call, String sent, String rcvd, String theirPark) {
        Sequencer.Qso q = new Sequencer.Qso();
        q.call = call;
        q.modeName = KbSession.get().kind();
        q.rstSent = sent;
        q.rstRcvd = rcvd;
        q.startUtc = q.endUtc = Clock.utcNow();
        q.band = band();
        q.dialKhz = Bands.kbDialKhz(q.modeName, bandIndex());
        q.txHz = (int) Math.round(KbSession.get().modem().tone());
        q.myCall = call();
        q.myGrid = grid();
        q.myPark = park();
        q.theirPark = theirPark;
        QsoLog.append(this, q);
        lastKbLogCall = call;
        lastKbLogAt = System.currentTimeMillis();
        prefs.edit().putString("kbThem", "").apply();
        String pota = park().isEmpty() ? "" : String.format(Locale.US, " · %d/%d at %s", parkToday(), Pota.ACTIVATION_QSOS, park());
        showMessage("Logged " + call + " (" + q.modeName + " " + sent + "/" + rcvd + ")" + pota, HOT);
        if (onTopScreen()) renderTop();
    }

    // ---------------------------------------------------------------- POTA export

    private void exportActivationMenu() {
        List<Pota.Activation> acts = Pota.activations(QsoLog.read(this));
        if (acts.isEmpty()) {
            showMessage("No park contacts yet. Set your park (TRANSMIT 7) before you start.", ALERT);
            return;
        }
        List<Choice> ch = new ArrayList<>();
        for (int i = 0; i < Math.min(12, acts.size()); i++) {
            Pota.Activation a = acts.get(i);
            int n = a.qsos.size();
            String d = a.date.substring(0, 4) + "-" + a.date.substring(4, 6) + "-" + a.date.substring(6);
            ch.add(new Choice(pad(a.park, 9) + d + String.format(Locale.US, " %3d QSO%s", n, n == 1 ? "" : "s"),
                    n >= Pota.ACTIVATION_QSOS ? "Activated" : (Pota.ACTIVATION_QSOS - n) + " short of the 10 for an activation",
                    false, () -> {
                        pendingExport = a.qsos;
                        String me = a.qsos.get(0).myCall.isEmpty() ? call() : a.qsos.get(0).myCall;
                        Intent it = new Intent(Intent.ACTION_CREATE_DOCUMENT)
                                .addCategory(Intent.CATEGORY_OPENABLE)
                                .setType("application/octet-stream")
                                .putExtra(Intent.EXTRA_TITLE, Pota.fileName(me, a.park, a.date));
                        try {
                            startActivityForResult(it, REQ_EXPORT_ACT);
                        } catch (Exception e) {
                            showMessage("No file picker on this phone", ALERT);
                        }
                    }));
        }
        choiceDialog("EXPORT A POTA ACTIVATION", "One file per park per UTC day, named the way POTA wants. Upload it on pota.app.", null, ch);
    }

    // ================================================================ off grid

    static final String KEY_OFFGRID = "offGrid";
    private static final int REQ_BACKUP = 12, REQ_PARKS = 13;

    private boolean offGrid() {
        return prefs.getBoolean(KEY_OFFGRID, false);
    }

    private void toggleOffGrid() {
        boolean on = !offGrid();
        prefs.edit().putBoolean(KEY_OFFGRID, on).apply();
        if (on && Clock.source().equals(Clock.NTP)) {
            String to = Clock.locationPermitted(this) ? Clock.GPS : Clock.PHONE;
            prefs.edit().putString(KEY_CLOCK, to).apply();
            Clock.setSource(this, to);
        }
        showMessage(on ? "Off-grid: no update checks, internet time or POTA spotting. Everything else works without signal."
                : "Off-grid mode off: internet features are back (only when you use them)", HOT);
        render(false);
    }

    private boolean blockedOffGrid(String what) {
        if (!offGrid()) return false;
        showMessage("Off-grid mode is on: " + what + " needs the internet (CONFIG 10 turns it off)", ALERT);
        return true;
    }

    private void onCalled(String who) {
        showMessage(who.isEmpty() ? "Someone sent your call" : who + " is calling you", HOT);
    }

    // ================================================================ map of stations heard

    static final String KEY_MAP_NEAR = "mapNear";
    private Bitmap mapBmp;

    private static final class Heard {
        String call, grid;
        int snr;
        long at;
        boolean pota;
    }

    /** Stations heard on FT8/FT4 in the last hour that we know a grid for, newest report per call. */
    private List<Heard> heardWithGrids() {
        Map<String, Heard> m = new HashMap<>();
        long since = System.currentTimeMillis() - 3600_000L;
        for (Receiver.Slot s : Receiver.get().history()) {
            if (s.txText != null || s.startUtc < since) continue;
            for (FtxDecoder.Decode d : s.decodes) {
                String[] t = d.text.replace("<", "").replace(">", "").split(" ");
                if (t.length < 2) continue;
                String who, g = null;
                boolean hasGrid = t.length >= 3 && Grid.valid(t[t.length - 1]) && !t[t.length - 1].equals("RR73");
                if (t[0].equals("CQ")) who = hasGrid ? t[t.length - 2] : t[t.length - 1];
                else who = t[1];
                if (hasGrid) g = t[t.length - 1];
                if (g == null) g = gridOf.get(who);
                if (g == null || who.equals(call())) continue;
                Heard h = m.get(who);
                if (h == null) m.put(who, h = new Heard());
                if (h.at > s.startUtc) continue;
                h.call = who;
                h.grid = g;
                h.snr = d.snr;
                h.at = s.startUtc;
                h.pota = h.pota || d.text.startsWith("CQ POTA ");
            }
        }
        return new ArrayList<>(m.values());
    }

    private void buildMap(List<TermView.Row> rows, List<TermView.Img> imgs) {
        boolean near = prefs.getBoolean(KEY_MAP_NEAR, false);
        List<Heard> heard = heardWithGrids();
        pageHeader(rows, imgs, "MAP", heard.size() + " station" + (heard.size() == 1 ? "" : "s") + " heard in the last hour");
        double[] me = grid().isEmpty() ? null : Grid.center(grid());
        Set<String> worked = QsoLog.workedCalls(this);
        List<WorldMap.Dot> dots = new ArrayList<>();
        for (Heard h : heard) {
            double[] p = Grid.center(h.grid);
            if (p == null) continue;
            int col = h.pota ? theme.color(ALERT) : worked.contains(h.call) ? theme.color(DIM) : theme.color(HOT);
            dots.add(new WorldMap.Dot(p[0], p[1], col, h.pota));
        }
        double cLat = 0, cLon = 0, span = 360;
        if (near && me != null) {
            cLat = me[0];
            cLon = me[1];
            span = 70;
        }
        mapBmp = WorldMap.draw(this, mapBmp, cLat, cLon, span, Color.BLACK, theme.color(SEC0), theme.color(FRAME) & 0x60FFFFFF,
                dots, me == null ? Double.NaN : me[0], me == null ? Double.NaN : me[1], theme.color(STN));
        TermView.Row t = new TermView.Row().add(" ", SEC0)
                .add(near ? " WORLD " : "[WORLD]", near ? DIM : HOT, true, !near).add(" ", SEC0)
                .add(near ? "[NEAR ME]" : " NEAR ME ", near ? HOT : DIM, true, near);
        t.add("  ●heard ", HOT).add("●worked ", DIM).add("●POTA", ALERT);   // 40 columns in all: fits the 44-wide screen
        t.tap = col -> {
            boolean wantNear = col >= 9 && col <= 17;
            if (col <= 17 && wantNear != prefs.getBoolean(KEY_MAP_NEAR, false)) {
                if (wantNear && grid().isEmpty()) {
                    showMessage("Set your grid (CONFIG 2) to zoom in around you", ALERT);
                    return;
                }
                prefs.edit().putBoolean(KEY_MAP_NEAR, wantNear).apply();
                render(false);
            }
        };
        t.pressTok = SEC0;
        t.noPress();
        rows.add(t);
        int mapRows = 12;
        imgs.add(new TermView.Img(mapBmp, 1, rows.size(), COLS - 2, mapRows));
        for (int i = 0; i < mapRows; i++) rows.add(new TermView.Row().noPress());
        if (me == null) rows.add(new TermView.Row().add(" Set your grid (CONFIG 2) to see yourself (+) and distances.", DIM).noPress());
        rows.add(new TermView.Row().noPress());

        List<TermView.Row> c = new ArrayList<>();
        if (heard.isEmpty()) {
            for (String w : wrap("Nothing yet. Stations show up here as FT8 and FT4 decodes come in with a grid square "
                    + "(CQs and first calls carry one).", W)) c.add(new TermView.Row().add(w, SUB, false).noPress());
        } else {
            for (Heard h : heard) h.at = me == null ? 0 : Grid.km(grid(), h.grid);   // reuse: distance for sorting
            heard.sort((a, b) -> Long.compare(b.at, a.at));
            c.add(new TermView.Row().add(pad("CALL", 10) + pad("GRID", 6) + pad("KM", 7) + pad("DIR", 5) + "SNR", SUB).noPress());
            for (int i = 0; i < Math.min(60, heard.size()); i++) {
                Heard h = heard.get(i);
                String km = me == null ? "-" : String.format(Locale.US, "%,d", h.at);
                String dir = me == null ? "-" : Grid.bearing(grid(), h.grid) + "°";
                String line = pad(fit(h.call, 9), 10) + pad(fit(h.grid, 4), 6) + pad(km, 7) + pad(dir, 5) + String.format(Locale.US, "%+d", h.snr);
                int tok = h.pota ? ALERT : worked.contains(h.call) ? DIM : SEC0;
                c.add(new TermView.Row().add(fit(line + (h.pota ? " POTA" : worked.contains(h.call) ? " ✓" : ""), W + 1), tok, false).noPress());
            }
        }
        c.add(new TermView.Row().noPress());
        frame(rows, c);
    }

    // ================================================================ backup folder & park list file

    private void pickBackupFolder() {
        try {
            startActivityForResult(new Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), REQ_BACKUP);
        } catch (Exception e) {
            showMessage("No folder picker on this phone", ALERT);
        }
    }

    private void backupNow() {
        if (prefs.getString(QsoLog.KEY_BACKUP_TREE, "").isEmpty()) {
            pickBackupFolder();
            return;
        }
        String err = QsoLog.backup(this);
        showMessage(err == null ? "Log backed up" : "Backup failed: " + err + ". Pick the folder again.", err == null ? HOT : ALERT);
        render(false);
    }

    private void pickParkFile() {
        Intent i = new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*")
                .putExtra(Intent.EXTRA_MIME_TYPES, new String[]{"text/csv", "text/comma-separated-values", "text/plain", "application/octet-stream"});
        try {
            startActivityForResult(i, REQ_PARKS);
        } catch (Exception e) {
            showMessage("No file picker on this phone", ALERT);
        }
    }

    /** The park list: one loaded or downloaded into the app, else one built into the app, else null. */
    private java.io.InputStream parkStream() throws IOException {
        File f = parkFile();
        if (f.exists()) return new java.io.FileInputStream(f);
        try {
            return getAssets().open("pota_parks.csv");
        } catch (IOException e) {
            return null;
        }
    }

    private boolean haveParkList() {
        if (parkFile().exists()) return true;
        try (java.io.InputStream in = getAssets().open("pota_parks.csv")) {
            return in != null;
        } catch (IOException e) {
            return false;
        }
    }

    /** Handles the folder / file pickers for the backup and the park list. Returns true if it was one of them. */
    private boolean offGridResult(int requestCode, int resultCode, Intent data) {
        if (requestCode != REQ_BACKUP && requestCode != REQ_PARKS) return false;
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return true;
        Uri u = data.getData();
        if (requestCode == REQ_BACKUP) {
            try {
                getContentResolver().takePersistableUriPermission(u,
                        Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            } catch (Exception ignored) {
            }
            prefs.edit().putString(QsoLog.KEY_BACKUP_TREE, u.toString()).remove(QsoLog.KEY_BACKUP_DOC).apply();
            String err = QsoLog.backup(this);
            showMessage(err == null ? "Backup folder set. The log is copied there after every contact." : "Backup failed: " + err, err == null ? HOT : ALERT);
            render(false);
        } else {
            File part = new File(getFilesDir(), "pota_parks.csv.part");
            try (java.io.InputStream in = getContentResolver().openInputStream(u);
                 java.io.FileOutputStream out = new java.io.FileOutputStream(part)) {
                if (in == null) throw new IOException("can't read it");
                byte[] b = new byte[65536];
                int n;
                while ((n = in.read(b)) > 0) out.write(b, 0, n);
            } catch (IOException e) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
                showMessage("Couldn't read that file: " + e.getMessage(), ALERT);
                return true;
            }
            // make sure it really is POTA's list before keeping it
            try (java.io.InputStream in = new java.io.FileInputStream(part)) {
                Pota.nearest(in, 0, 0, 1);
            } catch (IOException e) {
                //noinspection ResultOfMethodCallIgnored
                part.delete();
                showMessage("That isn't POTA's park list (all_parks_ext.csv)", ALERT);
                return true;
            }
            if (!part.renameTo(parkFile())) {
                showMessage("Couldn't save the park list", ALERT);
                return true;
            }
            showMessage("Park list loaded. Find parks near me now works with no signal.", HOT);
        }
        return true;
    }

    // ================================================================ updates

    /** Newest version on GitHub if it's newer than this one, else "". */
    private String updateVersion() {
        String v = prefs.getString(KEY_UPD_VER, "");
        return !v.isEmpty() && UpdateCheck.isNewer(v, versionName()) ? v : "";
    }

    /** Asks GitHub in the background. Manual checks report every result; daily ones stay quiet unless there's news. */
    private void checkForUpdates(boolean manual) {
        if (updChecking) return;
        if (offGrid()) {
            if (manual) blockedOffGrid("checking for updates");
            return;
        }
        updChecking = true;
        if (manual) {
            showMessage("Checking GitHub for updates...", HOT);
            render(false);
        }
        final String ua = "PocketHF/" + versionName() + " (Android)";
        new Thread(() -> {
            UpdateCheck.Release r = null;
            String err = null;
            try {
                r = UpdateCheck.fetchLatest(REPO, ua);
            } catch (Exception e) {
                err = e.getMessage() == null ? "no internet?" : e.getMessage();
            }
            final UpdateCheck.Release rel = r;
            final String error = err;
            runOnUiThread(() -> {
                updChecking = false;
                if (isFinishing() || isDestroyed()) return;
                if (rel != null) {
                    boolean wasNew = !updateVersion().equals(rel.version) || updateVersion().isEmpty();
                    prefs.edit().putLong(KEY_UPD_LAST, System.currentTimeMillis())
                            .putString(KEY_UPD_VER, rel.version).putString(KEY_UPD_APK, rel.apkUrl)
                            .putString(KEY_UPD_PAGE, rel.page).putString(KEY_UPD_NOTES, rel.notes).apply();
                    if (!updateVersion().isEmpty()) {
                        if (manual || wasNew) showMessage("PocketHF v" + rel.version + " is out: CONFIG 8", ALERT);
                        if (manual && !screen.equals("update")) {
                            go("update");
                            return;
                        }
                    } else if (manual) {
                        showMessage("You're up to date (v" + versionName() + ")", HOT);
                    }
                } else {
                    // don't ask again for a day even if it failed (no repo yet, offline), unless asked
                    prefs.edit().putLong(KEY_UPD_LAST, System.currentTimeMillis()).apply();
                    if (manual) showMessage("Couldn't check: " + error, ALERT);
                }
                if (!booting) render(false);
            });
        }, "update-check").start();
    }

    /** Download / progress / install rows for the update page (from APRS2TAK 1.5.3). */
    private void addDownloadRows(List<TermView.Row> c, String v, String apk) {
        boolean same = v.equals(dlVer);
        if (dlState == DL_RUNNING && same) {
            int pct = dlTotal > 0 ? (int) Math.min(100, dlDone * 100 / dlTotal) : -1;
            c.add(new TermView.Row().add("Downloading v" + v + "  ", SEC0)
                    .add(pct >= 0 ? pct + "%" : UpdateDownload.size(dlDone), HOT, true).noPress());
            int bw = W - 2, fill = pct >= 0 ? pct * bw / 100 : 0;
            c.add(new TermView.Row().add(rep('█', fill), HOT).add(rep('─', bw - fill), DIM).noPress());
            if (dlTotal > 0) c.add(new TermView.Row()
                    .add(UpdateDownload.size(dlDone) + " of " + UpdateDownload.size(dlTotal), SUB).noPress());
            c.add(new TermView.Row().noPress());
            c.add(button("Cancel download", DIM, () -> {
                if (dlCancel != null) dlCancel.set(true);
            }));
        } else if (dlState == DL_READY && same) {
            c.add(button("Install v" + v, HOT, this::installUpdate));
        } else {
            boolean failed = dlState == DL_FAILED && same;
            if (failed) {
                addWrapped(c, "Download failed: " + dlError, "! ", ALERT, ALERT, true);
                c.add(new TermView.Row());
            }
            c.add(button((failed ? "Try again: " : "") + "Download & install v" + v, HOT,
                    () -> startUpdateDownload(v, apk)));
            if (failed) c.add(button("Download in the browser instead", SEC0, () -> {
                showMessage("When it's downloaded, open it and tap Update", HOT);
                openUrl(apk);
            }));
        }
    }

    private File updateDir() {
        return new File(getCacheDir(), UpdateFileProvider.DIR);
    }

    private void clearUpdateFiles() {
        File[] old = updateDir().listFiles();
        if (old != null) for (File f : old) //noinspection ResultOfMethodCallIgnored
            f.delete();
    }

    /** Downloads the update APK into the app's own storage, then opens Android's installer. */
    private void startUpdateDownload(String ver, String url) {
        if (dlState == DL_RUNNING) return;
        clearUpdateFiles();
        File dir = updateDir();
        //noinspection ResultOfMethodCallIgnored
        dir.mkdirs();
        final File dest = new File(dir, "PocketHF-" + ver + ".apk");
        final AtomicBoolean cancel = new AtomicBoolean(false);
        dlVer = ver;
        dlDone = 0;
        dlTotal = -1;
        dlError = "";
        dlFile = dest;
        dlCancel = cancel;
        dlState = DL_RUNNING;
        showMessage("Downloading PocketHF v" + ver + "…", HOT);
        render(false);
        final String ua = "PocketHF/" + versionName() + " (Android)";
        new Thread(() -> {
            String err = null;
            try {
                UpdateDownload.download(url, dest, ua, (done, total) -> runOnUiThread(() -> {
                    if (dlCancel != cancel) return;
                    dlDone = done;
                    dlTotal = total;
                    long now = System.currentTimeMillis();
                    if (screen.equals("update") && now - dlLastDraw > 250) {
                        dlLastDraw = now;
                        render(false);
                    }
                }), cancel);
                err = checkApk(dest);
            } catch (IOException e) {
                err = e.getMessage() == null ? "no internet?" : e.getMessage();
            }
            final String error = err;
            runOnUiThread(() -> {
                if (dlCancel != cancel) return;
                if (cancel.get()) {
                    dlState = DL_IDLE;
                    //noinspection ResultOfMethodCallIgnored
                    dest.delete();
                    showMessage("Download cancelled", DIM);
                } else if (error != null) {
                    dlState = DL_FAILED;
                    dlError = error;
                    //noinspection ResultOfMethodCallIgnored
                    dest.delete();
                    showMessage("Update download failed", ALERT);
                } else {
                    dlState = DL_READY;
                    installUpdate();
                }
                if (!isFinishing() && !booting) render(false);
            });
        }, "update-download").start();
    }

    /** Makes sure the download really is a newer PocketHF before offering it. Returns a problem, or null. */
    private String checkApk(File f) {
        PackageInfo pi = getPackageManager().getPackageArchiveInfo(f.getPath(), 0);
        if (pi == null) return "the file isn't a working app";
        if (!getPackageName().equals(pi.packageName)) return "the file isn't PocketHF";
        String v = pi.versionName == null ? "" : pi.versionName;
        if (!UpdateCheck.isNewer(v, versionName())) return "the file (v" + v + ") isn't newer than this one";
        return null;
    }

    /** Hands the downloaded APK to Android's installer, asking for install permission first if needed. */
    private void installUpdate() {
        if (dlFile == null || !dlFile.exists()) {
            dlState = DL_IDLE;
            showMessage("The download is gone. Download it again.", ALERT);
            render(false);
            return;
        }
        if (!getPackageManager().canRequestPackageInstalls()) {
            installPending = true;
            showMessage("Turn on Allow from this source, then come back", ALERT);
            try {
                startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                        Uri.parse("package:" + getPackageName())));
            } catch (Exception e) {
                showMessage("Allow PocketHF to install apps in Android Settings", ALERT);
            }
            return;
        }
        installPending = false;
        try {
            Uri uri = UpdateFileProvider.uriFor(this, dlFile);
            Intent i = new Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, "application/vnd.android.package-archive")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION | Intent.FLAG_ACTIVITY_NEW_TASK);
            showMessage("Tap Update to install v" + dlVer, HOT);
            startActivity(i);
        } catch (Exception e) {
            dlState = DL_FAILED;
            dlError = "couldn't open Android's installer";
            render(false);
        }
    }

    private void buildUpdate(List<TermView.Row> rows, List<TermView.Img> imgs) {
        String v = updateVersion();
        pageHeader(rows, imgs, "UPDATE", v.isEmpty() ? "You have the newest version"
                : "v" + v + " is out · you have v" + versionName());
        List<TermView.Row> c = new ArrayList<>();
        c.add(new TermView.Row().noPress());
        if (v.isEmpty()) {
            c.add(new TermView.Row().add("PocketHF v" + versionName() + " is the latest release.", SEC0).noPress());
            c.add(new TermView.Row().noPress());
            c.add(button("Check again", HOT, () -> checkForUpdates(true)));
        } else {
            final String apk = prefs.getString(KEY_UPD_APK, ""), page = prefs.getString(KEY_UPD_PAGE, "");
            if (!apk.isEmpty()) addDownloadRows(c, v, apk);
            c.add(button("Release page on GitHub", SEC0, () -> openUrl(page.isEmpty()
                    ? "https://github.com/" + REPO + "/releases/latest" : page)));
            final String ver = v;
            c.add(button("Not now", DIM, () -> {
                prefs.edit().putString(KEY_UPD_SKIP, ver).apply();
                onBackPressed();
            }));
            c.add(new TermView.Row().noPress());
            addWrapped(c, "Your settings stay put: the new version installs over this one.", "· ", HOT, SUB, false);
            addWrapped(c, "The first time, Android asks you to allow PocketHF to install apps. Turn on "
                    + "Allow from this source, then come back.", "· ", HOT, SUB, false);
            String notes = prefs.getString(KEY_UPD_NOTES, "");
            if (!notes.isEmpty()) {
                c.add(new TermView.Row().noPress());
                c.add(new TermView.Row().add("WHAT'S NEW", HOT, true).noPress());
                for (String l : notes.split("\n")) {
                    l = l.replace("**", "").replace("`", "").trim();
                    if (l.isEmpty()) continue;
                    if (l.startsWith("#")) c.add(new TermView.Row().add(fit(l.replaceAll("^#+\\s*", ""), W), SUB, true).noPress());
                    else if (l.startsWith("- ") || l.startsWith("* ")) addWrapped(c, l.substring(2), "· ", HOT, SEC0, false);
                    else for (String w : wrap(l, W)) c.add(new TermView.Row().add(w, SEC0).noPress());
                }
            }
        }
        c.add(new TermView.Row().noPress());
        for (TermView.Row r : c) if (r.tap == null) r.noPress();
        frame(rows, c);
    }

    // ================================================================ small helpers

    private String versionName() {
        try {
            String v = getPackageManager().getPackageInfo(getPackageName(), 0).versionName;
            return v == null ? "?" : v;
        } catch (PackageManager.NameNotFoundException e) {
            return "?";
        }
    }

    private int dp(int v) {
        return (int) TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    private static String utcClock() {
        SimpleDateFormat f = new SimpleDateFormat("'UTC' HH:mm:ss  EEE MMM dd", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(Clock.utcNow())).toUpperCase(Locale.US);
    }

    private static String utcTime() {
        SimpleDateFormat f = new SimpleDateFormat("'UTC' HH:mm:ss", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(Clock.utcNow()));
    }

    private static String slotTime(long utc) {
        SimpleDateFormat f = new SimpleDateFormat("HH:mm:ss", Locale.US);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return f.format(new Date(utc));
    }

    private static String localClock() {
        return new SimpleDateFormat("h:mm a z", Locale.US).format(new Date(Clock.utcNow()));
    }

    private static String shortAge(long ms) {
        long s = Math.max(0, ms / 1000);
        if (s < 60) return s + "s";
        if (s < 3600) return (s / 60) + "m";
        return (s / 3600) + "h";
    }

    /** 10-cell meter: █ filled, ░ empty, like Go Bag Command. */
    private static String bar(int percent) {
        int n = Math.max(0, Math.min(10, (percent + 5) / 10));
        return rep('█', n) + rep('░', 10 - n);
    }

    private static String spaces(int n) {
        return rep(' ', n);
    }

    private static String rep(char c, int n) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < n; i++) sb.append(c);
        return sb.toString();
    }

    private static String fit(String s, int n) {
        if (s == null) return "";
        return s.length() <= n ? s : s.substring(0, Math.max(0, n));
    }

    private static String pad(String s, int n) {
        StringBuilder sb = new StringBuilder(fit(s, n));
        while (sb.length() < n) sb.append(' ');
        return sb.toString();
    }

    private static TermView.Row indent(int n) {
        return new TermView.Row().add(spaces(n), SEC0);
    }

    private static TermView.Row center(String text, int tok, boolean bold) {
        String t = fit(text, COLS);
        return new TermView.Row().add(spaces(Math.max(0, (COLS - t.length()) / 2)), tok).add(t, tok, bold);
    }

    private static TermView.Row label(String name) {
        return new TermView.Row().add(pad(name, 10), SEC0);
    }

    private static void panel(List<TermView.Row> rows, String title, int sec, List<TermView.Row> content) {
        rows.add(new TermView.Row().add("╭─ " + title + " " + rep('─', COLS - title.length() - 5) + "╮", sec));
        for (TermView.Row c : content) {
            TermView.Row r = new TermView.Row().add("│ ", sec);
            r.spans.addAll(c.spans);
            r.add(spaces(Math.max(0, COLS - 3 - c.length())), sec).add("│", sec);
            r.noPress();
            rows.add(r);
        }
        rows.add(new TermView.Row().add("╰" + rep('─', COLS - 2) + "╯", sec));
    }

    private static void section(List<TermView.Row> rows, int sec, char letter, String title, List<TermView.Row> items) {
        String head = "╭─ [" + letter + "] " + title + " ";
        rows.add(new TermView.Row().add("╭─ [", sec).add(String.valueOf(letter), HOT)
                .add("] " + title + " " + rep('─', COLS - head.length() - 1) + "╮", sec));
        rows.addAll(items);
        rows.add(new TermView.Row().add("╰" + rep('─', COLS - 2) + "╯", sec));
    }

    private static TermView.Row item(int sec, int n, String name, int nameTok, String tag, int tagTok, TermView.Tap tap) {
        int inner = COLS - 2;
        String right = (tag == null || tag.isEmpty()) ? " " : " " + tag + " ";
        String nm = "] " + name;
        int used = 4 + 1 + nm.length() + right.length();
        TermView.Row r = new TermView.Row().add("│", sec)
                .add("   [", nameTok, false)
                .add(String.valueOf(n % 10), HOT)
                .add(nm + spaces(Math.max(0, inner - used)), nameTok, false)
                .add(right, tagTok)
                .add("│", sec);
        r.tap = tap;
        r.pressFrom = 1;
        r.pressTo = COLS - 1;
        r.pressTok = sec;
        return r;
    }

    static List<String> wrap(String text, int width) {
        List<String> out = new ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String word : text.split(" ")) {
            if (word.isEmpty()) continue;
            while (word.length() > width) {
                if (line.length() > 0) {
                    out.add(line.toString());
                    line.setLength(0);
                }
                out.add(word.substring(0, width));
                word = word.substring(width);
            }
            if (line.length() == 0) line.append(word);
            else if (line.length() + 1 + word.length() <= width) line.append(' ').append(word);
            else {
                out.add(line.toString());
                line.setLength(0);
                line.append(word);
            }
        }
        if (line.length() > 0 || out.isEmpty()) out.add(line.toString());
        return out;
    }
}
