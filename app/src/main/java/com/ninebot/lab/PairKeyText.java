package com.ninebot.lab;

import java.util.Arrays;
import java.util.Base64;

/**
 * 手填密钥文本解析：32 位 Hex，或官方备份里的 base64。
 *
 * <p>用 {@link java.util.Base64}（API 26 起可用，minSdk 正好是 26）而不是
 * {@code android.util.Base64}：后者解码时会静默跳过非法字符，光看「解出来正好 16 字节」
 * 就会把夹带乱字符的输入也认成一把密钥。java.util 是严格模式，非法字符直接抛异常。
 *
 * <p>注意连字符 {@code -} 有两种身份：hex 分组分隔符，或 URL-safe base64 的数据字符。
 * 所以先按「去掉分隔符后是不是 32 位 hex」判一次，判不出来再把 {@code -} 当数据字符送给 base64。
 */
final class PairKeyText {
    private PairKeyText() { }

    static byte[] parse(String raw) {
        String text = raw == null ? "" : raw.trim();
        if (text.isEmpty()) return null;

        String hexText = text.replaceAll("[\\s:\\-]", "");
        if (hexText.matches("(?i)[0-9a-f]{32}")) {
            byte[] out = new byte[16];
            for (int i = 0; i < 16; i++) {
                out[i] = (byte) Integer.parseInt(hexText.substring(i * 2, i * 2 + 2), 16);
            }
            return out;
        }
        // 全是 hex 字符但长度不是 32：多半是少打/多打了几位，直接判格式错。
        // 不往 base64 兜 —— 22 位 hex 在 base64 里也「合法」，那样会静默存进一把错密钥。
        // 例外：原文带 - 或 _ 时可能是 URL-safe base64，那种情况交给 base64 分支判断。
        if (hexText.matches("(?i)[0-9a-f]+")) {
            boolean mayBeUrlSafe = text.indexOf('-') >= 0 || text.indexOf('_') >= 0;
            if (!mayBeUrlSafe) return null;
        }
        return parseBase64(text.replaceAll("\\s", ""));
    }

    private static byte[] parseBase64(String text) {
        if (text.isEmpty()) return null;
        // 长度除以 4 余 1 的 base64 不可能解出来
        if (text.length() % 4 == 1) return null;
        boolean urlSafe = text.indexOf('-') >= 0 || text.indexOf('_') >= 0;
        String body = text;
        while (body.length() % 4 != 0) body += "=";
        byte[] data;
        try {
            data = urlSafe
                    ? Base64.getUrlDecoder().decode(body)
                    : Base64.getDecoder().decode(body);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
        if (data.length != 16 && data.length != 32) return null;
        return data.length == 16 ? data : Arrays.copyOfRange(data, 0, 16);
    }
}
