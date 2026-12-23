package com.ninebot.lab;

import android.app.AlertDialog;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.app.Activity;

/** 高级设置：目前只有一个接收原始 BLE 数据包的开关。 */
public class AdvancedSettingsActivity extends Activity {

    private Switch rawSwitch;
    private TextView stateHint;
    private TextView keyStateView;
    private TextView clearVehicleButton;
    private TextView clearAllButton;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(AppUi.BG);
        getWindow().setNavigationBarColor(AppUi.BG);
        setContentView(createContentView());
    }

    private int dp(float value) {
        return AppUi.dp(this, value);
    }

    private View createContentView() {
        LinearLayout root = AppUi.column(this);
        root.setBackground(AppUi.backdrop(this));
        root.setPadding(dp(20), dp(14), dp(20), dp(14));
        root.addView(createHeader());

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        LinearLayout body = AppUi.column(this);
        body.setPadding(0, dp(2), 0, dp(24));

        LinearLayout card = AppUi.card(this);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));

        LinearLayout row = AppUi.row(this);
        row.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout texts = AppUi.column(this);
        TextView title = AppUi.text(this, "接收原始 BLE 数据包", 15, AppUi.TEXT);
        title.setTypeface(AppUi.MEDIUM);
        texts.addView(title);
        TextView desc = AppUi.label(this,
                "打开后，车辆发来的每一帧都会以十六进制写进运行日志，用于排查协议问题。");
        desc.setPadding(0, dp(6), 0, 0);
        texts.addView(desc);
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));

        rawSwitch = new Switch(this);
        rawSwitch.setChecked(AdvancedOptions.rawBle(this));
        rawSwitch.setButtonTintList(android.content.res.ColorStateList.valueOf(AppUi.ACCENT));
        rawSwitch.setThumbTintList(android.content.res.ColorStateList.valueOf(
                rawSwitch.isChecked() ? AppUi.ACCENT : AppUi.DIM));
        rawSwitch.setTrackTintList(android.content.res.ColorStateList.valueOf(
                rawSwitch.isChecked() ? 0x3DC9F451 : AppUi.BORDER));
        rawSwitch.setOnCheckedChangeListener((button, checked) -> {
            AdvancedOptions.setRawBle(this, checked);
            paintSwitch(checked);
            RunLog.add(this, (checked ? "[ADV] 接收原始 BLE 数据包：已开启"
                    : "[ADV] 接收原始 BLE 数据包：已关闭"));
            updateHint(checked);
        });
        LinearLayout.LayoutParams switchParams =
                new LinearLayout.LayoutParams(-2, -2);
        switchParams.leftMargin = dp(12);
        row.addView(rawSwitch, switchParams);

        card.addView(row);
        card.addView(AppUi.space(this, 10));
        card.addView(AppUi.divider(this));
        stateHint = AppUi.mono(this, "", 10.5f, AppUi.DIM);
        stateHint.setPadding(0, dp(10), 0, 0);
        card.addView(stateHint);
        updateHint(rawSwitch.isChecked());

        body.addView(card);
        body.addView(AppUi.space(this, 12));
        body.addView(createKeyCard());
        body.addView(AppUi.space(this, 12));
        body.addView(createTftSafeCard());
        body.addView(AppUi.space(this, 12));

        LinearLayout note = AppUi.card(this);
        note.setPadding(dp(16), dp(14), dp(16), dp(14));
        TextView warning = AppUi.label(this,
                "提示：原始数据包只写日志、不参与解析，帧多时日志刷新会变快，"
                        + "排查完记得关掉。日志每次退出自动存到 data/logs，最多保留 10 份。\n\n"
                        + "BLE 调试台已移到「更多 → BLE 调试台」。");
        note.addView(warning);
        body.addView(note);

        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        return root;
    }

    /** 设备序列号 + 本机密钥：显示当前车 SN 与密钥指纹，并管理复用开关。 */
    private View createKeyCard() {
        LinearLayout card = AppUi.card(this);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));

        LinearLayout row = AppUi.row(this);
        row.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout texts = AppUi.column(this);
        TextView title = AppUi.text(this, "密钥复用（免按键认证）", 15, AppUi.TEXT);
        title.setTypeface(AppUi.MEDIUM);
        texts.addView(title);
        TextView desc = AppUi.label(this,
                "配对成功后把这台车的 16 字节会话密码按序列号存在本机，下次连同一台车直接认证，不用按车键。"
                        + "首页「当前车辆」卡片上也有同一个开关，两处同步。"
                        + "注意：任何客户端（含九号官方 App）只要重新配对，就会覆盖车端唯一的密码槽，"
                        + "本机这把随之失效，工具会提示并退回按键配对。");
        desc.setPadding(0, dp(6), 0, 0);
        texts.addView(desc);
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));

        Switch reuseSwitch = new Switch(this);
        reuseSwitch.setChecked(AdvancedOptions.pairKeyReuse(this));
        paintSwitch(reuseSwitch, reuseSwitch.isChecked());
        reuseSwitch.setOnCheckedChangeListener((button, checked) -> {
            AdvancedOptions.setPairKeyReuse(this, checked);
            paintSwitch(reuseSwitch, checked);
            RunLog.add(this, checked
                    ? "[ADV] 密钥复用：已开启（配对成功即记录，下次免按键）"
                    : "[ADV] 密钥复用：已关闭（每次都要按键配对）");
            refreshKeyState();
        });
        LinearLayout.LayoutParams switchParams = new LinearLayout.LayoutParams(-2, -2);
        switchParams.leftMargin = dp(12);
        row.addView(reuseSwitch, switchParams);
        card.addView(row);

        card.addView(AppUi.space(this, 10));
        card.addView(AppUi.divider(this));
        keyStateView = AppUi.mono(this, "", 10.5f, AppUi.DIM);
        keyStateView.setPadding(0, dp(10), 0, 0);
        card.addView(keyStateView);

        TextView clear = AppUi.button(this, "清除当前车辆密钥", false);
        clearVehicleButton = clear;
        clear.setOnClickListener(view -> {
            VehicleBleClient client = VehicleBleClient.active();
            String serial = client == null ? null : client.currentSerial();
            String address = client == null ? null : client.currentAddress();
            if (serial == null || serial.isEmpty()) {
                RunLog.add(this, "[ADV] 清除当前车辆密钥：未连接车辆，已忽略（要清空整库用「清除全部密钥」）");
                refreshKeyState();
                return;
            }
            PairKeyStore.remove(this, serial, address);
            MainActivity.forgetSessionKey(serial, address);
            RunLog.add(this, "[ADV] 已清除本机密钥 " + serial);
            refreshKeyState();
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(42));
        params.topMargin = dp(12);
        card.addView(clear, params);

        TextView clearAll = AppUi.button(this, "清除全部密钥", false);
        clearAllButton = clearAll;
        clearAll.setOnClickListener(view -> confirmClearAllKeys());
        LinearLayout.LayoutParams allParams = new LinearLayout.LayoutParams(-1, dp(42));
        allParams.topMargin = dp(8);
        card.addView(clearAll, allParams);

        refreshKeyState();
        return card;
    }

    /** 清空整库：二次确认，写一条运行日志。 */
    private void confirmClearAllKeys() {
        final int stored = PairKeyStore.count(this);
        if (stored <= 0) {
            RunLog.add(this, "[ADV] 清除全部密钥：本机没有已存密钥");
            refreshKeyState();
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("清除全部密钥")
                .setMessage("将删除本机保存的 " + stored + " 把车辆会话密钥，"
                        + "连同救砖页填过的那几把、以及本次运行内存里的临时密钥，删除后无法恢复。\n\n"
                        + "车端密码槽不受影响，但下次连接每一台车都要按车上按键重新配对一次。")
                .setPositiveButton("全部清除", (dialog, which) -> {
                    PairKeyStore.remove(this, null, null);
                    MainActivity.forgetAllSessionKeys();
                    RunLog.add(this, "[ADV] 已清除全部本机密钥 " + stored
                            + " 条（含救砖页填过的与本次运行内存里的临时密钥）");
                    refreshKeyState();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** 序列号、密钥指纹、存储条数与开关状态，一次刷完。 */
    private void refreshKeyState() {
        if (keyStateView == null) return;
        VehicleBleClient client = VehicleBleClient.active();
        String serial = client == null ? null : client.currentSerial();
        String address = client == null ? null : client.currentAddress();
        boolean linked = client != null && client.isLinked();
        boolean reuse = AdvancedOptions.pairKeyReuse(this);
        int stored = PairKeyStore.count(this);

        StringBuilder builder = new StringBuilder();
        builder.append("设备序列号：")
                .append(serial == null || serial.isEmpty() ? "未连接" : serial)
                .append(linked ? " · 已连接" : " · 未连接")
                .append('\n');
        if (serial == null || serial.isEmpty()) {
            builder.append("本机密钥：连接车辆后才能看到这台车的记录\n");
        } else {
            byte[] key = PairKeyStore.load(this, serial, address);
            builder.append("本机密钥：")
                    .append(key == null ? "无 · 下次需要按键配对"
                            : "已保存 " + PairKeyStore.fingerprint(key))
                    .append('\n');
        }
        builder.append("存储：").append(stored).append(" 条（按序列号索引）")
                .append(" · 复用：").append(reuse ? "开启" : "关闭");
        keyStateView.setText(builder.toString());
        keyStateView.setTextColor(reuse ? AppUi.DIM : AppUi.DIM);

        boolean hasVehicle = serial != null && !serial.isEmpty();
        if (clearVehicleButton != null) {
            clearVehicleButton.setEnabled(hasVehicle);
            clearVehicleButton.setAlpha(hasVehicle ? 1f : 0.45f);
        }
        if (clearAllButton != null) {
            clearAllButton.setText(stored > 0 ? "清除全部密钥（" + stored + " 条）" : "清除全部密钥");
            clearAllButton.setEnabled(stored > 0);
            clearAllButton.setAlpha(stored > 0 ? 1f : 0.45f);
        }
    }

    /** TFT 写入兼容开关：逐包等确认，绕开「窗口被拒 status=1」。 */
    private View createTftSafeCard() {
        LinearLayout card = AppUi.card(this);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));

        LinearLayout row = AppUi.row(this);
        row.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout texts = AppUi.column(this);
        TextView title = AppUi.text(this, "TFT 逐包确认（兼容模式）", 15, AppUi.TEXT);
        title.setTypeface(AppUi.MEDIUM);
        texts.addView(title);
        TextView desc = AppUi.label(this,
                "每发一包都等仪表确认，写入更慢但不容易出现「IAP WRITE status=1」。"
                        + "正常写入失败时可以打开它重试。");
        desc.setPadding(0, dp(6), 0, 0);
        texts.addView(desc);
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));

        Switch safeSwitch = new Switch(this);
        safeSwitch.setChecked(AdvancedOptions.tftSafeMode(this));
        paintSwitch(safeSwitch, safeSwitch.isChecked());
        safeSwitch.setOnCheckedChangeListener((button, checked) -> {
            AdvancedOptions.setTftSafeMode(this, checked);
            paintSwitch(safeSwitch, checked);
            RunLog.add(this, checked
                    ? "[ADV] TFT 逐包确认：已开启（慢速兼容）"
                    : "[ADV] TFT 逐包确认：已关闭（按设备窗口批量发送）");
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.leftMargin = dp(12);
        row.addView(safeSwitch, params);
        card.addView(row);
        return card;
    }

    private static void paintSwitch(Switch view, boolean checked) {
        if (view == null) return;
        view.setThumbTintList(android.content.res.ColorStateList.valueOf(
                checked ? AppUi.ACCENT : AppUi.DIM));
        view.setTrackTintList(android.content.res.ColorStateList.valueOf(
                checked ? 0x3DC9F451 : AppUi.BORDER));
    }

    private void paintSwitch(boolean checked) {
        paintSwitch(rawSwitch, checked);
    }

    private void updateHint(boolean checked) {
        if (stateHint == null) return;
        stateHint.setText(checked
                ? "状态：已开启 · 收帧即写入运行日志"
                : "状态：已关闭 · 只记录关键事件");
        stateHint.setTextColor(checked ? AppUi.ACCENT : AppUi.DIM);
    }

    private View createHeader() {
        LinearLayout header = AppUi.row(this);
        header.setPadding(0, 0, 0, dp(14));

        UiIconView back = new UiIconView(this, "back", AppUi.TEXT);
        back.setOnClickListener(view -> finish());
        header.addView(back, new LinearLayout.LayoutParams(dp(26), dp(26)));

        LinearLayout titles = AppUi.column(this);
        titles.setPadding(dp(12), 0, 0, 0);
        TextView title = AppUi.text(this, "高级设置", 16, AppUi.TEXT);
        title.setTypeface(AppUi.MEDIUM);
        titles.addView(title);
        TextView subtitle = AppUi.label(this, "ADVANCED · DIAGNOSTICS");
        subtitle.setPadding(0, dp(3), 0, 0);
        titles.addView(subtitle);
        header.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));
        return header;
    }

    @Override protected void onResume() {
        super.onResume();
        refreshKeyState();
    }

    @Override protected void onPause() {
        super.onPause();
        RunLog.flush();
    }
}
