package com.ninebot.lab;

import android.app.Activity;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.widget.EditText;
import android.widget.HorizontalScrollView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * BLE 调试台：按模块/寄存器读值，或手工发任意明文帧。
 *
 * 帧格式（九号 BLE 协议速查 · 实测）：
 *   5A A5 | LEN | 源 | 目标 | CMD | 寄存器 | 数据…
 *   LEN = 数据段字节数；主机发源 0x3E、目标 板号；车端回包方向相反。
 * 应答：CMD 0x04 读应答（数据=值，单字节时为错误码）、0x05 写应答（00 成功）。
 */
public class BleConsoleActivity extends Activity {

    private static final int MAX_LINES = 200;
    private static final int MAX_FRAME = 244;
    private static final int CMD_READ = 0x01;
    private static final int CMD_READ_ACK = 0x04;
    private static final int CMD_WRITE_ACK = 0x05;
    /** 应答后的冷却时间，与刷写流程里 150 ms 的发包间隔保持同一量级。 */
    private static final long COOLDOWN_MS = 220L;
    private static final int REQUEST_MANUAL = 1101;

    private static final int BOARD_DIS = 0x01;

    /** 板号 + 面板短名（速查文档 5.1）。 */
    private static final Object[][] BOARDS = {
            {0x01, "0x01 仪表"},
            {0x02, "0x02 电机"},
            {0x04, "0x04 蓝牙"},
            {0x09, "0x09 VCU"},
            {0x05, "0x05 电池"},
            {0x11, "0x11 灯光"},
            {0x20, "0x20 充电"},
            {0x23, "0x23 彩屏"},
    };

    /** 常用寄存器快捷项：{寄存器, 长度, 名称}。 */
    private static final Object[][] QUICK = {
            {0x26, 2, "车速"},
            {0xBD, 2, "功率"},
            {0xB5, 2, "电量"},
            {0xB7, 4, "总里程"},
            {0x10, 14, "序列号"},
    };

