package com.ninebot.lab;

import java.util.Arrays;
import java.util.Random;

/** 纯逻辑冒烟测试：不需要 Android 运行时，直接 JVM 跑。 */
public final class SmokeTest {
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
        tea();
        encryption2();
        System.out.println();
        System.out.println("通过 " + pass + " / 失败 " + fail);
        if (fail > 0) System.exit(1);
    }

    static void tea() {
        System.out.println("[NinebotTea]");
        NinebotTea tea = new NinebotTea();
        int[] sizes = {1, 2, 4, 7, 8, 9, 15, 16, 17, 31, 32, 33, 100, 1023, 1024, 1025, 2048, 5000};
        for (int n : sizes) {
            byte[] data = new byte[n];
            new Random(n).nextBytes(data);
            try {
                byte[] round = tea.decrypt(tea.encrypt(data));
                // TEA 会按 4/8 字节对齐补零，解密结果尾部多出 padding，只比前 n 字节
                boolean head = round.length >= n && Arrays.equals(data, Arrays.copyOf(round, n));
                boolean zeroPad = true;
                for (int i = n; i < round.length; i++) if (round[i] != 0) zeroPad = false;
                check("往返 " + n + "B（含 padding " + (round.length - n) + "B）", head && zeroPad);
            } catch (Exception e) {
                check("往返 " + n + "B 异常：" + e, false);
            }
        }
        try {
            byte[] data = new byte[64];
            new Random(7).nextBytes(data);
            byte[] enc = tea.encrypt(data);
            enc[10] ^= 0x01;
            boolean threw = false;
            try {
                tea.decrypt(enc);
            } catch (Exception e) {
                threw = true;
            }
            check("篡改被 checksum 抓到", threw);
        } catch (Exception e) {
            check("篡改测试异常：" + e, false);
        }
        boolean threw = false;
        try {
            tea.decrypt(new byte[7]);
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        check("非 8 倍数输入被拒", threw);

        // 确定性：同输入必须同输出
        try {
            byte[] d = "hello ninebot".getBytes("UTF-8");
            check("同输入同输出", Arrays.equals(tea.encrypt(d), tea.encrypt(d)));
        } catch (Exception e) {
            check("确定性异常：" + e, false);
        }
    }

    static void encryption2() throws Exception {
        System.out.println("[NinebotEncryption2]");
        NinebotEncryption2 enc = new NinebotEncryption2("N9LAB-TEST-DEVICE-0001");

        byte[] plain = new byte[32];
        new Random(3).nextBytes(plain);
        plain[0] = 0x5A;
        plain[1] = (byte) 0xA5;
        plain[2] = 0x01;
        byte[] out = enc.encryptInitial(plain);
        byte[] back = enc.decryptInitial(out);
        check("initial 帧长度", back.length == plain.length);
        check("initial 帧内容", Arrays.equals(plain, back));

        byte[] key = new byte[16], auth = new byte[16];
        new Random(11).nextBytes(key);
        new Random(12).nextBytes(auth);
        enc.establish(key, auth);

        for (int counter : new int[]{1, 2, 255, 256, 65535}) {
            byte[] frame = new byte[3 + 20];
            new Random(counter).nextBytes(frame);
            frame[0] = 0x5A;
            frame[1] = (byte) 0xA5;
            frame[2] = 0x0E;
            byte[] encrypted = enc.encryptFrame(counter, frame);
            NinebotEncryption2.DecryptedFrame dec = enc.decryptFrame(encrypted);
            check("会话帧 " + counter + " 内容", Arrays.equals(frame, dec.plain));
            check("会话帧 " + counter + " MAC", dec.valid);
        }

        // 篡改 MAC 必须被识别
        byte[] frame = new byte[23];
        new Random(99).nextBytes(frame);
        frame[0] = 0x5A;
        frame[1] = (byte) 0xA5;
        frame[2] = 0x0E;
        byte[] encrypted = enc.encryptFrame(5, frame);
        encrypted[encrypted.length - 5] ^= 0x40;
        check("篡改 MAC 被识别", !enc.decryptFrame(encrypted).valid);

        boolean threw = false;
        try {
            enc.encryptFrame(0, plain);
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        check("counter=0 被拒", threw);

        threw = false;
        try {
            enc.encryptFrame(0x10000, plain);
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        check("counter 超界被拒", threw);

        // 密钥长度不对必须拒绝
        threw = false;
        try {
            enc.establish(new byte[15], auth);
        } catch (IllegalArgumentException e) {
            threw = true;
        }
        check("密钥长度 15 被拒", threw);
    }
}
