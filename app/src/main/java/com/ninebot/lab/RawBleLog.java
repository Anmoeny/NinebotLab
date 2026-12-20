package com.ninebot.lab;

import android.content.Context;

import java.io.BufferedWriter;
import java.io.File;
import java.io.OutputStreamWriter;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 原始 BLE 抓包：不往运行日志界面里刷，而是按会话攒进 data/ble_logs。
 * 会话结束（断开连接/退出应用）时才落成 .log，最多保留 {@link #MAX_FILES} 份。
 */
final class RawBleLog {
    private static final String DIR = "ble_logs";
    private static final int MAX_FILES = 10;
    private static final long MAX_BYTES = 4L * 1024 * 1024;

    private static BufferedWriter writer;
    private static File pending;
    private static long written;
    private static int lines;
    private static int frames;
    private static long lastFlushAt;
    private static boolean truncated;

    private RawBleLog() {
    }

    static File dir(Context context) {
        File dir = new File(context.getApplicationContext().getFilesDir(), DIR);
        if (!dir.exists()) dir.mkdirs();
        return dir;
    }

    /** 会话开始：开关关着就什么都不做。 */
    static synchronized void start(Context context) {
        end(context);
        truncated = false;
        frames = 0;
        lastFlushAt = 0;
        if (context == null || !AdvancedOptions.rawBle(context)) return;
        try {
            String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            pending = new File(dir(context), "pending-" + stamp + ".log");
            writer = new BufferedWriter(new OutputStreamWriter(
                    new FileOutputStream(pending, true), StandardCharsets.UTF_8));
            written = 0;
            lines = 0;
            writeHeader(context);
        } catch (Exception error) {
            closeQuietly();
            pending = null;
        }
    }

    private static void writeHeader(Context context) {
        if (writer == null) return;
        try {
            writer.write("# NinebotLab BLE 抓包 · "
                    + new SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(new Date()));
            writer.newLine();
            writer.write("# App " + appVersion(context));
            writer.newLine();
            writer.write("# 格式：时间 TX/RX cmd=命令 idx=序号位 plen=载荷长度 status=载荷首字节 data=前若干字节");
            writer.newLine();
            writer.flush();
            lines = 3;
        } catch (Exception error) {
            closeQuietly();
        }
    }

    private static String appVersion(Context context) {
        try {
            return context.getPackageManager()
                    .getPackageInfo(context.getPackageName(), 0).versionName;
        } catch (Exception error) {
            return "?";
        }
    }

    /** 会话内的关键事件：连接、MTU、断开原因等，直接写注释行。 */
    static synchronized void note(Context context, String text) {
        if (writer == null || text == null) return;
        try {
            writer.write("# " + text);
            writer.newLine();
            writer.flush();
        } catch (Exception error) {
            closeQuietly();
        }
    }

    /** 收到一帧就调一次；这里只进缓冲，界面不动。 */
    static synchronized void append(Context context, String line) {
        if (writer == null || pending == null || line == null) return;
        if (written > MAX_BYTES) {
            if (!truncated) {
                truncated = true;
                try {
                    writer.write("# 已达单份上限 " + (MAX_BYTES / 1024 / 1024) + "MB，后续帧不再记录");
                    writer.newLine();
                    writer.flush();
                } catch (Exception error) {
                    closeQuietly();
                }
            }
            return;
        }
        try {
            writer.write(line);
            writer.newLine();
            written += line.length() + 1;
            lines++;
            frames++;
            long now = System.currentTimeMillis();
            if (now - lastFlushAt >= 1000L) {
                lastFlushAt = now;
                writer.flush();
            }
        } catch (Exception error) {
            closeQuietly();
        }
    }

    /** 会话结束：有内容才落盘，空会话直接丢掉。 */
    static synchronized void end(Context context) {
        if (writer == null) {
            pending = null;
            return;
        }
        try {
            writer.flush();
        } catch (Exception ignored) {
        }
        closeQuietly();
        File temp = pending;
        pending = null;
        if (temp == null) return;
        try {
            if (frames <= 0 || !temp.isFile() || temp.length() == 0) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
                return;
            }
            String name = temp.getName().replace("pending-", "ble-");
            File target = new File(temp.getParentFile(), name);
            if (!temp.renameTo(target)) {
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
                return;
            }
            if (context != null) prune(context);
        } catch (Exception ignored) {
        }
    }

    static boolean hasSession() {
        return writer != null;
    }

    /** 导出用：已结束的和正在进行中的会话都算。 */
    static List<File> filesForExport(Context context) {
        List<File> list = new ArrayList<>();
        File[] all = dir(context).listFiles();
        if (all == null) return list;
        for (File file : all) {
            if (!file.isFile()) continue;
            String name = file.getName();
            if (!name.startsWith("ble-") && !name.startsWith("pending-")) continue;
            if (file.length() <= 0) {
                //noinspection ResultOfMethodCallIgnored
                file.delete();
                continue;
            }
            list.add(file);
        }
        list.sort(new Comparator<File>() {
            @Override public int compare(File left, File right) {
                return Long.compare(right.lastModified(), left.lastModified());
            }
        });
        return list;
    }

    /** 把正在进行的会话先 flush 一次，保证导出的内容是最新的。 */
    static synchronized void flush() {
        if (writer == null) return;
        try {
            writer.flush();
        } catch (Exception ignored) {
        }
    }

    static List<File> files(Context context) {
        List<File> list = new ArrayList<>();
        File[] all = dir(context).listFiles();
        if (all == null) return list;
        for (File file : all) {
            if (file.isFile() && file.getName().startsWith("ble-") && file.length() > 0) {
                list.add(file);
            }
        }
        list.sort(new Comparator<File>() {
            @Override public int compare(File left, File right) {
                return Long.compare(right.lastModified(), left.lastModified());
            }
        });
        return list;
    }

    static int count(Context context) {
        return files(context).size();
    }

    private static void prune(Context context) {
        File[] all = dir(context).listFiles();
        if (all == null) return;
        List<File> sorted = new ArrayList<>(Arrays.asList(all));
        sorted.sort(new Comparator<File>() {
            @Override public int compare(File left, File right) {
                return Long.compare(right.lastModified(), left.lastModified());
            }
        });
        for (int index = MAX_FILES; index < sorted.size(); index++) {
            //noinspection ResultOfMethodCallIgnored
            sorted.get(index).delete();
        }
    }

    private static void closeQuietly() {
        if (writer == null) return;
        try {
            writer.close();
        } catch (Exception ignored) {
        }
        writer = null;
    }
}
