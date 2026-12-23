package com.ninebot.lab;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 用 root 直接读「九号出行」本机数据库里的已配对车辆与 BLE 会话密码。
 *
 * 数据库位置：/data/user/&lt;userId&gt;/cn.ninebot.ninebot/databases/device-db
 * 表 DEVICE：mac_address / sn / name / device_type / password
 * password 是 16 字节会话密码（BLOB），个别版本存成 hex 文本，取前 32 个字符解码。
 *
 * 实现要点（照搬运维经验）：
 * 1. 先 cat、失败再 dd；两种都可能被某些内核截断或拒绝；
 * 2. su 先走默认 `su -c`（KernelSU / Magisk 通用），失败再试 -M / --mount-master / -mm 的 mount-master 变体；
 * 3. 主库之外一并把 -wal / -shm / -journal 拷过来，WAL 未 checkpoint 时新配对记录只在 -wal 里；
 * 4. 拷到应用私有缓存目录读，读完立刻删，不在磁盘上留第二份明文库。
 */
final class RootVehicleReader {

    private static final String PKG = "cn.ninebot.ninebot";
    private static final String[] SU_MODES = {"", "-M", "--mount-master", "-mm"};
    private static final long TIMEOUT_SECONDS = 15L;
    private static final Pattern DB_PATH =
            Pattern.compile("^/data/user/[0-9]+/cn\\.ninebot\\.ninebot/databases/device-db$");
    private static final Pattern MAC_PATTERN =
            Pattern.compile("^[0-9A-F]{2}(:[0-9A-F]{2}){5}$");

    private RootVehicleReader() {
    }

    /** 一条本机已配对车辆记录。 */
    static final class Vehicle {
        final String mac;
        final String sn;
        final String name;
        final String deviceType;
        final byte[] password16;

        Vehicle(String mac, String sn, String name, String deviceType, byte[] password16) {
            this.mac = mac;
            this.sn = sn == null ? "" : sn.trim();
            this.name = name == null ? "" : name.trim();
            this.deviceType = deviceType == null ? "" : deviceType.trim();
            this.password16 = password16;
        }

        void wipe() {
            if (password16 != null) java.util.Arrays.fill(password16, (byte) 0);
        }
    }

    static boolean hasRoot() {
        RootText result = run("id -u");
        return result.ok && "0".equals(result.output.trim());
    }

    static List<Vehicle> read(Context context) throws Exception {
        if (context == null) throw new Exception("上下文不可用");
        if (!hasRoot()) throw new Exception("未获得 root 权限");

        File dir = new File(context.getCacheDir(), "ninebot-root-db");
        if (!dir.exists() && !dir.mkdirs()) throw new Exception("无法创建临时目录");
        File dbFile = new File(dir, "device-db");
        File wal = new File(dir, "device-db-wal");
        File shm = new File(dir, "device-db-shm");
        File journal = new File(dir, "device-db-journal");
        deleteAll(dbFile, wal, shm, journal);

        String source = null;
        StringBuilder errors = new StringBuilder();
        for (String candidate : candidates()) {
            String error = copy(candidate, dbFile);
            if (error == null) {
                source = candidate;
                break;
            }
            if (errors.length() > 0) errors.append('；');
            errors.append(candidate).append('=').append(error);
        }
        if (source == null) {
            deleteAll(dbFile, wal, shm, journal);
            throw new Exception("已获得 root，但读不到九号数据库：" + compact(errors.toString()));
        }

        // 附属文件缺失不算错误：没有未 checkpoint 的事务时本来就不存在
        copy(source + "-wal", wal);
        copy(source + "-shm", shm);
        copy(source + "-journal", journal);

        try {
            return query(dbFile);
        } finally {
            deleteAll(dbFile, wal, shm, journal);
        }
    }

