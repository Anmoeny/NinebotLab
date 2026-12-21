package com.ninebot.lab;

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
        body.addView(createConsoleCard());
        body.addView(AppUi.space(this, 12));
        body.addView(createTftSafeCard());
        body.addView(AppUi.space(this, 12));

        LinearLayout note = AppUi.card(this);
        note.setPadding(dp(16), dp(14), dp(16), dp(14));
        TextView warning = AppUi.label(this,
                "提示：原始数据包只写日志、不参与解析，帧多时日志刷新会变快，"
                        + "排查完记得关掉。日志每次退出自动存到 data/logs，最多保留 10 份。");
        note.addView(warning);
        body.addView(note);

        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        return root;
    }

    /** BLE 调试台入口：借用首页已连好的车，直接发自定义帧。 */
    private View createConsoleCard() {
        LinearLayout card = AppUi.card(this);
        card.setPadding(dp(16), dp(14), dp(16), dp(14));

        LinearLayout row = AppUi.row(this);
        row.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout texts = AppUi.column(this);
        TextView title = AppUi.text(this, "BLE 调试台", 15, AppUi.TEXT);
        title.setTypeface(AppUi.MEDIUM);
        texts.addView(title);
        TextView desc = AppUi.label(this,
                "向已连接的车辆发送任意十六进制帧：可走加密通道并等应答，也可原样写入。用于验证自定义命令。");
        desc.setPadding(0, dp(6), 0, 0);
        texts.addView(desc);
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));
        card.addView(row);

        TextView open = AppUi.button(this, "打开调试台", false);
        open.setOnClickListener(view -> startActivity(
                new android.content.Intent(this, BleConsoleActivity.class)));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(42));
        params.topMargin = dp(12);
        card.addView(open, params);
        return card;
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

        TextView clear = AppUi.button(this, "清除本机密钥", false);
        clear.setOnClickListener(view -> {
            VehicleBleClient client = VehicleBleClient.active();
            String serial = client == null ? null : client.currentSerial();
            String address = client == null ? null : client.currentAddress();
            PairKeyStore.remove(this, serial, address);
            RunLog.add(this, "[ADV] 已清除本机密钥 "
                    + (serial == null || serial.isEmpty() ? "（全部）" : serial));
            refreshKeyState();
        });
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(42));
        params.topMargin = dp(12);
        card.addView(clear, params);

        refreshKeyState();
        return card;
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
