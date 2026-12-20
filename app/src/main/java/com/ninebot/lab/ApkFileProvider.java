package com.ninebot.lab;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.List;

/**
 * 只读的 APK 分发 provider：项目不带 AndroidX，用不上 androidx 的 FileProvider，
 * 这里给系统安装器提供一个 content:// 入口。
 */
public final class ApkFileProvider extends ContentProvider {

    private static final String AUTHORITY = "com.ninebot.lab.apk";

    static Uri uriFor(Context context, File apk) {
        return Uri.parse("content://" + AUTHORITY + "/" + Uri.encode(apk.getName()));
    }

    /** 导出目录（cache/export），用来把日志包丢给系统分享。 */
    static File exportDir(Context context) {
        File dir = new File(context.getCacheDir(), "export");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    /** content://…/firmware/<文件名>：下载文件夹里的固件。 */
    static Uri firmwareUri(Context context, File file) {
        return Uri.parse("content://" + AUTHORITY + "/firmware/" + Uri.encode(file.getName()));
    }

    static String firmwareMime(String name) {
        String lower = name == null ? "" : name.toLowerCase(java.util.Locale.US);
        if (lower.endsWith(".bin")) return "application/octet-stream";
        if (lower.endsWith(".zip")) return "application/zip";
        return "*/*";
    }

    /** content://…/share/<文件名>：分享导出文件用。 */
    static Uri shareUri(Context context, File file) {
        return Uri.parse("content://" + AUTHORITY + "/share/" + Uri.encode(file.getName()));
    }

    private File resolve(Uri uri) {
        List<String> segments = uri.getPathSegments();
        if (segments.size() == 2 && "firmware".equals(segments.get(0))) {
            String name = segments.get(1);
            if (name == null || name.contains("..") || name.contains("/")) return null;
            return new File(FirmwareRepository.dir(getContext()), name);
        }
        if (segments.size() == 2 && "share".equals(segments.get(0))) {
            String name = segments.get(1);
            if (name == null || name.contains("..")) return null;
            return new File(exportDir(getContext()), name);
        }
        String name = uri.getLastPathSegment();
        if (name == null) return null;
        if (name.contains("/") || name.contains("..")) return null;
        return new File(UpdateInstaller.dir(getContext()), name);
    }

    @Override public boolean onCreate() {
        return true;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        File file = resolve(uri);
        if (file == null || !file.isFile()) throw new FileNotFoundException(String.valueOf(uri));
        return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public String getType(Uri uri) {
        String name = uri.getLastPathSegment();
        if (name != null) {
            String lower = name.toLowerCase(java.util.Locale.US);
            if (lower.endsWith(".zip")) return "application/zip";
            if (lower.endsWith(".log") || lower.endsWith(".txt")) return "text/plain";
            if (lower.endsWith(".bin")) return "application/octet-stream";
        }
        return "application/vnd.android.package-archive";
    }

    @Override public Cursor query(Uri uri, String[] projection, String selection,
                                  String[] selectionArgs, String sortOrder) {
        // 不少文件管理器/分享目标靠 query 拿大小，返回 null 会显示成 0 B
        File file = resolve(uri);
        String[] columns = projection != null && projection.length > 0
                ? projection
                : new String[]{android.provider.OpenableColumns.DISPLAY_NAME,
                android.provider.OpenableColumns.SIZE, "_size"};
        android.database.MatrixCursor cursor =
                new android.database.MatrixCursor(columns);
        if (file == null) return cursor;
        android.database.MatrixCursor.RowBuilder row = cursor.newRow();
        for (String column : columns) {
            if (column == null) continue;
            if (android.provider.OpenableColumns.DISPLAY_NAME.equals(column)
                    || "_display_name".equals(column)) {
                row.add(file.getName());
            } else if (android.provider.OpenableColumns.SIZE.equals(column)
                    || "_size".equals(column)) {
                row.add(file.length());
            } else {
                row.add(null);
            }
        }
        return cursor;
    }

    @Override public Uri insert(Uri uri, ContentValues values) {
        return null;
    }

    @Override public int delete(Uri uri, String selection, String[] selectionArgs) {
        return 0;
    }

    @Override public int update(Uri uri, ContentValues values, String selection, String[] selectionArgs) {
        return 0;
    }
}
