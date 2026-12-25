package com.ninebot.lab;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Typeface;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.List;

/**
 * 报文手册：把常用明文帧摊开。
 *
 * <p>这里的 hex 全是<b>明文帧</b>（5A A5 LEN 3E 板号 CMD 寄存器 数据）。点一条就会：
 * 拿当前会话密钥把它们加密发出去，再把回来的应答<b>自动解密</b>，
 * 按寄存器表翻成人话，直接显示在这一条下面——不用再去调试台手点一次发送。
 * 未连接或未认证时退回原来的行为：只把明文填回调试台的发送框。
 *
 * <p>数据与《九号 BLE 报文手册（可复制）》一致，改了手册记得同步这里。
 */
public class BleManualActivity extends Activity {

    /** 应答后冷却，和调试台保持一致，避免连点把车端队列打满。 */
    private static final long COOLDOWN_MS = 220L;
    /** debugExchange 内部 2.5 s 超时，这里留一点余量。 */
    private static final long HARDCAP_MS = 3200L;
    /** 这些帧的应答只显示 RX 明文 hex，不做寄存器翻译（数据不是常规数值）。 */
    private static final String[] RAW_ONLY_FRAMES = {
            "5AA5013E02015302", // MCU 0x02 / 寄存器 0x53 限速安全锁
    };

    private final Handler handler = new Handler(Looper.getMainLooper());
    private TextView statusView;
    private boolean busy;

    /** 分组：{标题, 备注} */
    private static final Object[][] GROUPS = {
            {"DIS 0x01 · 基础信息", "序列号与各板固件，开机就能读"},
            {"DIS 0x01 · 速度", "÷10 的按 0.1 换算；限速值是整 km/h"},
            {"DIS 0x01 · 电量 / 续航 / 里程 / 功率", "功率单位仍未确认"},
            {"DIS 0x01 · 灯光 / 声音 / 功能位", "位掩码类只能看二进制"},
            {"MCU 0x02", "部分车型开机只回料号，其余超时"},
            {"BMS 0x07 / 0x06 / 0x05", "第 5 字节换板号；睡眠中的包会静默超时"},
            {"ECU 0x09 / BLE 0x04 / HEP 0x11", "开关机与灯效"},
            {"探板包 · 各板读 reg 26", "谁回包谁是活的"},
    };