    private static List<Vehicle> query(File dbFile) throws Exception {
        SQLiteDatabase database = null;
        Cursor cursor = null;
        List<Vehicle> result = new ArrayList<>();
        try {
            database = SQLiteDatabase.openDatabase(dbFile.getAbsolutePath(), null,
                    SQLiteDatabase.OPEN_READONLY | SQLiteDatabase.NO_LOCALIZED_COLLATORS);
            Set<String> columns = tableColumns(database, "DEVICE");
            if (!columns.contains("mac_address") || !columns.contains("password")) {
                throw new Exception("DEVICE 表结构不符（缺 mac_address / password）");
            }
            String snExpr = columns.contains("sn") ? "sn" : "''";
            String nameExpr = columns.contains("name") ? "name" : "''";
            String typeExpr = columns.contains("device_type") ? "device_type" : "''";
            cursor = database.rawQuery("SELECT mac_address," + snExpr + "," + nameExpr + ","
                    + typeExpr + ",password FROM DEVICE WHERE mac_address IS NOT NULL", null);
            while (cursor.moveToNext()) {
                String mac = normalizeMac(cursor.isNull(0) ? null : cursor.getString(0));
                if (mac == null) continue;
                byte[] password = readPassword16(cursor, 4);
                if (password == null) continue;
                result.add(new Vehicle(mac,
                        cursor.isNull(1) ? "" : cursor.getString(1),
                        cursor.isNull(2) ? "" : cursor.getString(2),
                        cursor.isNull(3) ? "" : cursor.getString(3),
                        password));
            }
            return result;
        } finally {
            if (cursor != null) cursor.close();
            if (database != null) database.close();
        }
    }

    private static Set<String> tableColumns(SQLiteDatabase database, String table) {
        LinkedHashSet<String> result = new LinkedHashSet<>();
        try (Cursor cursor = database.rawQuery("PRAGMA table_info(" + table + ")", null)) {
            int nameIndex = cursor.getColumnIndex("name");
            while (cursor.moveToNext()) {
                if (nameIndex >= 0 && !cursor.isNull(nameIndex)) {
                    result.add(cursor.getString(nameIndex).trim().toLowerCase(Locale.US));
                }
            }
        }
        return result;
    }

