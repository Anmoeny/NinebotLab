package com.ninebot.lab;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Index and download the firmware files that live in the upstream repo's
 * {@code app/src/main/assets} folder, and keep them under app data.
 */
final class FirmwareRepository {
    private static final String PREFS = "ninebot_lab_firmware_index";
    private static final String KEY_LIST = "list_v1";
    private static final String KEY_TIME = "time_v1";
    private static final String ASSET_TAG = "/app/src/main/assets/";
    private static final String REPO = "EVWD1337/NinebotDebug";
    private static final String ATOM_FEED =
            "https://github.com/EVWD1337/NinebotDebug/commits/main.atom";
    private static final String JSDELIVR_INDEX =
            "https://data.jsdelivr.com/v1/package/gh/EVWD1337/NinebotDebug@main/flat";
    private static final String[] CDN_HOSTS = {
            "https://cdn.jsdelivr.net",
            "https://fastly.jsdelivr.net",
            "https://gcore.jsdelivr.net",
            "https://testingcf.jsdelivr.net"};
    private static final String GITHUB_TREE_HTML =
            "https://github.com/EVWD1337/NinebotDebug/tree/main/app/src/main/assets";
    private static final String GITHUB_INDEX =
            "https://api.github.com/repos/EVWD1337/NinebotDebug/contents/app/src/main/assets";
    private static final String JSDELIVR_FILE =
            "https://cdn.jsdelivr.net/gh/EVWD1337/NinebotDebug@main/app/src/main/assets/";
    private static final String RAW_FILE =
            "https://raw.githubusercontent.com/EVWD1337/NinebotDebug/main/app/src/main/assets/";
    private static final String USER_AGENT = "NinebotLab/1.5";
    private static final String KEY_SHA = "sha_v1";

    /** 最近一次解析到的 main 提交号；用它取索引可绕开 CDN 对 @main 的陈旧快照。 */
    private static volatile String resolvedSha = "";

    private FirmwareRepository() {
    }

    static final class Entry {
        final String name;
        final long size;
        /** 上游给的展示文本（如 427.76 KB）；没有精确字节时用它。 */
        final String label;

        Entry(String name, long size) {
            this(name, size, "");
        }

        Entry(String name, long size, String label) {
            this.name = name;
            this.size = size;
            this.label = label == null ? "" : label;
        }

        String displaySize() {
            if (this.size > 0) return sizeLabel(this.size);
            return this.label.isEmpty() ? "—" : this.label;
        }

        String primaryUrl() {
            return cdnUrl(0, versionTag());
        }

        String branchUrl() {
            return cdnUrl(1, "main");
        }

        String fallbackUrl() {
            return RAW_FILE + encode(this.name);
        }

        String cdnUrl(int hostIndex, String tag) {
            return CDN_HOSTS[hostIndex] + "/gh/" + REPO + "@" + tag + ASSET_TAG + encode(this.name);
        }
    }

    interface Progress {
        void onProgress(int percent);

        void onDone(File file);

        void onError(Exception error);
    }

