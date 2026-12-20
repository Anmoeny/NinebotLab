package com.ninebot.lab;

import android.content.Context;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.zip.CRC32;

/**
 * 把灯效配置写进 DIS 灯效底包并重新加密的打包器。
 * 移植自上游 NinebotDebug 2.9.1-ambient-test 的 F2zLightingFirmwareBuilder，
 * 底包放在 assets/lighting/ 下，按机型各自的偏移改写配置块。
 */
final class LightingFirmwareBuilder {
    static final int HEADER_SIZE = 0x400;
    static final int CONFIG_MAGIC = 0x4C5A3246; // "F2ZL"
    static final int CONFIG_VERSION = 1;
    static final String ASSET_DIR = "lighting/";

    static final class ModelSpec {
        final String id;
        final String displayName;
        final String shortFileTag;
        final String versionLabel;
        final String containerLabel;
        final String assetName;
        final int encryptedSize;
        final int configFileOffset;
        final int sbrkFileOffset;
        final String sha256;
        final byte[] rawMagic12;
        final int[][] speedPatches;
        final boolean verifiedOnVehicle;

        ModelSpec(String id, String displayName, String shortFileTag, String versionLabel,
                  String containerLabel, String assetName, int encryptedSize,
                  int configFileOffset, int sbrkFileOffset, String sha256,
                  String rawMagic, int[][] speedPatches, boolean verifiedOnVehicle) {
            this.id = id;
            this.displayName = displayName;
            this.shortFileTag = shortFileTag;
            this.versionLabel = versionLabel;
            this.containerLabel = containerLabel;
            this.assetName = assetName;
            this.encryptedSize = encryptedSize;
            this.configFileOffset = configFileOffset;
            this.sbrkFileOffset = sbrkFileOffset;
            this.sha256 = sha256;
            byte[] magic = new byte[12];
            byte[] raw = rawMagic.getBytes(StandardCharsets.US_ASCII);
            System.arraycopy(raw, 0, magic, 0, Math.min(12, raw.length));
            this.rawMagic12 = magic;
            this.speedPatches = speedPatches == null ? new int[0][] : speedPatches;
            this.verifiedOnVehicle = verifiedOnVehicle;
        }

        boolean hasSpeedPatch() {
            return speedPatches.length > 0;
        }

        /** 与别的车型共用同一份底包时，返回那句说明；独立底包返回 null。 */
        String sharedBaseNote() {
            if ("FZMIX25_26".equals(id)) return "与 F2Z 110 Max 共用底包 · 该机型实测可正常刷入";
            if ("MZMAX2025".equals(id)) return "与 MZ MIX 25 共用底包";
            return null;
        }

        String label() {
            return displayName + " · " + versionLabel;
        }
    }

    static final ModelSpec SPEC_F2Z_110 = new ModelSpec(
            "F2Z_110", "F2Z 110/90", "F2Z110_90_DIS355", "DIS 3.5.5 (v865)", "RAW F2ZVCU",
            "F2Z_DIS_v865_lighting_v1.bin",
            414848, 0x64CA0, 0x42AEC,
            "396F8195F3BCBF3723FA069648F4A497FE880440C15DCD9D739EDEE550B6FFE4",
            "RAW F2ZVCU",
            new int[][]{{0x275A4, 0x67, 0x00}, {0x275A5, 0xDC, 0xBF}},
            true);

    static final ModelSpec SPEC_F2Z_110MAX = new ModelSpec(
            "F2Z_110MAX", "F2z 110 Max", "F2Z110MAX_DIS2401", "DIS 2401 (3.97.8739)", "RAW D3X2FCT",
            "F2Z_110MAX_DIS_2401_lighting_v1.bin",
            425328, 0x67594, 0x49250,
            "ED78845F880E31B9C12B8EA8335D4D109FA57537825DE490AD9C124FB31F0C26",
            "RAW D3X2FCT",
            new int[][]{{0x2CF99, 0xDD, 0xE0}},
            false);

