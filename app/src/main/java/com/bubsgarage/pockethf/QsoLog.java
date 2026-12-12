package com.bubsgarage.pockethf;

import android.content.Context;

import com.bubsgarage.pockethf.core.Adif;
import com.bubsgarage.pockethf.core.Sequencer;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;

import android.content.ContentResolver;
import android.content.SharedPreferences;
import android.net.Uri;
import android.provider.DocumentsContract;

/** The logbook: an ADIF file in the app's private storage, appended as contacts finish. */
final class QsoLog {
    private static final String FILE = "pockethf-log.adi";

    private QsoLog() {}

    private static File file(Context c) {
        return new File(c.getFilesDir(), FILE);
    }

    static synchronized void append(Context c, Sequencer.Qso q) {
        File f = file(c);
        try (FileOutputStream out = new FileOutputStream(f, true)) {
            if (f.length() == 0) out.write(Adif.header(version(c)).getBytes(StandardCharsets.UTF_8));
            out.write(Adif.record(q).getBytes(StandardCharsets.UTF_8));
        } catch (IOException ignored) {
        }
        worked = null;
        backup(c);
    }

    // ------------------------------------------------------------ worked before

    private static Set<String> worked, workedGrids;

    /** Calls already in the log (upper case). */
    static synchronized Set<String> workedCalls(Context c) {
        if (worked == null) index(c);
        return worked;
    }

    /** 4-character grids already in the log (upper case). */
    static synchronized Set<String> workedGrids(Context c) {
        if (worked == null) index(c);
        return workedGrids;
    }

    private static void index(Context c) {
        Set<String> w = new HashSet<>(), g = new HashSet<>();
        for (Sequencer.Qso q : read(c)) {
            w.add(q.call.toUpperCase(Locale.US));
            if (q.grid.length() >= 4) g.add(q.grid.substring(0, 4).toUpperCase(Locale.US));
        }
        worked = w;
        workedGrids = g;
    }

    // ------------------------------------------------------------ backup copy to a folder you picked

    static final String KEY_BACKUP_TREE = "backupTree", KEY_BACKUP_DOC = "backupDoc", KEY_BACKUP_AT = "backupAt";
    private static final String BACKUP_NAME = "PocketHF-log-backup.adi";

    /** Writes the whole log to the backup folder (if one is set). Returns an error or null. */
    static synchronized String backup(Context c) {
        SharedPreferences p = c.getSharedPreferences(MainActivity.PREFS, Context.MODE_PRIVATE);
        String tree = p.getString(KEY_BACKUP_TREE, "");
        if (tree.isEmpty()) return null;
        ContentResolver cr = c.getContentResolver();
        String doc = p.getString(KEY_BACKUP_DOC, "");
        for (int attempt = 0; attempt < 2; attempt++) {
            try {
                if (doc.isEmpty()) {
                    Uri t = Uri.parse(tree);
                    Uri dir = DocumentsContract.buildDocumentUriUsingTree(t, DocumentsContract.getTreeDocumentId(t));
                    Uri made = DocumentsContract.createDocument(cr, dir, "application/octet-stream", BACKUP_NAME);
                    if (made == null) return "couldn't create the backup file";
                    doc = made.toString();
                    p.edit().putString(KEY_BACKUP_DOC, doc).apply();
                }
                try (OutputStream out = cr.openOutputStream(Uri.parse(doc), "wt")) {
                    if (out == null) throw new IOException("can't write");
                    export(c, out);
                }
                p.edit().putLong(KEY_BACKUP_AT, System.currentTimeMillis()).apply();
                return null;
            } catch (Exception e) {
                // the file was deleted or moved: make a new one once
                doc = "";
                p.edit().remove(KEY_BACKUP_DOC).apply();
                if (attempt == 1) return e.getMessage() == null ? "backup folder not available" : e.getMessage();
            }
        }
        return null;
    }

    static synchronized List<Sequencer.Qso> read(Context c) {
        File f = file(c);
        if (!f.exists()) return new ArrayList<>();
        try {
            return Adif.parse(new String(Files.readAllBytes(f.toPath()), StandardCharsets.UTF_8));
        } catch (IOException e) {
            return new ArrayList<>();
        }
    }

    /** Copies the whole log to out (a file the user picked). */
    static synchronized void export(Context c, OutputStream out) throws IOException {
        File f = file(c);
        if (f.exists()) out.write(Files.readAllBytes(f.toPath()));
        else out.write(Adif.header(version(c)).getBytes(StandardCharsets.UTF_8));
    }

    /** Writes just these contacts as an ADIF file (one POTA activation). */
    static void exportList(Context c, List<Sequencer.Qso> qsos, OutputStream out) throws IOException {
        StringBuilder sb = new StringBuilder(Adif.header(version(c)));
        for (Sequencer.Qso q : qsos) sb.append(Adif.record(q));
        out.write(sb.toString().getBytes(StandardCharsets.UTF_8));
    }

    static synchronized void clear(Context c) {
        worked = null;
        //noinspection ResultOfMethodCallIgnored
        file(c).delete();
    }

    private static String version(Context c) {
        try {
            String v = c.getPackageManager().getPackageInfo(c.getPackageName(), 0).versionName;
            return v == null ? "?" : v;
        } catch (Exception e) {
            return "?";
        }
    }
}
