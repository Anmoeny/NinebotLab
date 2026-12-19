package com.ninebot.lab;

import android.content.Context;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 可手动维护的车型表。
 *
 * 匹配规则：BLE 广播名 / 车辆 SN 的前四位代号。
 * 同一代号可能对应多个车型，例如 2PDA。
 *
 * 数据来源有两层：
 * 1. 内置表（本文件的 BUILTIN 区，随 APK 发布）；
 * 2. 本地表（应用 data 目录下的 vehicle_models.json，由「更多 → 过滤车型列表」写入）。
 *    本地表只记录“新增的车型”和“被移除的内置车型”，启动时与内置表合并生效。
 */
public final class VehicleModelCatalog {

    /** 本地覆盖文件名，位于 {@code Context#getFilesDir()} 下。 */
    public static final String STORE_NAME = "vehicle_models.json";

    private static final Map<String, List<ModelEntry>> BUILTIN = new LinkedHashMap<>();
    private static final Map<String, List<ModelEntry>> EFFECTIVE = new LinkedHashMap<>();
    private static final LinkedHashMap<String, ModelEntry> ADDED = new LinkedHashMap<>();
    private static final LinkedHashSet<String> REMOVED = new LinkedHashSet<>();

    static {
        // ===== 内置表：四位代号 / 车型名 =====
        builtinAdd("2TDA", "FzMix 2025");
        builtinAdd("2PDE", "MzMIX 2025");
        builtinAdd("2PDA", "MzMAX 2025");
        builtinAdd("0WDA", "MzMIX 2024");
        builtinAdd("2PDD", "Mz110");
        builtinAdd("2VDA", "MMAX110 Mk2");
        builtinAdd("2PDA", "MMAX2 110P");
        builtinAdd("1RDA", "MMAX2 110P");
        builtinAdd("1RDF", "MMAX2 110P EVA");
        builtinAdd("N4DE", "Dz110P");
        builtinAdd("N4DI", "Dz110P Mk2");
        builtinAdd("1PDB", "Kz110");
        builtinAdd("0KDK", "F2z110 MAX");
        builtinAdd("0MDA", "Cz90");
        builtinAdd("26DA", "Fz1 60");
        builtinAdd("36DC", "FZ330");
        builtinAdd("36DB", "Fz3 110");
        builtinAdd("3QDB", "Fz5 110");
        builtinAdd("4LDA", "Mz3 30");
        builtinAdd("4LDB", "Mz3 30闪骑");
        builtinAdd("2HDC", "N3 70c");
        // ===== 内置表结束 =====
        rebuild();
    }

    private VehicleModelCatalog() {
    }

    // ------------------------------------------------------------------ 读取

    /** 启动时调用：读取 data 目录的本地表并与内置表合并。可重复调用。 */
    public static synchronized void load(Context context) {
        ADDED.clear();
        REMOVED.clear();
        File file = storeFile(context);
        if (file.isFile()) {
            try {
                String raw = new String(Files.readAllBytes(file.toPath()), StandardCharsets.UTF_8);
                JSONObject root = new JSONObject(raw);
                JSONArray added = root.optJSONArray("added");
                if (added != null) {
                    for (int index = 0; index < added.length(); index++) {
                        JSONObject item = added.optJSONObject(index);
                        if (item == null) continue;
                        String code = normalizeCode(item.optString("code", ""));
                        String name = item.optString("name", "").trim();
                        if (code.isEmpty() || name.isEmpty()) continue;
                        ADDED.put(keyOf(code, name), new ModelEntry(code, name));
                    }
                }
                JSONArray removed = root.optJSONArray("removed");
                if (removed != null) {
                    for (int index = 0; index < removed.length(); index++) {
                        String key = removed.optString(index, "");
                        if (!key.isEmpty()) REMOVED.add(key.toUpperCase(Locale.US));
                    }
                }
            } catch (Exception ignored) {
                // 本地表损坏就按“无覆盖”处理，不阻塞启动
            }
        }
        rebuild();
    }