    static final ModelSpec SPEC_CZ90 = new ModelSpec(
            "CZ90", "Cz90", "CZ90_DIS1323", "DIS v1323", "RAW CzMIXVCU",
            "CZ90_DIS_v1323_lighting_v1.bin",
            440032, 0x6AF04, 0x47128,
            "55A668F5BB812858D78D0C8B58255DCF0341425575482BA02B4861C830079CBB",
            "RAW CzMIXVCU",
            new int[][]{{0x2BBD8, 0x67, 0x00}, {0x2BBD9, 0xDC, 0xBF}, {0x2BBF7, 0xDD, 0xE0},
                    {0x2BC4F, 0xDD, 0xE0}, {0x2BCA4, 0xA8, 0x00}},
            false);

    static final ModelSpec SPEC_MZMIX25 = new ModelSpec(
            "MZMIX25", "MZ MIX 25", "MZMIX25_DIS315", "DIS v3.1.5", "RAW MZPROVC1",
            "MZMIX25_DIS_lighting_v1.bin",
            414752, 0x64C38, 0x43474,
            "EECA0D90EAE19F2A18D18F50E8305BB080C6CEED1D317594E5F8CE8C41F84770",
            "RAW MZPROVC1",
            new int[][]{{0x27A19, 0xDD, 0xE0}, {0x27A84, 0xA8, 0x3C}, {0x27A85, 0xBF, 0x46},
                    {0x27A86, 0x3C, 0x00}, {0x27A87, 0x46, 0xBF}},
            false);

    static final ModelSpec SPEC_MMAX2_110P = new ModelSpec(
            "MMAX2_110P", "Mmax2 110P", "MMAX2_110P_DIS641", "DIS v6.4.1", "RAW D2X2FCT",
            "MMAX2_110P_DIS_lighting_v1.bin",
            433328, 0x694C8, 0x4B520,
            "501D1594B6AD3709AFC76BD0EA7172A86E3A7BB85137273956A961CCB8B3BBE5",
            "RAW D2X2FCT",
            new int[][]{{0x2EF81, 0xDD, 0xE0}, {0x2EFEC, 0xA8, 0x3C}, {0x2EFED, 0xBF, 0x46},
                    {0x2EFEE, 0x3C, 0x00}, {0x2EFEF, 0x46, 0xBF}},
            false);

    static final ModelSpec SPEC_MMAX110_MK2 = new ModelSpec(
            "MMAX110_MK2", "MMax110MK2", "MMAX110MK2_DIS", "DIS 原厂基线", "RAW D2X2FCT",
            "MMAX110_MK2_DIS_lighting_v1.bin",
            436680, 0x6A1DC, 0x4EE18,
            "03B9844FE6A8D43E2A43AD0FBA3DA31A7F3BFC908C65005CFDE3D8729BF83252",
            "RAW D2X2FCT",
            new int[0][],
            false);

    static final ModelSpec SPEC_MZ3_30 = new ModelSpec(
            "MZ3_30", "MZ3 30", "MZ3_30_DIS237", "DIS v2.37.8412", "RAW 95PROVC1",
            "MZ3_30_DIS_lighting_v1.bin",
            420128, 0x66134, 0x42EF4,
            "B286C851E64484F656F8C2A57E0C5C6B167359004E2F432810CEC22EC3AB27C9",
            "RAW 95PROVC1",
            new int[][]{{0x27381, 0xDD, 0xE0}, {0x273EC, 0xA8, 0x3C}, {0x273ED, 0xBF, 0x46},
                    {0x273EE, 0x3C, 0x00}, {0x273EF, 0x46, 0xBF}},
            false);

    static final ModelSpec SPEC_FZ330 = new ModelSpec(
            "FZ330", "FZ330", "FZ330_DIS61358", "DIS 61358", "RAW 24X03",
            "FZ330_DIS_61358_lighting_v1.bin",
            406752, 0x62CF4, 0x3C670,
            "02F8CAB717BBDE1FFE1D2A305A16C5F53C07A92EDA7F5A85B761DDC3FD1F94CA",
            "RAW 24X03",
            new int[][]{{0x22A56, 0x40, 0x00}, {0x22A57, 0xF3, 0xF0},
                    {0x22A59, 0x80, 0xB8}, {0x22B49, 0xDD, 0xE0}},
            false);

    static final ModelSpec SPEC_FZ3_110 = new ModelSpec(
            "FZ3_110", "Fz3 110", "FZ3_110_DIS14111", "DIS v14.1.11", "RAW 24X03",
            "FZ3_110_DIS_v14_1_11_lighting_v1.bin",
            414792, 0x64C60, 0x3D9B0,
            "68AD6CFEAA8D64E3AF024D73EC378D49031EEB27364A6497F81087555A7B14F0",
            "RAW 24X03",
            new int[][]{{0x23956, 0x40, 0x00}, {0x23957, 0xF3, 0xF0},
                    {0x23959, 0x80, 0xB8}, {0x23A49, 0xDD, 0xE0}},
            false);

