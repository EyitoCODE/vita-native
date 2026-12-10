package dev.vitanative.library;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.regex.Pattern;

/** Shares only a verified update APK through a temporary read grant to Android's installer. */
public final class UpdateApkProvider extends ContentProvider {
    static final String MIME = "application/vnd.android.package-archive";
    private static final Pattern NAME = Pattern.compile("[a-f0-9]{64}\\.apk");

    static File directory(Context context) { return new File(context.getCacheDir(), "release-updates"); }

    static File file(Context context, String name) {
        return name != null && NAME.matcher(name).matches() ? new File(directory(context), name) : null;
    }

    static Uri uri(Context context, File file) {
        return new Uri.Builder().scheme("content").authority(context.getPackageName() + ".updates")
                .appendPath(file.getName()).build();
    }

    private File resolve(Uri uri) {
        return uri.getPathSegments().size() == 1 ? file(getContext(), uri.getLastPathSegment()) : null;
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { return resolve(uri) == null ? null : MIME; }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File target = resolve(uri);
        if (!"r".equals(mode) || target == null || !target.isFile()) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(target, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sortOrder) {
        String[] columns = projection == null
                ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : projection;
        MatrixCursor result = new MatrixCursor(columns);
        File target = resolve(uri);
        if (target == null || !target.isFile()) return result;
        Object[] row = new Object[columns.length];
        for (int i = 0; i < columns.length; i++) {
            row[i] = switch (columns[i]) {
                case OpenableColumns.DISPLAY_NAME -> "vita-native-update.apk";
                case OpenableColumns.SIZE -> target.length();
                default -> null;
            };
        }
        result.addRow(row);
        return result;
    }

    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) {
        throw new UnsupportedOperationException();
    }
}