    public static synchronized List<ModelRow> rows() {
        List<ModelRow> rows = new ArrayList<>();
        for (List<ModelEntry> entries : EFFECTIVE.values()) {
            for (ModelEntry entry : entries) {
                rows.add(new ModelRow(
                        entry.code,
                        entry.name,
                        ADDED.containsKey(keyOf(entry.code, entry.name))
                ));
            }
        }
        return rows;
    }

    public static synchronized int builtinCount() {
        int count = 0;
        for (List<ModelEntry> entries : BUILTIN.values()) count += entries.size();
        return count;
    }

    public static synchronized boolean hasLocalOverride() {
        return !ADDED.isEmpty() || !REMOVED.isEmpty();
    }

    // ------------------------------------------------------------------ 写入

    /** 新增一条本地车型；已存在相同代号+名称时返回 false。 */
    public static synchronized boolean addEntry(Context context, String code, String name) {
        String normalizedCode = normalizeCode(code);
        String trimmedName = name == null ? "" : name.trim();
        if (normalizedCode.length() != 4 || trimmedName.isEmpty()) return false;
        String key = keyOf(normalizedCode, trimmedName);
        if (EFFECTIVE.containsKey(normalizedCode) && containsName(normalizedCode, trimmedName)
                && !REMOVED.contains(key)) {
            return false;
        }
        ADDED.put(key, new ModelEntry(normalizedCode, trimmedName));
        REMOVED.remove(key);
        rebuild();
        save(context);
        return true;
    }

    /** 移除一条车型：本地新增的直接删除，内置的记为“已移除”。 */
    public static synchronized boolean removeEntry(Context context, String code, String name) {
        String normalizedCode = normalizeCode(code);
        String trimmedName = name == null ? "" : name.trim();
        String key = keyOf(normalizedCode, trimmedName);
        boolean changed = false;
        if (ADDED.remove(key) != null) changed = true;
        if (containsBuiltin(normalizedCode, trimmedName) && REMOVED.add(key)) changed = true;
        if (changed) {
            rebuild();
            save(context);
        }
        return changed;
    }

    /** 清空全部本地改动，回到纯内置表。 */
    public static synchronized void clearLocal(Context context) {
        ADDED.clear();
        REMOVED.clear();
        rebuild();
        File file = storeFile(context);
        if (file.isFile()) {
            //noinspection ResultOfMethodCallIgnored
            file.delete();
        }
    }

    // ------------------------------------------------------------------ 匹配

    public static Match find(String advertisedSerial) {
        String serial = normalize(advertisedSerial);
        if (serial.length() < 4) {
            return null;
        }
        List<ModelEntry> entries = EFFECTIVE.get(serial.substring(0, 4));
        if (entries == null || entries.isEmpty()) {
            return null;
        }

        Set<String> names = new LinkedHashSet<>();
        for (ModelEntry entry : entries) {
            names.add(entry.name);
        }
        return new Match(entries.get(0).code, String.join(" / ", names));
    }

    public static String displayName(String advertisedSerial) {
        Match match = find(advertisedSerial);
        return match == null ? null : match.displayName;
    }

    public static String scanLabel(String advertisedSerial) {
        Match match = find(advertisedSerial);
        if (match == null) {
            return null;
        }
        return match.displayName + " (" + match.code + ")";
    }

    public static boolean isKnownSerial(String advertisedSerial) {
        String serial = normalize(advertisedSerial);
        if (!serial.matches("^[A-Z0-9]{14,16}$")) {
            return false;
        }
        return EFFECTIVE.containsKey(serial.substring(0, 4));
    }

    // ------------------------------------------------------------------ 内部

    private static void builtinAdd(String code, String name) {
        String normalized = normalizeCode(code);
        BUILTIN.computeIfAbsent(normalized, ignored -> new ArrayList<>())
                .add(new ModelEntry(normalized, name));
    }

