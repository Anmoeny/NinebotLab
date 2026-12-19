package com.ninebot.lab;

/** DIS F2 calibration storage and F3 raw throttle channels. */
final class ThrottleLightingProtocol {
    static final int SETTINGS_INDEX = 0xF2;
    static final int INPUTS_INDEX = 0xF3;
    static final int VERSION = 1;
    static final int MARKER = 0xA5;
    static final int MCU_HANDLE = 0;
    static final int LOCAL_HANDLE_AD = 1;
    static final int VCU_CAN_HANDLE_AD = 2;

    private ThrottleLightingProtocol() { }

    static final class Settings {
        final boolean enabled;
        final int thresholdPercent;
        final int source;
        final int red;
        final int green;
        final int blue;
        final int releasedRaw;
        final int fullThrottleRaw;

        Settings(boolean enabled, int thresholdPercent, int source, int red, int green, int blue,
                 int releasedRaw, int fullThrottleRaw) {
            if (thresholdPercent < 0 || thresholdPercent > 100) {
                throw new IllegalArgumentException("油门阈值必须在 0 到 100% 之间");
            }
            if (source < MCU_HANDLE || source > VCU_CAN_HANDLE_AD) {
                throw new IllegalArgumentException("油门输入来源无效");
            }
            checkChannel(red);
            checkChannel(green);
            checkChannel(blue);
            int maximum = source == MCU_HANDLE ? 255 : 65535;
            if (releasedRaw < 0 || releasedRaw > maximum || fullThrottleRaw < 0 || fullThrottleRaw > maximum) {
                throw new IllegalArgumentException("油门校准端点超出来源范围");
            }
            if (enabled && releasedRaw == fullThrottleRaw) {
                throw new IllegalArgumentException("启用前必须完成有效油门端点校准");
            }
            this.enabled = enabled;
            this.thresholdPercent = thresholdPercent;
            this.source = source;
            this.red = red;
            this.green = green;
            this.blue = blue;
            this.releasedRaw = releasedRaw;
            this.fullThrottleRaw = fullThrottleRaw;
        }

        int rgb() { return 0xFF000000 | (red << 16) | (green << 8) | blue; }
        boolean calibrated() { return releasedRaw != fullThrottleRaw; }
        boolean sameSetting(Settings other) {
            return other != null && enabled == other.enabled && thresholdPercent == other.thresholdPercent
                    && source == other.source && red == other.red && green == other.green && blue == other.blue
                    && releasedRaw == other.releasedRaw && fullThrottleRaw == other.fullThrottleRaw;
        }
        Settings withEnabled(boolean value) {
            return new Settings(value, thresholdPercent, source, red, green, blue, releasedRaw, fullThrottleRaw);
        }
        Settings withSource(int value) {
            return new Settings(false, thresholdPercent, value, red, green, blue, 0, 0);
        }
        Settings withReleased(int raw) {
            return new Settings(false, thresholdPercent, source, red, green, blue, raw, fullThrottleRaw);
        }
        Settings withFullThrottle(int raw) {
            return new Settings(false, thresholdPercent, source, red, green, blue, releasedRaw, raw);
        }
        Settings withColor(int color) {
            return new Settings(enabled, thresholdPercent, source, (color >>> 16) & 255,
                    (color >>> 8) & 255, color & 255, releasedRaw, fullThrottleRaw);
        }
    }

    static final class Inputs {
        final int validMask;
        final int mcuHandle;
        final int localHandleAd;
        final int vcuCanHandleAd;
        final int vcu5vAd;
        Inputs(int validMask, int mcuHandle, int localHandleAd, int vcuCanHandleAd, int vcu5vAd) {
            this.validMask = validMask & 15;
            this.mcuHandle = mcuHandle;
            this.localHandleAd = localHandleAd;
            this.vcuCanHandleAd = vcuCanHandleAd;
            this.vcu5vAd = vcu5vAd;
            if ((validMask & 1) != 0 && (mcuHandle < 0 || mcuHandle > 255)
                    || (validMask & 2) != 0 && (localHandleAd < 0 || localHandleAd > 65535)
                    || (validMask & 4) != 0 && (vcuCanHandleAd < 0 || vcuCanHandleAd > 65535)
                    || (validMask & 8) != 0 && (vcu5vAd < 0 || vcu5vAd > 65535)) {
                throw new IllegalArgumentException("F3 油门读数超出来源范围");
            }
        }
        boolean validFor(int source) { return (validMask & (1 << source)) != 0; }
        int value(int source) {
            switch (source) {
                case MCU_HANDLE: return mcuHandle;
                case LOCAL_HANDLE_AD: return localHandleAd;
                case VCU_CAN_HANDLE_AD: return vcuCanHandleAd;
                default: throw new IllegalArgumentException("油门输入来源无效");
            }
        }
        String describe(int source) {
            if (!validFor(source)) return "当前数据无效";
            switch (source) {
                case MCU_HANDLE: return "候选 A · mcu_handle 原始值 " + mcuHandle;
                case LOCAL_HANDLE_AD: return "候选 B · handle_ad_raw_val 原始值 " + localHandleAd;
                case VCU_CAN_HANDLE_AD: return "候选 C · vcu_can_handle_ad_value 原始值 " + vcuCanHandleAd;
                default: return "来源无效";
            }
        }
        String describeAll() {
            return "A  " + (validFor(0) ? mcuHandle : "无效")
                    + "    B  " + (validFor(1) ? localHandleAd : "无效")
                    + "    C  " + (validFor(2) ? vcuCanHandleAd : "无效")
                    + "\nVCU 5V 参考原始值  " + ((validMask & 8) != 0 ? vcu5vAd : "无效")
                    + " · 有效仅指读取结构，不含更新时间";
        }
    }

