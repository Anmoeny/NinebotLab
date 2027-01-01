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
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * 固件索引与下载。下载源不写死在代码里，而是读仓库根目录的 {@code node_url.xml}
 * （内容是 JSON 数组：{@code [{name, url}]}，url 形如
 * {@code https://github.com/<owner>/<repo>/tree/<branch>/<dir>}），
 * 节点名称取 JSON 里的 name。每个源各用一套索引缓存，下载地址按源拼；文件统一落在 data/firmware。
 */
final class FirmwareRepository {
    private static final String PREFS = "ninebot_lab_firmware_index";
    private static final String USER_AGENT = "NinebotLab/1.5";

    /** 节点清单地址：先 GitHub 原始文件，再走镜像。 */
    private static final String NODES_RAW =
            "https://raw.githubusercontent.com/Anmoeny/NinebotLab/main/node_url.xml";
    private static final String[] NODES_MIRRORS = {
            "https://cdn.jsdelivr.net/gh/Anmoeny/NinebotLab@main/node_url.xml",
            "https://fastly.jsdelivr.net/gh/Anmoeny/NinebotLab@main/node_url.xml",
            "https://gcore.jsdelivr.net/gh/Anmoeny/NinebotLab@main/node_url.xml"};
    private static final String KEY_NODES = "nodes_v1";
    private static final String KEY_NODES_TIME = "nodes_time_v1";

    /** 一个下载源：仓库、分支、目录，以及由它们派生出的各类入口地址。 */
    static final class Source {
        final String id;
        final String label;
        final String repo;
        final String branch;
        /** 目录，带结尾斜杠，例如 {@code app/src/main/assets/}。 */
        final String path;

        Source(String label, String repo, String branch, String path) {
            this.id = repo + "#" + path;
            this.label = label;
            this.repo = repo;
            this.branch = branch == null || branch.isEmpty() ? "main" : branch;
            this.path = path.endsWith("/") ? path : path + "/";
        }

        String hint() {
            return repo + " · " + this.path.replaceAll("/$", "");
        }

        String atomFeed() {
            return "https://github.com/" + this.repo + "/commits/" + this.branch + ".atom";
        }

        String flatIndex(String tag) {
            return "https://data.jsdelivr.com/v1/package/gh/" + this.repo + "@" + tag + "/flat";
        }

        String githubContents() {
            return "https://api.github.com/repos/" + this.repo + "/contents/" + this.path;
        }

        String githubTree() {
            return "https://github.com/" + this.repo + "/tree/" + this.branch + "/" + this.path;
        }

        String rawFile(String name) {
            return "https://raw.githubusercontent.com/" + this.repo + "/" + this.branch
                    + "/" + this.path + encode(name);
        }
    }

    private static final String[] CDN_HOSTS = {
            "https://cdn.jsdelivr.net",
            "https://fastly.jsdelivr.net",
            "https://gcore.jsdelivr.net",
            "https://testingcf.jsdelivr.net"};

    /** 网络拿不到节点清单时的兜底，和 node_url.xml 里的两个节点一致。 */
    private static final List<Source> FALLBACK;

    static {
        List<Source> list = new ArrayList<>();
        list.add(new Source("恶世", "EVWD1337/NinebotDebug", "main", "app/src/main/assets"));
        list.add(new Source("原厂固件（网络收集）", "Anmoeny/NinebotLab", "main", "firmware"));
        FALLBACK = Collections.unmodifiableList(list);
    }

    private static volatile List<Source> active;

    /** 最近一次成功刷新用的来源，页面用来显示诊断信息。 */
    static volatile String lastSource = "";

    private FirmwareRepository() {
    }

    /** 当前可用的节点：UI 线程直接读快照，不做网络、不等锁。 */
    static List<Source> sources(Context context) {
        List<Source> snapshot = active;
        if (snapshot != null && !snapshot.isEmpty()) return snapshot;
        // 只在首次（或加载失败）时读一次本地缓存，纯 prefs 读，几十微秒
        List<Source> loaded = cachedSources(context);
        active = loaded;
        return loaded;
    }

    static List<Source> cachedSources(Context context) {
        List<Source> parsed = parseNodes(prefs(context).getString(KEY_NODES, ""));
        return parsed.isEmpty() ? FALLBACK : parsed;
    }

    /** 联网刷新节点清单；页面切下拉框时用。网络不在锁里做，另一个线程读到的仍是旧快照。 */
    static List<Source> loadSources(Context context) throws Exception {
        Exception failure = null;
        String[] urls = new String[NODES_MIRRORS.length + 1];
        urls[0] = NODES_RAW;
        System.arraycopy(NODES_MIRRORS, 0, urls, 1, NODES_MIRRORS.length);
        for (String url : urls) {
            try {
                String text = fetch(url, 6000);
                List<Source> parsed = parseNodes(text);
                if (!parsed.isEmpty()) {
                    prefs(context).edit()
                            .putString(KEY_NODES, text)
                            .putLong(KEY_NODES_TIME, System.currentTimeMillis())
                            .apply();
                    active = parsed;
                    return parsed;
                }
            } catch (Exception error) {
                failure = error;
            }
        }
        if (failure != null) throw failure;
        throw new Exception("节点清单为空");
    }

    /** 解析 node_url.xml：JSON 数组，每项 {name, url}，url 里的 owner/repo、branch、目录都要拆出来。 */
    static List<Source> parseNodes(String text) {
        List<Source> list = new ArrayList<>();
        if (text == null || text.trim().isEmpty()) return list;
        try {
            int start = text.indexOf('[');
            int end = text.lastIndexOf(']');
            if (start < 0 || end <= start) return list;
            JSONArray array = new JSONArray(text.substring(start, end + 1));
            java.util.HashSet<String> seen = new java.util.HashSet<>();
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                String url = item.optString("url", "").trim();
                String name = item.optString("name", "").trim();
                java.util.regex.Matcher matcher = java.util.regex.Pattern
                        .compile("github\\.com/([^/\\s]+)/([^/\\s]+)/(?:tree|blob)/([^/\\s]+)/([^\\s?#]+)")
                        .matcher(url);
                if (!matcher.find()) continue;
                String repo = matcher.group(1) + "/" + matcher.group(2);
                String branch = matcher.group(3);
                String path = matcher.group(4).replaceAll("^/+|/+$", "");
                if (path.isEmpty()) continue;
                Source source = new Source(name.isEmpty() ? matcher.group(1) : name, repo, branch, path);
                if (!seen.add(source.id)) continue;
                list.add(source);
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    static Source source(Context context, String id) {
        List<Source> list = sources(context);
        for (Source item : list) {
            if (item.id.equals(id)) return item;
        }
        for (Source item : FALLBACK) {
            if (item.id.equals(id)) return item;
        }
        return list.isEmpty() ? FALLBACK.get(0) : list.get(0);
    }

    static final class Entry {
        final Source source;
        final String name;
        /** 精确字节数；只有清单接口给得出来，0 表示未知。 */
        final long size;
        /** 上游给的展示文本（如 427.76 KB）。 */
        final String label;
        /** 从展示文本折算的近似字节数，只用于分类，不参与下载校验。 */
        final long approx;

        Entry(Source source, String name, long size) {
            this(source, name, size, "", 0L);
        }

        Entry(Source source, String name, long size, String label) {
            this(source, name, size, label, 0L);
        }

        Entry(Source source, String name, long size, String label, long approx) {
            this.source = source;
            this.name = name;
            this.size = size;
            this.label = label == null ? "" : label;
            this.approx = approx;
        }

        String displaySize() {
            if (this.size > 0) return sizeLabel(this.size);
            return this.label.isEmpty() ? "—" : this.label;
        }

        /** 分类用的体积：优先精确值，其次文本折算值。 */
        long classifySize() {
            return this.size > 0 ? this.size : this.approx;
        }

        String primaryUrl() {
            return cdnUrl(0, versionTag(this.source));
        }

        String branchUrl() {
            return cdnUrl(1, "main");
        }

        String fallbackUrl() {
            return this.source.rawFile(this.name);
        }

        String cdnUrl(int hostIndex, String tag) {
            return CDN_HOSTS[hostIndex] + "/gh/" + this.source.repo + "@" + tag
                    + "/" + this.source.path + encode(this.name);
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

    private static String keyList(String sourceId) {
        return "list_v2_" + sourceId;
    }

    private static String keyTime(String sourceId) {
        return "time_v2_" + sourceId;
    }

    private static String keySha(String sourceId) {
        return "sha_v2_" + sourceId;
    }

    static List<Entry> cached(Context context, String sourceId) {
        Source source = source(context, sourceId);
        List<Entry> list = new ArrayList<>();
        try {
            String raw = prefs(context).getString(keyList(source.id), "");
            if (raw == null || raw.isEmpty()) return list;
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                String name = item.optString("n");
                if (name.isEmpty()) continue;
                long size = item.optLong("s", 0L);
                String label = item.optString("l", "");
                long approx = item.optLong("a", 0L);
                if (approx <= 0 && size <= 0 && !label.isEmpty()) approx = bytesFromLabel(label);
                list.add(new Entry(source, name, size, label, approx));
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    static long cachedAt(Context context, String sourceId) {
        return prefs(context).getLong(keyTime(source(context, sourceId).id), 0L);
    }

    /** 启动预热：只拉节点清单 + 当前选中的那个节点，缓存 5 分钟内有效就不再联网。 */
    static void prefetch(Context context) {
        final Context app = context.getApplicationContext();
        new Thread(() -> {
            List<Source> list = sources(app);
            if (nodesFresh(app, 6 * 60 * 60 * 1000L)) {
                // 节点清单半天内不重复拉
            } else {
                try {
                    list = loadSources(app);
                } catch (Exception ignored) {
                }
            }
            if (list.isEmpty()) return;
            String selected = context.getSharedPreferences("ninebot_lab_download", Context.MODE_PRIVATE)
                    .getString("source_v1", "");
            Source target = null;
            for (Source item : list) {
                if (item.id.equals(selected)) target = item;
            }
            if (target == null) target = list.get(0);
            if (isFresh(app, target.id, 5 * 60 * 1000L)) return;
            try {
                refresh(app, target.id);
            } catch (Exception ignored) {
            }
        }, "firmware-prefetch").start();
    }

    /** 正在刷新的节点，避免同一节点被并发拉两遍；别的节点互不阻塞。 */
    private static final java.util.Set<String> IN_FLIGHT =
            java.util.concurrent.ConcurrentHashMap.newKeySet();

    /** 节点清单多久没更新了；和固件索引分开计时。 */
    static boolean nodesFresh(Context context, long maxAgeMs) {
        long at = prefs(context).getLong(KEY_NODES_TIME, 0L);
        return at > 0 && System.currentTimeMillis() - at < maxAgeMs;
    }

    /** 缓存多新算新鲜：页面静默刷新、启动预热都用它判断要不要真的联网。 */
    static boolean isFresh(Context context, String sourceId, long maxAgeMs) {
        long at = cachedAt(context, sourceId);
        return at > 0 && System.currentTimeMillis() - at < maxAgeMs;
    }

    static List<Entry> refresh(Context context, String sourceId) throws Exception {
        Source source = source(context, sourceId);
        if (!IN_FLIGHT.add(source.id)) {
            // 同一个节点已经在拉了，直接把现有缓存给它，别排队等
            List<Entry> existing = cached(context, source.id);
            if (!existing.isEmpty()) return existing;
        }
        try {
            return refreshLocked(context, source);
        } finally {
            IN_FLIGHT.remove(source.id);
        }
    }

    private static List<Entry> refreshLocked(Context context, Source source) throws Exception {
        Exception failure = null;
        List<Entry> cached = cached(context, source.id);

        // 0) GitHub 目录页内嵌 JSON：仓库里一提交就能看到，新固件不会被缓存挡住
        //    （jsDelivr 的目录页与清单都是快照，新增文件可能几天都刷不出来，qz_q80 解速包就是这么丢的）
        try {
            List<Entry> live = parseGitHubHtml(fetch(source.githubTree(), 8000), source);
            if (!live.isEmpty()) {
                live = withSizes(context, source, live);
                lastSource = source.label + " · GitHub 目录页（实时）";
                store(context, source, live, "");
                return live;
            }
        } catch (Exception error) {
            failure = error;
        }

        // 1) CDN 目录页：跟着 @main 的实时文件走，不会像 data API 那样缓存分支快照；逐个镜像试
        for (int host = 0; host < CDN_HOSTS.length; host++) {
            try {
                List<Entry> parsed = parseCdnListing(
                        fetch(CDN_HOSTS[host] + "/gh/" + source.repo + "@" + source.branch + "/"
                                + source.path, 10000),
                        source);
                if (!parsed.isEmpty()) {
                    lastSource = source.label + " · CDN 目录" + (host == 0 ? "" : " #" + host);
                    store(context, source, parsed, "");
                    return parsed;
                }
            } catch (Exception error) {
                failure = error;
            }
        }

        // 2) 按 main 的最新提交号要清单（data API 的分支快照会陈旧，按提交号才是即时的）
        String sha = resolveHead(context, source);
        if (!sha.isEmpty()) {
            try {
                List<Entry> parsed = parseJsDelivr(fetch(source.flatIndex(sha), 8000), source);
                if (!parsed.isEmpty()) {
                    lastSource = source.label + " · 清单@" + sha.substring(0, 7);
                    store(context, source, parsed, sha);
                    return parsed;
                }
            } catch (Exception error) {
                failure = error;
            }
        }

        // 3) 退：分支快照（可能落后上游若干次提交）
        try {
            List<Entry> parsed = parseJsDelivr(fetch(source.flatIndex(source.branch), 8000), source);
            if (!parsed.isEmpty()) {
                lastSource = source.label + " · 清单@" + source.branch + "（可能滞后）";
                storeGuarded(context, source, parsed, sha, cached);
                return parsed;
            }
        } catch (Exception error) {
            if (failure == null) failure = error;
        }

        // 4) 退：GitHub Contents API（未认证常被限流）
        try {
            List<Entry> parsed = parseGitHub(fetch(source.githubContents(), 6000), source);
            if (!parsed.isEmpty()) {
                lastSource = source.label + " · GitHub API";
                storeGuarded(context, source, parsed, sha, cached);
                return parsed;
            }
        } catch (Exception error) {
            if (failure == null) failure = error;
        }

        // 5) 退：解析 GitHub 目录页内嵌 JSON（没有 size，显示为 —）
        try {
            List<Entry> parsed = parseGitHubHtml(fetch(source.githubTree(), 6000), source);
            if (!parsed.isEmpty()) {
                lastSource = source.label + " · GitHub 目录页";
                storeGuarded(context, source, parsed, sha, cached);
                return parsed;
            }
        } catch (Exception error) {
            if (failure == null) failure = error;
        }

        if (failure != null) throw failure;
        throw new Exception("远端没有可用的 .bin 固件");
    }

    /** 每个源各自记住解析到的提交号。 */
    private static final java.util.Map<String, String> RESOLVED_SHA = new java.util.concurrent.ConcurrentHashMap<>();

    private static String versionTag(Source source) {
        String sha = RESOLVED_SHA.get(source.id);
        return sha == null || sha.isEmpty() ? source.branch : sha;
    }

    private static String resolveHead(Context context, Source source) {
        String cached = prefs(context).getString(keySha(source.id), "");
        try {
            String feed = fetch(source.atomFeed(), 6000);
            String sha = firstCommitSha(feed);
            if (!sha.isEmpty()) {
                RESOLVED_SHA.put(source.id, sha);
                prefs(context).edit().putString(keySha(source.id), sha).apply();
                return sha;
            }
        } catch (Exception ignored) {
        }
        if (cached != null && !cached.isEmpty()) RESOLVED_SHA.put(source.id, cached);
        return cached == null ? "" : cached;
    }

    /** atom 里的 Grit::Commit/<sha>；万一回的是 commits 页 JSON，提交号在 "oid" 字段里。 */
    private static String firstCommitSha(String text) {
        java.util.regex.Matcher matcher =
                java.util.regex.Pattern.compile("Grit::Commit/([0-9a-f]{40})").matcher(text);
        if (matcher.find()) return matcher.group(1);
        matcher = java.util.regex.Pattern.compile("\"oid\"\\s*:\\s*\"([0-9a-f]{40})\"").matcher(text);
        return matcher.find() ? matcher.group(1) : "";
    }

    /** 较弱来源的清单如果比缓存还少，说明它落后了，宁可保留缓存。 */
    private static void storeGuarded(Context context, Source source, List<Entry> list, String sha,
                                     List<Entry> cached) throws Exception {
        if (cached != null && !cached.isEmpty() && list.size() < cached.size()) {
            throw new Exception("该来源只有 " + list.size() + " 项，少于缓存 " + cached.size() + " 项");
        }
        store(context, source, list, sha);
    }

    private static void store(Context context, Source source, List<Entry> list, String sha)
            throws Exception {
        JSONArray array = new JSONArray();
        for (Entry entry : list) {
            JSONObject item = new JSONObject();
            item.put("n", entry.name);
            item.put("s", entry.size);
            item.put("l", entry.label);
            item.put("a", entry.approx);
            array.put(item);
        }
        SharedPreferences.Editor editor = prefs(context).edit()
                .putString(keyList(source.id), array.toString())
                .putLong(keyTime(source.id), System.currentTimeMillis());
        if (sha != null && !sha.isEmpty()) editor.putString(keySha(source.id), sha);
        editor.apply();
    }

    private static List<Entry> parseJsDelivr(String json, Source source) throws Exception {
        JSONArray files = new JSONObject(json).optJSONArray("files");
        List<Entry> list = new ArrayList<>();
        if (files == null) return list;
        String prefix = "/" + source.path;
        for (int i = 0; i < files.length(); i++) {
            JSONObject item = files.optJSONObject(i);
            if (item == null) continue;
            String path = item.optString("name");
            if (!path.startsWith(prefix)) continue;
            String name = path.substring(prefix.length());
            if (name.contains("/") || !isBin(name)) continue;
            list.add(new Entry(source, name, item.optLong("size")));
        }
        sort(list);
        return list;
    }

    private static List<Entry> parseGitHub(String json, Source source) throws Exception {
        JSONArray array = new JSONArray(json);
        List<Entry> list = new ArrayList<>();
        for (int i = 0; i < array.length(); i++) {
            JSONObject item = array.optJSONObject(i);
            if (item == null) continue;
            String type = item.optString("type");
            if (!"file".equals(type)) continue;
            String name = item.optString("name");
            if (!isBin(name)) continue;
            list.add(new Entry(source, name, item.optLong("size")));
        }
        sort(list);
        return list;
    }

    /** jsDelivr 的目录页：<a href=".../x.bin">x.bin</a> … <td class="size">427.76 KB</td>。 */
    private static List<Entry> parseCdnListing(String html, Source source) {
        List<Entry> list = new ArrayList<>();
        java.util.HashSet<String> seen = new java.util.HashSet<>();
        String prefix = java.util.regex.Pattern.quote("/" + source.path);
        java.util.regex.Matcher matcher = java.util.regex.Pattern.compile(
                "href=\"[^\"]*" + prefix + "([^\"<>/]+?)\"[\\s\\S]{0,300}?<td class=\"size\">([^<]*)</td>")
                .matcher(html);
        while (matcher.find()) {
            String name = decode(matcher.group(1));
            if (!isBin(name)) continue;
            if (!seen.add(name)) continue;
            String label = matcher.group(2).trim();
            // 目录页给的是四舍五入后的文本，只当分类依据；精确大小留给清单接口
            list.add(new Entry(source, name, 0L, label, bytesFromLabel(label)));
        }
        sort(list);
        return list;
    }

    /** GitHub 目录页里 react-app 的 embeddedData 带着当前条目表，没有文件大小。 */
    private static List<Entry> parseGitHubHtml(String html, Source source) throws Exception {
        List<Entry> list = new ArrayList<>();
        String body = html == null ? "" : html.trim();
        String payloadText = null;
        if (body.startsWith("{")) {
            // 被当成 JSON 回时 payload 就在正文里（结构一样），直接拿来用
            payloadText = body;
        } else {
            java.util.regex.Matcher block = java.util.regex.Pattern.compile(
                    "<script type=\"application/json\" data-target=\"react-app\\.embeddedData\">(.*?)</script>",
                    java.util.regex.Pattern.DOTALL).matcher(html);
            if (block.find()) payloadText = block.group(1);
        }
        if (payloadText == null) return list;
        JSONObject payload = new JSONObject(payloadText).optJSONObject("payload");
        if (payload == null) return list;
        String folderPath = source.path.replaceAll("/$", "");
        JSONObject route = payload.optJSONObject("codeViewTreeRoute");
        JSONObject tree = route == null ? null : route.optJSONObject("tree");
        JSONArray items = tree == null ? null : tree.optJSONArray("items");
        if (items == null) {
            JSONObject layout = payload.optJSONObject("codeViewFileTreeLayoutRoute");
            JSONObject fileTree = layout == null ? null : layout.optJSONObject("fileTree");
            JSONObject folder = fileTree == null ? null : fileTree.optJSONObject(folderPath);
            items = folder == null ? null : folder.optJSONArray("items");
        }
        if (items == null) return list;
        for (int i = 0; i < items.length(); i++) {
            JSONObject item = items.optJSONObject(i);
            if (item == null) continue;
            if (!"file".equals(item.optString("contentType"))) continue;
            String name = item.optString("name");
            if (!isBin(name)) continue;
            list.add(new Entry(source, name, 0L));
        }
        sort(list);
        return list;
    }

    /**
     * GitHub 目录页不给文件大小，这里补上：先翻本地缓存，再问清单接口，
     * 都问不到就对单个文件发一次 HEAD 取 Content-Length（通常只有新加的那几个要探）。
     */
    private static List<Entry> withSizes(Context context, Source source, List<Entry> live) {
        java.util.HashMap<String, Long> known = new java.util.HashMap<>();
        for (Entry entry : cached(context, source.id)) {
            if (entry.size > 0) known.put(entry.name, entry.size);
        }
        try {
            String sha = resolveHead(context, source);
            String json = fetch(source.flatIndex(sha.isEmpty() ? source.branch : sha), 8000);
            for (Entry entry : parseJsDelivr(json, source)) {
                if (entry.size > 0) known.put(entry.name, entry.size);
            }
        } catch (Exception ignored) {
        }
        List<Entry> result = new ArrayList<>();
        for (Entry entry : live) {
            Long cachedSize = known.get(entry.name);
            long size = cachedSize == null ? 0L : cachedSize;
            if (size <= 0) size = headSize(source, entry.name);
            result.add(new Entry(source, entry.name, size));
        }
        return result;
    }

    /** 只发 HEAD，拿不到就返回 0（界面显示 —，不影响下载）。 */
    private static long headSize(Source source, String name) {
        HttpURLConnection connection = null;
        try {
            connection = (HttpURLConnection) new URL(source.rawFile(name)).openConnection();
            connection.setRequestMethod("HEAD");
            connection.setConnectTimeout(6000);
            connection.setReadTimeout(6000);
            connection.setRequestProperty("User-Agent", USER_AGENT);
            connection.setInstanceFollowRedirects(true);
            if (connection.getResponseCode() != 200) return 0L;
            long length = connection.getContentLengthLong();
            return length > 0 ? length : 0L;
        } catch (Exception error) {
            return 0L;
        } finally {
            if (connection != null) connection.disconnect();
        }
    }

    private static boolean isBin(String name) {
        return name != null && name.toLowerCase(Locale.US).endsWith(".bin");
    }

    /** 把 jsDelivr 的 "427.76 KB" / "4.02 MB" 折成字节数，用来按体积分类。 */
    private static long bytesFromLabel(String label) {
        if (label == null) return 0L;
        java.util.regex.Matcher matcher = java.util.regex.Pattern
                .compile("([0-9]+(?:\\.[0-9]+)?)\\s*([KMG]?B)", java.util.regex.Pattern.CASE_INSENSITIVE)
                .matcher(label.trim());
        if (!matcher.find()) return 0L;
        double value;
        try {
            value = Double.parseDouble(matcher.group(1));
        } catch (Exception error) {
            return 0L;
        }
        String unit = matcher.group(2).toUpperCase(Locale.US);
        if ("MB".equals(unit)) value *= 1024 * 1024;
        else if ("GB".equals(unit)) value *= 1024L * 1024L * 1024L;
        else if ("KB".equals(unit)) value *= 1024;
        return (long) value;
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
            if (file.isFile() && isBin(file.getName()) && file.length() > 0) {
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
        // 不能统一写 Accept: application/json —— GitHub 看到它对目录页 / commits.atom
        // 会直接回 react-app 的 JSON（没有 <script> 外壳也没有 Grit::Commit 标记），
        // 目录页实时索引和提交号解析都会落空，新固件就刷不出来。*/* 各接口都回默认格式。
        connection.setRequestProperty("Accept", "*/*");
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

    private static String decode(String name) {
        if (name == null) return null;
        // 目录页 HTML 里 & 会被转成 &amp;，先把常见实体还原，否则带 & 的文件名下载 404
        String raw = name.replace("&amp;", "&")
                .replace("&quot;", "\"")
                .replace("&#39;", "'")
                .replace("&#x27;", "'")
                .replace("&lt;", "<")
                .replace("&gt;", ">")
                .replace("&nbsp;", " ");
        try {
            // 文件名的 + 是字面量，不能让 URLDecoder 当成空格
            return URLDecoder.decode(raw.replace("+", "%2B"), "UTF-8");
        } catch (Exception error) {
            return raw;
        }
    }

    static String sizeLabel(long bytes) {
        if (bytes <= 0) return "—";
        if (bytes >= 1024 * 1024) return String.format(Locale.US, "%.2f MB", bytes / 1048576.0);
        return String.format(Locale.US, "%.0f KB", bytes / 1024.0);
    }
}
