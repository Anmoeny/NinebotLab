package com.ninebot.lab;

import java.security.MessageDigest;
import java.util.Locale;

/**
 * 静态氛围灯配置模型：对应 DIS 固件里 F2ZL 配置块的 20 个 32 位字。
 * 移植自上游 NinebotDebug 2.9.1-ambient-test 的 F2zLightingConfig。
 */
final class LightingStudioConfig {
    static final int MODE_SOLID = 0;
    static final int MODE_STROBE = 1;
    static final int MODE_BREATH = 2;
    static final int MODE_DUAL_ALT = 3;
    static final int MODE_RAINBOW = 4;
    static final int MODE_DUAL_BREATH = 5;

    static final String[] MODE_LABELS = {"常亮", "爆闪", "呼吸", "双色交替", "彩虹", "双色呼吸"};
    static final String[] RIDE_MODE_LABELS = {"原厂功率变色", "爆闪", "呼吸", "双色交替", "彩虹", "双色呼吸"};
    static final String[] BREATH_LABELS = {"约 0.5 秒", "约 1 秒", "约 2 秒", "约 4 秒", "约 8 秒"};

    static final int SOURCE_OFF = 0;
    static final int SOURCE_STOCK_RECOLOR = 1;
    static final int SOURCE_STOCK_PLUS_CUSTOM = 2;
    static final int SOURCE_CUSTOM_ONLY = 3;
    static final int SOURCE_STOCK_ORIG_PRIORITY = 4;
    static final String[] SOURCE_LABELS = {
            "关闭氮气自定义",
            "原厂触发仅换色",
            "原厂优先＋自定义兜底",
            "仅自定义触发",
            "原厂氮气原样优先（默认）"
    };

    static final int TRIGGER_FIXED_KW = 0;
    static final int TRIGGER_PEAK_PCT = 1;
    static final int TRIGGER_THROTTLE_PCT = 2;
    static final String[] TRIGGER_LABELS = {
            "固定千瓦触发 (kW)",
            "24MZ 峰值百分比 (%)",
            "油门开度触发 (%)"
    };

    static final int[] CONFIRM_DELAY_OPTIONS = {0, 50, 100, 200, 300, 500};
    static final int[] EXIT_DELAY_OPTIONS = {0, 100, 250, 500, 1000};

    static final class Zone {
        int mode;
        int freqHz;
        int breathShift;
        int primaryRgb;
        int secondRgb;

        Zone(int mode, int freqHz, int breathShift, int primaryRgb, int secondRgb) {
            this.mode = clamp(mode, 0, 5);
            this.freqHz = clamp(freqHz, 1, 10);
            this.breathShift = clamp(breathShift, 1, 5);
            this.primaryRgb = 0xFF000000 | (primaryRgb & 0x00FFFFFF);
            this.secondRgb = 0xFF000000 | (secondRgb & 0x00FFFFFF);
        }

        Zone copy() {
            return new Zone(mode, freqHz, breathShift, primaryRgb, secondRgb);
        }

        int packWord0() {
            int f = clamp(freqHz, 1, 10) - 1;
            return (f << 27) | (clamp(mode, 0, 5) << 24) | (primaryRgb & 0x00FFFFFF);
        }

        int packWord1() {
            return (clamp(breathShift, 1, 5) << 24) | (secondRgb & 0x00FFFFFF);
        }

        static Zone fromWords(int word0, int word1) {
            int m = (word0 >>> 24) & 7;
            int f = ((word0 >>> 27) & 0x1F) + 1;
            int s = (word1 >>> 24) & 0xFF;
            return new Zone(m, f, s, word0 & 0x00FFFFFF, word1 & 0x00FFFFFF);
        }
    }

    Zone park;
    Zone ride;
    Zone nitro;
    int nitroSource;
    int customTriggerType;
    int powerKwWatts;
    int peakPercent;
    int throttlePercent;
    int minSpeedMkmh;
    int confirmDelayMs;
    int exitDelayMs;
    boolean followHeadlightDim;
    boolean unlockSpeedDisplay25;
    int bootDelayMs;

    static LightingStudioConfig defaults() {
        LightingStudioConfig cfg = new LightingStudioConfig();
        cfg.park = new Zone(MODE_BREATH, 4, 3, 0xFFFF69B4, 0xFF00D7FF);
        cfg.ride = new Zone(MODE_DUAL_BREATH, 4, 3, 0xFF87CEFA, 0xFFFF4FD8);
        cfg.nitro = new Zone(MODE_STROBE, 4, 3, 0xFFFF69B4, 0xFF00D7FF);
        cfg.nitroSource = SOURCE_STOCK_ORIG_PRIORITY;
        cfg.customTriggerType = TRIGGER_FIXED_KW;
        cfg.powerKwWatts = 2000;
        cfg.peakPercent = 50;
        cfg.throttlePercent = 60;
        cfg.minSpeedMkmh = 0;
        cfg.confirmDelayMs = 100;
        cfg.exitDelayMs = 250;
        cfg.followHeadlightDim = true;
        cfg.unlockSpeedDisplay25 = true;
        cfg.bootDelayMs = 5000;
        return cfg;
    }

