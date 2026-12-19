package com.ninebot.lab;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** 下载 Release 里的 APK 并交给系统安装器。 */
final class UpdateInstaller {

    private static final String MIME = "application/vnd.android.package-archive";

    /** 已下载但因为没给「安装未知应用」权限而挂起的包，回到前台时再试。 */
    static File pendingApk;

    private static volatile boolean cancelled;

    static void cancelDownload() {
        cancelled = true;
    }

    private UpdateInstaller() { }

    interface Progress {
        void onProgress(int percent, long done, long total);
    }

    interface Done {
        void onDone(File apk);
        void onError(String message);
    }

    static File dir(Context context) {
        File base = context.getExternalFilesDir("updates");
        if (base == null) base = new File(context.getCacheDir(), "updates");
        if (!base.isDirectory() && !base.mkdirs()) base = context.getCacheDir();
        return base;
    }

    static File file(Context context, String version) {
        return new File(dir(context), "NinebotLab-" + version + ".apk");
    }

    static void download(final Context context, final UpdateChecker.Release release,
                         final Progress progress, final Done done) {
        final Context app = context.getApplicationContext();
        new Thread(() -> {
            File target = file(app, release.version);
            File temp = new File(target.getPath() + ".part");
            cancelled = false;
            HttpURLConnection connection = null;
            try {
                try {
                    connection = open(release.apkUrl);
                } catch (Exception primary) {
                    if (release.apkFallbackUrl == null || release.apkFallbackUrl.isEmpty()) throw primary;
                    connection = open(release.apkFallbackUrl);
                }
                long total = connection.getContentLength() > 0
                        ? connection.getContentLength() : release.apkSize;
                try (InputStream stream = connection.getInputStream();
                     FileOutputStream out = new FileOutputStream(temp)) {
                    byte[] buffer = new byte[32 * 1024];
                    long done0 = 0;
                    int last = -1;
                    int read;
                    while ((read = stream.read(buffer)) > 0) {
                        if (cancelled) throw new Exception("已取消");
                        out.write(buffer, 0, read);
                        done0 += read;
                        if (total > 0) {
                            int percent = (int) Math.min(100, done0 * 100L / total);
                            if (percent != last) {
                                last = percent;
                                int value = percent;
                                long bytes = done0;
                                long size = total;
                                post(() -> progress.onProgress(value, bytes, size));
                            }
                        }
                    }
                    out.flush();
                }
                if (temp.length() <= 0) throw new Exception("下载结果为空");
                if (release.apkSize > 0 && temp.length() != release.apkSize) {
                    throw new Exception("大小不符：" + temp.length() + " / " + release.apkSize);
                }
                if (target.exists() && !target.delete()) throw new Exception("无法覆盖旧安装包");
                if (!temp.renameTo(target)) throw new Exception("无法写入安装包");
                post(() -> done.onDone(target));
            } catch (Exception error) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
                String message = error.getMessage() == null ? "下载失败" : error.getMessage();
                post(() -> done.onError(message));
            } finally {
                if (connection != null) connection.disconnect();
            }
        }, "update-download").start();
    }

    private static HttpURLConnection open(String url) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new java.net.URL(url).openConnection();
        connection.setConnectTimeout(10000);
        connection.setReadTimeout(20000);
        connection.setInstanceFollowRedirects(true);
        connection.setRequestProperty("User-Agent", "NinebotLab-Android");
        int code = connection.getResponseCode();
        if (code != 200) {
            connection.disconnect();
            throw new Exception("HTTP " + code);
        }
        return connection;
    }

    private static void post(Runnable action) {
        new android.os.Handler(android.os.Looper.getMainLooper()).post(action);
    }

    static boolean canInstall(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return true;
        return context.getPackageManager().canRequestPackageInstalls();
    }

    static void openInstallPermission(Activity activity) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        try {
            Intent intent = new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:" + activity.getPackageName()));
            activity.startActivity(intent);
        } catch (Exception ignored) {
            try {
                activity.startActivity(new Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES));
            } catch (Exception ignoredAgain) {
            }
        }
    }

    /** @return true 表示已把安装界面拉起。 */
    static boolean install(Activity activity, File apk) {
        if (apk == null || !apk.isFile()) return false;
        if (!canInstall(activity)) {
            pendingApk = apk;
            return false;
        }
        pendingApk = null;
        Uri uri = ApkFileProvider.uriFor(activity, apk);
        Intent intent = new Intent(Intent.ACTION_VIEW);
        intent.setDataAndType(uri, MIME);
        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
        try {
            activity.startActivity(intent);
            return true;
        } catch (Exception error) {
            return false;
        }
    }

    /** 从设置页回来时补一次安装。 */
    static void resumePending(Activity activity) {
        File apk = pendingApk;
        if (apk == null || !apk.isFile()) return;
        if (!canInstall(activity)) return;
        install(activity, apk);
    }
}
