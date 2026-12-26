package com.ninebot.lab;

import android.content.Context;
import android.content.SharedPreferences;

/** 高级设置开关的落盘位置；改动即时生效，不用重启应用。 */
final class AdvancedOptions {
    private static final String PREFS = "ninebot_lab_advanced";
    private static final String KEY_RAW_BLE = "raw_ble_v1";
    private static final String KEY_TFT_SAFE = "tft_safe_mode_v1";
    private static final String KEY_PAIR_REUSE = "pair_key_reuse_v1";
    private static final String KEY_RESCUE_TUTORIAL = "rescue_tutorial_seen_v1";
    private static final String KEY_LIGHTING_COMPAT = "lighting_compat_confirmed_v1";

    private AdvancedOptions() {
    }

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    /** 是否把收到的原始 BLE 数据包写进运行日志。 */
    static boolean rawBle(Context context) {
        if (context == null) return false;
        return prefs(context).getBoolean(KEY_RAW_BLE, false);
    }

    static void setRawBle(Context context, boolean enabled) {
        if (context == null) return;
        prefs(context).edit().putBoolean(KEY_RAW_BLE, enabled).apply();
    }

    /** TFT 逐包确认：每发一包都等设备 ACK，慢但能绕开「窗口被拒 status=1」。 */
    static boolean tftSafeMode(Context context) {
        if (context == null) return false;
        return prefs(context).getBoolean(KEY_TFT_SAFE, false);
    }

    static void setTftSafeMode(Context context, boolean enabled) {
        if (context == null) return;
        prefs(context).edit().putBoolean(KEY_TFT_SAFE, enabled).apply();
    }

    /**
     * 密钥复用总闸：开启后才读本机保存的会话密码，配对成功后也才落盘。
     * 关掉等于完全回到「每次按键配对」，不留残留行为。
     * 默认开启：用户明确要「装完就能免按键」。
     */
    static boolean pairKeyReuse(Context context) {
        if (context == null) return false;
        return prefs(context).getBoolean(KEY_PAIR_REUSE, true);
    }

    static void setPairKeyReuse(Context context, boolean enabled) {
        if (context == null) return;
        prefs(context).edit().putBoolean(KEY_PAIR_REUSE, enabled).apply();
    }

    /** 救砖页的教程是否已经自动弹过：只在第一次进救砖页时弹。 */
    static boolean rescueTutorialSeen(Context context) {
        if (context == null) return true;
        return prefs(context).getBoolean(KEY_RESCUE_TUTORIAL, false);
    }

    static void setRescueTutorialSeen(Context context, boolean seen) {
        if (context == null) return;
        prefs(context).edit().putBoolean(KEY_RESCUE_TUTORIAL, seen).apply();
    }

    /** 氛围灯工坊兼容性风险是否已经手动输入确认过。 */
    static boolean lightingCompatConfirmed(Context context) {
        if (context == null) return false;
        return prefs(context).getBoolean(KEY_LIGHTING_COMPAT, false);
    }

    static void setLightingCompatConfirmed(Context context, boolean confirmed) {
        if (context == null) return;
        prefs(context).edit().putBoolean(KEY_LIGHTING_COMPAT, confirmed).apply();
    }
}