    static File dir(Context context) {
        File dir = new File(context.getFilesDir(), "firmware");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    static File file(Context context, String name) {
        return new File(dir(context), name);
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static List<Entry> cached(Context context) {
        List<Entry> list = new ArrayList<>();
        try {
            String raw = prefs(context).getString(KEY_LIST, "");
            if (raw == null || raw.isEmpty()) return list;
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                String name = item.optString("n");
                if (name.isEmpty()) continue;
                list.add(new Entry(name, item.optLong("s"), item.optString("l")));
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    static long cachedAt(Context context) {
        return prefs(context).getLong(KEY_TIME, 0L);
    }

    static void prefetch(Context context) {
        final Context app = context.getApplicationContext();
        new Thread(() -> {
            try {
                refresh(app);
            } catch (Exception ignored) {
            }
        }, "firmware-prefetch").start();
    }

    /** 最近一次成功刷新用的来源，页面用来显示诊断信息。 */
    static volatile String lastSource = "";

    static synchronized List<Entry> refresh(Context context) throws Exception {
        Exception failure = null;
        List<Entry> cached = cached(context);

        // 1) CDN 目录页：跟着 @main 的实时文件走，不会像 data API 那样缓存分支快照；逐个镜像试
        for (int host = 0; host < CDN_HOSTS.length; host++) {
            try {
                List<Entry> parsed = parseCdnListing(
                        fetch(CDN_HOSTS[host] + "/gh/" + REPO + "@main" + ASSET_TAG, 25000));
                if (!parsed.isEmpty()) {
                    lastSource = "CDN 目录" + (host == 0 ? "" : " #" + host);
                    store(context, parsed, "");
                    return parsed;
                }
            } catch (Exception error) {
                failure = error;
            }
        }

        // 2) 按 main 的最新提交号要清单（data API 的分支快照会陈旧，按提交号才是即时的）
        String sha = resolveHead(context);
        if (!sha.isEmpty()) {
            try {
                List<Entry> parsed = parseJsDelivr(fetch(jsDelivrIndex(sha), 30000));
                if (!parsed.isEmpty()) {
                    lastSource = "清单@" + sha.substring(0, 7);
                    store(context, parsed, sha);
                    return parsed;
                }
            } catch (Exception error) {
                failure = error;
            }
        }

        // 2) 退：分支快照（可能落后上游若干次提交）
        try {
            List<Entry> parsed = parseJsDelivr(fetch(JSDELIVR_INDEX, 20000));
            if (!parsed.isEmpty()) {
                lastSource = "清单@main（可能滞后）";
                storeGuarded(context, parsed, sha, cached);
                return parsed;
            }
        } catch (Exception error) {
            if (failure == null) failure = error;
        }

        // 3) 退：GitHub Contents API（未认证常被限流）
        try {
            List<Entry> parsed = parseGitHub(fetch(GITHUB_INDEX, 20000));
            if (!parsed.isEmpty()) {
                lastSource = "GitHub API";
                storeGuarded(context, parsed, sha, cached);
                return parsed;
            }
        } catch (Exception error) {
            if (failure == null) failure = error;
        }

        // 4) 退：解析 GitHub 目录页内嵌 JSON（没有 size，显示为 —）
        try {
            List<Entry> parsed = parseGitHubHtml(fetch(GITHUB_TREE_HTML, 25000));
            if (!parsed.isEmpty()) {
                lastSource = "GitHub 目录页";
                storeGuarded(context, parsed, sha, cached);
                return parsed;
            }
        } catch (Exception error) {
            if (failure == null) failure = error;
        }

        if (failure != null) throw failure;
        throw new Exception("远端没有可用的 .bin 固件");
    }

    private static String jsDelivrIndex(String sha) {
        return "https://data.jsdelivr.com/v1/package/gh/" + REPO + "@" + sha + "/flat";
    }

    private static String versionTag() {
        String sha = resolvedSha;
        return sha == null || sha.isEmpty() ? "main" : sha;
    }

    private static String resolveHead(Context context) {
        String cached = prefs(context).getString(KEY_SHA, "");
        try {
            String feed = fetch(ATOM_FEED, 12000);
            java.util.regex.Matcher matcher =
                    java.util.regex.Pattern.compile("Grit::Commit/([0-9a-f]{40})").matcher(feed);
            if (matcher.find()) {
                resolvedSha = matcher.group(1);
                prefs(context).edit().putString(KEY_SHA, resolvedSha).apply();
                return resolvedSha;
            }
        } catch (Exception ignored) {
        }
        if (cached != null && !cached.isEmpty()) resolvedSha = cached;
        return resolvedSha == null ? "" : resolvedSha;
    }

    /** 较弱来源的清单如果比缓存还少，说明它落后了，宁可保留缓存。 */
    private static void storeGuarded(Context context, List<Entry> list, String sha, List<Entry> cached)
            throws Exception {
        if (cached != null && !cached.isEmpty() && list.size() < cached.size()) {
            throw new Exception("该来源只有 " + list.size() + " 项，少于缓存 " + cached.size() + " 项");
        }
        store(context, list, sha);
    }

    private static void store(Context context, List<Entry> list, String sha) throws Exception {
        JSONArray array = new JSONArray();
        for (Entry entry : list) {
            JSONObject item = new JSONObject();
            item.put("n", entry.name);
            item.put("s", entry.size);
            item.put("l", entry.label);
            array.put(item);
        }
        SharedPreferences.Editor editor = prefs(context).edit()
                .putString(KEY_LIST, array.toString())
                .putLong(KEY_TIME, System.currentTimeMillis());
        if (sha != null && !sha.isEmpty()) editor.putString(KEY_SHA, sha);
        editor.apply();
    }

    private static List<Entry> parseJsDelivr(String json) throws Exception {
        JSONArray files = new JSONObject(json).optJSONArray("files");
        List<Entry> list = new ArrayList<>();
        if (files == null) return list;
        for (int i = 0; i < files.length(); i++) {
            JSONObject item = files.optJSONObject(i);
            if (item == null) continue;
            String path = item.optString("name");
            int index = path.indexOf(ASSET_TAG);
            if (index < 0) continue;
            String name = path.substring(index + ASSET_TAG.length());
            if (name.contains("/") || !name.toLowerCase(Locale.US).endsWith(".bin")) continue;
            list.add(new Entry(name, item.optLong("size")));
        }
        sort(list);
        return list;
    }

    private static List<Entry> parseGitHub(String json) throws Exception {
        JSONArray array = new JSONArray(json);
        List<Entry> list = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            String type = item.optString("type");
            if (!"file".equals(type)) continue;
            String name = item.optString("name");
            if (!name.toLowerCase(Locale.US).endsWith(".bin")) continue;
            list.add(new Entry(name, item.optLong("size")));
        }
        sort(list);
        return list;
    }

    /** jsDelivr 的目录页：<a href=".../assets/x.bin">x.bin</a> … <td class="size">427.76 KB</td>。 */
    private static List<Entry> parseCdnListing(String html) {
        List<Entry> list = new ArrayList<>();
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
                "href=\"[^\"]*/app/src/main/assets/([^\"<>/]+\\.bin)\"[\\s\\S]{0,300}?<td class=\"size\">([^<]*)</td>")
                .matcher(html);
        while (matcher.find()) {
            String name = matcher.group(1);
            if (!seen.add(name)) continue;
            list.add(new Entry(name, 0L, matcher.group(2).trim()));
        }
        sort(list);
        return list;
    }

    /** GitHub 目录页里 react-app 的 embeddedData 带着当前条目表，没有文件大小。 */
    private static List<Entry> parseGitHubHtml(String html) throws Exception {
        List<Entry> list = new ArrayList<>();
        java.util.regex.Matcher block = java.util.regex.Pattern.compile(
                "<script type=\"application/json\" data-target=\"react-app\\.embeddedData\">(.*?)</script>",
                java.util.regex.Pattern.DOTALL).matcher(html);
        if (!block.find()) return list;
        JSONObject payload = new JSONObject(block.group(1)).optJSONObject("payload");
        if (payload == null) return list;
        JSONObject route = payload.optJSONObject("codeViewTreeRoute");
        JSONObject tree = route == null ? null : route.optJSONObject("tree");
        JSONArray items = tree == null ? null : tree.optJSONArray("items");
        if (items == null) {
            JSONObject layout = payload.optJSONObject("codeViewFileTreeLayoutRoute");
            JSONObject fileTree = layout == null ? null : layout.optJSONObject("fileTree");
            JSONObject folder = fileTree == null ? null : fileTree.optJSONObject("app/src/main/assets");
            items = folder == null ? null : folder.optJSONArray("items");
        }
        if (items == null) return list;
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            if (!"file".equals(item.optString("contentType"))) continue;
            String name = item.optString("name");
            if (!name.toLowerCase(Locale.US).endsWith(".bin")) continue;
            list.add(new Entry(name, 0L));
        }
        sort(list);
        return list;
    }

    private static void sort(List<Entry> list) {
        Collections.sort(list, new Comparator<Entry>() {
            @Override public int compare(Entry left, Entry right) {
                return left.name.compareToIgnoreCase(right.name);
            }
        });
    }

    static boolean isDownloaded(Context context, String name) {
        File file = file(context, name);
        return file.isFile() && file.length() > 0;
    }

    static List<File> downloaded(Context context) {
        List<File> list = new ArrayList<>();
        File[] files = dir(context).listFiles();
        if (files == null) return list;
        for (File file : files) {
            if (file.isFile() && file.getName().toLowerCase(Locale.US).endsWith(".bin") && file.length() > 0) {
                list.add(file);
            }
        }
        Collections.sort(list, new Comparator<File>() {
            @Override public int compare(File left, File right) {
                return left.getName().compareToIgnoreCase(right.getName());
            }
        });
        return list;
    }

    static void download(Context context, Entry entry, Progress progress) {
        File target = file(context, entry.name);
        try {
            Exception first = null;
            try {
                fetchToFile(entry.primaryUrl(), target, progress);
            } catch (Exception error) {
                first = error;
                try {
                    fetchToFile(entry.branchUrl(), target, progress);
                } catch (Exception second) {
                    try {
                        fetchToFile(entry.cdnUrl(0, "main"), target, progress);
                    } catch (Exception third) {
                        fetchToFile(entry.fallbackUrl(), target, progress);
                    }
                }
            }
            if (!target.isFile() || target.length() == 0) {
                throw first != null ? first : new Exception("下载结果为空");
            }
            if (entry.size > 0 && target.length() != entry.size) {
                throw new Exception("大小不符：" + target.length() + " / " + entry.size);
            }
            progress.onDone(target);
        } catch (Exception error) {
            if (target.exists()) target.delete();
            progress.onError(error);
        }
    }

    private static void fetchToFile(String url, File target, Progress progress) throws Exception {
        HttpURLConnection connection = null;
        File temp = new File(target.getPath() + ".part");
        try {
            connection = (HttpURLConnection) new URL(url).openConnection();
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(20000);
            connection.setRequestProperty("User-Agent", USER_AGENT);
            connection.setInstanceFollowRedirects(true);
            int code = connection.getResponseCode();
            if (code != 200) throw new Exception("HTTP " + code);
            int total = connection.getContentLength();
            try (InputStream in = connection.getInputStream();
                 FileOutputStream out = new FileOutputStream(temp)) {
                byte[] buffer = new byte[16384];
                long written = 0;
                int read;
                int lastPercent = -1;
                while ((read = in.read(buffer)) > 0) {
                    out.write(buffer, 0, read);
                    written += read;
                    if (total > 0) {
                        int percent = (int) (written * 100L / total);
                        if (percent != lastPercent) {
                            lastPercent = percent;
                            progress.onProgress(percent);
                        }
                    }
                }
                out.flush();
            }
            if (temp.length() == 0) throw new Exception("下载内容为空");
            if (target.exists()) target.delete();
            if (!temp.renameTo(target)) throw new Exception("写入失败");
        } finally {
            if (connection != null) connection.disconnect();
            if (temp.exists()) temp.delete();
        }
    }

    private static String fetch(String url, int timeoutMs) throws Exception {
        HttpURLConnection connection = (HttpURLConnection) new URL(url).openConnection();
        connection.setConnectTimeout(timeoutMs);
        connection.setReadTimeout(timeoutMs);
        connection.setRequestProperty("User-Agent", USER_AGENT);
        connection.setRequestProperty("Accept", "application/json");
        try {
            int code = connection.getResponseCode();
            if (code != 200) throw new Exception("HTTP " + code);
            try (InputStream in = connection.getInputStream()) {
                java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
                byte[] buffer = new byte[8192];
                int read;
                while ((read = in.read(buffer)) > 0) out.write(buffer, 0, read);
                return out.toString("UTF-8");
            }
        } finally {
            connection.disconnect();
        }
    }

    private static String encode(String name) {
        try {
            return URLEncoder.encode(name, "UTF-8").replace("+", "%20");
        } catch (Exception error) {
            return name;
        }
    }

    static String sizeLabel(long bytes) {
        if (bytes <= 0) return "—";
        if (bytes >= 1024 * 1024) return String.format(Locale.US, "%.2f MB", bytes / 1048576.0);
        return String.format(Locale.US, "%.0f KB", bytes / 1024.0);
    }
}