    void sanitize() {
        park = new Zone(park.mode, park.freqHz, park.breathShift, park.primaryRgb, park.secondRgb);
        ride = new Zone(ride.mode, ride.freqHz, ride.breathShift, ride.primaryRgb, ride.secondRgb);
        nitro = new Zone(nitro.mode, nitro.freqHz, nitro.breathShift, nitro.primaryRgb, nitro.secondRgb);
        nitroSource = clamp(nitroSource, 0, 4);
        customTriggerType = clamp(customTriggerType, 0, 2);
        powerKwWatts = clamp(powerKwWatts, 100, 30000);
        peakPercent = clamp(peakPercent, 0, 100);
        throttlePercent = clamp(throttlePercent, 1, 100);
        minSpeedMkmh = clamp(minSpeedMkmh, 0, 99900);
        confirmDelayMs = clamp(confirmDelayMs, 0, 5000);
        exitDelayMs = clamp(exitDelayMs, 0, 5000);
        bootDelayMs = clamp(bootDelayMs, 0, 15000);
    }

    String triggerText() {
        if (customTriggerType == TRIGGER_FIXED_KW) {
            return String.format(Locale.US, "固定 %.1f kW", powerKwWatts / 1000.0);
        }
        if (customTriggerType == TRIGGER_PEAK_PCT) return "峰值 " + peakPercent + "%";
        return "油门 " + throttlePercent + "%";
    }

    String speedText(LightingFirmwareBuilder.ModelSpec spec) {
        if (spec == null) return "—";
        if (!spec.hasSpeedPatch()) return "本机型无单独解 25 显补丁";
        return unlockSpeedDisplay25 ? "已解除 25 km/h 表显上限（不动电机限速）" : "保留原厂 25 km/h 表显上限";
    }

    String summaryText(LightingFirmwareBuilder.ModelSpec spec) {
        sanitize();
        String warn = spec != null && !spec.verifiedOnVehicle
                ? "⚠ 未实车验证机型 · 请慎用\n" : "";
        return warn + String.format(Locale.US,
                "配置指纹：%s\nP 档：%s #%06X\n行车：%s #%06X\n氮气：%s %dHz · %s\n速度显示：%s",
                fingerprint(),
                MODE_LABELS[park.mode], park.primaryRgb & 0xFFFFFF,
                MODE_LABELS[ride.mode], ride.primaryRgb & 0xFFFFFF,
                MODE_LABELS[nitro.mode], nitro.freqHz, SOURCE_LABELS[nitroSource],
                speedText(spec));
    }

    /** 8 位配置指纹：同一份设置稳定、改任何一个字段就变，用来区分「新包」与「旧包」。 */
    String fingerprint() {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(serialize().getBytes("UTF-8"));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 4; i++) sb.append(String.format(Locale.US, "%02X", digest[i] & 0xFF));
            return sb.toString();
        } catch (Exception ignored) {
            return "00000000";
        }
    }

    String suggestedFileName(LightingFirmwareBuilder.ModelSpec spec) {
        sanitize();
        String srcShort = new String[]{"关闭氮气", "原厂换色", "原厂加自定义", "仅自定义", "原厂优先"}[nitroSource];
        String trigPart = (nitroSource == SOURCE_CUSTOM_ONLY || nitroSource == SOURCE_STOCK_PLUS_CUSTOM)
                ? (customTriggerType == TRIGGER_FIXED_KW
                ? String.format(Locale.US, "_%.1fkW", powerKwWatts / 1000.0)
                : customTriggerType == TRIGGER_PEAK_PCT
                ? ("_峰值" + peakPercent + "pct")
                : ("_油门" + throttlePercent + "pct"))
                : "";
        String tag = spec == null
                ? "LIGHT"
                : (spec.verifiedOnVehicle ? spec.shortFileTag : spec.shortFileTag + "_未测试慎用");
        String spd = spec != null && spec.hasSpeedPatch() && unlockSpeedDisplay25 ? "_解25显" : "";
        return tag + spd + "_" + srcShort + trigPart + "_" + MODE_LABELS[nitro.mode]
                + "_" + nitro.freqHz + "Hz_" + fingerprint() + ".bin";
    }

    /** 存档：20 个 32 位字，逗号分隔，便于 SharedPreferences 直接放。 */
    String serialize() {
        sanitize();
        return park.packWord0() + "," + park.packWord1() + ","
                + ride.packWord0() + "," + ride.packWord1() + ","
                + nitro.packWord0() + "," + nitro.packWord1() + ","
                + nitroSource + "," + customTriggerType + ","
                + powerKwWatts + "," + peakPercent + "," + throttlePercent + ","
                + minSpeedMkmh + "," + confirmDelayMs + "," + exitDelayMs + ","
                + (followHeadlightDim ? 1 : 0) + "," + (unlockSpeedDisplay25 ? 1 : 0) + ","
                + bootDelayMs;
    }

    static LightingStudioConfig deserialize(String raw) {
        LightingStudioConfig cfg = defaults();
        if (raw == null) return cfg;
        String[] parts = raw.split(",");
        if (parts.length < 17) return cfg;
        try {
            int[] v = new int[17];
            for (int i = 0; i < 17; i++) v[i] = Integer.parseInt(parts[i].trim());
            cfg.park = Zone.fromWords(v[0], v[1]);
            cfg.ride = Zone.fromWords(v[2], v[3]);
            cfg.nitro = Zone.fromWords(v[4], v[5]);
            cfg.nitroSource = v[6];
            cfg.customTriggerType = v[7];
            cfg.powerKwWatts = v[8];
            cfg.peakPercent = v[9];
            cfg.throttlePercent = v[10];
            cfg.minSpeedMkmh = v[11];
            cfg.confirmDelayMs = v[12];
            cfg.exitDelayMs = v[13];
            cfg.followHeadlightDim = v[14] != 0;
            cfg.unlockSpeedDisplay25 = v[15] != 0;
            cfg.bootDelayMs = v[16];
            cfg.sanitize();
        } catch (NumberFormatException ignored) {
            return defaults();
        }
        return cfg;
    }

    static int clamp(int v, int lo, int hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