    private static void rebuild() {
        EFFECTIVE.clear();
        for (Map.Entry<String, List<ModelEntry>> group : BUILTIN.entrySet()) {
            List<ModelEntry> kept = new ArrayList<>();
            for (ModelEntry entry : group.getValue()) {
                if (!REMOVED.contains(keyOf(entry.code, entry.name))) kept.add(entry);
            }
            if (!kept.isEmpty()) EFFECTIVE.put(group.getKey(), kept);
        }
        for (ModelEntry entry : ADDED.values()) {
            List<ModelEntry> group = EFFECTIVE.computeIfAbsent(entry.code, ignored -> new ArrayList<>());
            boolean duplicated = false;
            for (ModelEntry existing : group) {
                if (existing.name.equalsIgnoreCase(entry.name)) {
                    duplicated = true;
                    break;
                }
            }
            if (!duplicated) group.add(entry);
        }
    }

    private static boolean containsBuiltin(String code, String name) {
        List<ModelEntry> entries = BUILTIN.get(code);
        if (entries == null) return false;
        for (ModelEntry entry : entries) {
            if (entry.name.equalsIgnoreCase(name)) return true;
        }
        return false;
    }

    private static boolean containsName(String code, String name) {
        List<ModelEntry> entries = EFFECTIVE.get(code);
        if (entries == null) return false;
        for (ModelEntry entry : entries) {
            if (entry.name.equalsIgnoreCase(name)) return true;
        }
        return false;
    }

    private static void save(Context context) {
        try {
            JSONObject root = new JSONObject();
            JSONArray added = new JSONArray();
            for (ModelEntry entry : ADDED.values()) {
                JSONObject item = new JSONObject();
                item.put("code", entry.code);
                item.put("name", entry.name);
                added.put(item);
            }
            JSONArray removed = new JSONArray();
            for (String key : REMOVED) removed.put(key);
            root.put("added", added);
            root.put("removed", removed);
            root.put("updated_at", System.currentTimeMillis());

            byte[] payload = root.toString(2).getBytes(StandardCharsets.UTF_8);
            File target = storeFile(context);
            File temp = new File(target.getParentFile(), STORE_NAME + ".tmp");
            try (FileOutputStream out = new FileOutputStream(temp)) {
                out.write(payload);
                out.flush();
                out.getFD().sync();
            }
            if (target.exists() && !target.delete()) {
                // 删不掉就直接覆盖，下面 renameTo 会失败并走兜底写入
            }
            if (!temp.renameTo(target)) {
                try (FileOutputStream out = new FileOutputStream(target)) {
                    out.write(payload);
                }
                //noinspection ResultOfMethodCallIgnored
                temp.delete();
            }
        } catch (Exception ignored) {
            // 存储失败不影响内存中的生效表
        }
    }

    public static File storeFile(Context context) {
        return new File(context.getFilesDir(), STORE_NAME);
    }

    private static String keyOf(String code, String name) {
        return (code + "|" + name).toUpperCase(Locale.US);
    }

    private static String normalizeCode(String value) {
        return value == null ? "" : value.trim().toUpperCase(Locale.US);
    }

    private static String normalize(String value) {
        return value == null ? "" : value.trim().toUpperCase(Locale.US);
    }

    private static final class ModelEntry {
        final String code;
        final String name;

        ModelEntry(String code, String name) {
            this.code = code;
            this.name = name;
        }
    }

    /** 供列表界面使用的只读行。 */
    public static final class ModelRow {
        public final String code;
        public final String name;
        public final boolean local;

        ModelRow(String code, String name, boolean local) {
            this.code = code;
            this.name = name;
            this.local = local;
        }
    }

    public static final class Match {
        public final String code;
        public final String displayName;

        Match(String code, String displayName) {
            this.code = code;
            this.displayName = displayName;
        }
    }
}
