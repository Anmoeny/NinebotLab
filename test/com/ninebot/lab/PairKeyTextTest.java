package com.ninebot.lab;

import java.util.Base64;

import java.util.Arrays;

/** 手填密钥文本解析：该认的认，该拒的拒。 */
public final class PairKeyTextTest {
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

    static String hex(byte[] data) {
        StringBuilder sb = new StringBuilder();
        for (byte b : data) sb.append(String.format("%02x", b));
        return sb.toString();
    }

    /** 走真实 Base64，构造与官方备份一致的文本。 */
    static String b64(byte[] data) {
        return Base64.getEncoder().encodeToString(data);
    }

    public static void main(String[] args) {
        byte[] key = new byte[16];
        for (int i = 0; i < 16; i++) key[i] = (byte) (0x10 + i);
        String keyHex = hex(key);

        System.out.println("[Hex]");
        check("32 位小写 hex", Arrays.equals(key, PairKeyText.parse(keyHex)));
        check("32 位大写 hex", Arrays.equals(key, PairKeyText.parse(keyHex.toUpperCase())));
        check("带冒号分隔", Arrays.equals(key, PairKeyText.parse(
                keyHex.substring(0, 2) + ":" + keyHex.substring(2, 4) + ":" + keyHex.substring(4))));
        check("带空格分隔", Arrays.equals(key, PairKeyText.parse(
                keyHex.substring(0, 8) + " " + keyHex.substring(8))));
        check("前后带空格", Arrays.equals(key, PairKeyText.parse("  " + keyHex + "  ")));

        System.out.println("[Base64]");
        String std = b64(key);
        check("标准 24 字符（含 ==）", Arrays.equals(key, PairKeyText.parse(std)));
        String noPad = std.endsWith("==") ? std.substring(0, std.length() - 2) : std;
        check("去 padding（" + noPad.length() + " 字符）", Arrays.equals(key, PairKeyText.parse(noPad)));

        byte[] key32 = new byte[32];
        for (int i = 0; i < 32; i++) key32[i] = (byte) i;
        byte[] from32 = PairKeyText.parse(b64(key32));
        check("32 字节 base64 取前 16", from32 != null && Arrays.equals(Arrays.copyOf(key32, 16), from32));

        // URL-safe：把 +/ 换成 -_
        byte[] withSlash = new byte[16];
        for (int i = 0; i < 16; i++) withSlash[i] = (byte) 0xFB;
        String urlSafe = b64(withSlash).replace('+', '-').replace('/', '_');
        check("URL-safe 变体", Arrays.equals(withSlash, PairKeyText.parse(urlSafe)));

        System.out.println("[必须拒绝]");
        check("空串", PairKeyText.parse("") == null);
        check("null", PairKeyText.parse(null) == null);
        check("30 位 hex（少打两位）", PairKeyText.parse(keyHex.substring(0, 30)) == null);
        check("34 位 hex（多打两位）", PairKeyText.parse(keyHex + "abcd") == null);
        check("22 位纯 hex（不能当 base64）", PairKeyText.parse("0123456789abcdef012345") == null);
        check("夹带中文", PairKeyText.parse("我的密钥：" + noPad) == null);
        check("夹带标点", PairKeyText.parse("key=" + noPad + "!") == null);
        check("21 字符 base64", PairKeyText.parse(noPad.substring(0, 21)) == null);
        check("padding 超两个", PairKeyText.parse(noPad + "===") == null);
        check("中间夹 padding", PairKeyText.parse("AAAA=AAAA") == null);
        check("纯 base64 但长度不对（16 字符）", PairKeyText.parse("QUJDREVGR0hJSktM") == null);

        System.out.println("[边界]");
        byte[] zero = new byte[16];
        byte[] parsedZero = PairKeyText.parse("00000000000000000000000000000000");
        check("全零 hex 能被解析（有效性交给 isUsable）",
                parsedZero != null && Arrays.equals(zero, parsedZero));
        check("全零被 isUsable 拒绝", !PairKeyStore.isUsable(zero));

        System.out.println();
        System.out.println("通过 " + pass + " / 失败 " + fail);
        if (fail > 0) System.exit(1);
    }
}
