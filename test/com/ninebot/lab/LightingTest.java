package com.ninebot.lab;

import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.Arrays;

/** 灯效工坊端到端：用真实底包跑 buildFromBase → readConfig → 幂等 → 篡改拒绝。 */
public final class LightingTest {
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

    static byte[] read(String p) throws Exception {
        return Files.readAllBytes(Path.of(p));
    }

    public static void main(String[] args) throws Exception {
        for (LightingFirmwareBuilder.ModelSpec spec : LightingFirmwareBuilder.SPECS) {
            System.out.println("[" + spec.id + " " + spec.label() + "]");
            byte[] base;
            try {
                base = read("app/src/main/assets/lighting/" + spec.assetName);
            } catch (Exception e) {
                System.out.println("  跳过：底包缺失 " + spec.assetName);
                continue;
            }
            check("底包 SHA-256 与 spec 一致", spec.sha256.equalsIgnoreCase(sha256Hex(base)));

            LightingStudioConfig cfg = LightingStudioConfig.defaults();
            byte[] out;
            try {
                out = LightingFirmwareBuilder.buildFromBase(spec, base, cfg);
            } catch (Exception e) {
                check("构建默认配置 抛异常：" + e.getMessage(), false);
                continue;
            }
            check("构建产物非空", out.length > 1000);

            LightingStudioConfig back = LightingFirmwareBuilder.readConfig(spec, out);
            check("读回 pack 区一致", sameZone(cfg.park, back.park));
            check("读回 ride 区一致", sameZone(cfg.ride, back.ride));
            check("读回 nitro 区一致", sameZone(cfg.nitro, back.nitro));
            check("读回 nitroSource", cfg.nitroSource == back.nitroSource);
            check("读回 powerKwWatts", cfg.powerKwWatts == back.powerKwWatts);

            // 幂等：拿产物再构建一次，应逐字节相同
            byte[] again = LightingFirmwareBuilder.buildFromBase(spec, out, cfg);
            check("二次构建设字节相同（幂等）", Arrays.equals(out, again));

            // 改参数后应读回新值
            LightingStudioConfig mod = LightingStudioConfig.defaults();
            mod.powerKwWatts = 4321;
            mod.peakPercent = 77;
            mod.throttlePercent = 33;
            mod.nitroSource = LightingStudioConfig.SOURCE_STOCK_ORIG_PRIORITY;
            mod.park = new LightingStudioConfig.Zone(2, 5, 3, 0xFF102030, 0xFF405060);
            byte[] modOut = LightingFirmwareBuilder.buildFromBase(spec, base, mod);
            LightingStudioConfig modBack = LightingFirmwareBuilder.readConfig(spec, modOut);
            check("改动后读回 powerKwWatts", modBack.powerKwWatts == 4321);
            check("改动后读回 peakPercent", modBack.peakPercent == 77);
            check("改动后读回 throttlePercent", modBack.throttlePercent == 33);
            check("改动后读回 pack 区", sameZone(mod.park, modBack.park));

            // 底包被改一个字节 → sha256 校验必须拒绝
            byte[] bad = base.clone();
            bad[base.length / 2] ^= 0x01;
            boolean threw = false;
            try {
                LightingFirmwareBuilder.buildFromBase(spec, bad, cfg);
            } catch (SecurityException e) {
                threw = true;
            } catch (Exception e) {
                threw = false;
            }
            check("底包被篡改 → 拒绝打包", threw);

            // 产物长度应与底包同量级（不是被截断成裸载荷）
            check("产物长度合理 " + out.length + "B / 底包 " + base.length + "B",
                    Math.abs(out.length - base.length) <= 8);
            System.out.println();
        }
        System.out.println("通过 " + pass + " / 失败 " + fail);
        if (fail > 0) System.exit(1);
    }

    static boolean sameZone(LightingStudioConfig.Zone a, LightingStudioConfig.Zone b) {
        return a.mode == b.mode && a.freqHz == b.freqHz && a.breathShift == b.breathShift
                && a.primaryRgb == b.primaryRgb && a.secondRgb == b.secondRgb;
    }

    static String sha256Hex(byte[] data) throws Exception {
        MessageDigest md = MessageDigest.getInstance("SHA-256");
        byte[] d = md.digest(data);
        StringBuilder sb = new StringBuilder();
        for (byte b : d) sb.append(String.format("%02x", b));
        return sb.toString();
    }
}
