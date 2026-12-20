package com.ninebot.lab;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;

/** 比对 GitHub 最新 Release 与本机版本。 */
final class UpdateChecker {

    private static final String API = "https://api.github.com/repos/Anmoeny/NinebotLab/releases/latest";
    /** api.github.com 在国内常连不上，这个镜像清单由发版脚本一起提交，作为兜底。 */
    private static final String MIRROR =
            "https://cdn.jsdelivr.net/gh/Anmoeny/NinebotLab@main/releases/latest.json";
    /** jsDelivr 的 @main 快照经常滞后，raw 直链总是最新的，放在最后一档兜底。 */
    private static final String RAW =
            "https://raw.githubusercontent.com/Anmoeny/NinebotLab/main/releases/latest.json";
    private static final String PREFS = "ninebot_lab_update";
    private static final String KEY_IGNORED = "ignored_tag";
    private static final String KEY_SEEN = "seen_tag";
    private static final String UA = "NinebotLab-Android";

    /** 最新可用版本；为 null 表示没有待提示的更新。 */
    private static volatile Release pending;

    private UpdateChecker() { }

    static final class Release {
        String tag = "";
        String version = "";
        String notes = "";
        String apkUrl = "";
        String apkFallbackUrl = "";
        String apkName = "";
        long apkSize;
    }

    interface Callback {
        /** 成功时 release 非空、error 为 null；失败时相反。 */
        void onResult(Release release, String error);
    }

    static void check(final Context context, final Callback callback) {
        final Context app = context.getApplicationContext();
        new Thread(() -> {
            Release release = null;
            String error = null;
            try {
                release = fetch();
            } catch (Exception failure) {
                try {
                    release = fetchMirror(MIRROR);
                } catch (Exception mirrorFailure) {
                    try {
                        release = fetchMirror(RAW);
                    } catch (Exception rawFailure) {
                        error = failure.getMessage() == null ? "网络异常" : failure.getMessage();
                    }
                }
            }
            if (release != null && !isNewer(release.version)) {
                release = null;
            }
            if (release != null) {
                pending = release;
                markSeen(app, release.tag);
            } else if (error == null) {
                pending = null;
            }
            final Release result = release;
            final String message = error;
            if (callback != null) {
                MainThread.run(callback, result, message);
            }
        }, "update-check").start();
    }

    private static final class MainThread {
        static void run(final Callback callback, final Release release, final String error) {
            new android.os.Handler(android.os.Looper.getMainLooper())
                    .post(() -> callback.onResult(release, error));
        }
    }

    private static Release fetch() throws Exception {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(API).openConnection();
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(10000);
            connection.setRequestProperty("User-Agent", UA);
            connection.setRequestProperty("Accept", "application/vnd.github+json");
            int code = connection.getResponseCode();
            if (code != 200) throw new Exception("GitHub 返回 " + code);
            StringBuilder raw = new StringBuilder();
            try (InputStream stream = connection.getInputStream();
                 BufferedReader reader = new BufferedReader(
                         new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) raw.append(line).append('\n');
            }
            JSONObject root = new JSONObject(raw.toString());
            Release release = new Release();
            release.tag = root.optString("tag_name", "");
            release.version = release.tag.startsWith("v") ? release.tag.substring(1) : release.tag;
            release.notes = root.optString("body", "");
            JSONArray assets = root.optJSONArray("assets");
            if (assets != null) {
                for (int index = 0; index < assets.length(); index++) {
                    JSONObject asset = assets.optJSONObject(index);
                    if (asset == null) continue;
                    String name = asset.optString("name", "");
                    if (!name.toLowerCase(java.util.Locale.US).endsWith(".apk")) continue;
                    release.apkUrl = asset.optString("browser_download_url", "");
                    release.apkName = name;
                    release.apkSize = asset.optLong("size", 0);
                    break;
                }
            }
            if (release.version.isEmpty()) throw new Exception("Release 缺少版本号");
            if (release.apkUrl.isEmpty()) throw new Exception("该 Release 没有 APK");
            release.apkFallbackUrl = "https://cdn.jsdelivr.net/gh/Anmoeny/NinebotLab@main/releases/"
                    + release.apkName;
            return release;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    /** 兜底清单（jsDelivr 或 raw），字段由发版脚本写入。 */
    private static Release fetchMirror(String url) throws Exception {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(8000);
            connection.setReadTimeout(10000);
            connection.setRequestProperty("User-Agent", UA);
            int code = connection.getResponseCode();
            if (code != 200) throw new Exception("镜像返回 " + code);
            StringBuilder raw = new StringBuilder();
            try (InputStream stream = connection.getInputStream();
                 BufferedReader reader = new BufferedReader(
                         new InputStreamReader(stream, StandardCharsets.UTF_8))) {
                String line;
                while ((line = reader.readLine()) != null) raw.append(line).append('\n');
            }
            JSONObject root = new JSONObject(raw.toString());
            Release release = new Release();
            release.tag = root.optString("tag", "");
            release.version = root.optString("version", "");
            release.notes = root.optString("notes", "");
            release.apkUrl = root.optString("apk_url", "");
            release.apkFallbackUrl = root.optString("apk_mirror", "");
            release.apkName = root.optString("apk_name", "");
            release.apkSize = root.optLong("apk_size", 0);
            if (release.version.isEmpty() || (release.apkUrl.isEmpty() && release.apkFallbackUrl.isEmpty())) {
                throw new Exception("镜像清单不完整");
            }
            return release;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    /** 1.5.10 与 1.5.9 → true；1.5.22 与 1.5.22 → false。 */
    static boolean isNewer(String version) {
        int[] remote = parse(version);
        int[] local = parse(BuildConfig.VERSION_NAME);
        for (int index = 0; index < 3; index++) {
            if (remote[index] != local[index]) return remote[index] > local[index];
        }
        return false;
    }

    private static int[] parse(String version) {
        int[] parts = new int[]{0, 0, 0};
        if (version == null) return parts;
        String cleaned = version.trim();
        if (cleaned.startsWith("v") || cleaned.startsWith("V")) cleaned = cleaned.substring(1);
        String[] chunks = cleaned.split("\\.");
        for (int index = 0; index < parts.length && index < chunks.length; index++) {
            try {
                parts[index] = Integer.parseInt(chunks[index].replaceAll("[^0-9].*$", ""));
            } catch (NumberFormatException ignored) {
                parts[index] = 0;
            }
        }
        return parts;
    }

    // ------------------------------------------------------------- 记忆与红点

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static boolean isIgnored(Context context, String tag) {
        return tag != null && tag.equals(prefs(context).getString(KEY_IGNORED, ""));
    }

    /** 用户选择稍后 / 取消：这个版本不再提示。 */
    static void ignore(Context context, String tag) {
        prefs(context).edit().putString(KEY_IGNORED, tag).putString(KEY_SEEN, tag).apply();
        pending = null;
    }

    private static void markSeen(Context context, String tag) {
        prefs(context).edit().putString(KEY_SEEN, tag).apply();
    }

    static boolean hasBadge(Context context) {
        Release release = pending;
        return release != null && !isIgnored(context, release.tag);
    }

    /** 进过「关于」页就把红点清掉。 */
    static void clearBadge(Context context) {
        Release release = pending;
        if (release != null) markSeen(context, release.tag);
        pending = null;
    }

    static String currentVersion() {
        return BuildConfig.VERSION_NAME;
    }
}
