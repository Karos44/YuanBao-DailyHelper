package local.yuanbao.helper;

import android.content.*;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.File;
import java.io.FileNotFoundException;

/** Minimal zero-dependency ContentProvider exposing only the downloaded update APK for Android 7+ package installer. */
public final class ApkFileProvider extends ContentProvider {
    static final String AUTHORITY = "local.yuanbao.helper.apkprovider";
    static final String FILE_NAME = "update.apk";

    static Uri uriForUpdateApk() {
        return new Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(FILE_NAME).build();
    }

    static File updateApkFile(Context c) {
        return new File(c.getCacheDir(), FILE_NAME);
    }

    @Override public boolean onCreate() { return true; }

    @Override public String getType(Uri uri) {
        return "application/vnd.android.package-archive";
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        Context c = getContext();
        if (c == null || uri == null || !FILE_NAME.equals(uri.getLastPathSegment())) {
            throw new FileNotFoundException("Unsupported update URI");
        }
        File f = updateApkFile(c);
        if (!f.exists()) throw new FileNotFoundException("Update APK not found");
        return ParcelFileDescriptor.open(f, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri uri, String[] projection, String sel, String[] selArgs, String sort) {
        Context c = getContext();
        File f = c != null ? updateApkFile(c) : null;
        String[] cols = projection != null ? projection : new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE};
        MatrixCursor mc = new MatrixCursor(cols, 1);
        Object[] row = new Object[cols.length];
        for (int i = 0; i < cols.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(cols[i])) row[i] = FILE_NAME;
            else if (OpenableColumns.SIZE.equals(cols[i])) row[i] = (f != null && f.exists()) ? f.length() : 0L;
        }
        mc.addRow(row);
        return mc;
    }

    @Override public Uri insert(Uri uri, ContentValues values) { return null; }
    @Override public int delete(Uri uri, String sel, String[] args) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String sel, String[] args) { return 0; }
}