    /** 报文：{组序号, 名称, 明文 hex} */
    private static final Object[][] FRAMES = {
            {0, "序列号 16B", "5A A5 01 3E 01 01 10 10"},
            {0, "仪表料号 16B", "5A A5 01 3E 01 01 50 10"},
            {0, "CPU ID 12B", "5A A5 01 3E 01 01 DA 0C"},
            {0, "仪表固件 0x1A", "5A A5 01 3E 01 01 1A 02"},
            {0, "MCU 固件 0x28", "5A A5 01 3E 01 01 28 02"},
            {0, "ECU 固件 0x4C", "5A A5 01 3E 01 01 4C 02"},
            {0, "BMS1 固件 0x30", "5A A5 01 3E 01 01 30 02"},
            {0, "BMS2 固件 0x31", "5A A5 01 3E 01 01 31 02"},
            {0, "BMS3 固件 0x32", "5A A5 01 3E 01 01 32 02"},
            {0, "充电器固件 0x5D", "5A A5 01 3E 01 01 5D 02"},
            {0, "ABS 固件 0xD0", "5A A5 01 3E 01 01 D0 02"},
            {0, "时区 0x86", "5A A5 01 3E 01 01 86 02"},

            {1, "当前车速 0x26 ÷10", "5A A5 01 3E 01 01 26 02"},
            {1, "本次最高速 0x24 ÷10", "5A A5 01 3E 01 01 24 02"},
            {1, "平均车速 0x27 ÷10", "5A A5 01 3E 01 01 27 02"},
            {1, "额定最高速 0x48 ÷10", "5A A5 01 3E 01 01 48 02"},
            {1, "限速值 0x93 整 km/h", "5A A5 01 3E 01 01 93 02"},
            {1, "骑行模式 0x74", "5A A5 01 3E 01 01 74 02"},

            {2, "电量 % 0xB5", "5A A5 01 3E 01 01 B5 02"},
            {2, "剩余续航 0x25 ÷10km", "5A A5 01 3E 01 01 25 02"},
            {2, "精确续航 0xAF ÷10km", "5A A5 01 3E 01 01 AF 02"},
            {2, "总里程 0xB7 4B ×0.001", "5A A5 01 3E 01 01 B7 04"},
            {2, "本次里程 0xB9 4B ×0.001", "5A A5 01 3E 01 01 B9 04"},
            {2, "本次时长 0xBA 秒", "5A A5 01 3E 01 01 BA 02"},
            {2, "当前功率 0xBD", "5A A5 01 3E 01 01 BD 02"},
            {2, "最大功率 0x49", "5A A5 01 3E 01 01 49 02"},
            {2, "充电功率 0x91", "5A A5 01 3E 01 01 91 02"},
            {2, "铅酸电压 0xB1 ÷10V", "5A A5 01 3E 01 01 B1 02"},
            {2, "电池类型 0x92", "5A A5 01 3E 01 01 92 02"},

            {3, "音量 + 音效 0x75", "5A A5 01 3E 01 01 75 02"},
            {3, "报警音量 0x76", "5A A5 01 3E 01 01 76 02"},
            {3, "报警灵敏度 0x77", "5A A5 01 3E 01 01 77 02"},
            {3, "大灯亮度 0x7B", "5A A5 01 3E 01 01 7B 02"},
            {3, "延时关灯 0x81", "5A A5 01 3E 01 01 81 02"},
            {3, "手把灯模式 0x8D", "5A A5 01 3E 01 01 8D 02"},
            {3, "手把 RGB1 0x8E 4B", "5A A5 01 3E 01 01 8E 04"},
            {3, "手把 RGB2 0x9D 4B", "5A A5 01 3E 01 01 9D 04"},
            {3, "rCTLBool 0x84", "5A A5 01 3E 01 01 84 02"},
            {3, "rCTLBool2 0x85", "5A A5 01 3E 01 01 85 02"},
            {3, "rFunAppBool 0x8A", "5A A5 01 3E 01 01 8A 02"},
            {3, "rFunAppBool2 0x8C", "5A A5 01 3E 01 01 8C 02"},
            {3, "rFunAppBool3 0xA9", "5A A5 01 3E 01 01 A9 02"},
            {3, "rFunAppBool4 0x9C", "5A A5 01 3E 01 01 9C 02"},
            {3, "rBool 0xB2", "5A A5 01 3E 01 01 B2 02"},
            {3, "rBool2 0xAA", "5A A5 01 3E 01 01 AA 02"},
            {3, "rInfoBool2 0x37", "5A A5 01 3E 01 01 37 02"},

            {4, "最高车速 9 整 km/h", "5A A5 01 3E 02 01 09 02"},
            {4, "料号 16 16B", "5A A5 01 3E 02 01 10 10"},
            {4, "档位 1 配置 0x22 32B", "5A A5 01 3E 02 01 22 20"},
            {4, "档位 2 配置 0x3A 32B", "5A A5 01 3E 02 01 3A 20"},
            {4, "限速安全锁 0x53", "5A A5 01 3E 02 01 53 02"},

            {5, "状态 2 4B", "5A A5 01 3E 07 01 02 04"},
            {5, "电压 0x1A", "5A A5 01 3E 07 01 1A 02"},
            {5, "循环次数 0x1B", "5A A5 01 3E 07 01 1B 02"},
            {5, "生产日期 0x20", "5A A5 01 3E 07 01 20 02"},
            {5, "剩余容量 0x26", "5A A5 01 3E 07 01 26 02"},
            {5, "累计能量 0x27 4B", "5A A5 01 3E 07 01 27 04"},
            {5, "累计容量 0x2A 4B", "5A A5 01 3E 07 01 2A 04"},
            {5, "SOC % 0x32", "5A A5 01 3E 07 01 32 02"},
            {5, "深放电次数 0x7A", "5A A5 01 3E 07 01 7A 02"},

            {6, "ECU 电源状态 3", "5A A5 01 3E 09 01 03 02"},
            {6, "ECU 料号 40 16B", "5A A5 01 3E 09 01 28 10"},
            {6, "BLE 固件 0x68", "5A A5 01 3E 04 01 68 02"},
            {6, "HEP 开机灯效 0 8B", "5A A5 01 3E 11 01 00 08"},
            {6, "HEP 关机灯效 4 8B", "5A A5 01 3E 11 01 04 08"},
            {6, "HEP 当前灯效 8 8B", "5A A5 01 3E 11 01 08 08"},
            {6, "HEP 驻车灯效 12 8B", "5A A5 01 3E 11 01 0C 08"},

            {7, "DIS 01", "5A A5 01 3E 01 01 1A 02"},
            {7, "MCU 02", "5A A5 01 3E 02 01 1A 02"},
            {7, "BLE 04", "5A A5 01 3E 04 01 1A 02"},
            {7, "BMS3 05", "5A A5 01 3E 05 01 1A 02"},
            {7, "BMS2 06", "5A A5 01 3E 06 01 1A 02"},
            {7, "BMS1 07", "5A A5 01 3E 07 01 1A 02"},
            {7, "ECU 09", "5A A5 01 3E 09 01 1A 02"},
            {7, "BMS-BLE1 0D", "5A A5 01 3E 0D 01 1A 02"},
            {7, "BMS-BLE2 0E", "5A A5 01 3E 0E 01 1A 02"},
            {7, "BMS-BLE3 0F", "5A A5 01 3E 0F 01 1A 02"},
            {7, "HEP 11", "5A A5 01 3E 11 01 1A 02"},
            {7, "LIGHT 15", "5A A5 01 3E 15 01 1A 02"},
            {7, "ABS 1B", "5A A5 01 3E 1B 01 1A 02"},
            {7, "CHG 20", "5A A5 01 3E 20 01 1A 02"},
            {7, "TFT 23", "5A A5 01 3E 23 01 1A 02"},
            {7, "DVR-F 31", "5A A5 01 3E 31 01 1A 02"},
            {7, "HTG 35", "5A A5 01 3E 35 01 1A 02"},
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(AppUi.BG);
        getWindow().setNavigationBarColor(AppUi.BG);
        setContentView(createContentView());
    }

