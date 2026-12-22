package com.ninebot.lab;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.bluetooth.BluetoothAdapter;
import android.bluetooth.BluetoothDevice;
import android.bluetooth.le.BluetoothLeScanner;
import android.bluetooth.le.ScanCallback;
import android.bluetooth.le.ScanResult;
import android.bluetooth.le.ScanSettings;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.provider.OpenableColumns;
import android.text.InputFilter;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.InputType;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Switch;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Arrays;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Console with two jobs only: bring up a Bluetooth link to the dashboard and
 * push a self-supplied .bin image into DIS or TFT.
 */
public final class MainActivity extends Activity implements VehicleBleClient.Listener {
    private static final long SCAN_WINDOW_MS = 8000L;
    private static final int REQ_BLE_PERMISSIONS = 4101;
    private static final int REQ_WIFI_PERMISSION = 4102;
    private static final int REQ_PICK_DIS = 4201;
    private static final int REQ_PICK_TFT = 4202;
    private static final int REQ_PICK_DIS_RESCUE = 4203;
    private static final int REQ_PICK_TFT_RESCUE = 4204;
    private static final String PREFS = "ninebot_lab_console";
    private static final String PREF_DISCLAIMER = "disclaimer_v1";
    private static final String PREF_RESCUE_SN = "rescue_serial_v1";
    /** 已下载列表可见行数（不是加载上限，框内可滚动看全部）。 */
    private static final int DOWNLOADED_ROWS = 5;
    private static final int LIST_ROW_DP = 56;

    static String pendingLocalFirmware;
    static boolean pendingLocalFirmwareTft;

    private final Handler handler = new Handler(Looper.getMainLooper());
    /** 扫描回调在 binder 线程跑，渲染在主线程读，用并发容器免得迭代时被改。 */
    private final Map<String, ScanHit> scanHits = new ConcurrentHashMap<>();
    /** 一屏最多铺多少行设备：附近设备上百个时全铺出来会卡死主线程。 */
    private static final int MAX_DEVICE_ROWS = 40;
    /** 合并重绘窗口：BLE 回调一口气涌几十条也只重建一次列表。 */
    private static final long RENDER_THROTTLE_MS = 250L;
    private boolean renderPending;
    /** 本轮扫描收到的原始回调条数：为 0 说明包没进来（权限/ROM 问题），非 0 说明是渲染侧问题。 */
    private final java.util.concurrent.atomic.AtomicInteger scanRawResults =
            new java.util.concurrent.atomic.AtomicInteger();
    /** 单次渲染内的「已配对 / 本机有密钥」标记缓存，避免逐行重复读本地存储。 */
    private final Map<String, Boolean> pairedFlags = new HashMap<>();
    private final Map<String, Boolean> keyFlags = new HashMap<>();

    private VehicleBleClient client;
    private TftWifiOtaClient tftWifiOtaClient;
    private BluetoothLeScanner scanner;

    private boolean scanning;
    private boolean activeScanUnfiltered;
    private boolean pairingInProgress;
    /** 用户/流程主动断开时置位，避免误触发自动重连 */
    private boolean suppressReconnect;
    /** 最近一次发起连接的设备，用于首连失败自动重试 */
    private ScanHit lastConnectHit;
    /** 首连未拿到身份的自动重试次数 */
    private int connectRetries;
    private boolean otaInProgress;
    private boolean wifiOtaInProgress;

    private String connectedAddress;
    private String connectedName;
    private String connectedSerial;
    private VehicleBleClient.Identity identity;

    private byte[] disFirmware;
    private String disFileName;
    private String disFirmwareSha;
    private byte[] tftFirmware;
    private String tftFileName;
    private String tftFirmwareSha;

    private byte[] rescueDisFirmware;
    private String rescueDisFileName;
    private String rescueDisFirmwareSha;
    private byte[] rescueTftFirmware;
    private String rescueTftFileName;
    private String rescueTftFirmwareSha;

    private byte[] pendingWifiFirmware;
    private String pendingWifiFileName;
    private String pendingWifiSha;

    private long otaProgressStartedAtMs;
    private long otaProgressLastAtMs;
    private int otaProgressLastPacket;
    private double otaSmoothedMsPerPacket;

    private TextView connectionChip;
    private TextView heroNameView;
    private TextView heroMetaView;
    private TextView linkValueView;
    private TextView authValueView;
    private TextView deviceHintView;
    private TextView flashHintView;
    private TextView rescueHintView;
    private LinearLayout downloadedHost;
    private LinearLayout rescueDownloadedHost;
    private ScrollView lightingScroll;
    private TextView tabLightingView;
    private LightingStudioPage lightingStudio;
    private String downloadedSignature;
    private View updateBadge;
    private View downloadedBox;
    private View rescueDownloadedBox;
    private LinearLayout deviceListContainer;
    private ScrollView deviceListScroll;
    private TextView disFileNameView;
    private TextView disFileMetaView;
    private TextView tftFileNameView;
    private TextView tftFileMetaView;
    private LabActionButton scanButton;
    private LabActionButton allDeviceButton;
    private LabActionButton pairButton;
    private LabActionButton disconnectButton;
    private LabActionButton disPickButton;
    private LabActionButton disWriteButton;
    private LabActionButton tftPickButton;
    private LabActionButton tftWriteButton;
    private TextView statusLineView;
    private TextView progressPercentView;
    private TextView progressDetailView;
    private UiProgressView progressBar;
    private LinearLayout progressBlock;

    private ScrollView linkScroll;
    private ScrollView rescueScroll;
    private TextView tabLinkView;
    private TextView tabRescueView;
    private TextView heroKeyHintView;
    private Switch heroKeySwitch;
    private EditText rescueSnInput;
    private EditText rescueKeyInput;
    private TextView rescueKeyStateView;
    private TextView rescueFileView;
    private TextView rescueFileMetaView;
    private TextView rescueDisTab;
    private TextView rescueTftTab;
    private LabActionButton rescuePickButton;
    private LabActionButton rescueStartButton;
    private LabActionButton rescueStopButton;
    private boolean rescueTft;
    private boolean rescueActive;
    private String rescueSn;
    private String rescueAddress;
    private boolean rescueFlashStarted;
    /** 当前这条 BLE 链路是哪一页建立的：救砖页与刷写页各管各的，互不通用。 */
    private boolean connectionIsRescue;
    private int currentPage = 0;
    private boolean pendingRescueStart;
    private boolean currentOtaIsTft;
    private boolean tftStopRequested;
    private boolean wifiStopRequested;
    private boolean userStopRequested;

