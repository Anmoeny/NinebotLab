package com.ninebot.lab;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Handler;
import android.os.Looper;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.Locale;

import org.json.JSONArray;

import java.util.ArrayList;
import java.util.List;

/**
 * 全局运行日志：首页那些连车、鉴权、OTA 事件往这里写，
 * 「更多 → 运行日志」页读同一份缓冲，切页面不会丢。
 */
final class RunLog {
    private static final String PREFS = "ninebot_lab_runlog";
    private static final String KEY = "lines_v1";
    private static final int MAX_LINES = 500;

    private static final List<String> lines = new ArrayList<>();
    private static final List<Runnable> listeners = new ArrayList<>();
    private static Context appContext;
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static boolean loaded;
    private static int sincePersist;
    private static boolean dirty;
    /** data/logs 下最多留几个日志文件。 */
    private static final int MAX_FILES = 10;

    private RunLog() {
    }

    static void init(Context context) {
        ensure(context);
    }

    private static synchronized void ensure(Context context) {
        if (loaded || context == null) return;
        appContext = context.getApplicationContext();
        loaded = true;
        try {
            String raw = prefs().getString(KEY, "");
            if (raw != null && !raw.isEmpty()) {
                JSONArray array = new JSONArray(raw);
                for (int i = 0; i < array.length(); i++) {
                    String line = array.optString(i);
                    if (line != null && !line.isEmpty()) lines.add(line);
                }
                trim();
            }
        } catch (Exception ignored) {
        }
    }

    private static SharedPreferences prefs() {
        return appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static void add(Context context, String line) {
        ensure(context);
        if (line == null) return;
        synchronized (lines) {
            lines.add(line);
            trim();
        }
        dirty = true;
        if (++sincePersist >= 10) persist();
        notifyListeners();
    }

    private static void trim() {
        while (lines.size() > MAX_LINES) lines.remove(0);
    }

    static List<String> snapshot(Context context) {
        ensure(context);
        synchronized (lines) {
            return new ArrayList<>(lines);
        }
    }

    static int size(Context context) {
        ensure(context);
        synchronized (lines) {
            return lines.size();
        }
    }

    static void clear(Context context) {
        ensure(context);
        synchronized (lines) {
            lines.clear();
        }
        persist();
        notifyListeners();
    }

    private static void persist() {
        sincePersist = 0;
        if (appContext == null) return;
        JSONArray array = new JSONArray();
        synchronized (lines) {
            for (String line : lines) array.put(line);
        }
        prefs().edit().putString(KEY, array.toString()).apply();
    }

    static void flush() {
        persist();
    }

    static File logDir(Context context) {
        File dir = new File(context.getApplicationContext().getFilesDir(), "logs");
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    /**
     * 退出时把本次日志落成 data/logs/log-时间.log。
     * 一次会话没产生任何新日志就不写（dirty 为 false）。
     */
    static void saveToDisk(Context context) {
        if (context == null) return;
        ensure(context);
        if (!dirty) return;
        List<String> copy;
        synchronized (lines) {
            if (lines.isEmpty()) return;
            copy = new ArrayList<>(lines);
        }
        try {
            String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            File target = new File(logDir(context), "log-" + stamp + ".log");
            StringBuilder builder = new StringBuilder();
            for (String line : copy) builder.append(line).append('\n');
            try (FileOutputStream out = new FileOutputStream(target)) {
                out.write(builder.toString().getBytes("UTF-8"));
                out.flush();
            }
            dirty = false;
            pruneFiles(context);
        } catch (Exception ignored) {
        }
    }

    /** data/logs 里已落盘的日志文件数。 */
    static int dumpCount(Context context) {
        if (context == null) return 0;
        File[] files = logDir(context).listFiles();
        return files == null ? 0 : files.length;
    }

    private static void pruneFiles(Context context) {
        File[] files = logDir(context).listFiles();
        if (files == null || files.length <= MAX_FILES) return;
        Arrays.sort(files, new Comparator<File>() {
            @Override public int compare(File left, File right) {
                return Long.compare(right.lastModified(), left.lastModified());
            }
        });
        for (int index = MAX_FILES; index < files.length; index++) {
            //noinspection ResultOfMethodCallIgnored
            files[index].delete();
        }
    }

    static void addListener(Runnable listener) {
        if (listener == null) return;
        synchronized (listeners) {
            if (!listeners.contains(listener)) listeners.add(listener);
        }
    }

    static void removeListener(Runnable listener) {
        synchronized (listeners) {
            listeners.remove(listener);
        }
    }

    private static void notifyListeners() {
        List<Runnable> copy;
        synchronized (listeners) {
            copy = new ArrayList<>(listeners);
        }
        // 日志来源可能是蓝牙线程：监听方大多直接改 UI，统一甩回主线程再跑，
        // 免得跨线程碰 View 造成偶发黑屏/卡死。
        MAIN.post(() -> {
            for (Runnable listener : copy) {
                try {
                    listener.run();
                } catch (Exception ignored) {
                }
            }
        });
    }
}
