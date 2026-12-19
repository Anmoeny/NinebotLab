package com.ninebot.lab;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONObject;

import java.util.Iterator;

/**
 * 临时配对密钥：配对成功后按车架号把 16 字节 BLE 密钥留在本机。
 * 下次连到同一台车先用它免按键认证，失败了再退回按键配对，不会把人锁在外面。
 */
final class PairKeyStore {
    private static final String PREFS = "ninebot_lab_pair_key";
    private static final String KEY = "keys_v1";
    private static final int MAX_ENTRIES = 40;

    private PairKeyStore() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static void save(Context context, String serial, byte[] key16) {
        if (context == null || serial == null || serial.isEmpty() || key16 == null) return;
        if (key16.length < 16) return;
        synchronized (PairKeyStore.class) {
            try {
                JSONObject all = read(context);
                all.put(serial.toUpperCase(), toHex(key16, 16));
                while (all.length() > MAX_ENTRIES) {
                    Iterator<String> keys = all.keys();
                    if (!keys.hasNext()) break;
                    all.remove(keys.next());
                }
                prefs(context).edit().putString(KEY, all.toString()).apply();
            } catch (Exception ignored) {
            }
        }
    }

    /** 有该车架号的密钥就返回 16 字节，没有返回 null。 */
    static byte[] load(Context context, String serial) {
        if (context == null || serial == null || serial.isEmpty()) return null;
        synchronized (PairKeyStore.class) {
            try {
                String hex = read(context).optString(serial.toUpperCase(), "");
                if (hex.length() < 32) return null;
                return fromHex(hex);
            } catch (Exception ignored) {
                return null;
            }
        }
    }

    static boolean has(Context context, String serial) {
        return load(context, serial) != null;
    }

    static void remove(Context context, String serial) {
        if (context == null || serial == null) return;
        synchronized (PairKeyStore.class) {
            try {
                JSONObject all = read(context);
                all.remove(serial.toUpperCase());
                prefs(context).edit().putString(KEY, all.toString()).apply();
            } catch (Exception ignored) {
            }
        }
    }

    static int count(Context context) {
        synchronized (PairKeyStore.class) {
            return read(context).length();
        }
    }

    private static JSONObject read(Context context) {
        try {
            return new JSONObject(prefs(context).getString(KEY, "{}"));
        } catch (Exception error) {
            return new JSONObject();
        }
    }

    private static String toHex(byte[] data, int length) {
        StringBuilder builder = new StringBuilder(length * 2);
        for (int index = 0; index < length; index++) {
            builder.append(String.format("%02x", data[index] & 0xFF));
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
