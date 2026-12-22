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
        private static List<String> decode(byte[] frame) {
        return BleFrameCodec.decode(frame);
    }

        private static String describeRegister(int board, int register, byte[] payload) {
        return BleFrameCodec.describeRegister(board, register, payload);
    }

        private static Object[] lookup(int board, int register) {
        return BleFrameCodec.lookup(board, register);
    }

        private static long littleEndian(byte[] data) {
        return BleFrameCodec.littleEndian(data);
    }

        private static boolean looksPrintable(byte[] data) {
        return BleFrameCodec.looksPrintable(data);
    }

        private static String errorCode(int code) {
        return BleFrameCodec.errorCode(code);
    }

    /** 明文帧补校验：sum(从 LEN 字节到末尾) 取反，低字节在前（速查文档第 3 节实测修正）。 */
        private static byte[] appendChecksum(byte[] frame) {
        return BleFrameCodec.appendChecksum(frame);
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
        return BleFrameCodec.hexLine(data);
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
        return BleFrameCodec.parseHex(raw);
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