    private final Runnable finishScanRunnable = this::finishScan;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        getWindow().setStatusBarColor(AppUi.BG);
        getWindow().setNavigationBarColor(AppUi.BG);
        VehicleModelCatalog.load(this);
        FirmwareRepository.prefetch(this);
        client = new VehicleBleClient(this, this);
        tftWifiOtaClient = new TftWifiOtaClient();
        setContentView(createContentView());
        updateConnectionUi(false);
        status("待命 · 先扫描并连接车辆");
        startLaunchUpdateCheck();
    }

    // ------------------------------------------------------- lighting studio

    private final LightingStudioPage.Host studioHost = new LightingStudioPage.Host() {
        @Override public void studioStatus(String message) {
            runOnUiThread(() -> status(message));
        }

        @Override public void studioLog(String line) {
            runOnUiThread(() -> log(line));
        }

        @Override public void studioReadThrottle(LightingStudioPage.ThrottleSink sink) {
            if (!client.isAuthenticated()) {
                runOnUiThread(() -> sink.onFailure("车辆尚未配对"));
                return;
            }
            client.readThrottleInputs().whenComplete((inputs, error) -> runOnUiThread(() -> {
                if (error != null) sink.onFailure(safeMessage(error));
                else sink.onSample(inputs);
            }));
        }

        @Override public void studioWriteDis(byte[] firmware, String fileName) {
            runOnUiThread(() -> {
                if (otaInProgress) {
                    status("写入进行中，请稍候。");
                    return;
                }
                if (!client.isAuthenticated()) {
                    status("请先在「连接与刷写」页连车上配对，再写入灯效固件");
                    return;
                }
                selectPage(0);
                status("已生成 " + fileName + " · 准备写入 DIS");
                startDisOta(firmware, fileName);
            });
        }

        @Override public void studioExportFirmware(byte[] firmware, String fileName) {
            runOnUiThread(() -> {
                try {
                    java.io.File file = FirmwareRepository.file(MainActivity.this, fileName);
                    java.io.File parent = file.getParentFile();
                    if (parent != null && !parent.exists()) parent.mkdirs();
                    try (java.io.FileOutputStream out = new java.io.FileOutputStream(file)) {
                        out.write(firmware);
                    }
                    renderDownloadedInto(downloadedHost, false);
                    renderDownloadedInto(rescueDownloadedHost, true);
                    status("已导出 " + fileName + "（" + (firmware.length / 1024) + " KB）到固件下载目录");
                } catch (Exception failure) {
                    status("导出失败：" + (failure.getMessage() == null ? failure.toString() : failure.getMessage()));
                }
            });
        }
    };

    // ------------------------------------------------------------- update gate

    private boolean launchGateShown;

    private void showLaunchGateOnce() {
        if (launchGateShown) return;
        launchGateShown = true;
        FirstRunGate.showIfNeeded(this);
    }

    /** 启动时先查 GitHub；查到新版本就先问更新，没查到或失败就直接进免责确认。 */
    private void startLaunchUpdateCheck() {
        final boolean[] settled = {false};
        handler.postDelayed(() -> {
            if (settled[0]) return;
            settled[0] = true;
            refreshUpdateBadge();
            showLaunchGateOnce();
        }, 4500L);

        UpdateChecker.check(this, (release, error) -> {
            if (isFinishing() || isDestroyed()) return;
            refreshUpdateBadge();
            if (settled[0]) return;
            settled[0] = true;
            if (release != null && !UpdateChecker.isIgnored(this, release.tag)) {
                UpdateUi.showAvailable(this, release, false, this::showLaunchGateOnce);
            } else {
                showLaunchGateOnce();
            }
        });
    }

    /** 「更多」按钮右上角的小红点：有新版本且没被略过时亮着，进过关于页就灭。 */
    private void refreshUpdateBadge() {
        if (updateBadge == null) return;
        updateBadge.setVisibility(UpdateChecker.hasBadge(this) ? View.VISIBLE : View.GONE);
    }

    // ---------------------------------------------------------------- layout

    private View createContentView() {
        LinearLayout root = AppUi.column(this);
        root.setBackground(AppUi.backdrop(this));
        root.setPadding(dp(20), dp(14), dp(20), dp(14));

        root.addView(createHeader());
        root.addView(createPageSwitcher());

        FrameLayout host = new FrameLayout(this);
        linkScroll = buildLinkPage();
        rescueScroll = buildRescuePage();
        lightingStudio = new LightingStudioPage(this, studioHost);
        lightingScroll = (ScrollView) lightingStudio.view();
        host.addView(linkScroll, new FrameLayout.LayoutParams(-1, -1));
        host.addView(rescueScroll, new FrameLayout.LayoutParams(-1, -1));
        host.addView(lightingScroll, new FrameLayout.LayoutParams(-1, -1));
        root.addView(host, new LinearLayout.LayoutParams(-1, 0, 1f));

        root.addView(createConsole());
        selectPage(0);
        return root;
    }

    private View createPageSwitcher() {
        LinearLayout bar = AppUi.row(this);
        bar.setPadding(0, 0, 0, dp(12));

        LinearLayout track = AppUi.row(this);
        track.setPadding(dp(4), dp(4), dp(4), dp(4));
        track.setBackground(AppUi.shape(this, AppUi.SURFACE, AppUi.BORDER, 14));

        tabLinkView = pageTab("连接与刷写");
        tabLinkView.setOnClickListener(view -> selectPage(0));
        tabRescueView = pageTab("救砖模式");
        tabRescueView.setOnClickListener(view -> selectPage(1));
        tabLightingView = pageTab("氛围灯工坊");
        tabLightingView.setOnClickListener(view -> selectPage(2));

        track.addView(tabLinkView, new LinearLayout.LayoutParams(0, dp(34), 1f));
        track.addView(tabRescueView, new LinearLayout.LayoutParams(0, dp(34), 1f));
        track.addView(tabLightingView, new LinearLayout.LayoutParams(0, dp(34), 1f));
        bar.addView(track, new LinearLayout.LayoutParams(-1, -2));
        return bar;
    }

    private TextView pageTab(String text) {
        TextView tab = AppUi.text(this, text, 12.5f, AppUi.MUTED);
        tab.setTypeface(AppUi.MEDIUM);
        tab.setGravity(Gravity.CENTER);
        tab.setClickable(true);
        tab.setFocusable(true);
        AppMotion.pressFeedback(tab);
        return tab;
    }

    private void selectPage(int index) {
        currentPage = index;
        boolean link = index == 0;
        boolean rescue = index == 1;
        boolean lighting = index == 2;
        if (linkScroll != null) linkScroll.setVisibility(link ? View.VISIBLE : View.GONE);
        if (rescueScroll != null) rescueScroll.setVisibility(rescue ? View.VISIBLE : View.GONE);
        if (lightingScroll != null) lightingScroll.setVisibility(lighting ? View.VISIBLE : View.GONE);
        styleTab(tabLinkView, link);
        styleTab(tabRescueView, rescue);
        styleTab(tabLightingView, lighting);
        if (rescue) {
            updateRescueFileCard();
            renderDownloadedInto(rescueDownloadedHost, true);
            renderRescueHint();
            maybeShowRescueTutorialOnce();
        }
        if (lightingStudio != null) {
            if (lighting) lightingStudio.onShown();
            else lightingStudio.onHidden();
        }
        updateConnectionUi(client.isAuthenticated());
    }

    /** 这条链路是不是属于当前这一页。 */
    private boolean connectionVisibleHere() {
        return connectedAddress != null && currentPage != 2 && connectionIsRescue == (currentPage == 1);
    }

    private void styleTab(TextView tab, boolean selected) {
        if (tab == null) return;
        tab.setTextColor(selected ? AppUi.ACCENT : AppUi.MUTED);
        tab.setBackground(AppUi.shape(this, selected ? AppUi.SURFACE_ALT : 0x00000000, 0, 10));
    }

    private ScrollView buildLinkPage() {
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        LinearLayout body = AppUi.column(this);
        body.setPadding(0, dp(2), 0, dp(20));
        body.addView(createHeroCard());
        body.addView(AppUi.space(this, 10));
        body.addView(createActionCluster());
        body.addView(AppUi.space(this, 20));
        body.addView(createDeviceSection());
        body.addView(AppUi.space(this, 20));
        body.addView(createFirmwareSection());
        scroll.addView(body);
        return scroll;
    }

    private ScrollView buildRescuePage() {
        ScrollView scroll = new ScrollView(this);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        LinearLayout body = AppUi.column(this);
        body.setPadding(0, dp(2), 0, dp(20));

        LinearLayout header = AppUi.row(this);
        header.setPadding(0, 0, 0, dp(10));
        header.addView(AppUi.label(this, "救砖模式"), new LinearLayout.LayoutParams(0, -2, 1f));

        TextView tutorial = AppUi.text(this, "使用教程", 11.5f, AppUi.ACCENT);
        tutorial.setTypeface(AppUi.MEDIUM);
        tutorial.setPaintFlags(tutorial.getPaintFlags() | android.graphics.Paint.UNDERLINE_TEXT_FLAG);
        tutorial.setPadding(dp(8), dp(2), dp(10), dp(2));
        tutorial.setClickable(true);
        tutorial.setOnClickListener(view -> showRescueTutorial());
        header.addView(tutorial);

        header.addView(AppUi.mono(this, "AUTO FLASH", 10, AppUi.DIM));
        body.addView(header);

        TextView note = AppUi.text(this,
                "输入仪表 SN 与固件，配对成功后自动写入。适用于黑屏、卡在开机画面或上一次刷写中断的机器。\n"
                        + "本机已存这台车密钥时，点「开始救砖」后直接给车开机即可，不用按配对键。",
                12.5f, AppUi.MUTED);
        note.setLineSpacing(dp(4), 1f);
        body.addView(note);
        body.addView(AppUi.space(this, 12));

        body.addView(createSerialCard());
        body.addView(AppUi.space(this, 10));
        body.addView(createRescueKeyCard());
        body.addView(AppUi.space(this, 10));
        body.addView(createRescueFlashCard());
        body.addView(createRescueHistoryHint());
        body.addView(AppUi.space(this, 10));
        body.addView(createRescueDownloadedCard());
        scroll.addView(body);
        return scroll;
    }

    /** 第一次进救砖页自动弹教程；之后靠右上角「使用教程」随时翻。 */
    private void maybeShowRescueTutorialOnce() {
        if (AdvancedOptions.rescueTutorialSeen(this)) return;
        if (otaInProgress || rescueActive) return; // 流程已经开始，别拿弹窗挡路
        AdvancedOptions.setRescueTutorialSeen(this, true);
        showRescueTutorial();
    }

    /** 救砖使用教程：按实机操作顺序写的一版说明。 */
    private void showRescueTutorial() {
        String message =
                "先看这一条：\n"
                + "这台车的密钥本机已经有了（首页「当前车辆」卡上开着密钥复用），"
                + "或者你在「手动密钥」卡里填过，那就只要填 SN、选固件、点「开始救砖」，"
                + "然后给车辆开机 —— 不用按配对键。\n"
                + "\n"
                + "【有密钥 · 免按键】\n"
                + "1  在「救砖模式」里填设备序列号（14 位，见仪表背面或车架铭牌）\n"
                + "2  点「选择文件」，选与你车型匹配的 TFT 固件（.bin）\n"
                + "3  直接点「开始救砖」\n"
                + "4  车辆开机 —— App 用本机密钥自动认证，认证过了马上开写\n"
                + "\n"
                + "【没密钥 · 按键配对】\n"
                + "手上有密钥的话，先跳过这一段：把它粘进「手动密钥」卡、点「存到本机密钥」，就能走上面的免按键。\n"
                + "1  填设备序列号\n"
                + "2  选对应车型的 TFT 固件\n"
                + "3  让仪表停在密码界面，别退出这一屏\n"
                + "4  就在这个密码界面，把手机蓝牙打开\n"
                + "5  回到 App，点「开始救砖」\n"
                + "6  车辆开机的同时，快速连按仪表上的绿色配对键（窗口只有 60 秒）\n"
                + "\n"
                + "要点：\n"
                + "· 免按键失败会自动退回按键配对，只是多等一次超时，流程不会卡住\n"
                + "· 全程保持车辆通电、手机贴近仪表，写入时不要切后台或锁屏\n"
                + "· 写入完成后仪表会自动重启；TFT 可中途停止，DIS 只能等它跑完\n"
                + "· 配件与固件必须对得上，写错会让仪表起不来";
        new AppDialog.Builder(this)
                .setTitle("救砖使用教程")
                .setMessage(message)
                .setPositiveButton("知道了", null)
                .show();
    }

    private View createRescueHistoryHint() {
        rescueHintView = AppUi.text(this, "", 11, AppUi.INFO);
        rescueHintView.setPadding(dp(2), dp(8), dp(2), dp(2));
        rescueHintView.setMaxLines(3);
        rescueHintView.setLineSpacing(dp(3), 1f);
        rescueHintView.setClickable(true);
        rescueHintView.setOnClickListener(view -> showRescueHistory());
        renderRescueHint();
        return rescueHintView;
    }

    private View createRescueDownloadedCard() {
        LinearLayout card = AppUi.card(this);

        LinearLayout head = AppUi.row(this);
        head.setPadding(0, 0, 0, dp(6));
        head.addView(AppUi.label(this, "已下载固件"), new LinearLayout.LayoutParams(0, -2, 1f));

        TextView wipeAll = AppUi.chip(this, "全部删除", AppUi.ERROR, 0x1FFF8A8A);
        wipeAll.setClickable(true);
        wipeAll.setOnClickListener(view -> confirmDeleteAllFirmware());
        LinearLayout.LayoutParams wipeParams = new LinearLayout.LayoutParams(-2, -2);
        wipeParams.setMargins(0, 0, dp(8), 0);
        head.addView(wipeAll, wipeParams);
        head.addView(AppUi.mono(this, "data/firmware", 10, AppUi.DIM));
        card.addView(head);

        TextView note = AppUi.mono(this, "点一行按当前刷入类型直接载入", 9.5f, AppUi.DIM);
        note.setPadding(0, 0, 0, dp(8));
        card.addView(note);

        rescueDownloadedHost = AppUi.column(this);
        rescueDownloadedBox = fixedListBox(rescueDownloadedHost, DOWNLOADED_ROWS);
        card.addView(rescueDownloadedBox,
                new LinearLayout.LayoutParams(-1, dp(LIST_ROW_DP * DOWNLOADED_ROWS)));
        renderDownloadedInto(rescueDownloadedHost, true);
        return card;
    }

    private View createSerialCard() {
        LinearLayout card = AppUi.card(this);
        card.addView(AppUi.label(this, "设备序列号"));

        rescueSnInput = new EditText(this);
        rescueSnInput.setHint("2TDAxxxxxxxxxx");
        String lastSerial = prefs().getString(PREF_RESCUE_SN, null);
        if (lastSerial != null && !lastSerial.isEmpty()) {
            rescueSnInput.setText(lastSerial);
            rescueSnInput.setSelection(lastSerial.length());
        }
        rescueSnInput.setSingleLine(true);
        rescueSnInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS
                | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        rescueSnInput.setTypeface(AppUi.MONO);
        AppUi.input(rescueSnInput);
        rescueSnInput.setFilters(new InputFilter[]{
                new InputFilter.AllCaps(),
                new InputFilter.LengthFilter(16),
                (source, start, end, dest, dstart, dend) -> {
                    for (int index = start; index < end; index++) {
                        if (!Character.isLetterOrDigit(source.charAt(index))) return "";
                    }
                    return null;
                }
        });
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(-1, dp(54));
        inputParams.topMargin = dp(10);
        card.addView(rescueSnInput, inputParams);

        TextView hint = AppUi.mono(this, "14 位 · 仪表背面标签 / 包装盒", 10, AppUi.DIM);
        hint.setPadding(0, dp(8), 0, 0);
        card.addView(hint);
        return card;
    }

    /** 救砖页的手填密钥：给「本机没记录、又不想按车键」这种情况留的口子。 */
    private View createRescueKeyCard() {
        LinearLayout card = AppUi.card(this);

        LinearLayout head = AppUi.row(this);
        head.addView(AppUi.label(this, "手动密钥（可选）"), new LinearLayout.LayoutParams(0, -2, 1f));
        head.addView(AppUi.mono(this, "16B · HEX / BASE64", 10, AppUi.DIM));
        card.addView(head);

        TextView desc = AppUi.text(this,
                "没有就不填，流程会先试本机记录，再退回按键配对。"
                        + "有官方 App 备份的 {SN}_decrypt 可以直接粘 base64，也可以填 32 位 Hex。",
                11.5f, AppUi.MUTED);
        desc.setLineSpacing(dp(3), 1f);
        desc.setPadding(0, dp(6), 0, 0);
        card.addView(desc);

        rescueKeyInput = new EditText(this);
        rescueKeyInput.setHint("留空 · 或 32 位 Hex / base64");
        rescueKeyInput.setSingleLine(true);
        rescueKeyInput.setInputType(InputType.TYPE_CLASS_TEXT
                | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        rescueKeyInput.setTypeface(AppUi.MONO);
        AppUi.input(rescueKeyInput);
        LinearLayout.LayoutParams inputParams = new LinearLayout.LayoutParams(-1, dp(54));
        inputParams.topMargin = dp(10);
        card.addView(rescueKeyInput, inputParams);

        LinearLayout buttons = AppUi.row(this);
        TextView save = AppUi.button(this, "存到本机密钥", false);
        save.setOnClickListener(view -> saveManualRescueKey());
        buttons.addView(save, new LinearLayout.LayoutParams(0, dp(42), 1f));

        TextView clear = AppUi.button(this, "清除", false);
        clear.setOnClickListener(view -> clearManualRescueKey());
        LinearLayout.LayoutParams clearParams = new LinearLayout.LayoutParams(dp(94), dp(42));
        clearParams.leftMargin = dp(8);
        buttons.addView(clear, clearParams);
        LinearLayout.LayoutParams buttonsParams = new LinearLayout.LayoutParams(-1, -2);
        buttonsParams.topMargin = dp(10);
        card.addView(buttons, buttonsParams);

        rescueKeyStateView = AppUi.mono(this, "", 10, AppUi.DIM);
        rescueKeyStateView.setPadding(0, dp(10), 0, 0);
        rescueKeyStateView.setLineSpacing(dp(3), 1f);
        rescueKeyStateView.setMaxLines(2);
        card.addView(rescueKeyStateView);

        if (rescueSnInput != null) {
            rescueSnInput.addTextChangedListener(new android.text.TextWatcher() {
                @Override
                public void beforeTextChanged(CharSequence s, int a, int b, int c) {
                }

                @Override
                public void onTextChanged(CharSequence s, int a, int b, int c) {
                }

                @Override
                public void afterTextChanged(android.text.Editable s) {
                    refreshRescueKeyState();
                }
            });
        }
        refreshRescueKeyState();
        return card;
    }

    private void toast(CharSequence message) {
        Toast.makeText(this, message, Toast.LENGTH_SHORT).show();
    }

    private void refreshRescueKeyState() {
        if (rescueKeyStateView == null) return;
        String sn = rescueSerial();
        if (!sn.matches("[A-Z0-9]{12,16}")) {
            rescueKeyStateView.setTextColor(AppUi.DIM);
            rescueKeyStateView.setText("先填上面的序列号，这里会显示本机有没有这台车的密钥");
            return;
        }
        byte[] key = PairKeyStore.load(this, sn, null);
        if (key == null) {
            rescueKeyStateView.setTextColor(AppUi.DIM);
            rescueKeyStateView.setText("sn " + sn + " · 本机无密钥，留空就走按键配对");
        } else {
            rescueKeyStateView.setTextColor(AppUi.ACCENT);
            rescueKeyStateView.setText("sn " + sn + " · 本机密钥 " + PairKeyStore.fingerprint(key)
                    + " · 可直接开始救砖，车辆开机即可");
        }
    }

    private String rescueSerial() {
        if (rescueSnInput == null) return "";
        return rescueSnInput.getText().toString().trim().toUpperCase(Locale.US);
    }

    /** 接受 32 位 Hex，或官方备份里的 base64（16 字节，32 字节取前 16）。 */
    private byte[] parseManualKey(String raw) {
        return PairKeyText.parse(raw);
    }

    /** 填了框却没点「存到本机密钥」就开始救砖：这里静默收下，省掉一次白跑的按键配对。 */
    private void adoptManualKey(String sn) {
        if (rescueKeyInput == null) return;
        byte[] key = parseManualKey(rescueKeyInput.getText().toString());
        if (key == null || !PairKeyStore.isUsable(key)) return;
        byte[] existing = PairKeyStore.load(this, sn, null);
        if (existing != null && Arrays.equals(existing, key)) return;
        // 不动「密钥复用」总开关：救砖用本机密钥不看这个开关，
        // 手填密钥只服务于这台车的救砖，不该顺带改掉用户在高级设置里的选择
        PairKeyStore.save(this, sn, null, key);
        RunLog.add(this, "[RESCUE] 采用手填密钥 sn=" + sn + " fp=" + PairKeyStore.fingerprint(key));
        refreshRescueKeyState();
    }

    private void saveManualRescueKey() {
        String sn = rescueSerial();
        if (!sn.matches("[A-Z0-9]{12,16}")) {
            toast("请先填设备序列号（14 位）");
            return;
        }
        if (rescueKeyInput == null) return;
        byte[] key = parseManualKey(rescueKeyInput.getText().toString());
        if (key == null) {
            toast("密钥格式不对：要 32 位 Hex，或 base64 的 16 字节");
            return;
        }
        if (!PairKeyStore.isUsable(key)) {
            toast("这把密钥是全零 / 全 FF，不是有效密码");
            return;
        }
        // 不改「密钥复用」总开关：救砖认本机密钥不看它，刷写页的复用与否仍按你的设置来
        PairKeyStore.save(this, sn, null, key);
        RunLog.add(this, "[RESCUE] 手动密钥已保存 sn=" + sn + " fp=" + PairKeyStore.fingerprint(key));
        toast("已保存 · " + sn + " 下次连上直接免按键");
        refreshRescueKeyState();
    }

    private void clearManualRescueKey() {
        String sn = rescueSerial();
        if (rescueKeyInput != null) rescueKeyInput.setText("");
        if (sn.matches("[A-Z0-9]{12,16}")) {
            PairKeyStore.remove(this, sn, null);
            RunLog.add(this, "[RESCUE] 已清除手动密钥 sn=" + sn);
            toast("已清除 " + sn + " 的本机密钥");
        }
        refreshRescueKeyState();
    }

    private View createRescueFlashCard() {
        LinearLayout card = AppUi.card(this);

        LinearLayout head = AppUi.row(this);
        head.addView(AppUi.label(this, "刷入类型"), new LinearLayout.LayoutParams(0, -2, 1f));
        head.addView(AppUi.mono(this, "DIS / TFT", 10, AppUi.DIM));
        card.addView(head);

        LinearLayout types = AppUi.row(this);
        LinearLayout.LayoutParams typeParams = new LinearLayout.LayoutParams(0, dp(44));
        rescueDisTab = typeChip("DIS · 控制器");
        rescueDisTab.setOnClickListener(view -> selectRescueType(false));
        types.addView(rescueDisTab, new LinearLayout.LayoutParams(0, dp(44), 1f));

        LinearLayout.LayoutParams tftParams = new LinearLayout.LayoutParams(0, dp(44), 1f);
        tftParams.setMargins(dp(8), 0, 0, 0);
        rescueTftTab = typeChip("TFT · 仪表屏");
        rescueTftTab.setOnClickListener(view -> selectRescueType(true));
        types.addView(rescueTftTab, tftParams);
        LinearLayout.LayoutParams typesParams = new LinearLayout.LayoutParams(-1, -2);
        typesParams.topMargin = dp(10);
        card.addView(types, typesParams);

        card.addView(AppUi.space(this, 14));
        card.addView(AppUi.divider(this));
        card.addView(AppUi.space(this, 12));

        rescueFileView = AppUi.text(this, "未选择文件", 15, AppUi.TEXT);
        rescueFileView.setTypeface(AppUi.MEDIUM);
        rescueFileView.setPadding(0, dp(10), 0, 0);
        rescueFileView.setMaxLines(1);
        rescueFileView.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        card.addView(rescueFileView);

        rescueFileMetaView = AppUi.mono(this, "—", 10, AppUi.DIM);
        rescueFileMetaView.setPadding(0, dp(5), 0, 0);
        rescueFileMetaView.setMaxLines(2);
        card.addView(rescueFileMetaView);

        card.addView(AppUi.space(this, 14));

        rescuePickButton = new LabActionButton(this, LabActionButton.MODE_TILE, R.drawable.ic_glyph_file, false);
        rescuePickButton.setText("选择文件\n只进救砖槽位，不动首页的自定义固件");
        rescuePickButton.setOnClickListener(view -> pickFirmware(rescueTft, true));
        noChevron(rescuePickButton);
        card.addView(rescuePickButton, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout hint = AppUi.row(this);
        hint.setPadding(dp(12), dp(11), dp(12), dp(11));
        hint.setBackground(AppUi.shape(this, 0x14C9F451, 0x33C9F451, 12));
        UiIconView info = new UiIconView(this, "info", AppUi.ACCENT);
        hint.addView(info, new LinearLayout.LayoutParams(dp(18), dp(18)));
        TextView hintText = AppUi.text(this, "配对成功后自动刷入自定义固件", 12, AppUi.TEXT);
        hintText.setPadding(dp(9), 0, 0, 0);
        hint.addView(hintText, new LinearLayout.LayoutParams(0, -2, 1f));
        LinearLayout.LayoutParams hintParams = new LinearLayout.LayoutParams(-1, -2);
        hintParams.topMargin = dp(12);
        card.addView(hint, hintParams);

        rescueStartButton = new LabActionButton(this, LabActionButton.MODE_TILE, R.drawable.ic_glyph_mark, true);
        rescueStartButton.setText("开始救砖\n自动连接 → 配对 → 写入");
        rescueStartButton.setOnClickListener(view -> startRescue());
        noChevron(rescueStartButton);
        LinearLayout.LayoutParams startParams = new LinearLayout.LayoutParams(-1, -2);
        startParams.topMargin = dp(12);
        card.addView(rescueStartButton, startParams);

        rescueStopButton = new LabActionButton(this, LabActionButton.MODE_TILE, R.drawable.ic_glyph_unlink, false);
        rescueStopButton.setText("停止\n仅 TFT 写入可中止，DIS 需等结束");
        rescueStopButton.setOnClickListener(view -> stopTftTransfer());
        noChevron(rescueStopButton);
        LinearLayout.LayoutParams stopParams = new LinearLayout.LayoutParams(-1, -2);
        stopParams.topMargin = dp(8);
        card.addView(rescueStopButton, stopParams);

        selectRescueType(false);
        return card;
    }

    private TextView typeChip(String text) {
        TextView chip = AppUi.text(this, text, 12.5f, AppUi.MUTED);
        chip.setTypeface(AppUi.MEDIUM);
        chip.setGravity(Gravity.CENTER);
        chip.setClickable(true);
        chip.setFocusable(true);
        AppMotion.pressFeedback(chip);
        return chip;
    }

    private void selectRescueType(boolean tft) {
        rescueTft = tft;
        styleTypeChip(rescueDisTab, !tft);
        styleTypeChip(rescueTftTab, tft);
        updateRescueFileCard();
    }

    private void styleTypeChip(TextView chip, boolean selected) {
        if (chip == null) return;
        chip.setTextColor(selected ? AppUi.ACCENT : AppUi.MUTED);
        chip.setBackground(AppUi.shape(this,
                selected ? 0x1FC9F451 : AppUi.SURFACE_ALT,
                selected ? 0xFF3A4527 : AppUi.BORDER, 12));
    }

    private void updateRescueFileCard() {
        if (rescueFileView == null) return;
        boolean tft = rescueTft;
        String name = tft ? rescueTftFileName : rescueDisFileName;
        byte[] firmware = tft ? rescueTftFirmware : rescueDisFirmware;
        String sha = tft ? rescueTftFirmwareSha : rescueDisFirmwareSha;
        rescueFileView.setText(name == null ? "未选择文件" : name);
        if (firmware == null) {
            rescueFileMetaView.setText((tft ? "TFT 0x23" : "DIS 0x01")
                    + " · 救砖独立槽位，尚未选择固件");
        } else {
            rescueFileMetaView.setText((tft ? "TFT 0x23 · " : "DIS 0x01 · ")
                    + sizeLabel(firmware.length) + "\nSHA " + shortSha(sha));
        }
    }

    private View createHeader() {
        LinearLayout header = AppUi.row(this);
        header.setPadding(0, 0, 0, dp(14));

        ImageView mark = new ImageView(this);
        mark.setImageResource(R.drawable.ic_glyph_mark);
        mark.setColorFilter(AppUi.ACCENT);
        header.addView(mark, new LinearLayout.LayoutParams(dp(28), dp(28)));

        LinearLayout titles = AppUi.column(this);
        titles.setPadding(dp(10), 0, 0, 0);
        TextView wordmark = AppUi.text(this, "九号仪控", 16, AppUi.TEXT);
        wordmark.setTypeface(AppUi.MEDIUM);
        wordmark.setLetterSpacing(.04f);
        titles.addView(wordmark);
        TextView subtitle = AppUi.label(this, "BLE · IAP CONSOLE");
        subtitle.setPadding(0, dp(3), 0, 0);
        titles.addView(subtitle);
        header.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));

        UiIconView info = new UiIconView(this, "info", AppUi.MUTED);
        LinearLayout.LayoutParams infoParams = new LinearLayout.LayoutParams(dp(26), dp(26));
        infoParams.setMargins(0, 0, dp(12), 0);
        info.setOnClickListener(view -> showManual());
        header.addView(info, infoParams);

        UiIconView more = new UiIconView(this, "more", AppUi.MUTED);
        more.setOnClickListener(view -> startActivity(new Intent(this, MoreActivity.class)));

        FrameLayout moreBox = new FrameLayout(this);
        moreBox.addView(more, new FrameLayout.LayoutParams(-1, -1));
        updateBadge = new View(this);
        updateBadge.setBackground(AppUi.dot(this, AppUi.ERROR));
        updateBadge.setVisibility(View.GONE);
        FrameLayout.LayoutParams badgeParams =
                new FrameLayout.LayoutParams(dp(8), dp(8), Gravity.TOP | Gravity.END);
        badgeParams.topMargin = dp(1);
        badgeParams.rightMargin = dp(1);
        moreBox.addView(updateBadge, badgeParams);
        LinearLayout.LayoutParams moreParams = new LinearLayout.LayoutParams(dp(26), dp(26));
        moreParams.setMargins(0, 0, dp(12), 0);
        header.addView(moreBox, moreParams);

        connectionChip = AppUi.chip(this, "未连接", AppUi.MUTED, 0xFF161A20);
        header.addView(connectionChip);
        return header;
    }

    private View createHeroCard() {
        LinearLayout card = AppUi.card(this);

        LinearLayout top = AppUi.row(this);
        top.addView(AppUi.label(this, "当前车辆"), new LinearLayout.LayoutParams(0, -2, 1f));
        TextView protocol = AppUi.mono(this, "ENC2 · IAP", 9.5f, AppUi.DIM);
        top.addView(protocol);
        card.addView(top);

        heroNameView = AppUi.text(this, "未连接车辆", 23, AppUi.TEXT);
        heroNameView.setTypeface(AppUi.MEDIUM);
        heroNameView.setPadding(0, dp(10), 0, 0);
        card.addView(heroNameView);

        heroMetaView = AppUi.mono(this, "扫描后选择车辆建立 GATT 链路", 11, AppUi.DIM);
        heroMetaView.setPadding(0, dp(6), 0, 0);
        card.addView(heroMetaView);

        card.addView(AppUi.space(this, 14));
        card.addView(AppUi.divider(this));
        card.addView(AppUi.space(this, 12));

        LinearLayout metrics = AppUi.row(this);
        addMetricCell(metrics, "链路 LINK", value -> linkValueView = value, 0);
        addMetricCell(metrics, "认证 AUTH", value -> authValueView = value, 12);
        card.addView(metrics);

        // 密钥复用放在车辆卡片里：是不是落在这台车上、本机有没有它的密钥，一眼能看到
        card.addView(AppUi.space(this, 12));
        card.addView(AppUi.divider(this));
        card.addView(AppUi.space(this, 10));
        card.addView(createKeyReuseRow());
        return card;
    }

    /** 首页的密钥复用开关：开关状态与高级设置里那张卡共用同一份偏好。 */
    private View createKeyReuseRow() {
        LinearLayout row = AppUi.row(this);
        row.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout texts = AppUi.column(this);
        TextView title = AppUi.text(this, "密钥复用 · 免按键认证", 13, AppUi.TEXT);
        title.setTypeface(AppUi.MEDIUM);
        texts.addView(title);
        heroKeyHintView = AppUi.mono(this, "", 10, AppUi.DIM);
        heroKeyHintView.setPadding(0, dp(4), 0, 0);
        texts.addView(heroKeyHintView);
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));

        heroKeySwitch = new Switch(this);
        heroKeySwitch.setChecked(AdvancedOptions.pairKeyReuse(this));
        paintKeySwitch(heroKeySwitch, heroKeySwitch.isChecked());
        heroKeySwitch.setOnCheckedChangeListener((button, checked) -> onHeroKeyToggled(checked));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-2, -2);
        params.leftMargin = dp(10);
        row.addView(heroKeySwitch, params);

        refreshHeroKeyHint();
        return row;
    }

    private void onHeroKeyToggled(boolean checked) {
        AdvancedOptions.setPairKeyReuse(this, checked);
        paintKeySwitch(heroKeySwitch, checked);
        RunLog.add(this, checked
                ? "[ADV] 密钥复用：已开启（下次连接免按键）"
                : "[ADV] 密钥复用：已关闭（每次按键配对）");
        refreshHeroKeyHint();
        renderHits();
    }

    /** 从高级设置回来时把首页开关和那份偏好对齐，免得两处显示不一样。 */
    private void syncHeroKeySwitchFromPrefs() {
        if (heroKeySwitch == null) {
            refreshHeroKeyHint();
            return;
        }
        boolean reuse = AdvancedOptions.pairKeyReuse(this);
        if (heroKeySwitch.isChecked() != reuse) {
            heroKeySwitch.setOnCheckedChangeListener(null);
            heroKeySwitch.setChecked(reuse);
            heroKeySwitch.setOnCheckedChangeListener((button, checked) -> onHeroKeyToggled(checked));
            paintKeySwitch(heroKeySwitch, reuse);
            renderHits();
        }
        refreshHeroKeyHint();
    }

    private static void paintKeySwitch(Switch view, boolean checked) {
        if (view == null) return;
        view.setThumbTintList(android.content.res.ColorStateList.valueOf(
                checked ? AppUi.ACCENT : AppUi.DIM));
        view.setTrackTintList(android.content.res.ColorStateList.valueOf(
                checked ? 0x3DC9F451 : AppUi.BORDER));
    }

    /** 卡片里那行小字：这台车有没有本机密钥、指纹是多少。 */
    private void refreshHeroKeyHint() {
        if (heroKeyHintView == null) return;
        boolean reuse = AdvancedOptions.pairKeyReuse(this);
        String serial = serialLabel();
        StringBuilder builder = new StringBuilder();
        if (!reuse) {
            builder.append("已关闭 · 每次都要按键配对");
        } else if (serial == null || serial.isEmpty()) {
            int stored = PairKeyStore.count(this);
            builder.append("开启 · 本机已存 ").append(stored).append(" 台车的密钥");
        } else {
            byte[] key = PairKeyStore.load(this, serial, connectedAddress);
            builder.append("开启 · ").append(key == null
                    ? "本机无此车密钥，连接后按键配对一次即可记录"
                    : "本机密钥 " + PairKeyStore.fingerprint(key) + " · 可直接免按键");
        }
        heroKeyHintView.setText(builder.toString());
        heroKeyHintView.setTextColor(reuse ? AppUi.DIM : AppUi.WARN);
    }

    private interface ValueSink { void accept(TextView view); }

    private void addMetricCell(LinearLayout row, String labelText, ValueSink sink, int leadingGap) {
        if (leadingGap > 0) {
            row.addView(AppUi.verticalDivider(this), new LinearLayout.LayoutParams(dp(1), dp(30)));
        }
        LinearLayout wrap = AppUi.column(this);
        wrap.setPadding(dp(leadingGap), 0, 0, 0);
        wrap.addView(metricCell(labelText, sink), new LinearLayout.LayoutParams(-1, -2));
        row.addView(wrap, new LinearLayout.LayoutParams(0, -2, 1f));
    }

    private LinearLayout metricCell(String labelText, ValueSink sink) {
        LinearLayout column = AppUi.column(this);
        column.addView(AppUi.label(this, labelText));
        TextView value = AppUi.mono(this, "—", 15, AppUi.TEXT);
        value.setPadding(0, dp(6), 0, 0);
        column.addView(value);
        sink.accept(value);
        return column;
    }

    private View createActionCluster() {
        LinearLayout cluster = AppUi.column(this);

        scanButton = new LabActionButton(this, LabActionButton.MODE_TILE, R.drawable.ic_glyph_scan, true);
        scanButton.setText("扫描附近车辆\n8 秒窗口 · 自动过滤九号仪表");
        scanButton.setOnClickListener(view -> startScan(false));
        noChevron(scanButton);
        cluster.addView(scanButton, new LinearLayout.LayoutParams(-1, -2));

        cluster.addView(AppUi.space(this, 8));

        LinearLayout row = AppUi.row(this);
        allDeviceButton = new LabActionButton(this, LabActionButton.MODE_TILE, R.drawable.ic_glyph_bt, false);
        allDeviceButton.setText("全部设备\n不做过滤");
        allDeviceButton.setOnClickListener(view -> startScan(true));
        noChevron(allDeviceButton);
        LinearLayout.LayoutParams allParams = new LinearLayout.LayoutParams(0, -2, 1f);
        allParams.setMargins(0, 0, dp(8), 0);
        row.addView(allDeviceButton, allParams);

        pairButton = new LabActionButton(this, LabActionButton.MODE_TILE, R.drawable.ic_glyph_pair, false);
        pairButton.setText("重新配对\n连接后自动进行，失败可重试");
        pairButton.setOnClickListener(view -> authenticate());
        noChevron(pairButton);
        row.addView(pairButton, new LinearLayout.LayoutParams(0, -2, 1f));
        cluster.addView(row);

        cluster.addView(AppUi.space(this, 8));

        disconnectButton = new LabActionButton(this, LabActionButton.MODE_LIST, R.drawable.ic_glyph_unlink, false);
        disconnectButton.setText("断开连接");
        disconnectButton.setOnClickListener(view -> {
            if (otaInProgress) {
                status("写入进行中，暂不能断开。");
                return;
            }
            dropLink();
            status("正在断开…");
        });
        noChevron(disconnectButton);
        cluster.addView(disconnectButton, new LinearLayout.LayoutParams(-1, -2));
        return cluster;
    }

    private View createDeviceSection() {
        LinearLayout section = AppUi.column(this);

        LinearLayout header = AppUi.row(this);
        header.setPadding(0, 0, 0, dp(10));
        header.addView(AppUi.label(this, "附近设备"), new LinearLayout.LayoutParams(0, -2, 1f));
        deviceHintView = AppUi.mono(this, "等待扫描", 10, AppUi.DIM);
        header.addView(deviceHintView);
        section.addView(header);

        LinearLayout card = AppUi.card(this);
        card.setPadding(dp(6), dp(6), dp(6), dp(6));
        deviceListContainer = AppUi.column(this);
        deviceListScroll = new LabScrollView(this);
        deviceListScroll.addView(deviceListContainer, new LinearLayout.LayoutParams(-1, -2));
        card.addView(deviceListScroll, new LinearLayout.LayoutParams(-1, dp(286)));
        section.addView(card);
        renderHits();
        return section;
    }

    private View createFirmwareSection() {
        LinearLayout section = AppUi.column(this);

        LinearLayout header = AppUi.row(this);
        header.setPadding(0, 0, 0, dp(4));
        header.addView(AppUi.label(this, "自定义固件"), new LinearLayout.LayoutParams(0, -2, 1f));
        header.addView(AppUi.mono(this, "LOCAL .BIN", 10, AppUi.DIM));
        section.addView(header);

        TextView note = AppUi.mono(this, "自备固件或 data/firmware 下载 · 写入前复核 SHA-256", 10, AppUi.DIM);
        note.setPadding(0, 0, 0, dp(6));
        section.addView(note);

        flashHintView = AppUi.text(this, "", 11, AppUi.INFO);
        flashHintView.setPadding(dp(2), 0, dp(2), dp(10));
        flashHintView.setMaxLines(3);
        flashHintView.setLineSpacing(dp(3), 1f);
        flashHintView.setClickable(true);
        flashHintView.setOnClickListener(view -> showFlashHistory());
        section.addView(flashHintView);
        renderFlashHint();

        LinearLayout card = AppUi.card(this);
        card.addView(createFirmwareCard(false));
        card.addView(AppUi.divider(this));
        card.addView(createFirmwareCard(true));
        card.addView(AppUi.divider(this));
        card.addView(createDownloadedBlock());
        section.addView(card);
        return section;
    }

    private View createDownloadedBlock() {
        LinearLayout block = AppUi.column(this);

        LinearLayout head = AppUi.row(this);
        head.setPadding(0, dp(14), 0, dp(8));
        head.addView(AppUi.label(this, "已下载固件"), new LinearLayout.LayoutParams(0, -2, 1f));

        TextView wipeAll = AppUi.chip(this, "全部删除", AppUi.ERROR, 0x1FFF8A8A);
        wipeAll.setClickable(true);
        wipeAll.setOnClickListener(view -> confirmDeleteAllFirmware());
        LinearLayout.LayoutParams wipeParams = new LinearLayout.LayoutParams(-2, -2);
        wipeParams.setMargins(0, 0, dp(8), 0);
        head.addView(wipeAll, wipeParams);
        head.addView(AppUi.mono(this, "data/firmware", 10, AppUi.DIM));
        block.addView(head);

        downloadedHost = AppUi.column(this);
        downloadedBox = fixedListBox(downloadedHost, DOWNLOADED_ROWS);
        block.addView(downloadedBox,
                new LinearLayout.LayoutParams(-1, dp(LIST_ROW_DP * DOWNLOADED_ROWS)));
        renderDownloaded();
        return block;
    }

    private void renderDownloaded() {
        downloadedSignature = null;
        renderDownloadedInto(downloadedHost, false);
    }

    private void renderDownloadedInto(LinearLayout host, final boolean rescue) {
        if (host == null) return;
        host.removeAllViews();
        java.util.List<java.io.File> files = FirmwareRepository.downloaded(this);
        if (files.isEmpty()) {
            TextView empty = AppUi.mono(this, "无可用固件 · 去 更多 → 固件下载 获取", 11, AppUi.DIM);
            empty.setPadding(dp(2), dp(2), dp(2), dp(10));
            host.addView(empty);
            resizeListBox(host, 0);
            return;
        }
        resizeListBox(host, files.size());
        int count = files.size();
        for (int index = 0; index < count; index++) {
            final java.io.File file = files.get(index);
            LinearLayout row = AppUi.row(this);
            row.setPadding(dp(10), dp(8), dp(8), dp(8));
            row.setMinimumHeight(dp(46));
            row.setBackground(AppUi.shape(this, 0x0AFFFFFF, 0, 12));
            row.setClickable(true);
            row.setFocusable(true);
            AppMotion.pressFeedback(row);

            LinearLayout column = AppUi.column(this);
            TextView name = AppUi.text(this, file.getName(), 12, AppUi.TEXT);
            name.setTypeface(AppUi.MEDIUM);
            name.setMaxLines(1);
            name.setEllipsize(TextUtils.TruncateAt.MIDDLE);
            column.addView(name);
            TextView meta = AppUi.mono(this, sizeLabel((int) file.length()), 9.5f, AppUi.DIM);
            meta.setPadding(0, dp(3), 0, 0);
            meta.setMaxLines(1);
            column.addView(meta);
            row.addView(column, new LinearLayout.LayoutParams(0, -2, 1f));

            TextView load = AppUi.chip(this, rescue ? "选入" : "载入", AppUi.ACCENT, 0x1FC9F451);
            row.addView(load);

            TextView remove = AppUi.mono(this, "删除", 10, AppUi.ERROR);
            remove.setPadding(dp(9), dp(7), dp(4), dp(7));
            remove.setClickable(true);
            remove.setContentDescription("删除 " + file.getName());
            remove.setOnClickListener(view -> confirmDeleteFirmware(file));
            LinearLayout.LayoutParams removeParams = new LinearLayout.LayoutParams(-2, -2);
            removeParams.setMargins(dp(6), 0, 0, 0);
            removeParams.gravity = Gravity.CENTER_VERTICAL;
            row.addView(remove, removeParams);

            row.setOnClickListener(view -> {
                if (rescue) {
                    loadLocalFirmware(rescueTft, true, file);
                } else {
                    askLoadDownloaded(file);
                }
            });
            host.addView(row, new LinearLayout.LayoutParams(-1, -2));
            if (index < count - 1) {
                host.addView(AppUi.space(this, 6));
            }
        }
    }

    /** 固定“可见 rows 行”高度的竖向列表框，超出靠框内滚动。 */
    private View fixedListBox(LinearLayout host, int rows) {
        LabScrollView box = new LabScrollView(this);
        box.addView(host, new LinearLayout.LayoutParams(-1, -2));
        return box;
    }

    /** 条目少时框跟着矮，最多占 5 行；多了就框内滚动。 */
    private void resizeListBox(LinearLayout host, int count) {
        View box = host == downloadedHost ? downloadedBox
                : (host == rescueDownloadedHost ? rescueDownloadedBox : null);
        if (box == null) return;
        android.view.ViewGroup.LayoutParams params = box.getLayoutParams();
        if (params == null) return;
        int height = count <= 0
                ? android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                : dp(LIST_ROW_DP * Math.min(count, DOWNLOADED_ROWS));
        if (params.height != height) {
            params.height = height;
            box.setLayoutParams(params);
        }
    }

    private void confirmDeleteAllFirmware() {
        java.util.List<java.io.File> files = FirmwareRepository.downloaded(this);
        if (files.isEmpty()) {
            status("没有已下载的固件");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle("删除全部固件")
                .setMessage("将删除 data/firmware 里的 " + files.size() + " 个固件副本。"
                        + "已经载入到写入槽的数据不受影响。")
                .setPositiveButton("全部删除", (dialog, which) -> {
                    int removed = 0;
                    for (java.io.File file : files) {
                        if (file.delete()) removed++;
                    }
                    status("已删除 " + removed + " 个固件");
                    renderDownloaded();
                    renderDownloadedInto(rescueDownloadedHost, true);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void confirmDeleteFirmware(final java.io.File file) {
        new AlertDialog.Builder(this)
                .setTitle("删除固件")
                .setMessage(file.getName() + "\n\n只删除 data/firmware 里的这份副本，"
                        + "已经载入到写入槽的数据不受影响。")
                .setPositiveButton("删除", (dialog, which) -> {
                    final String name = file.getName();
                    if (file.delete()) {
                        status("已删除 " + name);
                        renderDownloaded();
                        renderDownloadedInto(rescueDownloadedHost, true);
                    } else {
                        status("删除失败：" + name);
                    }
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void askLoadDownloaded(final java.io.File file) {
        new AlertDialog.Builder(this)
                .setTitle(file.getName())
                .setMessage("载入到哪个写入槽？")
                .setPositiveButton("DIS", (dialog, which) -> loadLocalFirmware(false, false, file))
                .setNeutralButton("TFT", (dialog, which) -> loadLocalFirmware(true, false, file))
                .setNegativeButton("取消", null)
                .show();
    }

    private void loadLocalFirmware(final boolean tft, final boolean rescue, final java.io.File file) {
        status("正在读取 " + file.getName() + " …");
        new Thread(() -> {
            try {
                byte[] bytes = readAllFile(file);
                if (bytes.length == 0) throw new IOException("文件为空");
                String sha = sha256(bytes);
                runOnUiThread(() -> {
                    applyFirmware(tft, rescue, file.getName(), bytes, sha);
                    renderDownloaded();
                    renderDownloadedInto(rescueDownloadedHost, true);
                });
            } catch (Exception error) {
                runOnUiThread(() -> status("读取失败：" + safeMessage(error)));
            }
        }, "local-firmware").start();
    }

    private byte[] readAllFile(java.io.File file) throws IOException {
        try (InputStream input = new java.io.FileInputStream(file)) {
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = input.read(buffer)) != -1) output.write(buffer, 0, read);
            return output.toByteArray();
        }
    }

    private View createFirmwareCard(boolean tft) {
        LinearLayout card = AppUi.column(this);
        card.setPadding(dp(4), dp(6), dp(4), dp(12));

        LinearLayout head = AppUi.row(this);
        head.addView(AppUi.label(this, tft ? "TFT · 仪表屏 0x23" : "DIS · 控制器 0x01"),
                new LinearLayout.LayoutParams(0, -2, 1f));
        TextView transport = AppUi.mono(this, tft ? "WIFI / BLE" : "BLE ONLY", 10, AppUi.DIM);
        head.addView(transport);
        card.addView(head);

        TextView fileName = AppUi.text(this, "未选择文件", 15, AppUi.TEXT);
        fileName.setTypeface(AppUi.MEDIUM);
        fileName.setPadding(0, dp(10), 0, 0);
        fileName.setMaxLines(1);
        fileName.setEllipsize(TextUtils.TruncateAt.MIDDLE);
        card.addView(fileName);

        TextView meta = AppUi.mono(this, "—", 10, AppUi.DIM);
        meta.setPadding(0, dp(5), 0, 0);
        meta.setMaxLines(2);
        card.addView(meta);

        card.addView(AppUi.space(this, 14));

        LinearLayout actions = AppUi.row(this);
        LabActionButton pick = new LabActionButton(this, LabActionButton.MODE_TILE, R.drawable.ic_glyph_file, false);
        pick.setText("选择文件");
        pick.setOnClickListener(view -> pickFirmware(tft, false));
        noChevron(pick);
        LinearLayout.LayoutParams pickParams = new LinearLayout.LayoutParams(0, -2, 1f);
        pickParams.setMargins(0, 0, dp(8), 0);
        actions.addView(pick, pickParams);

        LabActionButton write = new LabActionButton(this, LabActionButton.MODE_TILE, 0, true);
        write.setText(tft ? "写入 TFT" : "写入 DIS");
        write.setOnClickListener(view -> confirmFirmwareOta(tft));
        noChevron(write);
        actions.addView(write, new LinearLayout.LayoutParams(0, -2, 1f));
        card.addView(actions);

        if (tft) {
            tftFileNameView = fileName;
            tftFileMetaView = meta;
            tftPickButton = pick;
            tftWriteButton = write;
        } else {
            disFileNameView = fileName;
            disFileMetaView = meta;
            disPickButton = pick;
            disWriteButton = write;
        }
        return card;
    }

    private View createConsole() {
        LinearLayout console = AppUi.column(this);
        console.setPadding(dp(16), dp(13), dp(16), dp(14));
        console.setBackground(AppUi.shape(this, AppUi.SURFACE, AppUi.BORDER, 16));

        LinearLayout line = AppUi.row(this);
        statusLineView = AppUi.text(this, "待命", 13, AppUi.TEXT);
        statusLineView.setMaxLines(2);
        statusLineView.setEllipsize(TextUtils.TruncateAt.END);
        line.addView(statusLineView, new LinearLayout.LayoutParams(0, -2, 1f));
        progressPercentView = AppUi.mono(this, "", 16, AppUi.ACCENT);
        line.addView(progressPercentView);
        console.addView(line);

        progressBar = new UiProgressView(this);
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(-1, dp(6));
        barParams.topMargin = dp(11);
        progressBar.setLayoutParams(barParams);

        progressDetailView = AppUi.mono(this, "", 10, AppUi.DIM);
        progressDetailView.setPadding(0, dp(9), 0, 0);

        progressBlock = AppUi.column(this);
        progressBlock.addView(progressBar);
        progressBlock.addView(progressDetailView);
        progressBlock.setVisibility(View.GONE);
        console.addView(progressBlock);

        console.setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
        return console;
    }

    // ------------------------------------------------------------ scan + link

    private void startScan(boolean unfiltered) {
        if (!rescueActive && connectedAddress != null && connectionIsRescue) {
            // 救砖页连着的车不归刷写页用，先释放
            status("正在释放救砖页的连接…");
            dropLink();
            handler.postDelayed(() -> {
                if (!rescueActive) startScan(unfiltered);
            }, 400L);
            return;
        }
        if (otaInProgress) {
            status("写入进行中，请稍候。");
            return;
        }
        if (!hasBlePermissions()) {
            activeScanUnfiltered = unfiltered;
            requestPermissions(blePermissions(), REQ_BLE_PERMISSIONS);
            return;
        }
        BluetoothAdapter adapter = BluetoothAdapter.getDefaultAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            status("请先打开系统蓝牙。");
            return;
        }
        if (scanning) stopScan();
        scanner = adapter.getBluetoothLeScanner();
        if (scanner == null) {
            status("蓝牙扫描器不可用。");
            return;
        }
        scanHits.clear();
        scanRawResults.set(0);
        pairedFlags.clear();
        keyFlags.clear();
        scanning = true;
        activeScanUnfiltered = unfiltered;
        renderHits();
        status(unfiltered ? "扫描全部 BLE 设备…" : "正在扫描九号仪表…");
        log("\n[SCAN] start unfiltered=" + unfiltered);
        try {
            scanner.startScan(null, scanSettings(), scanCallback);
        } catch (SecurityException error) {
            scanning = false;
            status("扫描被系统拒绝，请检查蓝牙权限。");
            return;
        }
        handler.removeCallbacks(finishScanRunnable);
        handler.postDelayed(finishScanRunnable, SCAN_WINDOW_MS);
        updateConnectionUi(client.isAuthenticated());
    }

    private static ScanSettings scanSettings() {
        return new ScanSettings.Builder()
                .setScanMode(ScanSettings.SCAN_MODE_LOW_LATENCY)
                .setCallbackType(ScanSettings.CALLBACK_TYPE_ALL_MATCHES)
                // 别加 setReportDelay：不少 ROM 上「ALL_MATCHES + 批量上报」的 batch 回调根本不触发，
                // 表现就是一台设备都搜不到。降压力改成收包后在 UI 侧合并重绘。
                .build();
    }

    private void stopScan() {
        handler.removeCallbacks(finishScanRunnable);
        if (scanner != null) {
            try {
                scanner.stopScan(scanCallback);
            } catch (SecurityException ignored) {
            }
        }
        scanning = false;
        updateConnectionUi(client.isAuthenticated());
    }

    private void finishScan() {
        if (!scanning) return;
        stopScan();
        List<ScanHit> candidates = visibleHits();
        log("[SCAN] done raw=" + scanRawResults.get() + " hits=" + scanHits.size()
                + " candidates=" + candidates.size() + (scanRawResults.get() == 0
                ? "（一条回调都没收到：检查附近设备权限 / 蓝牙开关）" : ""));
        if (rescueActive) {
            ScanHit target = findRescueHit();
            if (target != null) {
                connectForRescue(target);
            } else {
                abortRescue("没有找到 SN 为 " + rescueSn + " 的设备，请确认车辆已开机并靠近。");
            }
            return;
        }
        if (!activeScanUnfiltered && candidates.size() == 1) {
            ScanHit only = candidates.get(0);
            status("仅发现 1 台车辆，自动连接。");
            connectTo(only);
            return;
        }
        if (candidates.isEmpty()) {
            status(activeScanUnfiltered ? "未发现 BLE 设备，可重试。" : "未发现九号仪表，试试“全部设备”。");
        } else {
            status("扫描完成 · 选择一台设备建立连接");
        }
        renderHits();
    }

    private final ScanCallback scanCallback = new ScanCallback() {
        @Override public void onScanResult(int callbackType, ScanResult result) {
            scanRawResults.incrementAndGet();
            BluetoothDevice device = result.getDevice();
            if (device == null) return;
            String name = result.getScanRecord() == null ? null : result.getScanRecord().getDeviceName();
            if (name == null || name.trim().isEmpty()) {
                try {
                    name = device.getName();
                } catch (SecurityException ignored) {
                }
            }
            String trimmed = name == null || name.trim().isEmpty() ? null : name.trim();
            ScanHit existing = scanHits.get(device.getAddress());
            if (trimmed == null && existing != null) trimmed = existing.advertisedName;
            ScanHit hit = new ScanHit(device, trimmed, result.getRssi());
            boolean changed = existing == null
                    || existing.advertisedName == null
                    || !existing.advertisedName.equals(hit.advertisedName);
            scanHits.put(device.getAddress(), hit);
            if (changed) scheduleRenderHits();
        }

        @Override public void onBatchScanResults(List<ScanResult> results) {
            for (ScanResult result : results) {
                onScanResult(ScanSettings.CALLBACK_TYPE_ALL_MATCHES, result);
            }
        }

        @Override public void onScanFailed(int errorCode) {
            runOnUiThread(() -> {
                scanning = false;
                handler.removeCallbacks(finishScanRunnable);
                status("扫描启动失败，错误码 " + errorCode);
                updateConnectionUi(client.isAuthenticated());
            });
        }
    };

    private List<ScanHit> visibleHits() {
        List<ScanHit> list = new ArrayList<>();
        for (ScanHit hit : scanHits.values()) {
            if (activeScanUnfiltered || hit.isVehicleCandidate()) list.add(hit);
        }
        list.sort((left, right) -> {
            boolean leftPaired = isPairedCached(left);
            boolean rightPaired = isPairedCached(right);
            if (leftPaired != rightPaired) return leftPaired ? -1 : 1;
            return Integer.compare(right.rssi, left.rssi);
        });
        return list;
    }

    /** 合并重绘：同一窗口内多次扫描结果只重建一次列表。 */
    private void scheduleRenderHits() {
        if (renderPending) return;
        renderPending = true;
        handler.postDelayed(() -> {
            renderPending = false;
            renderHits();
            checkRescueHit();
        }, RENDER_THROTTLE_MS);
    }

    /** 单次渲染内复用「已配对」判定，排序、统计、建行不重复查本地存储。 */
    private boolean isPairedCached(ScanHit hit) {
        String address = hit.device.getAddress();
        Boolean cached = pairedFlags.get(address);
        if (cached == null) {
            cached = PairedDeviceStore.isPaired(this, address, hit.advertisedName);
            pairedFlags.put(address, cached);
        }
        return cached;
    }

    private boolean hasKeyCached(ScanHit hit) {
        String address = hit.device.getAddress();
        Boolean cached = keyFlags.get(address);
        if (cached == null) {
            cached = PairKeyStore.hasForName(this, hit.advertisedName);
            keyFlags.put(address, cached);
        }
        return cached;
    }

    private void renderHits() {
        if (deviceListContainer == null) return;
        // 每轮渲染重新算标记：配对表/密钥库可能在两轮之间变过
        pairedFlags.clear();
        keyFlags.clear();
        deviceListContainer.removeAllViews();
        List<ScanHit> hits = visibleHits();
        int pairedHits = 0;
        for (ScanHit hit : hits) {
            if (isPairedCached(hit)) pairedHits++;
        }
        if (deviceHintView != null) {
            if (scanning) deviceHintView.setText("扫描中 · " + hits.size() + (pairedHits > 0 ? " · 已配对 " + pairedHits : ""));
            else if (hits.isEmpty()) deviceHintView.setText("等待扫描");
            else deviceHintView.setText(hits.size() + " 台" + (pairedHits > 0 ? " · 已配对 " + pairedHits : ""));
        }
        if (hits.isEmpty()) {
            TextView empty = AppUi.text(this,
                    scanning ? "正在搜索附近车辆…" : "暂无设备 · 点上方按钮开始扫描",
                    12.5f, AppUi.DIM);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(12), dp(20), dp(12), dp(20));
            deviceListContainer.addView(empty);
            if (deviceListScroll != null) {
                deviceListScroll.getLayoutParams().height = -2;
                deviceListScroll.requestLayout();
            }
            return;
        }
        int shown = Math.min(hits.size(), MAX_DEVICE_ROWS);
        for (int index = 0; index < shown; index++) {
            ScanHit hit = hits.get(index);
            deviceListContainer.addView(createHitRow(hit,
                    isPairedCached(hit), hasKeyCached(hit)));
        }
        if (hits.size() > shown) {
            deviceListContainer.addView(overflowRow(hits.size() - shown));
        }
        if (deviceListScroll != null) {
            deviceListScroll.getLayoutParams().height = dp(287);
            deviceListScroll.requestLayout();
            deviceListScroll.scrollTo(0, 0);
        }
    }

    /** 附近设备过多时只列前若干台，剩下的用一行提示带过，别把几百个 View 全塞进布局。 */
    private View overflowRow(int remaining) {
        TextView more = AppUi.mono(this,
                "还有 " + remaining + " 台设备未显示 · 按信号强度只列前 " + MAX_DEVICE_ROWS + " 台",
                10, AppUi.DIM);
        more.setPadding(dp(12), dp(12), dp(12), dp(12));
        return more;
    }

    private View createHitRow(ScanHit hit, boolean paired, boolean hasKeyInStore) {
        boolean active = connectedAddress != null && connectedAddress.equals(hit.device.getAddress());
        LinearLayout row = AppUi.row(this);
        row.setPadding(dp(12), dp(11), dp(12), dp(11));
        row.setMinimumHeight(dp(56));
        row.setBackground(AppUi.shape(this, active ? AppUi.SURFACE_ALT : (paired ? 0x0FC9F451 : 0x00000000),
                active ? 0xFF3A4527 : (paired ? 0x66C9F451 : 0), 12));
        row.setClickable(true);
        row.setFocusable(true);
        AppMotion.pressFeedback(row);

        String model = VehicleModelCatalog.scanLabel(hit.advertisedName);
        LinearLayout column = AppUi.column(this);
        TextView title = AppUi.text(this, model != null ? model : (hit.advertisedName == null ? "未命名设备" : hit.advertisedName),
                14, active ? AppUi.ACCENT : AppUi.TEXT);
        title.setTypeface(AppUi.MEDIUM);
        title.setMaxLines(1);
        title.setEllipsize(TextUtils.TruncateAt.END);
        column.addView(title);
        String serial = hit.advertisedName == null ? hit.shortAddress() : hit.advertisedName;
        TextView meta = AppUi.mono(this, serial + " · " + hit.rssi + " dBm", 10, AppUi.MUTED);
        meta.setPadding(0, dp(4), 0, 0);
        column.addView(meta);
        row.addView(column, new LinearLayout.LayoutParams(0, -2, 1f));

        if (paired && !active) {
            TextView pairedTag = AppUi.chip(this, "已配对", AppUi.ACCENT, 0x1FC9F451);
            LinearLayout.LayoutParams tagLp = new LinearLayout.LayoutParams(-2, -2);
            tagLp.rightMargin = dp(8);
            tagLp.gravity = Gravity.CENTER_VERTICAL;
            row.addView(pairedTag, tagLp);
        }

        // 本机存着这台车的会话密码：连上就能免按键，列表里先标出来（标记在 renderHits 里算好传进来）
        if (hasKeyInStore && !active) {
            TextView keyTag = AppUi.chip(this, "密钥存在", AppUi.INFO, 0x1F6FD3FF);
            LinearLayout.LayoutParams keyLp = new LinearLayout.LayoutParams(-2, -2);
            keyLp.rightMargin = dp(8);
            keyLp.gravity = Gravity.CENTER_VERTICAL;
            row.addView(keyTag, keyLp);
        }

        TextView action = AppUi.chip(this, active ? "已连接" : "连接",
                active ? AppUi.ACCENT : AppUi.TEXT,
                active ? 0x1FC9F451 : AppUi.SURFACE_ALT);
        row.addView(action);

        row.setOnClickListener(view -> {
            if (otaInProgress) {
                status("写入进行中，请稍候。");
                return;
            }
            if (rescueActive) {
                // 用户在刷写页手动连车，等于放弃救砖流程
                rescueActive = false;
                rescueFlashStarted = false;
            }
            connectTo(hit, false);
        });
        return row;
    }

    private void rememberPairedDevice() {
        if (connectedAddress == null || connectedAddress.isEmpty()) return;
        String serial = connectedSerial;
        if ((serial == null || serial.isEmpty()) && identity != null) serial = identity.serial;
        PairedDeviceStore.remember(this, connectedAddress, serial, connectedName);
        log("\n[PAIR] remembered " + connectedAddress + " sn=" + serial);
        renderHits();
    }

    /** 主动断开链路：标记抑制自动重连，避免重连风暴 */
    private void dropLink() {
        suppressReconnect = true;
        handler.postDelayed(() -> suppressReconnect = false, 1500L);
        client.disconnect();
    }

    private void connectTo(ScanHit hit) {
        connectTo(hit, rescueActive);
    }

    /**
     * @param asRescue true 表示这条链路归救砖页（救砖流程发起），
     *                 false 表示归刷写页；归属决定这条链路在哪个页面显示、走哪套流程。
     */
    private void connectTo(ScanHit hit, boolean asRescue) {
        stopScan();
        connectedAddress = hit.device.getAddress();
        connectedName = hit.advertisedName;
        connectedSerial = null;
        identity = null;
        pairingInProgress = false;
        lastConnectHit = hit;
        connectionIsRescue = asRescue;
        client.connect(hit.device, hit.advertisedName);
        String label = VehicleModelCatalog.displayName(hit.advertisedName);
        status("正在连接 " + (label == null ? hit.shortAddress() : label) + "…");
        log("\n[LINK] connect " + hit.device.getAddress() + " name=" + hit.advertisedName);
        renderHits();
        updateConnectionUi(false);
    }

    private void authenticate() {
        if (identity == null) {
            status("尚未读取车辆身份，请先连接。");
            return;
        }
        if (client.isAuthenticated()) {
            status("车辆已认证，可直接写入。");
            return;
        }
        executePairing();
    }

    /** 序列号优先：广播名可能被截断，车辆上报的 SN 更可靠。 */
    private String modelSource() {
        if (connectedSerial != null && connectedSerial.length() >= 4) return connectedSerial;
        return connectedName;
    }

    private String serialLabel() {
        if (identity != null && identity.serial != null && !identity.serial.isEmpty()) return identity.serial;
        return connectedSerial;
    }

    // ----------------------------------------------------------------- rescue

    private void switchToRescue() {
        selectPage(1);
    }

    private void startRescue() {
        if (otaInProgress || rescueActive) {
            status("已有写入或救砖流程正在进行。");
            switchToRescue();
            return;
        }
        switchToRescue();
        String sn = rescueSnInput == null ? "" : rescueSnInput.getText().toString().trim().toUpperCase(Locale.US);
        if (!sn.matches("[A-Z0-9]{12,16}")) {
            status("请先输入设备序列号（14 位字母数字）。");
            return;
        }
        byte[] firmware = rescueTft ? rescueTftFirmware : rescueDisFirmware;
        if (firmware == null) {
            status("请先在救砖页选择 " + (rescueTft ? "TFT" : "DIS") + " 固件文件。");
            return;
        }
        if (!hasBlePermissions()) {
            pendingRescueStart = true;
            requestPermissions(blePermissions(), REQ_BLE_PERMISSIONS);
            return;
        }
        if (!bluetoothReady()) {
            switchToRescue();
            updateConnectionUi(client.isAuthenticated());
            return;
        }
        rescueSn = sn;
        prefs().edit().putString(PREF_RESCUE_SN, sn).apply();
        adoptManualKey(sn);
        rescueActive = true;
        rescueFlashStarted = false;
        log("\n[RESCUE] start sn=" + sn + " type=" + (rescueTft ? "TFT" : "DIS")
                + " size=" + firmware.length);
        updateConnectionUi(client.isAuthenticated());
        armStallWatchdog();

        if (connectedAddress != null && connectionIsRescue && sn.equals(connectedSerial)) {
            if (client.isAuthenticated()) {
                status("已连接 " + sn + " · 直接写入");
                beginRescueFlash();
            } else {
                status("正在自动配对 " + sn + "…");
                beginRescuePairing();
            }
            return;
        }
        if (connectedAddress != null && !connectionIsRescue) {
            // 刷写页连着的车不归救砖用，先断掉再自己连
            status("正在释放刷写页的连接…");
            dropLink();
            handler.postDelayed(() -> {
                if (!rescueActive) return;
                ScanHit again = findRescueHit();
                if (again != null) {
                    connectForRescue(again);
                } else {
                    status("正在查找 SN " + sn + " 的仪表…");
                    startScan(false);
                }
            }, 400L);
            return;
        }
        ScanHit hit = findRescueHit();
        if (hit != null) {
            connectForRescue(hit);
            return;
        }
        status("正在查找 SN " + sn + " 的仪表…");
        startScan(false);
    }

    private ScanHit findRescueHit() {
        if (rescueSn == null) return null;
        for (ScanHit hit : scanHits.values()) {
            if (matchesRescueName(hit)) return hit;
        }
        return null;
    }

    private boolean matchesRescueName(ScanHit hit) {
        if (hit == null || hit.advertisedName == null || rescueSn == null) return false;
        String name = hit.advertisedName.trim().toUpperCase(Locale.US);
        return name.equals(rescueSn) || name.startsWith(rescueSn);
    }

    private void checkRescueHit() {
        if (!rescueActive || connectedAddress != null) return;
        ScanHit hit = findRescueHit();
        if (hit == null) return;
        stopScan();
        connectForRescue(hit);
    }

    private void connectForRescue(ScanHit hit) {
        status("已找到 " + rescueSn + " · 建立连接…");
        rescueAddress = hit.device.getAddress();
        connectTo(hit, true);
    }

    private void beginRescuePairing() {
        if (identity == null) {
            abortRescue("未读取到车辆身份，救砖已停止。");
            return;
        }
        if (!client.isLinked()) {
            abortRescue("连接已断开，救砖已停止。");
            return;
        }
        pairingInProgress = true;
        updateConnectionUi(false);
        status("自动配对中 · 请在 60 秒内按下车辆按键");
        client.pair(identity).whenComplete((key16, error) -> runOnUiThread(() -> {
            pairingInProgress = false;
            if (error != null) {
                abortRescue("配对失败：" + safeMessage(error));
                return;
            }
            rememberPairKey(key16);
            updateConnectionUi(true);
            if (rescueActive && !otaInProgress) {
                // 配对一成功就直接写，不用再点一次开始
                beginRescueFlash();
            }
        }));
    }

    private void beginRescueFlash() {
        if (rescueFlashStarted || otaInProgress) return;
        if (!rescueActive || !connectionIsRescue) return;
        if (!client.isAuthenticated()) {
            abortRescue("认证未完成，未写入。");
            return;
        }
        byte[] firmware = rescueTft ? rescueTftFirmware : rescueDisFirmware;
        String name = rescueTft ? rescueTftFileName : rescueDisFileName;
        if (firmware == null) {
            abortRescue("救砖槽位没有固件，请重新选择。");
            return;
        }
        rescueFlashStarted = true;
        status("救砖写入开始 · 请保持车辆通电并靠近仪表");
        log("[RESCUE] flashing " + (rescueTft ? "TFT" : "DIS") + " " + name
                + " size=" + firmware.length);
        if (rescueTft) {
            startTftOta(firmware, name);
        } else {
            startDisOta(firmware, name);
        }
    }

    private void abortRescue(String reason) {
        rescueActive = false;
        rescueFlashStarted = false;
        pairingInProgress = false;
        status(reason);
        log("[RESCUE] abort " + reason);
        updateConnectionUi(client.isAuthenticated());
    }

    private void stopTftTransfer() {
        if (!otaInProgress || !currentOtaIsTft) {
            status(currentOtaIsTft ? "当前没有进行中的写入。" : "DIS 写入不支持中途停止。");
            return;
        }
        if (tftStopRequested) {
            status("已请求停止，正在等待链路断开…");
            return;
        }
        tftStopRequested = true;
        userStopRequested = true;
        status("正在停止 TFT 写入…");
        log("[OTA] stop requested");
        updateConnectionUi(client.isAuthenticated());
        if (wifiOtaInProgress) {
            wifiStopRequested = true;
            markOtaStopping();
            tftWifiOtaClient.cancel();
        } else {
            markOtaStopping();
            if (client.isOtaInProgress()) client.abortTftOta();
        }
    }

    private void executePairing() {
        if (connectionIsRescue) {
            pairingInProgress = false;
            status("当前链路属于救砖页 · 请在本页重新连接车辆");
            return;
        }
        if (!client.isLinked()) {
            pairingInProgress = false;
            status("连接已断开 · 请重新搜索并连接车辆");
            updateConnectionUi(false);
            return;
        }
        pairingInProgress = true;
        updateConnectionUi(false);
        status("等待车辆按键确认…");
        client.pair(identity).whenComplete((key16, error) -> runOnUiThread(() -> {
            pairingInProgress = false;
            if (error != null) {
                status("配对失败：" + safeMessage(error));
                log("[PAIR] failed " + safeMessage(error));
                updateConnectionUi(client.isAuthenticated());
                return;
            }
            rememberPairKey(key16);
            updateConnectionUi(true);
            status(AdvancedOptions.pairKeyReuse(this)
                    ? "配对成功 · 密钥已记录，下次连这台车免按键"
                    : "配对成功 · 已认证，可写入固件");
        }));
    }

    /** 车架号：身份里的 SN 优先，其次连接时记下的那个。 */
    private String keySerial() {
        if (identity != null && identity.serial != null && !identity.serial.isEmpty()) {
            return identity.serial;
        }
        return connectedSerial;
    }

    /** 配对成功就把 16 字节会话密码按 SN 落盘；复用开关关着就完全不写。 */
    private void rememberPairKey(byte[] key16) {
        if (key16 == null || !AdvancedOptions.pairKeyReuse(this)) return;
        String serial = keySerial();
        if (!PairKeyStore.isUsable(key16)) {
            // 不该发生：全零说明上层拿到的密钥副本有问题，宁可报错也别把脏数据写进本机
            log("[PAIR] 拒绝保存无效密钥 fp=" + PairKeyStore.fingerprint(key16));
            status("配对成功，但密钥异常（全零），本轮不记录");
            return;
        }
        PairKeyStore.save(this, serial, connectedAddress, key16);
        log("[PAIR] 密钥已保存 sn=" + (serial == null ? "?" : serial)
                + " fp=" + PairKeyStore.fingerprint(key16));
    }

    /**
     * 本机存了这台车的密钥就先免按键认证。
     * 返回 true 表示已经接管本次认证流程（成功或失败都会自己收尾），
     * 返回 false 表示交给按键配对，绝不把用户卡死在这一步。
     */
    private boolean trySavedKey(VehicleBleClient.Identity value) {
        String serial = value == null ? null : value.serial;
        if (serial == null || serial.isEmpty()) return false;
        byte[] saved = PairKeyStore.load(this, serial, connectedAddress);
        if (saved == null) {
            log("[PAIR] 本机没有 " + serial + " 的有效密钥，走按键配对");
            return false;
        }
        if (!PairKeyStore.isUsable(saved)) {
            // 全零 / 全 FF：旧版本留下的占位，拿去认证只会白等一次超时
            log("[PAIR] 本机密钥无效（" + PairKeyStore.fingerprint(saved) + "），已清除");
            PairKeyStore.remove(this, serial, connectedAddress);
            return false;
        }
        if (!value.savedKey) {
            // 车端密码槽是空的，本机这把已经没用了，清掉免得每次都白试一遍
            log("[PAIR] 车端无密码（saved_key=0），本机密钥作废");
            PairKeyStore.remove(this, serial, connectedAddress);
            return false;
        }
        pairingInProgress = true;
        updateConnectionUi(false);
        status("已找到本机密钥 · 正在免按键认证…");
        log("[PAIR] reuse sn=" + serial + " fp=" + PairKeyStore.fingerprint(saved));
        client.login(value, saved).whenComplete((unused, error) -> runOnUiThread(() -> {
            if (error == null) return; // 成功由 onAuthenticated 收尾
            pairingInProgress = false;
            String message = safeMessage(error);
            if (message != null && message.contains("超时")) {
                // 车端对错误的密钥是静默丢弃，不回答任何错误码，所以这里只能看到超时。
                // 链路是好的，条目先留着：可能是车刚上电，下一次还值得再试一遍。
                log("[PAIR] 密钥认证无应答（车端静默丢弃）：" + message);
                status("车辆未响应本机密钥 · 等你选重试或按键配对");
                confirmAfterTimeout(value);
                return;
            } else {
                log("[PAIR] 本机密钥被拒绝：" + message);
                PairKeyStore.remove(this, serial, connectedAddress);
                status("本机密钥已失效（车端密码被其他客户端覆盖）· 改为按键配对");
            }
            if (rescueActive) {
                beginRescuePairing();
            } else {
                executePairing();
            }
        }));
        return true;
    }

    /**
     * 本机密钥认证超时后的分岔口：超时不等于密钥错，
     * 直接重配会把车端唯一的密码槽换掉（九号官方 App 也会跟着失效），所以让用户选。
     */
    private void confirmAfterTimeout(VehicleBleClient.Identity value) {
        // 认证是异步的：等这 6 秒里用户可能已经退出首页，此时 show() 会抛 BadTokenException
        if (isFinishing() || isDestroyed()) return;
        new AppDialog.Builder(this)
                .setTitle("本机密钥没有回应")
                .setMessage("车端没有回认证结果。可能是密钥本身对不上，"
                        + "也可能只是车刚上电或链路抖动。\n\n"
                        + "重试：同一把密钥再试一次，不动车端。\n"
                        + "改用按键配对：会覆盖车端唯一的密码槽，九号官方 App 需要回车上重新按键。")
                .setPositiveButton("重试", (dialog, which) -> {
                    pairingInProgress = true;
                    status("重试本机密钥…");
                    if (!trySavedKey(value)) {
                        pairingInProgress = false;
                        executePairing();
                    }
                })
                .setNegativeButton("改用按键配对", (dialog, which) -> {
                    if (rescueActive) {
                        beginRescuePairing();
                    } else {
                        executePairing();
                    }
                })
                .show();
    }

    // --------------------------------------------------------------- firmware

    private void pickFirmware(boolean tft, boolean rescue) {
        if (otaInProgress) {
            status("写入进行中，请稍候。");
            return;
        }
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        try {
            int request = rescue
                    ? (tft ? REQ_PICK_TFT_RESCUE : REQ_PICK_DIS_RESCUE)
                    : (tft ? REQ_PICK_TFT : REQ_PICK_DIS);
            startActivityForResult(intent, request);
        } catch (Exception error) {
            status("无法打开文件选择器。");
        }
    }

    @Override protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);
        if (resultCode != RESULT_OK || data == null || data.getData() == null) return;
        if (requestCode != REQ_PICK_DIS && requestCode != REQ_PICK_TFT
                && requestCode != REQ_PICK_DIS_RESCUE && requestCode != REQ_PICK_TFT_RESCUE) return;
        boolean tft = requestCode == REQ_PICK_TFT || requestCode == REQ_PICK_TFT_RESCUE;
        boolean rescue = requestCode == REQ_PICK_DIS_RESCUE || requestCode == REQ_PICK_TFT_RESCUE;
        Uri uri = data.getData();
        String label = queryDisplayName(uri);
        status("正在读取并校验固件…");
        new Thread(() -> {
            try {
                byte[] bytes = readAll(uri);
                if (bytes.length == 0) throw new IOException("文件为空");
                String sha = sha256(bytes);
                runOnUiThread(() -> applyFirmware(tft, rescue, label, bytes, sha));
            } catch (Exception error) {
                runOnUiThread(() -> status("固件读取失败：" + safeMessage(error)));
            }
        }, "firmware-reader").start();
    }

    private void applyFirmware(boolean tft, boolean rescue, String name, byte[] bytes, String sha) {
        if (rescue) {
            if (tft) {
                rescueTftFirmware = bytes;
                rescueTftFileName = name;
                rescueTftFirmwareSha = sha;
            } else {
                rescueDisFirmware = bytes;
                rescueDisFileName = name;
                rescueDisFirmwareSha = sha;
            }
            log("\n[FILE] RESCUE " + (tft ? "TFT" : "DIS") + " " + name
                    + "\nsize=" + bytes.length + "\nsha256=" + sha);
            updateRescueFileCard();
            status("救砖 " + (tft ? "TFT" : "DIS") + " 固件已就绪 · 点「开始救砖」写入");
            return;
        }
        if (tft) {
            tftFirmware = bytes;
            tftFileName = name;
            tftFirmwareSha = sha;
            tftFileNameView.setText(name);
            tftFileMetaView.setText(sizeLabel(bytes.length) + "\nSHA " + shortSha(sha));
        } else {
            disFirmware = bytes;
            disFileName = name;
            disFirmwareSha = sha;
            disFileNameView.setText(name);
            disFileMetaView.setText(sizeLabel(bytes.length) + "\nSHA " + shortSha(sha));
        }
        log("\n[FILE] " + (tft ? "TFT" : "DIS") + " " + name
                + "\nsize=" + bytes.length + "\nsha256=" + sha);
        status((tft ? "TFT" : "DIS") + " 固件已就绪 · 可写入");
        updateRescueFileCard();
        updateConnectionUi(client.isAuthenticated());
    }

    private void confirmFirmwareOta(boolean tft) {
        if (otaInProgress) {
            status("已有写入正在进行。");
            return;
        }
        byte[] firmware = tft ? tftFirmware : disFirmware;
        String name = tft ? tftFileName : disFileName;
        if (firmware == null) {
            status("请先选择 " + (tft ? "TFT" : "DIS") + " 固件文件。");
            return;
        }
        if (!client.isAuthenticated()) {
            status("请先完成配对认证。");
            return;
        }
        String summary = "目标  " + (tft ? "TFT 仪表屏 · 0x23" : "DIS 控制器 · 0x01")
                + "\n文件  " + name
                + "\n大小  " + sizeLabel(firmware.length)
                + "\n\n写入过程中请保持车辆通电并靠近仪表。";
        if (!tft) {
            new AppDialog.Builder(this)
                    .setTitle("写入 DIS 固件")
                    .setMessage(summary)
                    .setPositiveButton("继续", (dialog, which) -> showFinalConfirmation(false, false))
                    .setNegativeButton("取消", null)
                    .show();
            return;
        }
        new AppDialog.Builder(this)
                .setTitle("写入 TFT 固件")
                .setMessage(summary + "\n\n传输方式：Wi-Fi 更快，蓝牙兼容性更好。")
                .setPositiveButton("Wi-Fi 高速", (dialog, which) -> showFinalConfirmation(true, true))
                .setNeutralButton("蓝牙模式", (dialog, which) -> showFinalConfirmation(true, false))
                .setNegativeButton("取消", null)
                .show();
    }

    private void showFinalConfirmation(boolean tft, boolean preferWifi) {
        String target = tft ? "TFT 仪表屏" : "DIS 控制器";
        new AppDialog.Builder(this)
                .setTitle("二次确认")
                .setMessage("即将向 " + target + " 写入固件。\n写错车型可能使设备无法启动，请再次确认。")
                .setPositiveButton("确认写入", (dialog, which) -> startWrite(tft, preferWifi))
                .setNegativeButton("取消", null)
                .show();
    }

    private void startWrite(boolean tft, boolean preferWifi) {
        if (!bluetoothReady()) {
            updateConnectionUi(client.isAuthenticated());
            return;
        }
        if (!client.isAuthenticated()) {
            status("还没通过配对认证，先配对再写入。");
            updateConnectionUi(false);
            return;
        }
        otaInProgress = true;
        updateConnectionUi(true);
        if (tft) {
            if (preferWifi) {
                startTftWifiOta(tftFirmware, tftFileName);
            } else {
                startTftOta(tftFirmware, tftFileName);
            }
        } else {
            startDisOta(disFirmware, disFileName);
        }
        armStallWatchdog();
    }

    private void startDisOta(byte[] firmware, String fileName) {
        userStopRequested = false;
        currentOtaIsTft = false;
        tftStopRequested = false;
        otaInProgress = true;
        updateConnectionUi(client.isAuthenticated());
        showOtaProgress(fileName, firmware.length);
        status("DIS 写入：准备 IAP BEGIN…");
        log("\n[DIS OTA] size=" + firmware.length + " target=0x01");
        client.startDisOta(firmware, new VehicleBleClient.DisOtaListener() {
            @Override public void onStage(String message) {
                runOnUiThread(() -> {
                    status(message);
                    log("[DIS OTA] " + message);
                });
            }

            @Override public void onProgress(int percent, int packetIndex, int packetCount) {
                runOnUiThread(() -> {
                    updateOtaProgress("DIS", percent, packetIndex, packetCount);
                    status("DIS 写入 " + percent + "%  (" + packetIndex + "/" + packetCount + ")");
                });
            }
        }).whenComplete((unused, error) -> runOnUiThread(() -> {
            if (error == null) {
                boolean rescue = rescueActive;
                otaInProgress = false;
                tftStopRequested = false;
                userStopRequested = false;
                rescueActive = false;
                updateConnectionUi(true);
                finishOtaProgress(true, "完成 · IAP CRC 已通过");
                status("DIS 写入完成，校验通过。");
                log("[DIS OTA] completed");
                backupAfterFlash(firmware, fileName, "DIS", rescue);
            } else {
                finishTftWithError("DIS", error);
            }
        }));
    }

    private void startTftOta(byte[] firmware, String fileName) {
        userStopRequested = false;
        currentOtaIsTft = true;
        tftStopRequested = false;
        otaInProgress = true;
        updateConnectionUi(client.isAuthenticated());
        showOtaProgress(fileName, firmware.length);
        status("TFT 写入：准备 IAP BEGIN…");
        log("\n[TFT OTA] size=" + firmware.length + " target=0x23 mode=ble");
        client.startTftOta(firmware, new VehicleBleClient.TftOtaListener() {
            @Override public void onStage(String message) {
                runOnUiThread(() -> {
                    status(message);
                    log("[TFT OTA] " + message);
                });
            }

            @Override public void onProgress(int percent, int packetIndex, int packetCount) {
                runOnUiThread(() -> {
                    updateOtaProgress("TFT", percent, packetIndex, packetCount);
                    status("TFT 写入 " + percent + "%  (" + packetIndex + "/" + packetCount + ")");
                });
            }
        }).whenComplete((unused, error) -> runOnUiThread(() -> {
            if (error == null) {
                boolean rescue = rescueActive;
                otaInProgress = false;
                tftStopRequested = false;
                userStopRequested = false;
                rescueActive = false;
                updateConnectionUi(true);
                finishOtaProgress(true, "完成 · IAP RESET 已发送");
                status("TFT 写入完成，仪表将自动重启。");
                log("[TFT OTA] completed");
                backupAfterFlash(firmware, fileName, "TFT", rescue);
            } else {
                finishTftWithError("TFT", error);
            }
        }));
    }

    /** 写完自动备份一份到 data/flash_backup 或 data/rescue_backup，并更新首页提示。 */
    private void backupAfterFlash(byte[] firmware, String name, String kind, boolean rescue) {
        java.io.File backup = FlashVault.record(this, firmware, name, kind, rescue);
        if (backup != null) {
            log("[BACKUP] " + (rescue ? FlashVault.DIR_RESCUE : FlashVault.DIR_FLASH) + "/" + backup.getName());
            status(kind + " 完成 · 已备份 " + backup.getName());
        } else {
            log("[BACKUP] failed · " + kind + " " + name);
        }
        renderFlashHint();
        renderRescueHint();
    }

    private void renderFlashHint() {
        if (flashHintView == null) return;
        FlashVault.Record latest = FlashVault.latest(this);
        if (latest == null) {
            flashHintView.setTextColor(AppUi.DIM);
            flashHintView.setText("暂无刷写记录 · 刷完自动备份到 data/" + FlashVault.DIR_FLASH);
            return;
        }

        SpannableStringBuilder builder = new SpannableStringBuilder();

        // 第一行：类型 + 时间 + 备份份数
        String head = (latest.rescue ? "最近救砖 · " : "最近刷写 · ") + latest.kind
                + " · " + new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(latest.time))
                + " · 点击载入";
        builder.append(head);
        builder.setSpan(new ForegroundColorSpan(latest.rescue ? AppUi.WARN : AppUi.DIM),
                0, head.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

        // 第二行：固件名高亮
        builder.append("\n");
        int start = builder.length();
        builder.append(latest.name);
        builder.setSpan(new ForegroundColorSpan(AppUi.ACCENT), start, builder.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        builder.setSpan(new StyleSpan(android.graphics.Typeface.BOLD), start, builder.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        builder.setSpan(new RelativeSizeSpan(1.06f), start, builder.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

        // 第三行：来源文件名 + 备份位置
        builder.append("\n");
        String tail = "备份 " + FlashVault.count(this, latest.rescue) + "/" + FlashVault.MAX_BACKUPS
                + " 份 · 共 " + FlashVault.history(this).size() + " 条记录 · data/"
                + (latest.rescue ? FlashVault.DIR_RESCUE : FlashVault.DIR_FLASH);
        int tailStart = builder.length();
        builder.append(tail);
        builder.setSpan(new ForegroundColorSpan(AppUi.DIM), tailStart, builder.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

        flashHintView.setTextColor(AppUi.INFO);
        flashHintView.setText(builder);
    }

    private void renderRescueHint() {
        if (rescueHintView == null) return;
        FlashVault.Record latest = null;
        int total = 0;
        for (FlashVault.Record record : FlashVault.history(this)) {
            if (!record.rescue) continue;
            total++;
            if (latest == null) latest = record;
        }
        if (latest == null) {
            rescueHintView.setTextColor(AppUi.DIM);
            rescueHintView.setText("暂无救砖刷写记录 · 刷完自动备份到 data/" + FlashVault.DIR_RESCUE);
            return;
        }

        SpannableStringBuilder builder = new SpannableStringBuilder();
        String head = "最近救砖 · " + latest.kind
                + " · " + new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(latest.time))
                + " · 点击载入";
        builder.append(head);
        builder.setSpan(new ForegroundColorSpan(AppUi.WARN), 0, head.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

        builder.append("\n");
        int start = builder.length();
        builder.append(latest.name);
        builder.setSpan(new ForegroundColorSpan(AppUi.ACCENT), start, builder.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        builder.setSpan(new StyleSpan(android.graphics.Typeface.BOLD), start, builder.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
        builder.setSpan(new RelativeSizeSpan(1.06f), start, builder.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

        builder.append("\n");
        String tail = "备份 " + FlashVault.count(this, true) + "/" + FlashVault.MAX_BACKUPS
                + " 份 · 共 " + total + " 条记录 · data/" + FlashVault.DIR_RESCUE;
        int tailStart = builder.length();
        builder.append(tail);
        builder.setSpan(new ForegroundColorSpan(AppUi.DIM), tailStart, builder.length(),
                Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);

        rescueHintView.setTextColor(AppUi.INFO);
        rescueHintView.setText(builder);
    }

    private void showRescueHistory() {
        java.util.List<FlashVault.Record> all = FlashVault.history(this);
        java.util.List<FlashVault.Record> records = new java.util.ArrayList<>();
        for (FlashVault.Record record : all) {
            if (record.rescue) records.add(record);
        }
        if (records.isEmpty()) {
            status("还没有救砖刷写记录。");
            return;
        }
        int size = Math.min(records.size(), 6);
        String[] labels = new String[size];
        for (int index = 0; index < size; index++) {
            labels[index] = records.get(index).label();
        }
        new AlertDialog.Builder(this)
                .setTitle("救砖刷写记录 · 载入当前类型")
                .setItems(labels, (dialog, which) -> askLoadRescueBackup(records.get(which)))
                .setNegativeButton("关闭", null)
                .show();
    }

    private void askLoadRescueBackup(final FlashVault.Record record) {
        final java.io.File file = FlashVault.backupFile(this, record);
        if (file == null) {
            status("这条记录没有备份文件（可能已被新的备份挤掉）。");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(record.name)
                .setMessage("载入到救砖 " + (rescueTft ? "TFT · 仪表屏" : "DIS · 控制器") + " 槽？\n"
                        + record.label())
                .setPositiveButton("载入", (dialog, which) -> loadBackupFile(rescueTft, true, file, record.name))
                .setNegativeButton("取消", null)
                .show();
    }

    private void showFlashHistory() {
        final List<FlashVault.Record> records = FlashVault.history(this);
        if (records.isEmpty()) {
            status("还没有刷写记录，刷完一次会自动备份。");
            return;
        }
        int size = Math.min(records.size(), 6);
        String[] labels = new String[size];
        for (int index = 0; index < size; index++) {
            labels[index] = records.get(index).label();
        }
        new AlertDialog.Builder(this)
                .setTitle("刷写记录 · 点一条载入")
                .setItems(labels, (dialog, which) -> askLoadBackup(records.get(which)))
                .setNegativeButton("关闭", null)
                .show();
    }

    private void askLoadBackup(final FlashVault.Record record) {
        final java.io.File file = FlashVault.backupFile(this, record);
        if (file == null) {
            status("这条记录没有备份文件（可能已被新的备份挤掉）。");
            return;
        }
        new AlertDialog.Builder(this)
                .setTitle(record.name)
                .setMessage("从备份载入到哪个槽？\n" + record.label())
                .setPositiveButton("DIS", (dialog, which) -> loadBackupFile(false, false, file, record.name))
                .setNeutralButton("TFT", (dialog, which) -> loadBackupFile(true, false, file, record.name))
                .setNegativeButton("取消", null)
                .show();
    }

    private void loadBackupFile(final boolean tft, final boolean rescue,
                                final java.io.File file, final String name) {
        status("正在读取备份 " + name + " …");
        new Thread(() -> {
            try {
                byte[] bytes = readAllFile(file);
                if (bytes.length == 0) throw new IOException("备份文件为空");
                String sha = sha256(bytes);
                runOnUiThread(() -> applyFirmware(tft, rescue, name, bytes, sha));
            } catch (Exception error) {
                runOnUiThread(() -> status("读取备份失败：" + safeMessage(error)));
            }
        }, "flash-backup").start();
    }

    private void startTftWifiOta(byte[] firmware, String fileName) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU
                && checkSelfPermission(Manifest.permission.NEARBY_WIFI_DEVICES)
                != PackageManager.PERMISSION_GRANTED) {
            pendingWifiFirmware = firmware;
            pendingWifiFileName = fileName;
            pendingWifiSha = tftFirmwareSha;
            otaInProgress = false;
            updateConnectionUi(client.isAuthenticated());
            status("Wi-Fi 写入需要“附近的 Wi-Fi 设备”权限…");
            requestPermissions(new String[]{Manifest.permission.NEARBY_WIFI_DEVICES}, REQ_WIFI_PERMISSION);
            return;
        }
        wifiOtaInProgress = true;
        currentOtaIsTft = true;
        tftStopRequested = false;
        userStopRequested = false;
        otaInProgress = true;
        updateConnectionUi(client.isAuthenticated());
        showOtaProgress(fileName, firmware.length);
        status("TFT Wi-Fi 写入：正在读取车机热点…");
        log("\n[TFT WIFI OTA] reading hotspot via 0xE3/0xEB/0xEF");
        client.readTftWifiInfo().whenComplete((wifiInfo, error) -> runOnUiThread(() -> {
            if (error != null) {
                fallbackToBle(firmware, fileName, error);
                return;
            }
            status("热点 " + wifiInfo.ssid + " · 建立高速通道…");
            log("[TFT WIFI OTA] ssid=" + wifiInfo.ssid + " ip=" + wifiInfo.ip
                    + ":" + TftWifiOtaClient.TCP_PORT);
            tftWifiOtaClient.startWifiOta(this, wifiInfo, firmware,
                    new VehicleBleClient.TftOtaListener() {
                        @Override public void onStage(String message) {
                            runOnUiThread(() -> {
                                status(message);
                                log("[TFT WIFI OTA] " + message);
                            });
                        }

                        @Override public void onProgress(int percent, int packetIndex, int packetCount) {
                            runOnUiThread(() -> {
                                updateOtaProgress("TFT Wi-Fi", percent, packetIndex, packetCount);
                                status("TFT Wi-Fi 写入 " + percent + "%  (" + packetIndex + "/" + packetCount + ")");
                            });
                        }
                    }).whenComplete((unused, error2) -> runOnUiThread(() -> {
                        if (error2 == null) {
                            wifiOtaInProgress = false;
                            otaInProgress = false;
                            tftStopRequested = false;
                            userStopRequested = false;
                            updateConnectionUi(client.isAuthenticated());
                            finishOtaProgress(true, "完成 · Wi-Fi 校验通过并已发送重启");
                            status("TFT Wi-Fi 写入完成，仪表将自动重启。");
                            log("[TFT WIFI OTA] completed");
                            backupAfterFlash(firmware, fileName, "TFT", false);
                        } else if (wifiStopRequested) {
                            wifiStopRequested = false;
                            userStopRequested = false;
                            wifiOtaInProgress = false;
                            otaInProgress = false;
                            tftStopRequested = false;
                            rescueActive = false;
                            updateConnectionUi(client.isAuthenticated());
                            finishOtaProgress(false, "已按要求停止");
                            status("已停止 TFT Wi-Fi 写入 · 仪表未完成刷新");
                            log("[TFT WIFI OTA] stopped by user");
                        } else {
                            wifiOtaInProgress = false;
                            fallbackToBle(firmware, fileName, error2);
                        }
                    }));
        }));
    }

    private void fallbackToBle(byte[] firmware, String fileName, Throwable error) {
        wifiOtaInProgress = false;
        otaInProgress = false;
        updateConnectionUi(client.isAuthenticated());
        String message = safeMessage(error);
        finishOtaProgress(false, "Wi-Fi 未完成 · " + message);
        log("[TFT WIFI OTA] failed " + message);
        if (isFinishing() || isDestroyed() || !client.isAuthenticated()) return;
        new AppDialog.Builder(this)
                .setTitle("Wi-Fi 写入未完成")
                .setMessage("原因：" + message
                        + "\n\n如果该车型不支持热点，可改用蓝牙兼容模式继续。")
                .setPositiveButton("改用蓝牙写入", (dialog, which) -> {
                    otaInProgress = true;
                    updateConnectionUi(true);
                    startTftOta(firmware, fileName);
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void finishTftWithError(String channel, Throwable error) {
        boolean stopped = userStopRequested || VehicleBleClient.isStopped(error);
        userStopRequested = false;
        otaInProgress = false;
        tftStopRequested = false;
        rescueActive = false;
        updateConnectionUi(client.isAuthenticated());
        if (stopped) {
            finishOtaProgress(false, "已按要求停止");
            status(channel + " 写入已停止 · 设备可能需要重新写入一次");
            log("[" + channel + " OTA] stopped by user");
            return;
        }
        String message = safeMessage(error);
        finishOtaProgress(false, "失败 · " + message);
        status(channel + " 写入失败：" + message);
        log("[" + channel + " OTA] failed " + message);
    }

    // ---------------------------------------------------------------- progress

    private void showOtaProgress(String fileName, int size) {
        if (progressBlock == null) return;
        progressBlock.setVisibility(View.VISIBLE);
        progressPercentView.setText("0%");
        progressBar.setProgress(0);
        progressDetailView.setTextColor(AppUi.DIM);
        progressDetailView.setText(fileName + " · " + sizeLabel(size));
        otaProgressStartedAtMs = SystemClock.elapsedRealtime();
        otaProgressLastAtMs = 0;
        otaProgressLastPacket = 0;
        otaSmoothedMsPerPacket = 0;
    }

    private void updateOtaProgress(String channel, int percent, int packetIndex, int packetCount) {
        if (progressBlock == null) return;
        int bounded = Math.max(0, Math.min(100, percent));
        progressBar.setProgress(bounded);
        progressPercentView.setText(bounded + "%");
        progressDetailView.setText(channel + " · 块 " + packetIndex + "/" + packetCount
                + " · " + remainingText(packetIndex, packetCount));
    }

    private String remainingText(int packetIndex, int packetCount) {
        long now = SystemClock.elapsedRealtime();
        if (packetCount <= 0 || packetIndex >= packetCount) {
            otaProgressLastAtMs = now;
            otaProgressLastPacket = packetIndex;
            return "预计剩余 00:00";
        }
        if (otaProgressLastAtMs > 0 && packetIndex > otaProgressLastPacket) {
            int completed = packetIndex - otaProgressLastPacket;
            long elapsed = now - otaProgressLastAtMs;
            if (elapsed > 0 && completed > 0) {
                double sample = elapsed / (double) completed;
                otaSmoothedMsPerPacket = otaSmoothedMsPerPacket <= 0
                        ? sample
                        : otaSmoothedMsPerPacket * 0.82 + sample * 0.18;
            }
        }
        otaProgressLastAtMs = now;
        otaProgressLastPacket = packetIndex;

        double msPerPacket = otaSmoothedMsPerPacket;
        if (msPerPacket <= 0 && packetIndex >= 3) {
            long total = now - otaProgressStartedAtMs;
            if (total > 0) msPerPacket = total / (double) packetIndex;
        }
        if (msPerPacket <= 0) return "预计剩余 计算中";
        long remaining = Math.max(0L, Math.round(msPerPacket * (packetCount - packetIndex)));
        return "预计剩余 " + formatDuration(remaining);
    }

    private static String formatDuration(long remainingMs) {
        long totalSeconds = Math.max(1L, (remainingMs + 999L) / 1000L);
        long hours = totalSeconds / 3600L;
        long minutes = totalSeconds % 3600L / 60L;
        long seconds = totalSeconds % 60L;
        if (hours > 0) return String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds);
        return String.format(Locale.US, "%02d:%02d", minutes, seconds);
    }

    /** 停止请求刚发出时先把进度区改成「正在停止」，避免看着进度条卡死。 */
    private void markOtaStopping() {
        if (progressBlock == null) return;
        progressBlock.setVisibility(View.VISIBLE);
        progressPercentView.setText("停止");
        progressDetailView.setTextColor(AppUi.WARN);
        progressDetailView.setText("已请求停止 · 正在通知仪表退出刷写");
    }

    private void finishOtaProgress(boolean success, String detail) {
        if (progressBlock == null) return;
        progressBlock.setVisibility(View.VISIBLE);
        if (success) {
            progressBar.setProgress(100);
            progressPercentView.setText("100%");
        } else {
            progressPercentView.setText(progressBar.getProgress() + "%");
        }
        progressDetailView.setText(detail);
        progressDetailView.setTextColor(success ? AppUi.TEXT : AppUi.ERROR);
        handler.postDelayed(() -> {
            if (progressBlock != null) progressBlock.setVisibility(View.GONE);
        }, 4500L);
    }

    // ------------------------------------------------------------ connection ui

    private void updateConnectionUi(boolean connected) {
        boolean authenticated = connected && client.isAuthenticated();
        boolean linked = connectionVisibleHere() && connected;
        refreshHeroKeyHint();
        String chipText;
        int chipColor;
        int chipBg;
        if (otaInProgress) {
            chipText = "写入中";
            chipColor = AppUi.WARN;
            chipBg = 0x1FFFB44D;
        } else if (!linked) {
            chipText = scanning ? "扫描中" : "未连接";
            chipColor = scanning ? AppUi.INFO : AppUi.MUTED;
            chipBg = scanning ? 0x1F6FD3FF : 0xFF161A20;
        } else if (authenticated) {
            chipText = "已认证";
            chipColor = AppUi.ACCENT;
            chipBg = 0x1FC9F451;
        } else {
            chipText = pairingInProgress ? "配对中" : "待认证";
            chipColor = AppUi.WARN;
            chipBg = 0x1FFFB44D;
        }
        if (connectionChip != null) {
            connectionChip.setText(chipText);
            connectionChip.setTextColor(chipColor);
            connectionChip.setBackground(AppUi.shape(this, chipBg, 0, 8));
        }

        if (heroNameView != null) {
            if (linked) {
                String source = modelSource();
                String model = VehicleModelCatalog.displayName(source);
                heroNameView.setText(model == null
                        ? (source == null ? "九号仪表" : source)
                        : model);
                String serial;
                try {
                    serial = client.maskedSerial();
                } catch (Exception error) {
                    serial = "—";
                }
                heroMetaView.setText((TextUtils.isEmpty(serial) ? "SN —" : "SN " + serial)
                        + " · " + maskAddress(connectedAddress));
            } else {
                heroNameView.setText("未连接车辆");
                heroMetaView.setText("扫描后选择车辆建立 GATT 链路");
            }
        }
        if (linkValueView != null) {
            linkValueView.setText(!linked ? "空闲" : (authenticated ? "已就绪" : "已连接"));
            linkValueView.setTextColor(!linked ? AppUi.DIM : (authenticated ? AppUi.ACCENT : AppUi.TEXT));
        }
        if (authValueView != null) {
            authValueView.setText(authenticated ? "PASS" : (identity != null ? "待配对" : "—"));
            authValueView.setTextColor(authenticated ? AppUi.ACCENT
                    : (identity != null ? AppUi.WARN : AppUi.DIM));
        }

        boolean busy = otaInProgress;
        if (scanButton != null) scanButton.setEnabled(!linked && !busy);
        if (allDeviceButton != null) allDeviceButton.setEnabled(!busy);
        if (pairButton != null) {
            pairButton.setEnabled(linked && !authenticated && identity != null && !busy && !pairingInProgress);
        }
        if (disconnectButton != null) disconnectButton.setEnabled(linked && !busy);
        if (disPickButton != null) disPickButton.setEnabled(!busy);
        if (tftPickButton != null) tftPickButton.setEnabled(!busy);
        if (disWriteButton != null) disWriteButton.setEnabled(authenticated && disFirmware != null && !busy);
        if (tftWriteButton != null) tftWriteButton.setEnabled(authenticated && tftFirmware != null && !busy);
        if (rescueStartButton != null) rescueStartButton.setEnabled(!busy && !rescueActive);
        if (rescuePickButton != null) rescuePickButton.setEnabled(!busy);
        if (rescueStopButton != null) {
            rescueStopButton.setEnabled(currentOtaIsTft && busy && !tftStopRequested);
        }
        if (rescueSnInput != null) rescueSnInput.setEnabled(!busy && !rescueActive);
        renderHits();
    }

    // ------------------------------------------------------------ client events

    @Override public void onStatus(String message) {
        runOnUiThread(() -> status(message));
    }

    @Override public void onLog(String message) {
        runOnUiThread(() -> {
            log("· " + message);
        });
    }

    @Override public void onIdentity(VehicleBleClient.Identity value) {
        runOnUiThread(() -> {
            identity = value;
            connectedSerial = value.serial;
            log("\n[IDENTITY] sn=" + value.serial
                    + " model=" + VehicleModelCatalog.displayName(modelSource())
                    + " saved_key=" + value.savedKey
                    + " auth_param=" + (value.authParameter == null ? 0 : value.authParameter.length) + "B");
            updateConnectionUi(true);

            if (rescueActive && connectionIsRescue) {
                if (rescueSn != null && !rescueSn.equals(value.serial)) {
                    abortRescue("SN 不匹配：连接到的设备是 " + value.serial + "，已停止救砖。");
                    return;
                }
                if (client.isAuthenticated()) {
                    beginRescueFlash();
                    return;
                }
                // 救砖和正常刷写共用同一套认证：本机有可用密钥就先免按键，失败再回落按键配对。
                // 救砖场景本来就没屏可看，能省一次按键就少一次卡住的机会。
                // 这里不看「密钥复用」总开关：开关管的是刷写页要不要自动复用钥，
                // 救砖用的是你手填进这台车的那把，关掉开关不该让手填的密钥失效。
                if (trySavedKey(value)) {
                    log("[RESCUE] 走本机密钥免按键认证 sn=" + value.serial);
                    return;
                }
                status("已识别 " + value.serial + " · 正在自动配对…");
                beginRescuePairing();
                return;
            }
            if (connectionIsRescue) {
                // 救砖链路但不满足救砖条件：不往刷写流程里塞
                return;
            }
            if (pairingInProgress) {
                status("已读取车辆身份，等待按键确认…");
                return;
            }
            if (AdvancedOptions.pairKeyReuse(this) && trySavedKey(value)) {
                return;
            }
            status("开始配对 · 请在 60 秒内按下车辆按键");
            executePairing();
        });
    }

    @Override public void onAuthenticated() {
        runOnUiThread(() -> {
            pairingInProgress = false;
            connectRetries = 0;
            rememberPairedDevice();
            updateConnectionUi(true);
            log("\n[AUTH] ok · DIS + TFT ready");
            if (rescueActive && connectionIsRescue) {
                beginRescueFlash();
                return;
            }
            status("认证成功 · 可写入 DIS / TFT 固件");
        });
    }

    @Override public void onDisconnected(String reason) {
        runOnUiThread(() -> {
            boolean hadIdentity = identity != null;
            boolean wasRescueLink = connectionIsRescue;
            boolean wasWifi = wifiOtaInProgress;
            if (!wasWifi) otaInProgress = false;
            connectedAddress = null;
            connectedName = null;
            connectedSerial = null;
            identity = null;
            connectionIsRescue = false;
            pairingInProgress = false;
            tftStopRequested = false;
            boolean stoppedByUser = userStopRequested;
            userStopRequested = false;
            wifiStopRequested = false;
            if (stoppedByUser) {
                rescueActive = false;
            } else if (rescueActive && !otaInProgress) {
                rescueActive = false;
                status("救砖已中断：" + reason);
            }
            updateConnectionUi(false);
            log("[LINK] closed " + reason);
            // 首次连接常被系统 BLE 栈/车辆侧提前掐断，未拿到身份时自动重连一次到两次
            if (!stoppedByUser && !suppressReconnect && !hadIdentity && !wasWifi
                    && lastConnectHit != null && connectRetries < 2) {
                connectRetries++;
                status("首次连接中断（" + reason + "）· 正在自动重连…");
                log("[LINK] retry connect #" + connectRetries);
                final ScanHit target = lastConnectHit;
                handler.postDelayed(() -> {
                    if (otaInProgress || lastConnectHit == null) return;
                    connectTo(target, wasRescueLink);
                }, 350L);
            }
            if (stoppedByUser) {
                finishOtaProgress(false, "已按要求停止 · 已通知仪表退出刷写");
                status("写入已停止 · 仪表需重新刷入完整固件");
            } else {
                if (!wasWifi) status(reason);
                if (progressBlock != null && !wasWifi) progressBlock.setVisibility(View.GONE);
            }
        });
    }

    // ------------------------------------------------------------------ helpers

    private static void noChevron(LabActionButton button) {
        button.setCompoundDrawablesWithIntrinsicBounds(0, 0, 0, 0);
    }

    @Override protected void onResume() {
        super.onResume();
        if (pendingLocalFirmware != null) {
            String name = pendingLocalFirmware;
            boolean tft = pendingLocalFirmwareTft;
            pendingLocalFirmware = null;
            java.io.File file = FirmwareRepository.file(this, name);
            if (file.isFile()) {
                loadLocalFirmware(tft, false, file);
            } else {
                status("固件不存在，可能已被清理：" + name);
            }
        }
        VehicleModelCatalog.load(this);
        refreshDownloadedIfChanged();
        syncHeroKeySwitchFromPrefs();
        updateConnectionUi(client.isAuthenticated());
        refreshUpdateBadge();
        UpdateInstaller.resumePending(this);
    }

    /** 已下载固件没变化就不重建列表，避免每次回到首页把滚动位置顶回顶部。 */
    private void refreshDownloadedIfChanged() {
        java.util.List<java.io.File> files = FirmwareRepository.downloaded(this);
        StringBuilder builder = new StringBuilder();
        for (java.io.File file : files) {
            builder.append(file.getName()).append(':').append(file.length()).append(';');
        }
        String signature = builder.toString();
        if (signature.equals(downloadedSignature)) return;
        downloadedSignature = signature;
        renderDownloaded();
        renderDownloadedInto(rescueDownloadedHost, true);
    }

    @Override protected void onStop() {
        RunLog.saveToDisk(this);
        super.onStop();
    }

    @Override protected void onPause() {
        persistRescueSerial();
        RawBleLog.flush();
        super.onPause();
    }

    private void persistRescueSerial() {
        if (rescueSnInput == null) return;
        String value = rescueSnInput.getText().toString().trim().toUpperCase(Locale.US);
        if (value.isEmpty()) {
            prefs().edit().remove(PREF_RESCUE_SN).apply();
        } else {
            prefs().edit().putString(PREF_RESCUE_SN, value).apply();
        }
    }

    private SharedPreferences prefs() {
        return getSharedPreferences(PREFS, MODE_PRIVATE);
    }

    private void status(String message) {
        if (statusLineView != null) statusLineView.setText(message);
    }

    private void log(String line) {
        RunLog.add(this, line);
    }

    private void showManual() {
        new AppDialog.Builder(this)
                .setTitle("使用流程")
                .setMessage("1  打开车辆电源，手机靠近仪表\n"
                        + "2  扫描附近车辆，选择广播名（SN）\n"
                        + "3  配对：连上后自动进行，60 秒内按下车辆按键\n"
                        + "4  选择自备 .bin，确认后写入\n\n"
                        + "DIS 只走蓝牙；TFT 可选 Wi-Fi 高速或蓝牙兼容模式，Wi-Fi 失败会自动提示回退。")
                .setPositiveButton("知道了", null)
                .show();
    }

    /** 系统蓝牙是否可用；不可用就提示，不把界面卡进「进行中」。 */
    private boolean bluetoothReady() {
        android.bluetooth.BluetoothAdapter adapter = android.bluetooth.BluetoothAdapter.getDefaultAdapter();
        if (adapter == null || !adapter.isEnabled()) {
            status("请先打开系统蓝牙。");
            return false;
        }
        return true;
    }

    /**
     * 兜底：写入/救砖状态点亮后 1.5 秒，如果既没有链路也没有真正的传输在跑，
     * 就把按钮状态放回来，避免一直灰着。
     */
    private void armStallWatchdog() {
        handler.removeCallbacks(stallWatchdog);
        handler.postDelayed(stallWatchdog, 1500);
    }

    private final Runnable stallWatchdog = () -> {
        if (client == null) return;
        if (pairingInProgress || scanning) return;
        if (connectedAddress != null) return;
        if (client.isOtaInProgress() || wifiOtaInProgress) return;
        if (client.isAuthenticated()) return;
        boolean changed = false;
        if (otaInProgress) {
            otaInProgress = false;
            changed = true;
        }
        if (rescueActive) {
            rescueActive = false;
            changed = true;
        }
        if (!changed) return;
        updateConnectionUi(false);
        status("没连上车辆，已恢复可操作状态");
        log("[STATE] 1.5s 未建立链路，写入/救砖状态已复位");
    };

    private boolean hasBlePermissions() {
        for (String permission : blePermissions()) {
            if (checkSelfPermission(permission) != PackageManager.PERMISSION_GRANTED) return false;
        }
        return true;
    }

    private static String[] blePermissions() {
        if (Build.VERSION.SDK_INT >= 31) {
            return new String[]{Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_CONNECT};
        }
        return new String[]{Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION};
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(requestCode, permissions, results);
        if (requestCode == REQ_BLE_PERMISSIONS) {
            if (pendingRescueStart) {
                pendingRescueStart = false;
                if (hasBlePermissions()) {
                    startRescue();
                } else {
                    status("缺少蓝牙权限，无法救砖。");
                }
                return;
            }
            if (hasBlePermissions()) {
                startScan(activeScanUnfiltered);
            } else {
                status("缺少蓝牙权限，无法扫描。");
            }
            return;
        }
        if (requestCode == REQ_WIFI_PERMISSION) {
            boolean granted = results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED;
            byte[] firmware = pendingWifiFirmware;
            String name = pendingWifiFileName;
            pendingWifiFirmware = null;
            pendingWifiFileName = null;
            if (firmware == null) return;
            otaInProgress = true;
            wifiStopRequested = false;
            updateConnectionUi(true);
            if (granted) {
                startTftWifiOta(firmware, name);
            } else {
                status("未授权 Wi-Fi，改走蓝牙写入。");
                startTftOta(firmware, name);
            }
        }
    }

    private String queryDisplayName(Uri uri) {
        try (Cursor cursor = getContentResolver().query(uri, null, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int index = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (index >= 0) {
                    String name = cursor.getString(index);
                    if (!TextUtils.isEmpty(name)) return name;
                }
            }
        } catch (Exception ignored) {
        }
        String fallback = uri.getLastPathSegment();
        return TextUtils.isEmpty(fallback) ? "firmware.bin" : fallback;
    }

    private byte[] readAll(Uri uri) throws IOException {
        try (InputStream input = getContentResolver().openInputStream(uri)) {
            if (input == null) throw new IOException("无法打开文件");
            ByteArrayOutputStream output = new ByteArrayOutputStream();
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = input.read(buffer)) != -1) {
                output.write(buffer, 0, read);
            }
            return output.toByteArray();
        }
    }

    private static String sha256(byte[] data) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(data);
        StringBuilder builder = new StringBuilder();
        for (byte value : digest) builder.append(String.format(Locale.US, "%02x", value));
        return builder.toString();
    }

    private static String shortSha(String sha) {
        if (sha == null) return "—";
        return sha.substring(0, 12) + "…" + sha.substring(sha.length() - 6);
    }

    private static String sizeLabel(int bytes) {
        if (bytes >= 1024 * 1024) {
            return String.format(Locale.US, "%.2f MB", bytes / 1048576.0);
        }
        if (bytes >= 1024) {
            return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        }
        return bytes + " B";
    }

    private static String maskAddress(String address) {
        if (address == null || address.length() < 5) return "—";
        return "****" + address.substring(address.length() - 5);
    }

    private static String safeMessage(Throwable error) {
        Throwable cause = error;
        while (cause.getCause() != null) cause = cause.getCause();
        return cause.getMessage() == null ? cause.getClass().getSimpleName() : cause.getMessage();
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, value,
                getResources().getDisplayMetrics()));
    }

    @Override protected void onDestroy() {
        FirstRunGate.dismiss();
        RawBleLog.end(this);
        handler.removeCallbacksAndMessages(null);
        if (scanning && scanner != null) {
            try {
                scanner.stopScan(scanCallback);
            } catch (SecurityException ignored) {
            }
        }
        client.close();
        super.onDestroy();
    }

    @Override public void onBackPressed() {
        if (otaInProgress) {
            status("写入进行中，完成后才能退出。");
            return;
        }
        new AppDialog.Builder(this)
                .setTitle("退出控制台")
                .setMessage("断开车辆连接并退出？")
                .setPositiveButton("退出", (dialog, which) -> {
                    client.disconnect();
                    finish();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    /** One discovered peripheral. */
    private static final class ScanHit {
        final BluetoothDevice device;
        final String advertisedName;
        final int rssi;

        ScanHit(BluetoothDevice device, String advertisedName, int rssi) {
            this.device = device;
            this.advertisedName = advertisedName;
            this.rssi = rssi;
        }

        String shortAddress() {
            String address = device.getAddress();
            if (address == null || address.length() < 5) return "****";
            return "****" + address.substring(address.length() - 5);
        }

        boolean isVehicleCandidate() {
            if (advertisedName == null) return false;
            if (advertisedName.startsWith("NBNavi")) return false;
            return VehicleModelCatalog.isKnownSerial(advertisedName)
                    || advertisedName.matches("^0W[A-Z0-9]{12}$");
        }
    }
}
