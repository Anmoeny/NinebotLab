package com.ninebot.lab;

import android.app.Activity;
import android.graphics.Typeface;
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
    private static final int CMD_WRITE = 0x02;
    private static final int CMD_READ_ACK = 0x04;
    private static final int CMD_WRITE_ACK = 0x05;
    /** 应答后的冷却时间，与刷写流程里 150 ms 的发包间隔保持同一量级。 */
    private static final long COOLDOWN_MS = 220L;
    private static final int REQUEST_MANUAL = 1101;

    private static final int BOARD_DIS = 0x01;

    /** 快捷寄存器：{寄存器, 读取字节数, 名称}。点一下只填寄存器与字节数，不发送。 */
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

    private TextView statusView;
    private EditText boardInput;
    private EditText registerInput;
    private EditText dataInput;
    private EditText hexInput;
    private TextView readButton;
    private TextView writeButton;
    private TextView sendButton;
    private TextView encryptChip;
    private TextView rawChip;
    private TextView crcChip;
    private TextView logView;
    private ScrollView logScroll;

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
        body.addView(createRegisterCard());
        body.addView(AppUi.space(this, 12));
        body.addView(createManualCard());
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

    // ---------------------------------------------------------------- 通用寄存器读写

    private View createRegisterCard() {
        LinearLayout card = AppUi.card(this);
        card.setPadding(dp(16), dp(16), dp(16), dp(16));

        TextView title = AppUi.text(this, "高级 · 通用寄存器读写", 14, AppUi.ACCENT);
        title.setTypeface(AppUi.MEDIUM);
        card.addView(title);

        TextView hint = AppUi.text(this,
                "板号 / 寄存器十六进制；读取时数据填字节数（默认 02）；写入时数据填 hex 字节",
                11.5f, AppUi.MUTED);
        hint.setLineSpacing(dp(4), 1f);
        LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(-1, -2);
        hintParams.topMargin = dp(7);
        card.addView(hint, hintParams);

        LinearLayout inputs = AppUi.row(this);
        LinearLayout.LayoutParams inputsParams = new LinearLayout.LayoutParams(-1, -2);
        inputsParams.topMargin = dp(14);

        boardInput = registerField("01", "板");
        inputs.addView(boardInput, new LinearLayout.LayoutParams(0, dp(52), 0.85f));

        registerInput = registerField("", "A");
        LinearLayout.LayoutParams registerParams = new LinearLayout.LayoutParams(0, dp(52), 1f);
        registerParams.leftMargin = dp(10);
        inputs.addView(registerInput, registerParams);

        dataInput = registerField("02", "数据");
        LinearLayout.LayoutParams dataParams = new LinearLayout.LayoutParams(0, dp(52), 0.9f);
        dataParams.leftMargin = dp(10);
        inputs.addView(dataInput, dataParams);

        card.addView(inputs, inputsParams);

        LinearLayout actions = AppUi.row(this);
        LinearLayout.LayoutParams actionParams = new LinearLayout.LayoutParams(-1, -2);
        actionParams.topMargin = dp(12);

        readButton = AppUi.button(this, "读寄存器", false);
        readButton.setOnClickListener(view -> readRegister());
        actions.addView(readButton, new LinearLayout.LayoutParams(0, dp(48), 1f));

        writeButton = AppUi.button(this, "写寄存器", true);
        writeButton.setOnClickListener(view -> writeRegister());
        LinearLayout.LayoutParams writeParams = new LinearLayout.LayoutParams(0, dp(48), 1f);
        writeParams.leftMargin = dp(12);
        actions.addView(writeButton, writeParams);

        card.addView(createQuickRow());
        card.addView(actions, actionParams);
        return card;
    }

    /** 快捷填写：点一下把寄存器号和读取字节数填进上面两个格子。 */
    private View createQuickRow() {
        HorizontalScrollView scroll = new HorizontalScrollView(this);
        scroll.setHorizontalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        LinearLayout.LayoutParams scrollParams = new LinearLayout.LayoutParams(-1, -2);
        scrollParams.topMargin = dp(12);

        LinearLayout row = AppUi.row(this);
        row.setGravity(Gravity.CENTER_VERTICAL);
        for (Object[] item : QUICK) {
            final int register = (Integer) item[0];
            final int length = (Integer) item[1];
            String name = (String) item[2];
            TextView chip = AppUi.text(this,
                    String.format(Locale.US, "%s %02X", name, register), 11.5f, AppUi.MUTED);
            chip.setTypeface(AppUi.MEDIUM);
            chip.setGravity(Gravity.CENTER);
            chip.setIncludeFontPadding(false);
            chip.setPadding(dp(11), dp(6), dp(11), dp(6));
            chip.setBackground(AppUi.shape(this, AppUi.SURFACE_ALT, AppUi.BORDER, 10));
            chip.setOnClickListener(view -> {
                if (registerInput != null) {
                    registerInput.setText(String.format(Locale.US, "%02x", register));
                }
                if (dataInput != null) dataInput.setText(String.valueOf(length));
            });
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
            if (row.getChildCount() > 0) params.leftMargin = dp(7);
            row.addView(chip, params);
        }
        scroll.addView(row);
        scroll.setLayoutParams(scrollParams);
        return scroll;
    }

    /** 通用输入框：占一格，hint 标用途，值填十六进制。 */
    private EditText registerField(String initial, String hint) {
        EditText field = new EditText(this);
        AppUi.input(field);
        field.setBackground(AppUi.shape(this, AppUi.SURFACE_ALT, AppUi.BORDER, 14));
        field.setText(initial);
        field.setHint(hint);
        field.setHintTextColor(0xFF9AA2AF);
        field.setTextSize(16);
        field.setGravity(Gravity.CENTER_VERTICAL);
        field.setSingleLine(true);
        field.setIncludeFontPadding(false);
        field.setPadding(dp(14), 0, dp(10), 0);
        return field;
    }

    private void paintChip(TextView chip, boolean selected) {
        if (chip == null) return;
        chip.setTextColor(selected ? AppUi.TEXT : AppUi.DIM);
        chip.setBackground(AppUi.shape(this,
                selected ? 0x1FC9F451 : AppUi.SURFACE_ALT,
                selected ? AppUi.ACCENT : AppUi.BORDER,
                12));
    }

    private View createManualCard() {
        LinearLayout card = AppUi.card(this);
        card.setPadding(dp(16), dp(14), dp(16), dp(16));

        LinearLayout head = AppUi.row(this);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = AppUi.text(this, "手工发帧（明文 hex）", 13, AppUi.TEXT);
        title.setTypeface(AppUi.MEDIUM);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView manual = AppUi.chip(this, "报文手册", AppUi.ACCENT, 0x1FC9F451);
        manual.setOnClickListener(view -> startActivityForResult(
                new android.content.Intent(this, BleManualActivity.class), REQUEST_MANUAL));
        head.addView(manual);
        card.addView(head);

        LinearLayout section = AppUi.column(this);
        LinearLayout.LayoutParams sectionParams = new LinearLayout.LayoutParams(-1, -2);
        sectionParams.topMargin = dp(12);
        card.addView(section, sectionParams);

        hexInput = new EditText(this);
        hexInput.setHint("5A A5 01 3E 01 01 BD 02");
        AppUi.input(hexInput);
        hexInput.setTypeface(Typeface.MONOSPACE);
        hexInput.setTextSize(13.5f);
        hexInput.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        section.addView(hexInput, new LinearLayout.LayoutParams(-1, -2));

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
        return card;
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
        if (writeButton != null) writeButton.setEnabled(linked && !busy);
        if (sendButton != null) sendButton.setEnabled(linked && !busy);
    }

    // ---------------------------------------------------------------- 发送

    /** 三个输入框取板号；留空按 DIS 0x01。 */
    private int readBoard() {
        String raw = boardInput == null || boardInput.getText() == null
                ? "" : boardInput.getText().toString();
        if (raw.trim().isEmpty()) return BOARD_DIS;
        return parseHexByte(raw);
    }

    private String registerText() {
        return registerInput == null || registerInput.getText() == null
                ? "" : registerInput.getText().toString();
    }

    private String dataText() {
        return dataInput == null || dataInput.getText() == null
                ? "" : dataInput.getText().toString();
    }

    private void readRegister() {
        if (busy) {
            append("· 上一帧还在等应答");
            return;
        }
        int target = readBoard();
        if (target < 0) {
            append("✗ 板号需为 01–FF 的十六进制，例如 01");
            return;
        }
        int register = parseHexByte(registerText());
        if (register < 0) {
            append("✗ 寄存器需为 0x00–0xFF 的十六进制，例如 0x3d");
            return;
        }
        String rawData = dataText().trim();
        int length = rawData.isEmpty() ? 2 : parseDecimal(rawData);
        if (length < 1 || length > 16) {
            append("✗ 读的时候数据填字节数 1–16（默认 02）");
            return;
        }
        byte[] frame = VehicleBleClient.debugFrame(target, CMD_READ, register, new byte[]{(byte) length});
        dispatch(frame, true, String.format(Locale.US,
                "READ 板%02X · 寄存器%02X · %dB", target, register, length));
    }

    private void writeRegister() {
        if (busy) {
            append("· 上一帧还在等应答");
            return;
        }
        int target = readBoard();
        if (target < 0) {
            append("✗ 板号需为 01–FF 的十六进制，例如 01");
            return;
        }
        int register = parseHexByte(registerText());
        if (register < 0) {
            append("✗ 寄存器需为 0x00–0xFF 的十六进制，例如 0x3d");
            return;
        }
        byte[] payload = parseHex(dataText());
        if (payload == null) {
            append("✗ 写入数据需为 hex 字节，例如 19 00（只允许 0-9 A-F，长度为偶数）");
            return;
        }
        if (payload.length == 0) {
            append("✗ 写的时候数据不能空，至少一个字节");
            return;
        }
        if (payload.length > 16) {
            append("✗ 写入数据最多 16 字节");
            return;
        }
        byte[] frame = VehicleBleClient.debugFrame(target, CMD_WRITE, register, payload);
        dispatch(frame, true, String.format(Locale.US,
                "WRITE 板%02X · 寄存器%02X · %dB", target, register, payload.length));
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
            if (boardInput != null) boardInput.setText(String.format(Locale.US, "%02x", target));
        }
        append("已填入手册报文：" + frame);
    }

    @Override protected void onResume() {
        super.onResume();
        paintModeChips();
        refreshStatus();
    }

    @Override protected void onPause() {
        super.onPause();
        RunLog.flush();
    }
}