    /** Fz mix 2025/2026：实车验证过可刷 F2Z 110 Max 的 DIS，因此直接沿用同一份底包与偏移。 */
    static final ModelSpec SPEC_FZMIX25_26 = new ModelSpec(
            "FZMIX25_26", "Fz mix 2025/2026", "FZMIX2526_DIS2401", "DIS 2401 (3.97.8739)", "RAW D3X2FCT",
            "F2Z_110MAX_DIS_2401_lighting_v1.bin",
            425328, 0x67594, 0x49250,
            "ED78845F880E31B9C12B8EA8335D4D109FA57537825DE490AD9C124FB31F0C26",
            "RAW D3X2FCT",
            new int[][]{{0x2CF99, 0xDD, 0xE0}},
            true);

    /** MZMAX2025 与 MZ MIX 25 共用同一套底包，只是名字与文件名标签不同。 */
    static final ModelSpec SPEC_MZMAX25 = new ModelSpec(
            "MZMAX2025", "MZMAX2025", "MZMAX2025_DIS315", "DIS v3.1.5", "RAW MZPROVC1",
            "MZMIX25_DIS_lighting_v1.bin",
            414752, 0x64C38, 0x43474,
            "EECA0D90EAE19F2A18D18F50E8305BB080C6CEED1D317594E5F8CE8C41F84770",
            "RAW MZPROVC1",
            new int[][]{{0x27A19, 0xDD, 0xE0}, {0x27A84, 0xA8, 0x3C}, {0x27A85, 0xBF, 0x46},
                    {0x27A86, 0x3C, 0x00}, {0x27A87, 0x46, 0xBF}},
            false);

    static final List<ModelSpec> SPECS = Collections.unmodifiableList(Arrays.asList(
            SPEC_F2Z_110, SPEC_F2Z_110MAX, SPEC_CZ90, SPEC_MZMIX25,
            SPEC_MMAX2_110P, SPEC_MMAX110_MK2, SPEC_MZ3_30, SPEC_FZ330, SPEC_FZ3_110,
            SPEC_MZMAX25, SPEC_FZMIX25_26));

    private static String cachedAssetName;
    private static byte[] cachedAsset;

    private LightingFirmwareBuilder() {
    }

    static ModelSpec specById(String id) {
        for (ModelSpec spec : SPECS) {
            if (spec.id.equals(id)) return spec;
        }
        return SPEC_F2Z_110;
    }

    /** 底包是否随 APK 一起打进来了。 */
    static boolean hasBaseAsset(Context context, ModelSpec spec) {
        try {
            String[] names = context.getAssets().list(ASSET_DIR);
            if (names == null) return false;
            for (String name : names) {
                if (name.equals(spec.assetName)) return true;
            }
        } catch (Exception ignored) {
        }
        return false;
    }

    static byte[] loadBase(Context context, ModelSpec spec) throws Exception {
        if (spec.assetName.equals(cachedAssetName) && cachedAsset != null) return cachedAsset;
        byte[] data = readAsset(context, ASSET_DIR + spec.assetName);
        if (data.length != spec.encryptedSize) {
            throw new IllegalStateException("底包大小不符（" + data.length + " ≠ " + spec.encryptedSize + "），可能已损坏");
        }
        cachedAssetName = spec.assetName;
        cachedAsset = data;
        return data;
    }

    static byte[] build(Context context, ModelSpec spec, LightingStudioConfig config) throws Exception {
        if (spec == null) throw new IllegalArgumentException("未选择车型");
        return buildFromBase(spec, loadBase(context, spec), config);
    }

