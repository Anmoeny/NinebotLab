package com.ninebot.lab;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Locale;

/**
 * 本机保存的 16 字节 BLE 会话密码，用于免按键认证。
 *
 * 索引按车辆 SN（PRE_COMM 回包里的 14 位序列号）—— SN 稳定，蓝牙地址在部分机型上会随机化。
 * 拿不到 SN 时才退回蓝牙地址兜底。旧版本（1.5.34 前后）按纯 SN 存在 keys_v1，
 * 读取时自动搬到 keys_v2 后清掉旧条目，用户不用重新配对。
 */
final class PairKeyStore {
    private static final String PREFS = "ninebot_lab_pair_key";
    private static final String KEY_V2 = "keys_v2";
    private static final String KEY_V1 = "keys_v1";
    private static final int MAX_ENTRIES = 40;

    private PairKeyStore() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static String snKey(String serial) {
        return "sn:" + serial.trim().toUpperCase(Locale.US);
    }

    private static String macKey(String address) {
        if (address == null) return null;
        String value = address.trim().toUpperCase(Locale.US);
        return value.isEmpty() ? null : "mac:" + value;
    }

    /** 配对成功后落盘：SN 键为主，蓝牙地址只作兜底。 */
    static void save(Context context, String serial, String address, byte[] key16) {
        if (context == null || key16 == null || key16.length < 16) return;
        // 全零 / 全 FF 不是有效会话密码；旧版本有把占位数组存进本机的记录
        if (!isUsable(key16)) return;
        String primary = (serial == null || serial.trim().isEmpty()) ? null : snKey(serial);
        String fallback = macKey(address);
        if (primary == null && fallback == null) return;
        synchronized (PairKeyStore.class) {
            try {
                JSONObject all = read(context, KEY_V2);
                String hex = toHex(key16, 16);
                // 有 SN 就只写 SN 键：再写一条 MAC 键会让「已存 N 条」翻倍，也躲不开地址随机化
                if (primary != null) {
                    all.put(primary, hex);
                } else {
                    all.put(fallback, hex);
                }
                trim(all);
                write(context, KEY_V2, all);
                if (serial != null && !serial.trim().isEmpty()) {
                    JSONObject legacy = read(context, KEY_V1);
                    String legacyKey = serial.trim().toUpperCase(Locale.US);
                    if (legacy.has(legacyKey)) {
                        legacy.remove(legacyKey);
                        write(context, KEY_V1, legacy);
                    }
                }
            } catch (Exception ignored) {
            }
        }
    }

    /** SN 优先，其次旧版纯 SN 条目（命中即迁移），最后蓝牙地址。 */
    static byte[] load(Context context, String serial, String address) {
        if (context == null) return null;
        synchronized (PairKeyStore.class) {
            try {
                JSONObject all = read(context, KEY_V2);
                if (serial != null && !serial.trim().isEmpty()) {
                    byte[] hit = parse(all.optString(snKey(serial), ""));
                    if (hit != null) {
                        if (isUsable(hit)) return hit;
                        all.remove(snKey(serial));
                        write(context, KEY_V2, all);
                    }
                    String legacyKey = serial.trim().toUpperCase(Locale.US);
                    JSONObject legacy = read(context, KEY_V1);
                    byte[] old = parse(legacy.optString(legacyKey, ""));
                    if (old != null) {
                        legacy.remove(legacyKey);
                        write(context, KEY_V1, legacy);
                        if (!isUsable(old)) return null;
                        all.put(snKey(serial), toHex(old, 16));
                        trim(all);
                        write(context, KEY_V2, all);
                        return old;
                    }
                }
                String fallback = macKey(address);
                if (fallback != null) {
                    byte[] hit = parse(all.optString(fallback, ""));
                    if (hit != null) {
                        if (isUsable(hit)) return hit;
                        all.remove(fallback);
                        write(context, KEY_V2, all);
                    }
                }
                return null;
            } catch (Exception ignored) {
                return null;
            }
        }
    }

    static boolean has(Context context, String serial, String address) {
        return load(context, serial, address) != null;
    }