    private static byte[] readPassword16(Cursor cursor, int column) {
        try {
            if (cursor.isNull(column)) return null;
            if (cursor.getType(column) == Cursor.FIELD_TYPE_BLOB) {
                byte[] blob = cursor.getBlob(column);
                return blob != null && blob.length == 16 ? blob.clone() : null;
            }
            String raw = cursor.getString(column);
            if (raw == null) return null;
            raw = raw.trim();
            if (raw.startsWith("0x") || raw.startsWith("0X")) raw = raw.substring(2);
            if (raw.length() < 32) return null;
            byte[] decoded = new byte[16];
            for (int index = 0; index < 16; index++) {
                int high = Character.digit(raw.charAt(index * 2), 16);
                int low = Character.digit(raw.charAt(index * 2 + 1), 16);
                if (high < 0 || low < 0) return null;
                decoded[index] = (byte) ((high << 4) | low);
            }
            return decoded;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String normalizeMac(String value) {
        if (value == null) return null;
        String mac = value.trim().toUpperCase(Locale.US).replace('-', ':');
        return MAC_PATTERN.matcher(mac).matches() ? mac : null;
    }

    private static List<String> candidates() {
        LinkedHashSet<String> paths = new LinkedHashSet<>();
        RootText current = run("cmd activity get-current-user");
        if (current.ok) {
            Matcher matcher = Pattern.compile("(\\d+)").matcher(current.output);
            if (matcher.find()) paths.add(userDbPath(matcher.group(1)));
        }
        // 工作资料 / 应用多开会在 /data/user/<其它 user> 下再放一份
        RootText scan = run("for f in /data/user/*/" + PKG + "/databases/device-db; do "
                + "[ -f \"$f\" ] && printf '%s\\n' \"$f\"; done");
        if (scan.ok) {
            for (String line : scan.output.split("\\r?\\n")) {
                String candidate = line.trim();
                if (DB_PATH.matcher(candidate).matches()) paths.add(candidate);
            }
        }
        paths.add("/data/data/" + PKG + "/databases/device-db");
        paths.add(userDbPath("0"));
        return new ArrayList<>(paths);
    }

    private static String userDbPath(String userId) {
        return "/data/user/" + userId + "/" + PKG + "/databases/device-db";
    }

    /** 成功返回 null，失败返回诊断串。 */
    private static String copy(String source, File dest) {
        String quoted = "'" + source.replace("'", "'\\''") + "'";
        String catError = copyWithMode("cat " + quoted, dest);
        if (catError == null) return null;
        String ddError = copyWithMode("dd if=" + quoted + " bs=32768 2>/dev/null", dest);
        if (ddError == null) return null;
        dest.delete();
        return "cat=" + catError + " dd=" + ddError;
    }

    private static String copyWithMode(String command, File dest) {
        StringBuilder errors = new StringBuilder();
        for (String mode : SU_MODES) {
            String error = copyAsUser(command, dest, mode);
            if (error == null) return null;
            if (errors.length() > 0) errors.append('/');
            errors.append(mode.isEmpty() ? "default" : mode).append(':').append(error);
        }
        return compact(errors.toString());
    }

    private static String copyAsUser(String command, File dest, String mode) {
        dest.delete();
        Process process = null;
        try {
            ProcessBuilder builder = mode.isEmpty()
                    ? new ProcessBuilder("su", "-c", command)
                    : new ProcessBuilder("su", mode, "-c", command);
            builder.redirectErrorStream(false);
            process = builder.start();
            try (InputStream in = process.getInputStream();
                 FileOutputStream out = new FileOutputStream(dest)) {
                byte[] buffer = new byte[32768];
                int read;
                while ((read = in.read(buffer)) != -1) {
                    if (read > 0) out.write(buffer, 0, read);
                }
            }
            String stderr = readText(process.getErrorStream());
            if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                process.destroy();
                dest.delete();
                return "超时";
            }
            int code = process.exitValue();
            if (code == 0 && dest.isFile() && dest.length() > 0) return null;
            dest.delete();
            return "rc=" + code + (stderr.isEmpty() ? "" : " " + stderr);
        } catch (Throwable error) {
            dest.delete();
            return error.getClass().getSimpleName() + " " + error.getMessage();
        } finally {
            if (process != null) process.destroy();
        }
    }

    private static RootText run(String command) {
        RootText last = new RootText(false, "");
        for (String mode : SU_MODES) {
            Process process = null;
            try {
                ProcessBuilder builder = mode.isEmpty()
                        ? new ProcessBuilder("su", "-c", command)
                        : new ProcessBuilder("su", mode, "-c", command);
                builder.redirectErrorStream(true);
                process = builder.start();
                String output = readText(process.getInputStream());
                if (!process.waitFor(TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                    process.destroy();
                    continue;
                }
                if (process.exitValue() == 0) return new RootText(true, output.trim());
                last = new RootText(false, output.trim());
            } catch (Throwable ignored) {
            } finally {
                if (process != null) process.destroy();
            }
        }
        return last;
    }

    private static String readText(InputStream in) {
        if (in == null) return "";
        try {
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                if (read > 0) out.write(buffer, 0, read);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8).trim();
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static void deleteAll(File... files) {
        for (File file : files) {
            if (file != null) file.delete();
        }
    }

    private static String compact(String value) {
        if (value == null || value.trim().isEmpty()) return "无输出";
        String cleaned = value.replace('\n', ' ').replace('\r', ' ').trim();
        return cleaned.length() > 200 ? cleaned.substring(0, 200) : cleaned;
    }

    private static final class RootText {
        final boolean ok;
        final String output;

        RootText(boolean ok, String output) {
            this.ok = ok;
            this.output = output == null ? "" : output;
        }
    }
}
