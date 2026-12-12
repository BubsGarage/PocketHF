package com.bubsgarage.pockethf;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

/**
 * Hands a downloaded update APK to Android's installer as a content:// link
 * (content://com.bubsgarage.pockethf.files/updates/PocketHF-x.apk). Does the job of androidx's
 * FileProvider for this one folder, so PocketHF needs no libraries. Read-only, not exported:
 * the installer can only read a file because the intent grants it permission for that link.
 */
public final class UpdateFileProvider extends ContentProvider {
    static final String DIR = "updates";

    @Override
    public boolean onCreate() {
        return true;
    }

    /** content:// link for a file in cacheDir/updates. */
    static Uri uriFor(android.content.Context c, File f) {
        return new Uri.Builder().scheme("content").authority(c.getPackageName() + ".files")
                .appendPath(DIR).appendPath(f.getName()).build();
    }

    private File fileFor(Uri uri) throws FileNotFoundException {
        if (getContext() == null || uri.getPathSegments().size() != 2 || !DIR.equals(uri.getPathSegments().get(0))) {
            throw new FileNotFoundException("not an update file");
        }
        File dir = new File(getContext().getCacheDir(), DIR);
        File f = new File(dir, uri.getPathSegments().get(1));
        try {
            // no ../ tricks: the file must really be inside the updates folder
            if (!f.getCanonicalFile().getParentFile().equals(dir.getCanonicalFile())) throw new FileNotFoundException("outside updates");
        } catch (IOException e) {
            throw new FileNotFoundException("bad path");
        }
        if (!f.isFile()) throw new FileNotFoundException("no such update file");
        return f;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (mode != null && !mode.equals("r")) throw new SecurityException("read only");
        return ParcelFileDescriptor.open(fileFor(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override
    public String getType(Uri uri) {
        return "application/vnd.android.package-archive";
    }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] selectionArgs, String sortOrder) {
        File f;
        try {
            f = fileFor(uri);
        } catch (FileNotFoundException e) {
            return null;
        }
        String[] cols = projection != null ? projection : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor c = new MatrixCursor(cols, 1);
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) row[i] = f.getName();
            else if (OpenableColumns.SIZE.equals(cols[i])) row[i] = f.length();
        }
        c.addRow(row);
        return c;
    }

    @Override
    public Uri insert(Uri uri, ContentValues values) {
        throw new UnsupportedOperationException("read only");
    }

    @Override
    public int delete(Uri uri, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("read only");
    }

    @Override
    public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        throw new UnsupportedOperationException("read only");
    }
}
