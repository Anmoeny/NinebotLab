package com.ninebot.lab;

import java.util.Locale;
import java.util.zip.CRC32;

/**
 * 固件容器头 0x10 CRC 校验 —— 载入固件时先验一下，避免刷进去被设备拒绝。
 *
 * 容器是 NinebotTea 加密的；解密后的明文头（小端）：
 *   0x0C  4B  payload 长度
 *   0x10  4B  头部 CRC（本类校验的就是这个字段）
 *   0x18  4B  头部大小（0x400）
 *
 * 两种容器的 CRC 算法不同：
 *   DIS（magic "RAW …"）：CRC32 覆盖整个 payload
 *   TFT（magic "RAW4…"）：采样 CRC32 —— 每 4KB 页首字节 + 页末字节 + 尾残页全量
 */
final class FirmwareHeaderCrc {

    private FirmwareHeaderCrc() {
    }

    static final class Result {
        final boolean valid;
        final int stored;    // 头部 0x10 里记录的值
        final int computed;  // 按 payload 实际算出来的值
        final String reason; // 不合法时的原因

        Result(boolean valid, int stored, int computed, String reason) {
            this.valid = valid;
            this.stored = stored;
            this.computed = computed;
            this.reason = reason == null ? "" : reason;
        }

        /** 文件信息栏里跟大小 / SHA 一起显示的一行。 */
        String metaLine() {
            if (valid) return String.format(Locale.US, "头部 CRC 0x%08X 通过", stored);
            return "⚠ 头部 0x10 CRC 不合法 · 设备会拒绝";
        }

        /** 弹窗 / 日志里的完整说明。 */
        String detail() {
            if (valid) return String.format(Locale.US, "头部 0x10 CRC 0x%08X 校验通过", stored);
            StringBuilder sb = new StringBuilder("固件头 0x10 CRC 不合法，刷入时会被设备拒绝（IAP 校验失败）。");
            if (!reason.isEmpty()) sb.append("\n").append(reason);
            return sb.toString();
        }
    }

    static Result check(byte[] firmware) {
        if (firmware == null || firmware.length < 0x400 + 16 || (firmware.length & 7) != 0) {
            return new Result(false, 0, 0,
                    "长度 " + (firmware == null ? "null" : String.valueOf(firmware.length)) + "，不是完整的九号固件容器");
        }
        byte[] plain;
        try {
            plain = new NinebotTea().decrypt(firmware);
        } catch (RuntimeException failure) {
            return new Result(false, 0, 0, "NinebotTea 解密失败：" + safeMessage(failure));
        }
        try {
            if (plain.length < 0x400) {
                return new Result(false, 0, 0, "解密后明文不足 0x400，头部不完整");
            }
            int payloadLen = readIntLE(plain, 0x0C);
            int headerSize = readIntLE(plain, 0x18);
            if (headerSize < 0x400 || headerSize > plain.length || payloadLen <= 0
                    || (long) headerSize + payloadLen > plain.length) {
                return new Result(false, 0, 0, String.format(Locale.US,
                        "头部长度字段异常（头 0x%X，载荷 %d，明文 %d）", headerSize, payloadLen, plain.length));
            }
            int stored = readIntLE(plain, 0x10);
            int full = crc32(plain, headerSize, payloadLen);
            if (stored == full) return new Result(true, stored, full, "");
            int sampled = tftSampledCrc32(plain, headerSize, payloadLen);
            if (stored == sampled) return new Result(true, stored, sampled, "");
            return new Result(false, stored, full, String.format(Locale.US,
                    "头部 0x10 记录 0x%08X，按 payload 计算的 CRC32 为 0x%08X（TFT 采样算法为 0x%08X）",
                    stored, full, sampled));
        } catch (RuntimeException failure) {
            return new Result(false, 0, 0, "解析固件头失败：" + safeMessage(failure));
        }
    }

    /** DIS 容器：整段 payload 的 CRC32。 */
    private static int crc32(byte[] plain, int offset, int length) {
        CRC32 crc = new CRC32();
        crc.update(plain, offset, length);
        return (int) crc.getValue();
    }

    /** TFT 容器：与 evatft_patch_gui.py 的 tft_header_crc 同一套采样算法。 */
    private static int tftSampledCrc32(byte[] plain, int headerSize, int payloadLen) {
        int end = headerSize + payloadLen;
        int c = 0xFFFFFFFF;
        for (int o = headerSize; o < end; o += 0x1000) {
            c = crcStep(c, plain[o]);
        }
        int start = (((headerSize + 0xFFF) & ~0xFFF) - 1);
        for (int o = start; o < end; o += 0x1000) {
            c = crcStep(c, plain[o]);
        }
        for (int o = end & ~0xFFF; o < end; o++) {
            c = crcStep(c, plain[o]);
        }
        return ~c;
    }

    private static int crcStep(int c, byte b) {
        c ^= (b & 0xFF);
        for (int i = 0; i < 8; i++) {
            c = (c & 1) != 0 ? ((c >>> 1) ^ 0xEDB88320) : (c >>> 1);
        }
        return c;
    }

    private static int readIntLE(byte[] data, int offset) {
        return (data[offset] & 0xFF)
                | ((data[offset + 1] & 0xFF) << 8)
                | ((data[offset + 2] & 0xFF) << 16)
                | ((data[offset + 3] & 0xFF) << 24);
    }

    private static String safeMessage(Throwable failure) {
        String message = failure.getMessage();
        return message == null ? failure.getClass().getSimpleName() : message;
    }
}