package com.ninebot.lab;

import android.content.Context;
import android.content.SharedPreferences;

/** 高级设置开关的落盘位置；改动即时生效，不用重启应用。 */
final class AdvancedOptions {
    private static final String PREFS = "ninebot_lab_advanced";
    private static final String KEY_RAW_BLE = "raw_ble_v1";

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
}