    static Settings defaults() { return new Settings(false, 50, MCU_HANDLE, 255, 105, 180, 0, 0); }
    static byte[] readSettingsRequest() { return frame(SETTINGS_INDEX, new byte[0]); }
    static byte[] resetSettingsRequest() { return frame(SETTINGS_INDEX, new byte[12]); }
    static byte[] setRequest(Settings settings) {
        if (settings == null) throw new IllegalArgumentException("油门爆闪设置不能为空");
        return frame(SETTINGS_INDEX, new byte[]{VERSION, (byte) (settings.enabled ? 1 : 0),
                (byte) settings.thresholdPercent, (byte) settings.source, (byte) settings.red,
                (byte) settings.green, (byte) settings.blue, (byte) settings.releasedRaw,
                (byte) (settings.releasedRaw >>> 8), (byte) settings.fullThrottleRaw,
                (byte) (settings.fullThrottleRaw >>> 8), (byte) MARKER});
    }
    static byte[] readInputsRequest() { return frame(INPUTS_INDEX, new byte[0]); }

    static boolean isSettingsReply(byte[] value) {
        return validHeader(value, SETTINGS_INDEX, 12) && (value[7] & 255) == VERSION
                && (value[8] & 255) <= 1 && (value[9] & 255) <= 100
                && (value[10] & 255) <= VCU_CAN_HANDLE_AD && (value[18] & 255) == MARKER
                && ((value[10] & 255) != MCU_HANDLE || u16(value, 14) <= 255 && u16(value, 16) <= 255)
                && (value[8] == 0 || u16(value, 14) != u16(value, 16));
    }
    static Settings readSettings(byte[] value) {
        if (!isSettingsReply(value)) throw new IllegalArgumentException("F2 油门设置应答格式无效");
        return new Settings(value[8] != 0, value[9] & 255, value[10] & 255,
                value[11] & 255, value[12] & 255, value[13] & 255,
                u16(value, 14), u16(value, 16));
    }
    static boolean isInputsReply(byte[] value) {
        return validHeader(value, INPUTS_INDEX, 10) && (value[7] & 255) == VERSION
                && (value[8] & 255) <= 15 && (value[16] & 255) == MARKER;
    }
    static Inputs readInputs(byte[] value) {
        if (!isInputsReply(value)) throw new IllegalArgumentException("F3 油门数据应答格式无效");
        return new Inputs(value[8] & 255, value[9] & 255, u16(value, 10), u16(value, 12), u16(value, 14));
    }

    private static boolean validHeader(byte[] value, int index, int payloadLength) {
        return value != null && value.length == 7 + payloadLength
                && (value[0] & 255) == 0x5A && (value[1] & 255) == 0xA5
                && (value[2] & 255) == payloadLength && (value[3] & 255) == 1
                && (value[4] & 255) == 0x3E && (value[5] & 255) == 0x71
                && (value[6] & 255) == index;
    }
    private static byte[] frame(int index, byte[] payload) {
        byte[] result = new byte[7 + payload.length];
        result[0] = 0x5A; result[1] = (byte) 0xA5; result[2] = (byte) payload.length;
        result[3] = 0x3E; result[4] = 1; result[5] = 0x70; result[6] = (byte) index;
        System.arraycopy(payload, 0, result, 7, payload.length);
        return result;
    }
    private static int u16(byte[] value, int offset) { return (value[offset] & 255) | ((value[offset + 1] & 255) << 8); }
    private static void checkChannel(int value) {
        if (value < 0 || value > 255) throw new IllegalArgumentException("RGB 通道必须在 0 到 255 之间");
    }
}