    /** 不依赖 Android Context 的打包主体，便于在 JVM 上做回归自检。 */
    static byte[] buildFromBase(ModelSpec spec, byte[] base, LightingStudioConfig config) throws Exception {
        if (spec == null) throw new IllegalArgumentException("未选择车型");
        if (config == null) throw new IllegalArgumentException("灯效配置为空");
        String hash = sha256Hex(base);
        if (!spec.sha256.equalsIgnoreCase(hash)) {
            throw new SecurityException("底包 SHA-256 校验失败，拒绝打包");
        }
        config.sanitize();
        NinebotTea tea = new NinebotTea();
        byte[] plain = tea.decrypt(base);

        int cfgOff = spec.configFileOffset;
        if (plain.length < cfgOff + 0x50) throw new IllegalStateException("解密后固件长度异常");
        for (int i = 0; i < spec.rawMagic12.length; i++) {
            if (plain[i] != spec.rawMagic12[i]) {
                throw new IllegalStateException("底包容器头与 " + spec.containerLabel + " 不匹配");
            }
        }
        int payloadLen = readIntLE(plain, 0x0C);
        if (payloadLen <= (cfgOff - HEADER_SIZE) + 0x50 || HEADER_SIZE + payloadLen > plain.length) {
            throw new IllegalStateException("底包载荷长度字段异常");
        }
        if (readIntLE(plain, cfgOff) != CONFIG_MAGIC
                || readIntLE(plain, cfgOff + 4) != CONFIG_VERSION) {
            throw new IllegalStateException("未找到有效的 F2ZL 配置块");
        }
        if (readIntLE(plain, spec.sbrkFileOffset) != 0x2002FB00) {
            throw new IllegalStateException("底包 _sbrk 堆栈隔离边界校验失败");
        }

        for (int[] patch : spec.speedPatches) {
            byte stockByte = (byte) patch[1];
            byte unlockedByte = (byte) patch[2];
            if (plain[patch[0]] != stockByte && plain[patch[0]] != unlockedByte) {
                throw new IllegalStateException(String.format(Locale.US,
                        "速度显示补丁偏移 0x%X 校验失败", patch[0]));
            }
            plain[patch[0]] = config.unlockSpeedDisplay25 ? unlockedByte : stockByte;
        }

        writeIntLE(plain, cfgOff, CONFIG_MAGIC);
        writeIntLE(plain, cfgOff + 0x04, CONFIG_VERSION);
        writeIntLE(plain, cfgOff + 0x08, config.park.packWord0());
        writeIntLE(plain, cfgOff + 0x0C, config.park.packWord1());
        writeIntLE(plain, cfgOff + 0x10, config.ride.packWord0());
        writeIntLE(plain, cfgOff + 0x14, config.ride.packWord1());
        writeIntLE(plain, cfgOff + 0x18, config.nitro.packWord0());
        writeIntLE(plain, cfgOff + 0x1C, config.nitro.packWord1());
        writeIntLE(plain, cfgOff + 0x20, config.nitroSource);
        writeIntLE(plain, cfgOff + 0x24, config.customTriggerType);
        writeIntLE(plain, cfgOff + 0x28, config.powerKwWatts);
        writeIntLE(plain, cfgOff + 0x2C, config.peakPercent);
        writeIntLE(plain, cfgOff + 0x30, config.throttlePercent);
        writeIntLE(plain, cfgOff + 0x34, config.minSpeedMkmh);
        writeIntLE(plain, cfgOff + 0x38, config.confirmDelayMs);
        writeIntLE(plain, cfgOff + 0x3C, config.exitDelayMs);
        writeIntLE(plain, cfgOff + 0x40, config.followHeadlightDim ? 1 : 0);
        writeIntLE(plain, cfgOff + 0x44, config.bootDelayMs);
        writeIntLE(plain, cfgOff + 0x48, 0);
        writeIntLE(plain, cfgOff + 0x4C, 0);

        CRC32 crc32 = new CRC32();
        crc32.update(plain, HEADER_SIZE, payloadLen);
        int newCrc = (int) crc32.getValue();
        writeIntLE(plain, 0x10, newCrc);

        byte[] rawToEncrypt = Arrays.copyOf(plain, HEADER_SIZE + payloadLen);
        byte[] encrypted = tea.encrypt(rawToEncrypt);

        byte[] verifyPlain = tea.decrypt(encrypted);
        CRC32 verifyCrc = new CRC32();
        verifyCrc.update(verifyPlain, HEADER_SIZE, payloadLen);
        if ((int) verifyCrc.getValue() != newCrc || readIntLE(verifyPlain, 0x10) != newCrc) {
            throw new IllegalStateException("重加密后 CRC-32 自检失败");
        }
        if (readIntLE(verifyPlain, cfgOff + 0x08) != config.park.packWord0()
                || readIntLE(verifyPlain, cfgOff + 0x18) != config.nitro.packWord0()
                || readIntLE(verifyPlain, cfgOff + 0x20) != config.nitroSource) {
            throw new IllegalStateException("重加密后配置自检失败");
        }
        for (int[] patch : spec.speedPatches) {
            byte expected = (byte) (config.unlockSpeedDisplay25 ? patch[2] : patch[1]);
            if (verifyPlain[patch[0]] != expected) {
                throw new IllegalStateException("重加密后速度显示补丁自检失败");
            }
        }
        return encrypted;
    }

