package com.ninebot.lab;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Remember dashboards that completed a pairing handshake, so the next scan can
 * float them to the top of the list and tag them as already paired.
 */
final class PairedDeviceStore {
    private static final String PREFS = "ninebot_lab_paired";
    private static final String KEY = "entries_v1";
    private static final int MAX_ENTRIES = 40;

    private static List<Entry> cache;
    private static Context appContext;

    private PairedDeviceStore() {
    }

    static final class Entry {
        final String address;
        final String serial;
        final String advertisedName;
        final long savedAt;

        Entry(String address, String serial, String advertisedName, long savedAt) {
            this.address = address == null ? "" : address.toUpperCase(Locale.US);
            this.serial = serial == null ? "" : serial.toUpperCase(Locale.US);
            this.advertisedName = advertisedName == null ? "" : advertisedName;
            this.savedAt = savedAt;
        }

        boolean matches(String deviceAddress, String advertised) {
            String addr = deviceAddress == null ? "" : deviceAddress.toUpperCase(Locale.US);
            if (!this.address.isEmpty() && !addr.isEmpty() && this.address.equals(addr)) return true;
            String name = advertised == null ? "" : advertised.toUpperCase(Locale.US);
            return !this.serial.isEmpty() && !name.isEmpty() && this.serial.equals(name);
        }
    }

    private static SharedPreferences prefs(Context context) {
        if (appContext == null) appContext = context.getApplicationContext();
        return appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    static List<Entry> entries(Context context) {
        if (cache != null) return cache;
        List<Entry> list = new ArrayList<>();
        try {
            String raw = prefs(context).getString(KEY, "");
            if (raw != null && !raw.isEmpty()) {
                JSONArray array = new JSONArray(raw);
                for (int i = 0; i < array.length(); i++) {
                    JSONObject item = array.optJSONObject(i);
                    if (item == null) continue;
                    list.add(new Entry(item.optString("a"), item.optString("s"),
                            item.optString("n"), item.optLong("t")));
                }
            }
        } catch (Exception ignored) {
        }
        cache = list;
        return cache;
    }

    static boolean isPaired(Context context, String address, String advertisedName) {
        for (Entry entry : entries(context)) {
            if (entry.matches(address, advertisedName)) return true;
        }
        return false;
    }

    static int pairedCount(Context context, List<String> addresses, List<String> names) {
        int count = 0;
        for (Entry entry : entries(context)) {
            for (int i = 0; i < addresses.size(); i++) {
                String name = i < names.size() ? names.get(i) : null;
                if (entry.matches(addresses.get(i), name)) {
                    count++;
                    break;
                }
            }
        }
        return count;
    }

    static void remember(Context context, String address, String serial, String advertisedName) {
        if (address == null || address.isEmpty()) return;
        List<Entry> list = entries(context);
        List<Entry> next = new ArrayList<>();
        next.add(new Entry(address, serial, advertisedName, System.currentTimeMillis()));
        for (Entry entry : list) {
            if (entry.matches(address, serial) || entry.matches(address, advertisedName)) continue;
            next.add(entry);
        }
        while (next.size() > MAX_ENTRIES) next.remove(next.size() - 1);
        cache = next;
        save(context);
    }

    static void forget(Context context, String address) {
        List<Entry> next = new ArrayList<>();
        for (Entry entry : entries(context)) {
            if (!entry.matches(address, null)) next.add(entry);
        }
        cache = next;
        save(context);
    }

    private static void save(Context context) {
        JSONArray array = new JSONArray();
        try {
            for (Entry entry : entries(context)) {
                JSONObject item = new JSONObject();
                item.put("a", entry.address);
                item.put("s", entry.serial);
                item.put("n", entry.advertisedName);
                item.put("t", entry.savedAt);
                array.put(item);
            }
        } catch (Exception ignored) {
        }
        prefs(context).edit().putString(KEY, array.toString()).apply();
    }
}
