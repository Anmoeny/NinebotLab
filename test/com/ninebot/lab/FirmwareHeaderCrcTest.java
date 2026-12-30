package com.ninebot.lab;

import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;

/** 固件头 0x10 CRC 校验：真实 DIS 底包通过 / 篡改拒绝 / TFT 采样算法通过。 */
public final class FirmwareHeaderCrcTest {
    static int pass = 0, fail = 0;

    static void check(String name, boolean ok) {
        if (ok) {
            pass++;
            System.out.println("  ok    " + name);
        } else {
            fail++;
            System.out.println("  FAIL  " + name);
        }
    }

    public static void main(String[] args) throws Exception {
        // 1) 资产里所有 DIS 底包都应通过（整段 payload CRC32）
        int total = 0;
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(Path.of("app/src/main/assets/lighting"), "*.bin")) {
            for (Path file : stream) {
                total++;
                byte[] base = Files.readAllBytes(file);
                FirmwareHeaderCrc.Result r = FirmwareHeaderCrc.check(base);
                check(file.getFileName() + " 校验通过", r.valid);
            }
        }
        check("至少扫到一个灯效底包", total > 0);

        // 2) 改 payload 一个字节后重新加密 → 头部 0x10 不再匹配
        Path sample = null;
        try (DirectoryStream<Path> stream = Files.newDirectoryStream(Path.of("app/src/main/assets/lighting"), "*.bin")) {
            for (Path file : stream) { sample = file; break; }
        }
        if (sample != null) {
            byte[] base = Files.readAllBytes(sample);
            NinebotTea tea = new NinebotTea();
            byte[] plain = tea.decrypt(base);
            plain[0x400 + 0x200] ^= 0x5A;
            byte[] tampered = tea.encrypt(plain);
            FirmwareHeaderCrc.Result r = FirmwareHeaderCrc.check(tampered);
            check("payload 篡改后 CRC 不合法", !r.valid);
            check("不合法提示语含「设备会拒绝」", r.metaLine().contains("设备会拒绝"));
        }

        // 3) TFT 采样 CRC：每 4KB 页首字节 + 页末字节 + 尾残页
        byte[] plain = new byte[0x400 + 0x2000 + 0x123];
        System.arraycopy("RAW4TFT".getBytes(), 0, plain, 0, 7);
        int payloadLen = plain.length - 0x400;
        writeIntLE(plain, 0x0C, payloadLen);
        writeIntLE(plain, 0x18, 0x400);
        for (int i = 0x400; i < plain.length; i++) plain[i] = (byte) (i * 31 + 7);
        writeIntLE(plain, 0x10, sampledCrc(plain, 0x400, payloadLen));
        byte[] tft = new NinebotTea().encrypt(plain);
        check("TFT 采样 CRC 通过", FirmwareHeaderCrc.check(tft).valid);

        writeIntLE(plain, 0x10, 0xDEADBEEF);
        check("TFT CRC 错误被拒", !FirmwareHeaderCrc.check(new NinebotTea().encrypt(plain)).valid);

        // 4) 乱字节不是九号容器
        byte[] garbage = new byte[0x400];
        check("乱字节被拒", !FirmwareHeaderCrc.check(garbage).valid);

        System.out.println();
        System.out.println("通过 " + pass + " / 失败 " + fail);
        if (fail > 0) System.exit(1);
    }

    private static int sampledCrc(byte[] plain, int headerSize, int payloadLen) {
        int end = headerSize + payloadLen;
        int c = 0xFFFFFFFF;
        for (int o = headerSize; o < end; o += 0x1000) c = step(c, plain[o]);
        int start = (((headerSize + 0xFFF) & ~0xFFF) - 1);
        for (int o = start; o < end; o += 0x1000) c = step(c, plain[o]);
        for (int o = end & ~0xFFF; o < end; o++) c = step(c, plain[o]);
        return ~c;
    }

    private static int step(int c, byte b) {
        c ^= (b & 0xFF);
        for (int i = 0; i < 8; i++) c = (c & 1) != 0 ? ((c >>> 1) ^ 0xEDB88320) : (c >>> 1);
        return c;
    }

    private static void writeIntLE(byte[] data, int off, int value) {
        data[off] = (byte) value;
        data[off + 1] = (byte) (value >>> 8);
        data[off + 2] = (byte) (value >>> 16);
        data[off + 3] = (byte) (value >>> 24);
    }
}