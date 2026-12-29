package dev.huoying.captureapp;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;

/** Small internal cache provider used instead of adding an external update SDK. */
public final class FileProvider extends ContentProvider {
    private static final String AUTHORITY = BuildConfig.APPLICATION_ID + ".fileprovider";

    static Uri uriForFile(android.content.Context context, File file) throws IOException {
        File root = new File(context.getCacheDir(), "updates").getCanonicalFile();
        File target = file.getCanonicalFile();
        if (!target.getPath().startsWith(root.getPath() + File.separator)) {
            throw new IOException("APK is outside update cache");
        }
        return new Uri.Builder().scheme("content").authority(AUTHORITY)
                .appendPath("updates").appendPath(target.getName()).build();
    }

    @Override public boolean onCreate() { return true; }
    @Override public String getType(Uri uri) { return "application/vnd.android.package-archive"; }
    @Override public int delete(Uri uri, String selection, String[] args) { return 0; }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { return 0; }
    @Override public Uri insert(Uri uri, ContentValues values) { return null; }

    @Override
    public Cursor query(Uri uri, String[] projection, String selection, String[] args, String sortOrder) {
        File file = resolve(uri);
        String[] columns = projection == null ? new String[]{"_display_name", "_size"} : projection;
        MatrixCursor cursor = new MatrixCursor(columns, 1);
        Object[] values = new Object[columns.length];
        for (int i = 0; i < columns.length; i++) {
            values[i] = switch (columns[i]) {
                case "_display_name" -> file.getName();
                case "_size" -> file.length();
                default -> null;
            };
        }
        cursor.addRow(values);
        return cursor;
    }

    @Override
    public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        if (!"r".equals(mode)) throw new FileNotFoundException("read-only provider");
        return ParcelFileDescriptor.open(resolve(uri), ParcelFileDescriptor.MODE_READ_ONLY);
    }

    private File resolve(Uri uri) {
        if (!"content".equals(uri.getScheme()) || !AUTHORITY.equals(uri.getAuthority())
                || uri.getPathSegments().size() != 2 || !"updates".equals(uri.getPathSegments().get(0))) {
            throw new IllegalArgumentException("invalid update URI");
        }
        File root = new File(requireContext().getCacheDir(), "updates");
        File file = new File(root, uri.getPathSegments().get(1));
        try {
            File canonicalRoot = root.getCanonicalFile();
            File canonical = file.getCanonicalFile();
            if (!canonical.getPath().startsWith(canonicalRoot.getPath() + File.separator)) {
                throw new IllegalArgumentException("path escapes update cache");
            }
            if (!canonical.isFile()) throw new IllegalArgumentException("update file missing");
            return canonical;
        } catch (IOException error) {
            throw new IllegalArgumentException("cannot resolve update file", error);
        }
    }
}
