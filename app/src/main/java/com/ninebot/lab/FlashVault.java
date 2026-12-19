package com.ninebot.lab;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 刷写档案：每写完一次固件，把字节原样备份到 data 下的独立目录，并留一条记录。
 * 普通刷写进 {@code flash_backup}，救砖刷写进 {@code rescue_backup}，两边各自上限 5 份。
 */
final class FlashVault {
    static final String DIR_FLASH = "flash_backup";
    static final String DIR_RESCUE = "rescue_backup";
    static final int MAX_BACKUPS = 5;

    private static final String PREFS = "ninebot_lab_flash";
    private static final String KEY_HISTORY = "history_v1";
    private static final int MAX_HISTORY = 12;

    private FlashVault() {
    }

    static final class Record {
        final String name;
        final String kind;
        final long time;
        final boolean rescue;
        final String backup;

        Record(String name, String kind, long time, boolean rescue, String backup) {
            this.name = name;
            this.kind = kind;
            this.time = time;
            this.rescue = rescue;
            this.backup = backup;
        }

        String label() {
            return (rescue ? "[救砖] " : "") + kind + " · " + name + " · " + new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(time));
        }
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext()
                .getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static File dir(Context context, boolean rescue) {
        File dir = new File(context.getFilesDir(), rescue ? DIR_RESCUE : DIR_FLASH);
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    static List<Record> history(Context context) {
        List<Record> list = new ArrayList<>();
        try {
            String raw = prefs(context).getString(KEY_HISTORY, "");
            if (raw == null || raw.isEmpty()) return list;
            JSONArray array = new JSONArray(raw);
            for (int i = 0; i < array.length(); i++) {
                JSONObject item = array.optJSONObject(i);
                if (item == null) continue;
                list.add(new Record(item.optString("n"), item.optString("k"),
                        item.optLong("t"), item.optBoolean("r"), item.optString("b")));
            }
        } catch (Exception ignored) {
        }
        return list;
    }

    static Record latest(Context context) {
        List<Record> list = history(context);
        return list.isEmpty() ? null : list.get(0);
    }

    /** 备份 + 记一条；返回备份文件，失败返回 null（不影响已完成刷写的结果提示）。 */
    static File record(Context context, byte[] bytes, String name, String kind, boolean rescue) {
        if (bytes == null || bytes.length == 0 || name == null) return null;
        File backup = null;
        try {
            File dir = dir(context, rescue);
            String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            String safe = name.replaceAll("[^A-Za-z0-9._-]", "_");
            File target = new File(dir, stamp + "_" + safe);
            int index = 1;
            while (target.exists()) {
                target = new File(dir, stamp + "_" + index + "_" + safe);
                index++;
            }
            try (FileOutputStream out = new FileOutputStream(target)) {
                out.write(bytes);
                out.flush();
            }
            backup = target;
            prune(dir);
        } catch (Exception ignored) {
            backup = null;
        }

        List<Record> list = history(context);
        list.add(0, new Record(name, kind, System.currentTimeMillis(), rescue,
                backup == null ? "" : backup.getName()));
        while (list.size() > MAX_HISTORY) list.remove(list.size() - 1);

        JSONArray array = new JSONArray();
        for (Record record : list) {
            try {
                JSONObject item = new JSONObject();
                item.put("n", record.name);
                item.put("k", record.kind);
                item.put("t", record.time);
                item.put("r", record.rescue);
                item.put("b", record.backup);
                array.put(item);
            } catch (Exception ignored) {
            }
        }
        prefs(context).edit().putString(KEY_HISTORY, array.toString()).apply();
        return backup;
    }

    static File backupFile(Context context, Record record) {
        if (record == null || record.backup.isEmpty()) return null;
        File file = new File(dir(context, record.rescue), record.backup);
        return file.isFile() ? file : null;
    }

    /** 目录里超过 {@link #MAX_BACKUPS} 份就把最旧的删掉。 */
    private static void prune(File dir) {
        File[] files = dir.listFiles();
        if (files == null || files.length <= MAX_BACKUPS) return;
        Arrays.sort(files, new Comparator<File>() {
            @Override public int compare(File left, File right) {
                return Long.compare(right.lastModified(), left.lastModified());
            }
        });
        for (int index = MAX_BACKUPS; index < files.length; index++) {
            //noinspection ResultOfMethodCallIgnored
            files[index].delete();
        }
    }

    static int count(Context context, boolean rescue) {
        File[] files = dir(context, rescue).listFiles();
        return files == null ? 0 : files.length;
    }
}