    @Override protected void onResume() {
        super.onResume();
        refreshStatus();
    }

    private int dp(float value) {
        return AppUi.dp(this, value);
    }

    private View createContentView() {
        LinearLayout root = AppUi.column(this);
        root.setBackground(AppUi.backdrop(this));
        root.setPadding(dp(20), dp(14), dp(20), 0);

        LinearLayout header = AppUi.row(this);
        header.setPadding(0, 0, 0, dp(12));
        UiIconView back = new UiIconView(this, "back", AppUi.TEXT);
        back.setOnClickListener(view -> finish());
        header.addView(back, new LinearLayout.LayoutParams(dp(26), dp(26)));

        LinearLayout titles = AppUi.column(this);
        titles.setPadding(dp(12), 0, 0, 0);
        TextView title = AppUi.text(this, "报文手册", 16, AppUi.TEXT);
        title.setTypeface(AppUi.MEDIUM);
        titles.addView(title);
        TextView subtitle = AppUi.label(this, "点一条即可填回发送框");
        subtitle.setPadding(0, dp(3), 0, 0);
        titles.addView(subtitle);
        header.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));
        root.addView(header);

        statusView = AppUi.label(this, "");
        statusView.setPadding(dp(2), 0, dp(2), dp(10));
        root.addView(statusView);

        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        LinearLayout body = AppUi.column(this);
        body.setPadding(0, 0, 0, dp(28));

        for (int group = 0; group < GROUPS.length; group++) {
            body.addView(createGroupCard(group, (String) GROUPS[group][0], (String) GROUPS[group][1]));
            body.addView(AppUi.space(this, 12));
        }
        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        return root;
    }

    private View createGroupCard(int group, String title, String note) {
        LinearLayout card = AppUi.card(this);
        card.setPadding(dp(16), dp(12), dp(16), dp(6));

        TextView head = AppUi.text(this, title, 12.5f, AppUi.ACCENT);
        head.setTypeface(AppUi.MEDIUM);
        card.addView(head);

        TextView sub = AppUi.label(this, note);
        sub.setPadding(0, dp(4), 0, dp(6));
        card.addView(sub);

        List<Object[]> rows = new ArrayList<>();
        for (Object[] frame : FRAMES) {
            if ((Integer) frame[0] == group) rows.add(frame);
        }
        for (int index = 0; index < rows.size(); index++) {
            Object[] row = rows.get(index);
            card.addView(createRow((String) row[1], (String) row[2]));
            if (index < rows.size() - 1) card.addView(AppUi.divider(this));
        }
        return card;
    }

    private View createRow(String name, String frame) {
        LinearLayout wrap = AppUi.column(this);

        LinearLayout row = AppUi.row(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(9), 0, dp(2));

        LinearLayout texts = AppUi.column(this);
        TextView nameView = AppUi.text(this, name, 13, AppUi.TEXT);
        nameView.setTypeface(AppUi.MEDIUM);
        texts.addView(nameView);
        TextView frameView = AppUi.mono(this, frame, 10.5f, AppUi.MUTED);
        frameView.setPadding(0, dp(3), 0, 0);
        texts.addView(frameView);
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView answer = AppUi.mono(this, "", 10f, AppUi.DIM);
        answer.setTextIsSelectable(true);
        answer.setPadding(0, dp(2), 0, dp(3));

        row.setOnClickListener(view -> exchange(frame, answer));

        TextView fill = AppUi.chip(this, "填入", AppUi.ACCENT, 0x1FC9F451);
        fill.setOnClickListener(view -> {
            Intent data = new Intent();
            data.putExtra("frame", frame);
            setResult(RESULT_OK, data);
            finish();
        });
        row.addView(fill);

        wrap.addView(row);
        wrap.addView(answer);
        return wrap;
    }

    /**
     * 点一条：用当前会话密钥把这帧明文加密发出去，回包由 VehicleBleClient 解密后
     * 交给 BleFrameCodec 翻译，结果写回这一条下面。
     */
    private void exchange(String frame, TextView answer) {
        byte[] plain = BleFrameCodec.parseHex(frame);
        if (plain == null || plain.length == 0) {
            answer.setTextColor(AppUi.WARN);
            answer.setText("✗ 这条 hex 解析不了");
            return;
        }
        VehicleBleClient client = VehicleBleClient.active();
        if (client == null || !client.isLinked()) {
            answer.setTextColor(AppUi.WARN);
            answer.setText("✗ 蓝牙未连接 · 回首页连上车辆再点，或点右侧「填入」手动发");
            refreshStatus();
            return;
        }
        if (!client.isAuthenticated()) {
            answer.setTextColor(AppUi.WARN);
            answer.setText("✗ 未完成 Encryption2 认证 · 加密帧发不出去，可先「填入」在调试台按原始模式发");
            refreshStatus();
            return;
        }
        if (busy) {
            answer.setTextColor(AppUi.DIM);
            answer.setText("· 上一帧还在等应答");
            return;
        }
        busy = true;
        answer.setTextColor(AppUi.DIM);
        answer.setText("· 加密发送中…");
        long started = System.currentTimeMillis();
        boolean rawOnly = isRawOnlyFrame(frame);
        // 兜底：正常由 debugExchange 的 2.5 s 超时收尾，这里只防回调彻底不来把状态锁死
        handler.postDelayed(() -> busy = false, HARDCAP_MS);
        client.debugExchange(plain, true).whenComplete((reply, error) ->
                runOnUiThread(() -> {
                    long cost = System.currentTimeMillis() - started;
                    StringBuilder text = new StringBuilder();
                    if (error != null) {
                        answer.setTextColor(AppUi.WARN);
                        text.append("✗ ").append(describe(error))
                                .append(" · ").append(cost).append(" ms");
                    } else if (reply == null || reply.length == 0) {
                        answer.setTextColor(AppUi.DIM);
                        text.append("· 已写入，车端没回内容 · ").append(cost).append(" ms");
                    } else {
                        answer.setTextColor(AppUi.TEXT);
                        text.append("RX·DEC ").append(BleFrameCodec.hexLine(reply))
                                .append(" · ").append(cost).append(" ms");
                        if (!rawOnly) {
                            List<String> lines = BleFrameCodec.decode(reply);
                            for (String line : lines) text.append('\n').append("    ").append(line);
                        }
                    }
                    answer.setText(text.toString());
                    handler.postDelayed(() -> busy = false, COOLDOWN_MS);
                }));
    }

    /** 顶部状态条：说明当前点条目会发生什么，免得没连接时点了没反应以为坏了。 */
    private void refreshStatus() {
        if (statusView == null) return;
        VehicleBleClient client = VehicleBleClient.active();
        boolean linked = client != null && client.isLinked();
        boolean auth = client != null && client.isAuthenticated();
        if (linked && auth) {
            statusView.setTextColor(AppUi.ACCENT);
            statusView.setText("已连接 · 点条目即加密发送，应答自动解密显示在下方");
        } else if (linked) {
            statusView.setTextColor(AppUi.WARN);
            statusView.setText("链路已连但未认证 · 加密发不出去，只能用「填入」按原始模式发");
        } else {
            statusView.setTextColor(AppUi.DIM);
            statusView.setText("未连接 · 回首页连上车辆才能加密发送，现在只能点右侧「填入」手动发");
        }
    }

    /** 该帧应答是否只显示 RX 明文 hex、不自动翻译。 */
    private static boolean isRawOnlyFrame(String frame) {
        String compact = frame.replace(" ", "").toUpperCase(java.util.Locale.US);
        for (String raw : RAW_ONLY_FRAMES) {
            if (raw.equals(compact)) return true;
        }
        return false;
    }

    private static String describe(Throwable error) {
        String message = error == null ? null : error.getMessage();
        if (message == null || message.isEmpty()) return String.valueOf(error);
        return message;
    }
}