    /** 扫描列表用：广播名本身就是 14 位 SN 时，判断本机有没有这台车的密钥。 */
    static boolean hasForName(Context context, String advertisedName) {
        if (context == null || advertisedName == null) return false;
        String value = advertisedName.trim().toUpperCase(Locale.US);
        if (!value.matches("[A-Z0-9]{12,16}")) return false;
        return load(context, value, null) != null;
    }

    /** 有车就只清这台车，没车就整库清空。 */
    static void remove(Context context, String serial, String address) {
        if (context == null) return;
        synchronized (PairKeyStore.class) {
            try {
                JSONObject all = read(context, KEY_V2);
                boolean cleaned = false;
                String primary = (serial == null || serial.trim().isEmpty()) ? null : snKey(serial);
                String fallback = macKey(address);
                if (primary != null) {
                    all.remove(primary);
                    cleaned = true;
                }
                if (fallback != null) {
                    all.remove(fallback);
                    cleaned = true;
                }
                if (!cleaned) all = new JSONObject();
                write(context, KEY_V2, all);
                if (primary == null && fallback == null) write(context, KEY_V1, new JSONObject());
            } catch (Exception ignored) {
            }
        }
    }

    static int count(Context context) {
        if (context == null) return 0;
        synchronized (PairKeyStore.class) {
            try {
                return read(context, KEY_V2).length();
            } catch (Exception ignored) {
                return 0;
            }
        }
    }

    /** 列出现存条目的索引键，调试用；不含密钥本体。 */
    static List<String> index(Context context) {
        List<String> out = new ArrayList<>();
        if (context == null) return out;
        synchronized (PairKeyStore.class) {
            try {
                JSONObject all = read(context, KEY_V2);
                Iterator<String> keys = all.keys();
                while (keys.hasNext()) out.add(keys.next());
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    /** 只显示前后各 4 位十六进制，避免整把密钥出现在界面和日志里。 */
    static String fingerprint(byte[] key16) {
        if (key16 == null || key16.length < 16) return "--";
        String hex = toHex(key16, 16).toUpperCase(Locale.US);
        return hex.substring(0, 4) + "…" + hex.substring(28, 32);
    }

    /** 全零 / 全 FF 的密钥一定是占位或脏数据，拿去认证只会白等一次超时。 */
    static boolean isUsable(byte[] key16) {
        if (key16 == null || key16.length < 16) return false;
        boolean allZero = true;
        boolean allOnes = true;
        for (int index = 0; index < 16; index++) {
            int value = key16[index] & 0xFF;
            if (value != 0x00) allZero = false;
            if (value != 0xFF) allOnes = false;
        }
        return !allZero && !allOnes;
    }

    private static void trim(JSONObject all) {
        while (all.length() > MAX_ENTRIES) {
            Iterator<String> keys = all.keys();
            if (!keys.hasNext()) break;
            all.remove(keys.next());
        }
    }

    private static byte[] parse(String hex) {
        if (hex == null || hex.length() < 32) return null;
        try {
            return fromHex(hex.substring(0, 32));
        } catch (Exception error) {
            return null;
        }
    }

    private static JSONObject read(Context context, String key) {
        try {
            return new JSONObject(prefs(context).getString(key, "{}"));
        } catch (Exception error) {
            return new JSONObject();
        }
    }

    private static void write(Context context, String key, JSONObject value) {
        prefs(context).edit().putString(key, value.toString()).apply();
    }

    private static String toHex(byte[] data, int length) {
        StringBuilder builder = new StringBuilder(length * 2);
        for (int index = 0; index < length; index++) {
            builder.append(String.format(Locale.US, "%02x", data[index] & 0xFF));
        }
        return builder.toString();
    }

    private static byte[] fromHex(String hex) {
        byte[] out = new byte[hex.length() / 2];
        for (int index = 0; index < out.length; index++) {
            out[index] = (byte) Integer.parseInt(hex.substring(index * 2, index * 2 + 2), 16);
        }
        return out;
    }
}