    /** 从任意已加密固件里读回灯效配置，车型靠配置块 magic 与偏移试探。 */
    static LightingStudioConfig readConfig(ModelSpec spec, byte[] encrypted) throws Exception {
        NinebotTea tea = new NinebotTea();
        byte[] plain = tea.decrypt(encrypted);
        int cfgOff = spec.configFileOffset;
        if (plain.length < cfgOff + 0x50 || readIntLE(plain, cfgOff) != CONFIG_MAGIC) {
            throw new IllegalArgumentException("不是 " + spec.displayName + " 的灯效固件");
        }
        LightingStudioConfig cfg = LightingStudioConfig.defaults();
        cfg.park = LightingStudioConfig.Zone.fromWords(
                readIntLE(plain, cfgOff + 0x08), readIntLE(plain, cfgOff + 0x0C));
        cfg.ride = LightingStudioConfig.Zone.fromWords(
                readIntLE(plain, cfgOff + 0x10), readIntLE(plain, cfgOff + 0x14));
        cfg.nitro = LightingStudioConfig.Zone.fromWords(
                readIntLE(plain, cfgOff + 0x18), readIntLE(plain, cfgOff + 0x1C));
        cfg.nitroSource = readIntLE(plain, cfgOff + 0x20);
        cfg.customTriggerType = readIntLE(plain, cfgOff + 0x24);
        cfg.powerKwWatts = readIntLE(plain, cfgOff + 0x28);
        cfg.peakPercent = readIntLE(plain, cfgOff + 0x2C);
        cfg.throttlePercent = readIntLE(plain, cfgOff + 0x30);
        cfg.minSpeedMkmh = readIntLE(plain, cfgOff + 0x34);
        cfg.confirmDelayMs = readIntLE(plain, cfgOff + 0x38);
        cfg.exitDelayMs = readIntLE(plain, cfgOff + 0x3C);
        cfg.followHeadlightDim = readIntLE(plain, cfgOff + 0x40) != 0;
        boolean allUnlocked = spec.hasSpeedPatch();
        for (int[] patch : spec.speedPatches) {
            if (plain[patch[0]] != (byte) patch[2]) {
                allUnlocked = false;
                break;
            }
        }
        cfg.unlockSpeedDisplay25 = allUnlocked;
        cfg.bootDelayMs = readIntLE(plain, cfgOff + 0x44);
        cfg.sanitize();
        return cfg;
    }

    private static byte[] readAsset(Context context, String path) throws Exception {
        try (InputStream stream = context.getAssets().open(path);
             ByteArrayOutputStream out = new ByteArrayOutputStream(420000)) {
            byte[] buffer = new byte[16384];
            int read;
            while ((read = stream.read(buffer)) > 0) out.write(buffer, 0, read);
            return out.toByteArray();
        }
    }

    private static int readIntLE(byte[] data, int offset) {
        return ByteBuffer.wrap(data, offset, 4).order(ByteOrder.LITTLE_ENDIAN).getInt();
    }

    private static void writeIntLE(byte[] data, int offset, int value) {
        data[offset] = (byte) value;
        data[offset + 1] = (byte) (value >>> 8);
        data[offset + 2] = (byte) (value >>> 16);
        data[offset + 3] = (byte) (value >>> 24);
    }

    static String sha256Hex(byte[] data) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
        StringBuilder sb = new StringBuilder(digest.length * 2);
        for (byte b : digest) sb.append(String.format(Locale.US, "%02X", b & 0xFF));
        return sb.toString();
    }

    static List<String> labels() {
        List<String> out = new ArrayList<>();
        for (ModelSpec spec : SPECS) out.add(spec.label());
        return out;
    }
}