    /**
     * 寄存器释义：{板号, 寄存器, 名称, 换算系数（0=不换算）, 单位/备注}。
     * 与《九号 BLE 报文手册（可复制）》一致；同一寄存器号在不同板上含义不同，必须按板查。
     */
    private static final Object[][] REGISTERS = {
            // DIS 0x01 · 基础信息
            {0x01, 0x10, "整车序列号", 0d, ""},
            {0x01, 0x50, "仪表料号", 0d, ""},
            {0x01, 0xDA, "CPU ID", 0d, ""},
            {0x01, 0x1A, "仪表固件版本", 0d, ""},
            {0x01, 0x28, "MCU 固件", 0d, ""},
            {0x01, 0x4C, "ECU 固件", 0d, ""},
            {0x01, 0x30, "BMS1 固件", 0d, ""},
            {0x01, 0x31, "BMS2 固件", 0d, ""},
            {0x01, 0x32, "BMS3 固件", 0d, ""},
            {0x01, 0x5D, "充电器固件 / 限速锁", 0d, "两种含义，看车型"},
            {0x01, 0xD0, "ABS 固件", 0d, ""},
            {0x01, 0x86, "时区", 0d, ""},
            // DIS · 速度
            {0x01, 0x26, "当前车速", 0.1d, "km/h"},
            {0x01, 0x24, "本次最高车速", 0.1d, "km/h"},
            {0x01, 0x27, "平均车速", 0.1d, "km/h"},
            {0x01, 0x48, "额定最高车速", 0.1d, "km/h"},
            {0x01, 0x93, "限速值", 1d, "km/h"},
            {0x01, 0x74, "骑行模式", 0d, ""},
            // DIS · 电量 / 续航 / 里程 / 功率
            {0x01, 0xB5, "电量百分比", 1d, "%"},
            {0x01, 0x25, "剩余续航", 0.1d, "km"},
            {0x01, 0xAF, "精确续航", 0.1d, "km"},
            {0x01, 0xB7, "总里程", 0.001d, "km"},
            {0x01, 0xB9, "本次里程", 0.001d, "km"},
            {0x01, 0xBA, "本次骑行时长", 1d, "s"},
            {0x01, 0xBD, "当前功率", 0d, "单位未确认"},
            {0x01, 0x49, "最大功率", 0d, "单位未确认"},
            {0x01, 0x91, "充电功率", 0d, ""},
            {0x01, 0xB1, "铅酸电池电压", 0.1d, "V"},
            {0x01, 0x92, "电池类型", 0d, ""},
            // DIS · 灯光 / 声音 / 功能位
            {0x01, 0x75, "音量 / 音效", 0d, "低字节=音量"},
            {0x01, 0x76, "报警音量", 0d, ""},
            {0x01, 0x77, "报警灵敏度", 0d, "1–4，4 最高"},
            {0x01, 0x7B, "大灯亮度", 0d, ""},
            {0x01, 0x81, "大灯延时关闭", 0d, ""},
            {0x01, 0x8D, "手把灯模式", 0d, ""},
            {0x01, 0x8E, "手把 RGB 1", 0d, "4B"},
            {0x01, 0x9D, "手把 RGB 2", 0d, "4B"},
            {0x01, 0x84, "rCTLBool 控制位", 0d, "位掩码"},
            {0x01, 0x85, "rCTLBool2 控制位", 0d, "位掩码"},
            {0x01, 0x8A, "功能可见性位", 0d, "位掩码"},
            {0x01, 0x8C, "功能可见性位 2", 0d, "bit1=TCS"},
            {0x01, 0xA9, "功能可见性位 3", 0d, "位掩码"},
            {0x01, 0x9C, "功能可见性位 4", 0d, "位掩码"},
            {0x01, 0xB2, "rBool 通用布尔位", 0d, "位掩码"},
            {0x01, 0xAA, "rBool2 通用布尔位", 0d, "位掩码"},
            {0x01, 0x37, "rInfoBool2", 0d, "位掩码"},
            // MCU 0x02
            {0x02, 0x09, "MCU 最高车速", 1d, "km/h"},
            {0x02, 0x10, "MCU 料号", 0d, ""},
            {0x02, 0x22, "档位 1 配置块", 0d, "32B"},
            {0x02, 0x3A, "档位 2 配置块", 0d, "32B"},
            {0x02, 0x53, "限速安全锁", 0d, ""},
            // BMS 0x05 / 0x06 / 0x07
            {0x05, 0x02, "电池状态标志", 0d, "4B 位掩码"},
            {0x05, 0x1A, "电池电压", 0d, "÷100 或 ÷10，需对表"},
            {0x05, 0x1B, "循环次数", 0d, ""},
            {0x05, 0x20, "生产日期", 0d, ""},
            {0x05, 0x26, "剩余容量", 0d, ""},
            {0x05, 0x27, "累计放电能量", 0.1d, "Wh"},
            {0x05, 0x2A, "累计容量", 0.1d, "Ah"},
            {0x05, 0x32, "SOC", 1d, "%"},
            {0x05, 0x7A, "深度亏电次数", 0d, ""},
            {0x06, 0x1A, "电池电压", 0d, "÷100 或 ÷10，需对表"},
            {0x06, 0x32, "SOC", 1d, "%"},
            {0x07, 0x1A, "电池电压", 0d, "÷100 或 ÷10，需对表"},
            {0x07, 0x32, "SOC", 1d, "%"},
            // ECU 0x09
            {0x09, 0x03, "电源状态", 0d, "bit3=已开机，bit2=主电池在线"},
            {0x09, 0x28, "ECU 料号", 0d, ""},
            // BLE 0x04
            {0x04, 0x68, "BLE 固件版本", 0d, ""},
            // HEP 0x11
            {0x11, 0x00, "开机灯效", 0d, "8B"},
            {0x11, 0x04, "关机灯效", 0d, "8B"},
            {0x11, 0x08, "当前灯效", 0d, "8B"},
            {0x11, 0x0C, "驻车灯效", 0d, "8B"},
    };

    private final List<String> lines = new ArrayList<>();
    private final android.os.Handler handler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private final List<TextView> boardChips = new ArrayList<>();

    private TextView statusView;
    private EditText registerInput;
    private EditText lengthInput;
    private EditText hexInput;
    private TextView readButton;
    private TextView sendButton;
    private TextView encryptChip;
    private TextView rawChip;
    private TextView crcChip;
    private TextView logView;
    private ScrollView logScroll;

    private int board = BOARD_DIS;
    private boolean encryptedMode = true;
    private boolean withChecksum = true;
    private boolean busy;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(AppUi.BG);
        getWindow().setNavigationBarColor(AppUi.BG);
        setContentView(createContentView());
        refreshStatus();
        append("就绪 · 默认读 DIS 0x01 · 数值按小端解析");
    }

    private int dp(float value) {
        return AppUi.dp(this, value);
    }

    // ---------------------------------------------------------------- 页面骨架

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

        body.addView(createStatusLine());
        body.addView(AppUi.space(this, 12));
        body.addView(createConsoleCard());
        body.addView(AppUi.space(this, 12));
        body.addView(createLogCard());

        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        return root;
    }

    private View createHeader() {
        LinearLayout header = AppUi.row(this);
        header.setPadding(0, 0, 0, dp(14));

        UiIconView back = new UiIconView(this, "back", AppUi.TEXT);
        back.setOnClickListener(view -> finish());
        header.addView(back, new LinearLayout.LayoutParams(dp(26), dp(26)));

        LinearLayout titles = AppUi.column(this);
        titles.setPadding(dp(12), 0, 0, 0);
        TextView title = AppUi.text(this, "BLE 调试台", 16, AppUi.TEXT);
        title.setTypeface(AppUi.MEDIUM);
        titles.addView(title);
        TextView subtitle = AppUi.label(this, "ADVANCED · REGISTER / RAW FRAME");
        subtitle.setPadding(0, dp(3), 0, 0);
        titles.addView(subtitle);
        header.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));
        return header;
    }

    private View createStatusLine() {
        LinearLayout wrap = AppUi.row(this);
        wrap.setGravity(Gravity.CENTER_VERTICAL);

        statusView = AppUi.mono(this, "", 10.5f, AppUi.MUTED);
        statusView.setLineSpacing(dp(3), 1f);
        wrap.addView(statusView, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView refresh = AppUi.chip(this, "刷新", AppUi.ACCENT, 0x1FC9F451);
        refresh.setOnClickListener(view -> refreshStatus());
        wrap.addView(refresh);
        return wrap;
    }

    // ---------------------------------------------------------------- 调试台

    private View createConsoleCard() {
        LinearLayout card = AppUi.card(this);
        card.setPadding(dp(16), dp(14), dp(16), dp(16));

        LinearLayout head = AppUi.row(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = AppUi.text(this, "调试台", 15, AppUi.TEXT);
        title.setTypeface(AppUi.MEDIUM);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView manual = AppUi.chip(this, "报文手册", AppUi.ACCENT, 0x1FC9F451);
        manual.setOnClickListener(view -> startActivityForResult(
                new android.content.Intent(this, BleManualActivity.class), REQUEST_MANUAL));
        head.addView(manual);
        card.addView(head);

        LinearLayout body = AppUi.column(this);
        body.setPadding(0, dp(14), 0, 0);

        TextView moduleLabel = AppUi.text(this, "模块", 11, AppUi.DIM);
        moduleLabel.setTypeface(AppUi.MEDIUM);
        moduleLabel.setLetterSpacing(.04f);
        body.addView(moduleLabel);
        body.addView(createBoardRow());

        LinearLayout inputs = AppUi.row(this);
        LinearLayout.LayoutParams inputsParams = new LinearLayout.LayoutParams(-1, -2);
        inputsParams.topMargin = dp(12);

        LinearLayout left = AppUi.column(this);
        TextView registerLabel = AppUi.text(this, "寄存器", 11, AppUi.DIM);
        registerLabel.setTypeface(AppUi.MEDIUM);
        registerLabel.setLetterSpacing(.04f);
        left.addView(registerLabel);
        registerInput = monoField("0x3d");
        LinearLayout.LayoutParams registerParams = new LinearLayout.LayoutParams(-1, dp(46));
        registerParams.topMargin = dp(6);
        left.addView(registerInput, registerParams);
        inputs.addView(left, new LinearLayout.LayoutParams(0, -2, 1f));

        LinearLayout right = AppUi.column(this);
        TextView lengthLabel = AppUi.text(this, "长度", 11, AppUi.DIM);
        lengthLabel.setTypeface(AppUi.MEDIUM);
        lengthLabel.setLetterSpacing(.04f);
        right.addView(lengthLabel);
        lengthInput = monoField("2");
        LinearLayout.LayoutParams lengthParams = new LinearLayout.LayoutParams(-1, dp(46));
        lengthParams.topMargin = dp(6);
        right.addView(lengthInput, lengthParams);
        LinearLayout.LayoutParams rightParams = new LinearLayout.LayoutParams(0, -2, 0.42f);
        rightParams.leftMargin = dp(10);
        inputs.addView(right, rightParams);
        body.addView(inputs, inputsParams);

        body.addView(createQuickRow());
        body.addView(createReadButton());
        body.addView(createDashedDivider());
        body.addView(createManualSendSection());
        card.addView(body);
        return card;
    }

    private EditText monoField(String initial) {
        EditText field = new EditText(this);
        AppUi.input(field);
        field.setText(initial);
        field.setTypeface(Typeface.MONOSPACE);
        field.setTextSize(15);
        field.setGravity(Gravity.CENTER_VERTICAL);
        field.setSingleLine(true);
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        return field;
    }

    private View createBoardRow() {
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        LinearLayout row = AppUi.row(this);
        row.setPadding(0, dp(8), 0, 0);

        boardChips.clear();
        for (Object[] entry : BOARDS) {
            TextView chip = boardChip((String) entry[1], (Integer) entry[0]);
            boardChips.add(chip);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, dp(44));
            if (row.getChildCount() > 0) params.leftMargin = dp(8);
            row.addView(chip, params);
        }
        scroll.addView(row);
        return scroll;
    }

    private TextView boardChip(String label, int boardId) {
        TextView chip = AppUi.text(this, label, 12.5f, AppUi.TEXT);
        chip.setTypeface(AppUi.MEDIUM);
        chip.setGravity(Gravity.CENTER);
        chip.setIncludeFontPadding(false);
        chip.setPadding(dp(14), 0, dp(14), 0);
        chip.setOnClickListener(view -> {
            board = boardId;
            paintBoardChips();
        });
        return chip;
    }

    private void paintBoardChips() {
        for (int index = 0; index < boardChips.size() && index < BOARDS.length; index++) {
            paintChip(boardChips.get(index), (Integer) BOARDS[index][0] == board);
        }
    }

    private void paintChip(TextView chip, boolean selected) {
        if (chip == null) return;
        chip.setTextColor(selected ? AppUi.TEXT : AppUi.DIM);
        chip.setBackground(AppUi.shape(this,
                selected ? 0x1FC9F451 : AppUi.SURFACE_ALT,
                selected ? AppUi.ACCENT : AppUi.BORDER,
                12));
    }

    private View createQuickRow() {
        LinearLayout wrap = AppUi.column(this);
        LinearLayout.LayoutParams wrapParams = new LinearLayout.LayoutParams(-1, -2);
        wrapParams.topMargin = dp(12);

        TextView label = AppUi.text(this, "快捷", 11, AppUi.DIM);
        label.setTypeface(AppUi.MEDIUM);
        label.setLetterSpacing(.04f);
        wrap.addView(label);

        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        LinearLayout row = AppUi.row(this);
        row.setPadding(0, dp(8), 0, 0);
        for (Object[] item : QUICK) {
            final int register = (Integer) item[0];
            final int length = (Integer) item[1];
            String name = (String) item[2];
            TextView chip = AppUi.text(this,
                    String.format(Locale.US, "%s %02X", name, register), 12, AppUi.DIM);
            chip.setTypeface(AppUi.MEDIUM);
            chip.setGravity(Gravity.CENTER);
            chip.setIncludeFontPadding(false);
            chip.setPadding(dp(12), dp(7), dp(12), dp(7));
            chip.setBackground(AppUi.shape(this, AppUi.SURFACE_ALT, AppUi.BORDER, 10));
            chip.setOnClickListener(view -> {
                registerInput.setText(String.format(Locale.US, "0x%02x", register));
                lengthInput.setText(String.valueOf(length));
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
            if (row.getChildCount() > 0) params.leftMargin = dp(8);
            row.addView(chip, params);
        }
        scroll.addView(row);
        wrap.addView(scroll);
        wrap.setLayoutParams(wrapParams);
        return wrap;
    }

    private View createReadButton() {
        readButton = AppUi.button(this, "读取寄存器", false);
        readButton.setOnClickListener(view -> readRegister());
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(48));
        params.topMargin = dp(14);
        readButton.setLayoutParams(params);
        return readButton;
    }

    private View createDashedDivider() {
        View line = new View(this);
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.LINE);
        drawable.setStroke(dp(1), AppUi.BORDER, dp(5), dp(5));
        line.setBackground(drawable);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(1));
        params.topMargin = dp(16);
        params.bottomMargin = dp(4);
        line.setLayoutParams(params);
        return line;
    }

    private View createManualSendSection() {
        LinearLayout section = AppUi.column(this);

        LinearLayout labelRow = AppUi.row(this);
        labelRow.setGravity(Gravity.CENTER_VERTICAL);
        TextView label = AppUi.text(this, "手工发帧（明文 hex）", 11, AppUi.DIM);
        label.setTypeface(AppUi.MEDIUM);
        label.setLetterSpacing(.04f);
        labelRow.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));
        labelRow.addView(AppUi.mono(this, "优先于上方寄存器", 10, AppUi.DIM));
        LinearLayout.LayoutParams labelParams = new LinearLayout.LayoutParams(-1, -2);
        labelParams.topMargin = dp(12);
        section.addView(labelRow, labelParams);

        hexInput = new EditText(this);
        hexInput.setHint("5A A5 01 3E 01 01 BD 02");
        AppUi.input(hexInput);
        hexInput.setTypeface(Typeface.MONOSPACE);
        hexInput.setTextSize(13.5f);
        hexInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(-1, -2);
        inputParams.topMargin = dp(8);
        section.addView(hexInput, inputParams);

        LinearLayout modeRow = AppUi.row(this);
        modeRow.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams modeParams = new LinearLayout.LayoutParams(-1, -2);
        modeParams.topMargin = dp(12);
        TextView modeLabel = AppUi.text(this, "发送方式", 11, AppUi.DIM);
        modeLabel.setTypeface(AppUi.MEDIUM);
        modeRow.addView(modeLabel, new LinearLayout.LayoutParams(0, -2, 1f));

        encryptChip = modeChip("加密");
        rawChip = modeChip("原始");
        crcChip = modeChip("+CRC");
        modeRow.addView(encryptChip, new LinearLayout.LayoutParams(-2, dp(32)));
        LinearLayout.LayoutParams rawParams = new LinearLayout.LayoutParams(-2, dp(32));
        rawParams.leftMargin = dp(8);
        modeRow.addView(rawChip, rawParams);
        LinearLayout.LayoutParams crcParams = new LinearLayout.LayoutParams(-2, dp(32));
        crcParams.leftMargin = dp(8);
        modeRow.addView(crcChip, crcParams);
        section.addView(modeRow, modeParams);

        sendButton = AppUi.button(this, "发送", true);
        sendButton.setOnClickListener(view -> sendManual());
        LinearLayout.LayoutParams sendParams = new LinearLayout.LayoutParams(-1, dp(50));
        sendParams.topMargin = dp(12);
        section.addView(sendButton, sendParams);
        return section;
    }

    private TextView modeChip(String label) {
        TextView chip = AppUi.text(this, label, 12, AppUi.DIM);
        chip.setTypeface(AppUi.MEDIUM);
        chip.setGravity(Gravity.CENTER);
        chip.setIncludeFontPadding(false);
        chip.setPadding(dp(14), 0, dp(14), 0);
        chip.setOnClickListener(view -> {
            if ("加密".equals(label)) {
                encryptedMode = true;
            } else if ("原始".equals(label)) {
                encryptedMode = false;
            } else {
                if (encryptedMode) {
                    append("· 「+CRC」只对原始帧有效：加密帧尾已经带 8 字节 MAC，再补取反和会把帧写坏");
                    return;
                }
                withChecksum = !withChecksum;
            }
            paintModeChips();
        });
        return chip;
    }

    private void paintModeChips() {
        paintChip(encryptChip, encryptedMode);
        paintChip(rawChip, !encryptedMode);
        // 加密模式下这个勾不生效（帧尾是 MAC 不是取反和），所以淡掉，别让人以为发了带 CRC 的加密帧
        boolean crcUsable = !encryptedMode;
        paintChip(crcChip, crcUsable && withChecksum);
        if (crcChip != null) crcChip.setAlpha(crcUsable ? 1f : 0.4f);
    }

    // ---------------------------------------------------------------- 状态

    private void refreshStatus() {
        VehicleBleClient client = VehicleBleClient.active();
        boolean linked = client != null && client.isLinked();
        boolean auth = client != null && client.isAuthenticated();

        if (statusView != null) {
            String name = client == null ? null : client.debugDeviceLabel();
            StringBuilder text = new StringBuilder();
            text.append(name == null || name.isEmpty() ? "未选择设备" : name);
            text.append(" · ").append(linked ? "已连接" : "未连接");
            text.append(" · ").append(auth ? "已认证" : "未认证");
            statusView.setText(text.toString());
            statusView.setTextColor(linked ? AppUi.MUTED : AppUi.DIM);
        }
        if (readButton != null) readButton.setEnabled(linked && !busy);
        if (sendButton != null) sendButton.setEnabled(linked && !busy);
    }

    // ---------------------------------------------------------------- 发送

    private void readRegister() {
        if (busy) {
            append("· 上一帧还在等应答");
            return;
        }
        int register = parseHexByte(registerInput == null || registerInput.getText() == null
                ? "" : registerInput.getText().toString());
        if (register < 0) {
            append("✗ 寄存器需为 0x00–0xFF 的十六进制，例如 0x3d");
            return;
        }
        int length = parseDecimal(lengthInput == null || lengthInput.getText() == null
                ? "" : lengthInput.getText().toString());
        if (length < 1 || length > 16) {
            append("✗ 长度填 1–16（要读的字节数）");
            return;
        }
        byte[] frame = VehicleBleClient.debugFrame(board, CMD_READ, register, new byte[]{(byte) length});
        dispatch(frame, true, String.format(Locale.US,
                "READ 板%02X · 寄存器%02X · %dB", board, register, length));
    }

    private void sendManual() {
        if (busy) {
            append("· 上一帧还在等应答");
            return;
        }
        String raw = hexInput == null || hexInput.getText() == null ? "" : hexInput.getText().toString();
        byte[] frame = parseHex(raw);
        if (frame == null) {
            append("✗ 十六进制格式不对：只允许 0-9 A-F，长度需为偶数");
            return;
        }
        if (frame.length == 0) {
            append("✗ 还没填要发送的内容");
            return;
        }
        if (frame.length + 2 > MAX_FRAME) {
            append("✗ 一帧最多 " + MAX_FRAME + " 字节");
            return;
        }
        dispatch(frame, encryptedMode, "SEND");
    }

    private void dispatch(byte[] frame, boolean encrypted, String tag) {
        VehicleBleClient client = VehicleBleClient.active();
        if (client == null || !client.isLinked()) {
            append("✗ 蓝牙未连接，请回首页「连接与刷写」连上车辆");
            refreshStatus();
            return;
        }
        if (encrypted && !client.isAuthenticated()) {
            append("✗ 车辆尚未完成 Encryption2 认证，先用「原始」发送或回首页重新配对");
            refreshStatus();
            return;
        }
        byte[] finalFrame = frame;
        String checksumNote = "";
        if (!encrypted && withChecksum) {
            finalFrame = appendChecksum(frame);
            checksumNote = String.format(Locale.US, " · 补校验 %02X %02X",
                    finalFrame[finalFrame.length - 2] & 0xFF,
                    finalFrame[finalFrame.length - 1] & 0xFF);
        }
        busy = true;
        refreshStatus();
        append((encrypted ? "TX·ENC " : "TX·RAW ") + tag + "  " + hexLine(finalFrame) + checksumNote);
        long started = System.currentTimeMillis();
        client.debugExchange(finalFrame, encrypted).whenComplete((reply, error) ->
                runOnUiThread(() -> {
                    long cost = System.currentTimeMillis() - started;
                    if (error != null) {
                        append("✗ " + describe(error) + " · " + cost + " ms");
                    } else if (reply == null) {
                        append("↑ 已写入，不等应答 · " + cost + " ms");
                    } else {
                        append("RX " + hexLine(reply) + " · " + cost + " ms");
                        for (String line : decode(reply)) append("   " + line);
                    }
                    // 车端 BLE 一帧一帧处理，应答后留 220 ms 冷却再解锁，避免连点把队列打满
                    handler.postDelayed(() -> {
                        busy = false;
                        refreshStatus();
                    }, COOLDOWN_MS);
                }));
    }

    // ---------------------------------------------------------------- 应答解析

    /** 把一帧应答翻成人话：区分读应答 / 写应答 / 错误码，并按寄存器表换算。 */
    private List<String> decode(byte[] frame) {
        List<String> out = new ArrayList<>();
        if (frame.length < 5) {
            out.add("短帧，可能只是链路确认");
            return out;
        }
        int source = frame[3] & 0xFF;
        int target = frame[4] & 0xFF;
        int command = frame[5] & 0xFF;
        int register = frame.length > 6 ? frame[6] & 0xFF : -1;
        byte[] payload = frame.length > 7 ? Arrays.copyOfRange(frame, 7, frame.length) : new byte[0];

        String head = String.format(Locale.US, "板%02X → %02X · cmd 0x%02X", source, target, command);
        if (register >= 0) head += String.format(Locale.US, " · 寄存器 0x%02X", register);
        out.add(head);

        if (command == CMD_READ_ACK) {
            if (payload.length == 0) {
                out.add("读应答没有数据段");
                return out;
            }
            if (payload.length == 1) {
                out.add("读出错：0x" + String.format(Locale.US, "%02X", payload[0] & 0xFF)
                        + " = " + errorCode(payload[0] & 0xFF));
                return out;
            }
            out.add(describeRegister(source, register, payload));
            return out;
        }
        if (command == CMD_WRITE_ACK) {
            if (payload.length == 0) {
                out.add("写应答无数据段（按成功处理）");
            } else if (payload[0] == 0) {
                out.add("写入成功（00）");
            } else {
                out.add("写入被拒：0x" + String.format(Locale.US, "%02X", payload[0] & 0xFF)
                        + " = " + errorCode(payload[0] & 0xFF));
            }
            return out;
        }
        if (command == 0x0D) {
            out.add("rPowerData 功率数据包（布局未确认）");
            return out;
        }
        out.add("其他命令，按原始 hex 判断");
        return out;
    }

    private String describeRegister(int board, int register, byte[] payload) {
        String raw = hexLine(payload);
        Object[] meta = lookup(board, register);
        if (meta == null) {
            return String.format(Locale.US, "板%02X 数据 ", board) + raw + "（该板寄存器未收录）";
        }
        String name = (String) meta[2];
        double scale = (Double) meta[3];
        String unit = (String) meta[4];
        long value = littleEndian(payload);

        StringBuilder text = new StringBuilder(name).append("：");
        if (scale > 0) {
            double scaled = value * scale;
            if (scale >= 1d) {
                text.append(String.format(Locale.US, "%.0f %s", scaled, unit));
            } else {
                text.append(String.format(Locale.US, "%.3f %s", scaled, unit));
            }
            text.append("（原值 ").append(value).append("）");
        } else if (looksPrintable(payload)) {
            text.append(new String(payload, java.nio.charset.StandardCharsets.US_ASCII));
        } else {
            text.append(value).append(" / 0x").append(Long.toHexString(value));
            if (payload.length == 2) {
                text.append(" · 0b").append(Long.toBinaryString(value));
            }
            if (!unit.isEmpty()) text.append(" · ").append(unit);
        }
        text.append(" · 原始 ").append(raw);
        return text.toString();
    }

    private static Object[] lookup(int board, int register) {
        for (Object[] entry : REGISTERS) {
            if ((Integer) entry[0] == board && (Integer) entry[1] == register) return entry;
        }
        return null;
    }

    private static long littleEndian(byte[] data) {
        long value = 0;
        for (int index = Math.min(data.length, 8) - 1; index >= 0; index--) {
            value = (value << 8) | (data[index] & 0xFFL);
        }
        return value;
    }

    private static boolean looksPrintable(byte[] data) {
        if (data.length < 4) return false;
        for (byte item : data) {
            int value = item & 0xFF;
            if (value == 0) return false;
            if (value < 0x20 || value > 0x7E) return false;
        }
        return true;
    }

    private static String errorCode(int code) {
        switch (code) {
            case 0x26: return "无此寄存器";
            case 0x01: return "无写权限";
            case 0x02: return "忙";
            case 0x03: return "地址越界";
            case 0x04: return "数据格式错";
            default: return "未收录错误码";
        }
    }

    /** 明文帧补校验：sum(从 LEN 字节到末尾) 取反，低字节在前（速查文档第 3 节实测修正）。 */
    private static byte[] appendChecksum(byte[] frame) {
        int sum = 0;
        for (int index = 2; index < frame.length; index++) sum += frame[index] & 0xFF;
        int checksum = (~sum) & 0xFFFF;
        byte[] out = Arrays.copyOf(frame, frame.length + 2);
        out[frame.length] = (byte) (checksum & 0xFF);
        out[frame.length + 1] = (byte) ((checksum >> 8) & 0xFF);
        return out;
    }

    // ---------------------------------------------------------------- 日志

    private View createLogCard() {
        LinearLayout card = AppUi.card(this);
        card.setPadding(dp(16), dp(14), dp(16), dp(12));

        LinearLayout head = AppUi.row(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = AppUi.text(this, "收发记录", 12, AppUi.DIM);
        title.setTypeface(AppUi.MEDIUM);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView clear = AppUi.chip(this, "清空", AppUi.DIM, AppUi.SURFACE_ALT);
        clear.setOnClickListener(view -> {
            lines.clear();
            renderLog();
        });
        head.addView(clear);
        card.addView(head);

        logScroll = new ScrollView(this);
        logScroll.setVerticalScrollBarEnabled(true);
        logView = AppUi.mono(this, "", 10.5f, AppUi.MUTED);
        logView.setLineSpacing(dp(3), 1f);
        logView.setTextIsSelectable(true);
        logScroll.addView(logView);
        LinearLayout.LayoutParams logParams = new LinearLayout.LayoutParams(-1, dp(230));
        logParams.topMargin = dp(10);
        card.addView(logScroll, logParams);
        return card;
    }

    private void append(String line) {
        lines.add(line);
        while (lines.size() > MAX_LINES) lines.remove(0);
        renderLog();
    }

    private void renderLog() {
        if (logView == null) return;
        StringBuilder builder = new StringBuilder();
        for (String line : lines) builder.append(line).append('\n');
        logView.setText(builder.toString());
        if (logScroll != null) logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
    }

    // ---------------------------------------------------------------- 解析

    private static String describe(Throwable error) {
        String message = error.getMessage();
        if (message == null || message.isEmpty()) message = error.toString();
        return message;
    }

    private static String hexLine(byte[] data) {
        StringBuilder builder = new StringBuilder(data.length * 3 + 8);
        for (int index = 0; index < data.length; index++) {
            if (index > 0) builder.append(' ');
            builder.append(String.format(Locale.US, "%02X", data[index] & 0xFF));
        }
        builder.append("  (").append(data.length).append("B)");
        return builder.toString();
    }

    /** 寄存器：允许 3d / 0x3d / 0X3D，取值 0x00–0xFF。 */
    private static int parseHexByte(String raw) {
        if (raw == null) return -1;
        String text = raw.trim().toLowerCase(Locale.US);
        if (text.startsWith("0x")) text = text.substring(2);
        if (text.isEmpty() || text.length() > 2) return -1;
        for (int index = 0; index < text.length(); index++) {
            char c = text.charAt(index);
            boolean hexDigit = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f');
            if (!hexDigit) return -1;
        }
        return Integer.parseInt(text, 16);
    }

    private static int parseDecimal(String raw) {
        if (raw == null) return -1;
        String text = raw.trim();
        if (text.isEmpty() || text.length() > 3) return -1;
        for (int index = 0; index < text.length(); index++) {
            char c = text.charAt(index);
            if (c < '0' || c > '9') return -1;
        }
        return Integer.parseInt(text);
    }

    /** 宽松解析：忽略空格、0x 前缀、冒号、逗号与换行。 */
    private static byte[] parseHex(String raw) {
        if (raw == null) return null;
        StringBuilder cleaned = new StringBuilder();
        for (int index = 0; index < raw.length(); index++) {
            char c = raw.charAt(index);
            if (c == ' ' || c == '\n' || c == '\r' || c == '\t' || c == ',' || c == ':') continue;
            if (c == '0' && index + 1 < raw.length()
                    && (raw.charAt(index + 1) == 'x' || raw.charAt(index + 1) == 'X')) {
                index++;
                continue;
            }
            boolean hexDigit = (c >= '0' && c <= '9')
                    || (c >= 'a' && c <= 'f')
                    || (c >= 'A' && c <= 'F');
            if (!hexDigit) return null;
            cleaned.append(c);
        }
        if (cleaned.length() % 2 != 0) return null;
        byte[] result = new byte[cleaned.length() / 2];
        for (int index = 0; index < result.length; index++) {
            result[index] = (byte) Integer.parseInt(
                    cleaned.substring(index * 2, index * 2 + 2), 16);
        }
        return result;
    }

    /** 从报文手册选完回来：填进发送框，板号跟着帧里的目标板走。 */
    @Override protected void onActivityResult(int requestCode, int resultCode, android.content.Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (requestCode != REQUEST_MANUAL || resultCode != RESULT_OK || data == null) return;
        String frame = data.getStringExtra("frame");
        if (frame == null || frame.isEmpty()) return;
        if (hexInput != null) hexInput.setText(frame);
        byte[] parsed = parseHex(frame);
        if (parsed != null && parsed.length > 4) {
            int target = parsed[4] & 0xFF;
            for (Object[] entry : BOARDS) {
                if ((Integer) entry[0] == target) {
                    board = target;
                    paintBoardChips();
                    break;
                }
            }
        }
        append("已填入手册报文：" + frame);
    }

    @Override protected void onResume() {
        super.onResume();
        paintBoardChips();
        paintModeChips();
        refreshStatus();
    }

    @Override protected void onPause() {
        super.onPause();
        RunLog.flush();
    }
}
