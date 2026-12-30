package com.ninebot.lab;

import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Paint;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * 第三个页面：静态氛围灯工坊。
 * 把上游 NinebotDebug 的氛围灯生成器搬进来——选车型、调三区灯效、打包成可刷写的 DIS 固件。
 */
final class LightingStudioPage {
    /** 油门读数的回调；只在主线程触发。 */
    interface ThrottleSink {
        void onSample(ThrottleLightingProtocol.Inputs inputs);

        void onFailure(String message);
    }

    interface Host {
        void studioStatus(String message);

        /** 读一次 DIS 的 F3 油门原始通道。 */
        void studioReadThrottle(ThrottleSink sink);

        void studioLog(String line);

        /** 直接把这包固件写进 DIS（要求已配对）。 */
        void studioWriteDis(byte[] firmware, String fileName);

        /** 由用户在系统文件选择器里自选导出位置。 */
        void studioExportFirmware(byte[] firmware, String fileName);
    }

    private static final String PREFS = "lighting_studio";

    private final Context context;
    private final Host host;
    private final ScrollView scroll;
    private LightingPreviewView preview;
    private final Map<String, TextView> values = new LinkedHashMap<>();
    private TextView summaryView;
    private TextView modelTagView;
    private TextView baseAssetView;
    private TextView lastWrittenView;

    private final List<LightingFirmwareBuilder.ModelSpec> specs =
            new ArrayList<>(LightingFirmwareBuilder.SPECS);
    private LightingFirmwareBuilder.ModelSpec spec = LightingFirmwareBuilder.SPEC_F2Z_110;
    private LightingStudioConfig config = LightingStudioConfig.defaults();
    private boolean generating;

    private LinearLayout body;
    private TextView probeView;
    private TextView probeButton;
    private final android.os.Handler probeHandler =
            new android.os.Handler(android.os.Looper.getMainLooper());
    private boolean probeRunning;
    private int probeSamples;
    private int probeFailures;
    private long probeStartMs;
    private final int[] probeMin = {Integer.MAX_VALUE, Integer.MAX_VALUE, Integer.MAX_VALUE};
    private final int[] probeMax = {Integer.MIN_VALUE, Integer.MIN_VALUE, Integer.MIN_VALUE};

    LightingStudioPage(Context context, Host host) {
        this.context = context;
        this.host = host;

        scroll = new ScrollView(context);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);
        body = AppUi.column(context);
        body.setPadding(0, AppUi.dp(context, 2), 0, AppUi.dp(context, 20));
        scroll.addView(body);
        renderBody();
    }

    /** 兼容性风险未手动确认时，只渲染说明与确认卡；确认后才展开工坊正文。 */
    private void renderBody() {
        body.removeAllViews();
        values.clear();
        swatches.clear();
        preview = null;
        modelTagView = null;
        baseAssetView = null;
        summaryView = null;
        lastWrittenView = null;
        probeView = null;
        probeButton = null;
        body.addView(createPortNotice());
        body.addView(AppUi.space(context, 10));
        body.addView(createIntroCard());
        body.addView(AppUi.space(context, 10));
        body.addView(createCompatibilityCard());
        body.addView(AppUi.space(context, 10));
        if (!AdvancedOptions.lightingCompatConfirmed(context)) {
            body.addView(createRiskConfirmCard());
            return;
        }

        preview = new LightingPreviewView(context);
        // 车型卡
        LinearLayout modelCard = AppUi.card(context);
        modelCard.setPadding(dp(14), dp(12), dp(14), dp(12));
        TextView modelTitle = AppUi.text(context, "目标车型", 12, AppUi.DIM);
        modelTitle.setTypeface(AppUi.MEDIUM);
        modelCard.addView(modelTitle);
        modelTagView = AppUi.text(context, "", 15, AppUi.TEXT);
        modelTagView.setTypeface(AppUi.MEDIUM);
        modelTagView.setPadding(0, dp(6), 0, 0);
        modelCard.addView(modelTagView);
        baseAssetView = AppUi.mono(context, "", 10.5f, AppUi.DIM);
        baseAssetView.setPadding(0, dp(5), 0, 0);
        modelCard.addView(baseAssetView);
        TextView pickModelBtn = AppUi.button(context, "选择车型", false);
        pickModelBtn.setOnClickListener(view -> pickModel());
        LinearLayout.LayoutParams pickLp = new LinearLayout.LayoutParams(-1, dp(40));
        pickLp.topMargin = dp(10);
        modelCard.addView(pickModelBtn, pickLp);
        body.addView(modelCard);
        body.addView(AppUi.space(context, 10));

        // 预览卡
        LinearLayout previewCard = AppUi.card(context);
        previewCard.setPadding(dp(14), dp(12), dp(14), dp(6));
        TextView previewTitle = AppUi.text(context, "实时预览（近似车端渲染）", 12, AppUi.DIM);
        previewTitle.setTypeface(AppUi.MEDIUM);
        previewCard.addView(previewTitle);
        LinearLayout.LayoutParams previewLp = new LinearLayout.LayoutParams(-1, dp(186));
        previewLp.topMargin = dp(6);
        previewCard.addView(preview, previewLp);
        body.addView(previewCard);
        body.addView(AppUi.space(context, 10));

        // 三区
        body.addView(createZoneCard("P 档 / 低速区", "park"));
        body.addView(AppUi.space(context, 10));
        body.addView(createZoneCard("正常行车区", "ride"));
        body.addView(AppUi.space(context, 10));
        body.addView(createZoneCard("高功率 / 氮气区", "nitro"));
        body.addView(AppUi.space(context, 10));

        // 氮气触发
        body.addView(createNitroCard());
        body.addView(AppUi.space(context, 10));

        // 附加开关
        body.addView(createSwitchCard());
        body.addView(AppUi.space(context, 10));

        // 汇总 + 操作
        LinearLayout actionCard = AppUi.card(context);
        actionCard.setPadding(dp(14), dp(12), dp(14), dp(14));
        TextView actionTitle = AppUi.text(context, "打包与写入", 12, AppUi.DIM);
        actionTitle.setTypeface(AppUi.MEDIUM);
        actionCard.addView(actionTitle);
        summaryView = AppUi.mono(context, "", 11, AppUi.MUTED);
        summaryView.setLineSpacing(dp(4), 1f);
        summaryView.setPadding(0, dp(8), 0, dp(10));
        actionCard.addView(summaryView);

        lastWrittenView = AppUi.mono(context, "", 10.5f, AppUi.DIM);
        lastWrittenView.setPadding(0, 0, 0, dp(8));
        actionCard.addView(lastWrittenView);

        TextView generateBtn = AppUi.button(context, "生成并写入 DIS", true);
        generateBtn.setOnClickListener(view -> generate(true));
        actionCard.addView(generateBtn, new LinearLayout.LayoutParams(-1, dp(46)));
        LinearLayout secondRow = AppUi.row(context);
        TextView exportBtn = AppUi.button(context, "仅导出 .bin", false);
        exportBtn.setOnClickListener(view -> generate(false));
        TextView resetBtn = AppUi.button(context, "恢复默认灯效", false);
        resetBtn.setOnClickListener(view -> {
            config = LightingStudioConfig.defaults();
            save();
            refresh();
            host.studioStatus("已恢复默认灯效参数");
        });
        LinearLayout.LayoutParams halfLp = new LinearLayout.LayoutParams(0, dp(42), 1f);
        halfLp.topMargin = dp(8);
        LinearLayout.LayoutParams halfLp2 = new LinearLayout.LayoutParams(0, dp(42), 1f);
        halfLp2.topMargin = dp(8);
        halfLp2.leftMargin = dp(8);
        secondRow.addView(exportBtn, halfLp);
        secondRow.addView(resetBtn, halfLp2);
        actionCard.addView(secondRow);

        TextView tip = AppUi.text(context,
                "写入后车上灯效没变？把主电池断开 10 秒再上电。车端会把上一轮的运行时灯效留在 SRAM 里，只有彻底断电才会清掉——这也是「第一次有效、之后改了没反应」最常见的原因。",
                10.5f, AppUi.DIM);
        tip.setLineSpacing(dp(3), 1f);
        tip.setPadding(0, dp(10), 0, 0);
        actionCard.addView(tip);
        body.addView(actionCard);

        body.addView(AppUi.space(context, 12));
        body.addView(createThrottleProbe());

        loadForSpec();
    }

    View view() {
        return scroll;
    }

    void onShown() {
        if (preview != null) preview.startAnimation();
        refresh();
    }

    void onHidden() {
        if (preview != null) preview.stopAnimation();
        if (probeRunning) stopProbe("已切走页面，油门读数停止。");
    }

    // ------------------------------------------------------------ cards

    static final String CONFIRM_PHRASE = "我已确认上述风险";

    private static final String UPSTREAM_REPO = "https://github.com/jun231123/NinebotDebug";
    private static final String UPSTREAM_TAG = "v2.9.1-ambient-test";

    /** 顶部移植声明：底包与打包逻辑来自上游，本仓库只做界面与调用适配。 */
    private View createPortNotice() {
        LinearLayout card = AppUi.card(context);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout head = AppUi.row(context);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = AppUi.text(context, "移植声明", 12, AppUi.DIM);
        title.setTypeface(AppUi.MEDIUM);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        head.addView(AppUi.chip(context, "上游 " + UPSTREAM_TAG, AppUi.ACCENT, 0x1FC9F451));
        card.addView(head);

        TextView body = AppUi.text(context,
                "本页的灯效底包、注入载荷与打包逻辑移植自 NinebotDebug（作者：春知寒），"
                        + "九号仪控只做了界面与刷写链路适配，灯效算法与固件偏移均保持上游原样。",
                11.5f, AppUi.MUTED);
        body.setLineSpacing(dp(3), 1f);
        body.setPadding(0, dp(8), 0, 0);
        card.addView(body);

        TextView link = AppUi.mono(context, UPSTREAM_REPO, 11.5f, AppUi.ACCENT);
        link.setPaintFlags(link.getPaintFlags() | Paint.UNDERLINE_TEXT_FLAG);
        link.setPadding(0, dp(8), 0, dp(2));
        link.setClickable(true);
        link.setFocusable(true);
        AppMotion.pressFeedback(link);
        link.setOnClickListener(view -> {
            try {
                context.startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(UPSTREAM_REPO)));
            } catch (Exception failure) {
                host.studioStatus("没有可用的浏览器打开：" + UPSTREAM_REPO);
            }
        });
        card.addView(link);
        return card;
    }

    /**
     * 系列兼容性红线：红底 + 红框，进页面第一眼就能看到。
     * 这段不是客套话——M 系列刷了座桶打不开，N 系列会报锂电池故障，都是实刷踩出来的。
     */
    private View createCompatibilityCard() {
        LinearLayout card = AppUi.column(context);
        card.setPadding(dp(14), dp(13), dp(14), dp(13));
        // 暗红填充 + 更亮的红边框，比普通卡片粗一点，视觉上"跳"出来
        GradientDrawable background = AppUi.shape(context, 0xFF2A1114, 0xFFFF5C5C, 18);
        background.setStroke(AppUi.dp(context, 1.5f), 0xFFFF5C5C);
        card.setBackground(background);

        TextView title = AppUi.text(context, "⚠ 兼容性提示", 14, 0xFFFF6B6B);
        title.setTypeface(AppUi.MEDIUM);
        card.addView(title);

        addCompatibilityLine(card, "F 系列", "理论上通用，刷前仍建议留好原厂恢复包。", 0xFFFFC9C9);
        addCompatibilityLine(card, "M 系列", "不建议刷入 —— 会导致座桶打不开。", 0xFFFFB0B0);
        addCompatibilityLine(card, "N 系列", "请勿刷入 —— 会导致锂电池故障。", 0xFFFF8A8A);

        TextView screen = AppUi.text(context, "仅限半彩屏仪表使用。", 12, 0xFFFF6B6B);
        screen.setTypeface(AppUi.MEDIUM);
        screen.setPadding(0, dp(9), 0, 0);
        card.addView(screen);
        return card;
    }

    /**
     * 风险确认卡：必须手动输入「我已确认上述风险」才展开工坊正文。
     * 输入框禁用长按选择、复制粘贴和输入法建议，防止粘贴绕过。
     */
    private View createRiskConfirmCard() {
        LinearLayout card = AppUi.card(context);
        card.setPadding(dp(14), dp(13), dp(14), dp(14));
        TextView title = AppUi.text(context, "使用前确认", 13, AppUi.ACCENT);
        title.setTypeface(AppUi.MEDIUM);
        card.addView(title);

        TextView bodyText = AppUi.text(context,
                "氛围灯工坊会生成一份改过灯光配置的 DIS 控制器固件并刷写到车上。不同车型、不同固件版本兼容性不一致，"
                        + "刷入后可能灯光异常、控制器不工作甚至无法启动；请在刷写前确认固件与你的车型、硬件版本匹配，并自行备份原厂固件。"
                        + "因使用本功能造成的设备异常、数据丢失或其它损失由使用者自行承担。不确定是否兼容时请勿使用。",
                11.5f, AppUi.MUTED);
        bodyText.setLineSpacing(dp(4), 1f);
        bodyText.setPadding(0, dp(8), 0, 0);
        card.addView(bodyText);

        TextView prompt = AppUi.text(context, "请手动输入「我已确认上述风险」后解锁（不支持复制粘贴）：", 11.5f, AppUi.TEXT);
        prompt.setPadding(0, dp(12), 0, dp(8));
        card.addView(prompt);

        EditText input = new EditText(context) {
            @Override public boolean onTextContextMenuItem(int id) {
                return false;   // 复制 / 剪切 / 粘贴 / 全选一律不响应
            }
        };
        AppUi.input(input);
        input.setSelectAllOnFocus(false);
        input.setTextIsSelectable(false);
        input.setLongClickable(false);
        input.setSingleLine(true);
        input.setHint("在此输入确认文字");
        // 用普通文本类型，输入法才会按用户的默认语言（中文）弹出；密码类型会强制英文键盘
        input.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        input.setTypeface(AppUi.MONO);
        input.setCustomSelectionActionModeCallback(disabledActionMode());
        input.setCustomInsertionActionModeCallback(disabledActionMode());
        card.addView(input, new LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT));

        TextView confirm = AppUi.button(context, "确认并进入工坊", true);
        confirm.setEnabled(false);
        LinearLayout.LayoutParams confirmLp = new LinearLayout.LayoutParams(-1, dp(46));
        confirmLp.topMargin = dp(12);
        card.addView(confirm, confirmLp);

        input.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) { }
            @Override public void afterTextChanged(android.text.Editable s) {
                String text = s == null ? "" : s.toString().trim();
                confirm.setEnabled(CONFIRM_PHRASE.contentEquals(text));
            }
        });
        confirm.setOnClickListener(view -> {
            if (!CONFIRM_PHRASE.contentEquals(String.valueOf(input.getText()).trim())) return;
            AdvancedOptions.setLightingCompatConfirmed(context, true);
            renderBody();
            if (preview != null) preview.startAnimation();
            host.studioStatus("已确认兼容性风险，工坊已解锁");
        });
        return card;
    }

    private static android.view.ActionMode.Callback disabledActionMode() {
        return new android.view.ActionMode.Callback() {
            @Override public boolean onCreateActionMode(android.view.ActionMode mode, android.view.Menu menu) { return false; }
            @Override public boolean onPrepareActionMode(android.view.ActionMode mode, android.view.Menu menu) { return false; }
            @Override public boolean onActionItemClicked(android.view.ActionMode mode, android.view.MenuItem item) { return false; }
            @Override public void onDestroyActionMode(android.view.ActionMode mode) { }
        };
    }

    /** 一行「系列 + 说明」，系列名加粗占固定宽度，右侧说明自动换行。 */
    private void addCompatibilityLine(LinearLayout card, String series, String note, int color) {
        LinearLayout row = AppUi.row(context);
        row.setGravity(Gravity.TOP);
        row.setPadding(0, dp(7), 0, 0);
        TextView name = AppUi.text(context, series, 12, color);
        name.setTypeface(AppUi.MEDIUM);
        row.addView(name, new LinearLayout.LayoutParams(dp(56), -2));
        TextView detail = AppUi.text(context, note, 12, 0xFFE9C9C9);
        detail.setLineSpacing(dp(3), 1f);
        row.addView(detail, new LinearLayout.LayoutParams(0, -2, 1f));
        card.addView(row);
    }

    private View createIntroCard() {
        LinearLayout card = AppUi.card(context);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));
        LinearLayout head = AppUi.row(context);
        head.setGravity(Gravity.CENTER_VERTICAL);
        TextView title = AppUi.text(context, "氛围灯工坊", 16, AppUi.TEXT);
        title.setTypeface(AppUi.MEDIUM);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1f));
        head.addView(AppUi.chip(context, "静态固件版", AppUi.ACCENT, 0x1FC9F451));
        card.addView(head);

        TextView desc = AppUi.text(context, "灯效直接写进 DIS 固件，不占用蓝牙通道，也不改 TFT、电机限速和原厂故障灯/充电灯。", 11.5f, AppUi.MUTED);
        desc.setPadding(0, dp(8), 0, 0);
        desc.setLineSpacing(dp(3), 1f);
        card.addView(desc);

        TextView warn = AppUi.text(context, "⚠ 已实车验证：" + verifiedModelsText()
                + "；其余车型的底包只做过离线仿真，刷写前请确认车型与仪表 RGB 灯条，并留好原厂恢复包。", 11, 0xFFFF7A7A);
        warn.setPadding(0, dp(8), 0, 0);
        warn.setLineSpacing(dp(3), 1f);
        card.addView(warn);
        return card;
    }

    /** 已实车验证的车型名单，从 ModelSpec.verifiedOnVehicle 现算，避免文案写死。 */
    private static String verifiedModelsText() {
        StringBuilder sb = new StringBuilder();
        for (LightingFirmwareBuilder.ModelSpec spec : LightingFirmwareBuilder.SPECS) {
            if (!spec.verifiedOnVehicle) continue;
            if (sb.length() > 0) sb.append("、");
            sb.append(spec.displayName);
        }
        return sb.length() == 0 ? "暂无" : sb.toString();
    }

    private View createZoneCard(String titleText, String key) {
        LinearLayout card = AppUi.card(context);
        card.setPadding(dp(14), dp(12), dp(14), dp(10));
        TextView title = AppUi.text(context, titleText, 13, AppUi.ACCENT);
        title.setTypeface(AppUi.MEDIUM);
        card.addView(title);

        valueRow(card, "灯效模式", key + ".mode", () -> pickMode(key));
        valueRow(card, "频闪 / 交替频率", key + ".freq", () -> pickFreq(key));
        valueRow(card, "呼吸节奏", key + ".breath", () -> pickBreath(key));
        colorRow(card, "主色", key + ".primary", true);
        colorRow(card, "副色", key + ".second", false);
        return card;
    }

    private View createNitroCard() {
        LinearLayout card = AppUi.card(context);
        card.setPadding(dp(14), dp(12), dp(14), dp(10));
        TextView title = AppUi.text(context, "氮气 / 高功率触发", 13, AppUi.ACCENT);
        title.setTypeface(AppUi.MEDIUM);
        card.addView(title);
        valueRow(card, "氮气灯来源", "nitro.source", this::pickNitroSource);
        valueRow(card, "自定义触发方式", "nitro.trigger", this::pickTrigger);
        valueRow(card, "触发阈值", "nitro.threshold", this::pickThreshold);
        valueRow(card, "最低触发车速", "nitro.minspeed", this::pickMinSpeed);
        valueRow(card, "进入确认延时", "nitro.confirm", this::pickConfirmDelay);
        valueRow(card, "退出延时", "nitro.exit", this::pickExitDelay);
        return card;
    }

    private View createSwitchCard() {
        LinearLayout card = AppUi.card(context);
        card.setPadding(dp(14), dp(12), dp(14), dp(10));
        TextView title = AppUi.text(context, "联动与显示", 13, AppUi.ACCENT);
        title.setTypeface(AppUi.MEDIUM);
        card.addView(title);
        valueRow(card, "夜间跟随大灯降亮", "switch.dim", () -> {
            config.followHeadlightDim = !config.followHeadlightDim;
            save();
            refresh();
        });
        valueRow(card, "解除 25 km/h 表显上限", "switch.speed", () -> {
            if (!spec.hasSpeedPatch()) {
                host.studioStatus(spec.displayName + " 没有单独的 25 km/h 表显补丁");
                return;
            }
            config.unlockSpeedDisplay25 = !config.unlockSpeedDisplay25;
            save();
            refresh();
        });
        TextView note = AppUi.text(context, "解 25 只改仪表表显上限，不动电机限速。", 10.5f, AppUi.DIM);
        note.setPadding(0, dp(6), 0, dp(2));
        card.addView(note);
        return card;
    }

    private void valueRow(LinearLayout parent, String title, String key, Runnable action) {
        LinearLayout row = AppUi.row(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(9), 0, dp(9));
        row.setClickable(true);
        row.setFocusable(true);
        AppMotion.pressFeedback(row);
        TextView label = AppUi.text(context, title, 12.5f, AppUi.MUTED);
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView value = AppUi.text(context, "—", 12.5f, AppUi.TEXT);
        value.setTypeface(AppUi.MEDIUM);
        value.setGravity(Gravity.END);
        row.addView(value);
        values.put(key, value);
        row.setOnClickListener(view -> action.run());
        parent.addView(row);
        parent.addView(AppUi.divider(context));
    }

    private void colorRow(LinearLayout parent, String title, String key, boolean primary) {
        LinearLayout row = AppUi.row(context);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(9), 0, dp(9));
        row.setClickable(true);
        row.setFocusable(true);
        AppMotion.pressFeedback(row);
        TextView label = AppUi.text(context, title, 12.5f, AppUi.MUTED);
        row.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView value = AppUi.mono(context, "—", 12, AppUi.TEXT);
        row.addView(value);
        View swatch = new View(context);
        LinearLayout.LayoutParams swatchLp = new LinearLayout.LayoutParams(dp(30), dp(18));
        swatchLp.leftMargin = dp(8);
        row.addView(swatch, swatchLp);
        values.put(key + ".hex", value);
        final String zoneKey = key.contains(".")
                ? key.substring(0, key.indexOf('.')) : key;
        row.setOnClickListener(view -> {
            LightingStudioConfig.Zone zone = zoneOf(zoneKey);
            int current = primary ? zone.primaryRgb : zone.secondRgb;
            new LightingColorSheet(context, current, color -> {
                if (primary) zone.primaryRgb = 0xFF000000 | (color & 0xFFFFFF);
                else zone.secondRgb = 0xFF000000 | (color & 0xFFFFFF);
                save();
                refresh();
            }).show();
        });
        swatches.put(key + ".view", swatch);
        parent.addView(row);
        parent.addView(AppUi.divider(context));
    }

    private final Map<String, View> swatches = new LinkedHashMap<>();

    // ------------------------------------------------------------ pickers

    private void pickModel() {
        CharSequence[] labels = new CharSequence[specs.size()];
        int checked = 0;
        for (int i = 0; i < specs.size(); i++) {
            LightingFirmwareBuilder.ModelSpec item = specs.get(i);
            labels[i] = item.label() + (item.verifiedOnVehicle ? " · 实车已测" : " · 未验证");
            if (item == spec) checked = i;
        }
        new AppDialog.Builder(context)
                .setTitle("选择目标车型")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    dialog.dismiss();
                    spec = specs.get(which);
                    loadForSpec();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void pickMode(String key) {
        LightingStudioConfig.Zone zone = zoneOf(key);
        CharSequence[] labels = "ride".equals(key)
                ? LightingStudioConfig.RIDE_MODE_LABELS
                : LightingStudioConfig.MODE_LABELS;
        // 行车主色如果写「原厂功率变色」，渲染层按常亮处理，避免预览和实车差异过大
        new AppDialog.Builder(context)
                .setTitle("选择灯效模式")
                .setSingleChoiceItems(labels, zone.mode, (dialog, which) -> {
                    dialog.dismiss();
                    zone.mode = which;
                    save();
                    refresh();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void pickFreq(String key) {
        LightingStudioConfig.Zone zone = zoneOf(key);
        CharSequence[] labels = new CharSequence[10];
        for (int i = 0; i < 10; i++) labels[i] = (i + 1) + " Hz";
        new AppDialog.Builder(context)
                .setTitle("频闪 / 交替频率")
                .setSingleChoiceItems(labels, zone.freqHz - 1, (dialog, which) -> {
                    dialog.dismiss();
                    zone.freqHz = which + 1;
                    save();
                    refresh();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void pickBreath(String key) {
        LightingStudioConfig.Zone zone = zoneOf(key);
        new AppDialog.Builder(context)
                .setTitle("呼吸节奏")
                .setSingleChoiceItems(LightingStudioConfig.BREATH_LABELS, zone.breathShift - 1, (dialog, which) -> {
                    dialog.dismiss();
                    zone.breathShift = which + 1;
                    save();
                    refresh();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void pickNitroSource() {
        new AppDialog.Builder(context)
                .setTitle("氮气灯来源")
                .setSingleChoiceItems(LightingStudioConfig.SOURCE_LABELS, config.nitroSource, (dialog, which) -> {
                    dialog.dismiss();
                    config.nitroSource = which;
                    save();
                    refresh();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void pickTrigger() {
        new AppDialog.Builder(context)
                .setTitle("自定义触发方式")
                .setSingleChoiceItems(LightingStudioConfig.TRIGGER_LABELS, config.customTriggerType, (dialog, which) -> {
                    dialog.dismiss();
                    config.customTriggerType = which;
                    save();
                    refresh();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void pickThreshold() {
        List<String> labels = new ArrayList<>();
        List<Integer> powers = new ArrayList<>();
        if (config.customTriggerType == LightingStudioConfig.TRIGGER_FIXED_KW) {
            int[] watts = {500, 800, 1000, 1200, 1500, 1800, 2000, 2500, 3000, 3500, 4000, 5000, 6000, 8000};
            for (int watt : watts) {
                labels.add(String.format(Locale.US, "%.1f kW", watt / 1000.0));
                powers.add(watt);
            }
        } else {
            int step = config.customTriggerType == LightingStudioConfig.TRIGGER_PEAK_PCT ? 10 : 5;
            for (int pct = step; pct <= 100; pct += step) {
                labels.add(pct + " %");
                powers.add(pct);
            }
        }
        int current = config.customTriggerType == LightingStudioConfig.TRIGGER_FIXED_KW
                ? indexOf(powers, config.powerKwWatts)
                : config.customTriggerType == LightingStudioConfig.TRIGGER_PEAK_PCT
                ? indexOf(powers, config.peakPercent)
                : indexOf(powers, config.throttlePercent);
        new AppDialog.Builder(context)
                .setTitle("触发阈值")
                .setSingleChoiceItems(labels.toArray(new CharSequence[0]), Math.max(0, current), (dialog, which) -> {
                    dialog.dismiss();
                    int value = powers.get(which);
                    if (config.customTriggerType == LightingStudioConfig.TRIGGER_FIXED_KW) config.powerKwWatts = value;
                    else if (config.customTriggerType == LightingStudioConfig.TRIGGER_PEAK_PCT) config.peakPercent = value;
                    else config.throttlePercent = value;
                    save();
                    refresh();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void pickMinSpeed() {
        int[] speeds = {0, 1000, 3000, 5000, 8000, 10000, 15000, 20000, 25000, 30000, 40000};
        CharSequence[] labels = new CharSequence[speeds.length];
        int checked = 0;
        for (int i = 0; i < speeds.length; i++) {
            labels[i] = speeds[i] == 0 ? "不限速" : String.format(Locale.US, "≥ %.0f km/h", speeds[i] / 1000.0);
            if (speeds[i] == config.minSpeedMkmh) checked = i;
        }
        new AppDialog.Builder(context)
                .setTitle("最低触发车速")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    dialog.dismiss();
                    config.minSpeedMkmh = speeds[which];
                    save();
                    refresh();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void pickConfirmDelay() {
        int[] options = LightingStudioConfig.CONFIRM_DELAY_OPTIONS;
        CharSequence[] labels = new CharSequence[options.length];
        int checked = 0;
        for (int i = 0; i < options.length; i++) {
            labels[i] = options[i] + " ms";
            if (options[i] == config.confirmDelayMs) checked = i;
        }
        new AppDialog.Builder(context)
                .setTitle("进入确认延时")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    dialog.dismiss();
                    config.confirmDelayMs = options[which];
                    save();
                    refresh();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void pickExitDelay() {
        int[] options = LightingStudioConfig.EXIT_DELAY_OPTIONS;
        CharSequence[] labels = new CharSequence[options.length];
        int checked = 0;
        for (int i = 0; i < options.length; i++) {
            labels[i] = options[i] + " ms";
            if (options[i] == config.exitDelayMs) checked = i;
        }
        new AppDialog.Builder(context)
                .setTitle("退出延时")
                .setSingleChoiceItems(labels, checked, (dialog, which) -> {
                    dialog.dismiss();
                    config.exitDelayMs = options[which];
                    save();
                    refresh();
                })
                .setNegativeButton("取消", null)
                .show();
    }

    // ------------------------------------------------------------ state

    private LightingStudioConfig.Zone zoneOf(String key) {
        if ("park".equals(key)) return config.park;
        if ("ride".equals(key)) return config.ride;
        return config.nitro;
    }

    private static int indexOf(List<Integer> list, int value) {
        for (int i = 0; i < list.size(); i++) {
            if (list.get(i) == value) return i;
        }
        return 0;
    }

    private void loadForSpec() {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        config = LightingStudioConfig.deserialize(prefs.getString("cfg_" + spec.id, null));
        if (!spec.hasSpeedPatch()) config.unlockSpeedDisplay25 = false;
        refresh();
    }

    private void save() {
        config.sanitize();
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString("cfg_" + spec.id, config.serialize())
                .apply();
    }

    private void refresh() {
        if (modelTagView == null || summaryView == null || preview == null) return;  // 尚未通过风险确认，页面正文没构建
        config.sanitize();
        modelTagView.setText(spec.label() + (spec.verifiedOnVehicle ? " · 实车已测" : " · 未验证"));
        boolean hasBase = LightingFirmwareBuilder.hasBaseAsset(context, spec);
        String shared = spec.sharedBaseNote();
        baseAssetView.setText(hasBase
                ? "底包已内置 · " + spec.containerLabel + " · " + (spec.encryptedSize / 1024) + " KB"
                + (shared == null ? "" : "\n" + shared)
                : "底包缺失 · 该车型暂不可打包");

        setValue("park.mode", LightingStudioConfig.MODE_LABELS[config.park.mode]);
        setValue("park.freq", config.park.freqHz + " Hz");
        setValue("park.breath", LightingStudioConfig.BREATH_LABELS[config.park.breathShift - 1]);
        setValue("ride.mode", LightingStudioConfig.RIDE_MODE_LABELS[config.ride.mode]);
        setValue("ride.freq", config.ride.freqHz + " Hz");
        setValue("ride.breath", LightingStudioConfig.BREATH_LABELS[config.ride.breathShift - 1]);
        setValue("nitro.mode", LightingStudioConfig.MODE_LABELS[config.nitro.mode]);
        setValue("nitro.freq", config.nitro.freqHz + " Hz");
        setValue("nitro.breath", LightingStudioConfig.BREATH_LABELS[config.nitro.breathShift - 1]);
        setValue("nitro.source", LightingStudioConfig.SOURCE_LABELS[config.nitroSource]);
        setValue("nitro.trigger", LightingStudioConfig.TRIGGER_LABELS[config.customTriggerType]);
        setValue("nitro.threshold", config.triggerText());
        setValue("nitro.minspeed", config.minSpeedMkmh == 0
                ? "不限速" : String.format(Locale.US, "≥ %.1f km/h", config.minSpeedMkmh / 1000.0));
        setValue("nitro.confirm", config.confirmDelayMs + " ms");
        setValue("nitro.exit", config.exitDelayMs + " ms");
        setValue("switch.dim", config.followHeadlightDim ? "已开启 · 跟随大灯 50%" : "始终 100%");
        setValue("switch.speed", spec.hasSpeedPatch()
                ? (config.unlockSpeedDisplay25 ? "已解除" : "保留原厂上限")
                : "本机型无该补丁");

        applyColor("park.primary", config.park.primaryRgb);
        applyColor("park.second", config.park.secondRgb);
        applyColor("ride.primary", config.ride.primaryRgb);
        applyColor("ride.second", config.ride.secondRgb);
        applyColor("nitro.primary", config.nitro.primaryRgb);
        applyColor("nitro.second", config.nitro.secondRgb);

        if (lastWrittenView != null) {
            String last = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                    .getString("last_" + spec.id, null);
            lastWrittenView.setText(last == null
                    ? "本机型还没从这个页面写入过"
                    : "上次写入指纹：" + last + (last.equals(config.fingerprint()) ? "（与当前配置相同）" : "（与当前配置不同）"));
        }
        summaryView.setText("预计文件名：" + config.suggestedFileName(spec)
                + "\n\n" + config.summaryText(spec));
        preview.setConfig(config);
    }

    private void applyColor(String key, int rgb) {
        TextView hex = values.get(key + ".hex");
        if (hex != null) hex.setText(String.format("#%06X", rgb & 0xFFFFFF));
        View view = swatches.get(key + ".view");
        if (view != null) {
            view.setBackground(AppUi.shape(context, 0xFF000000 | (rgb & 0xFFFFFF), AppUi.BORDER, 6));
        }
    }

    private void setValue(String key, String text) {
        TextView view = values.get(key);
        if (view != null) view.setText(text);
    }

    private void generate(boolean write) {
        if (generating) {
            host.studioStatus("上一包还在打包，请稍候");
            return;
        }
        if (!LightingFirmwareBuilder.hasBaseAsset(context, spec)) {
            host.studioStatus("缺少 " + spec.displayName + " 的灯效底包，无法打包");
            return;
        }
        final LightingFirmwareBuilder.ModelSpec target = spec;
        final LightingStudioConfig snapshot = LightingStudioConfig.deserialize(config.serialize());
        final String fileName = snapshot.suggestedFileName(target);
        generating = true;
        host.studioStatus("正在打包 " + target.displayName + " 灯效固件 · 指纹 " + snapshot.fingerprint() + "…");
        host.studioLog("[LIGHT] build begin model=" + target.id + " cfg=" + snapshot.serialize());
        new Thread(() -> {
            try {
                byte[] firmware = LightingFirmwareBuilder.build(context, target, snapshot);
                host.studioLog("[LIGHT] build ok size=" + firmware.length + " name=" + fileName);
                if (write) {
                    context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                            .edit().putString("last_" + target.id, snapshot.fingerprint()).apply();
                    host.studioWriteDis(firmware, fileName);
                }
                else host.studioExportFirmware(firmware, fileName);
            } catch (Exception failure) {
                String message = failure.getMessage() == null ? failure.toString() : failure.getMessage();
                host.studioLog("[LIGHT] build failed: " + message);
                host.studioStatus("打包失败：" + message);
            } finally {
                generating = false;
            }
        }, "lighting-build").start();
    }

    // ------------------------------------------------------------ 油门读数（实验）

    private View createThrottleProbe() {
        LinearLayout card = AppUi.card(context);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));

        TextView title = AppUi.text(context, "油门读数（实验）", 12, AppUi.DIM);
        title.setTypeface(AppUi.MEDIUM);
        card.addView(title);

        TextView desc = AppUi.label(context,
                "直接向 DIS 要三路原始油门值，用来判断哪一路真的跟着油门走：先怠速几秒，再拧到全油门。需要车上固件带 F3 油门通道，没有这条通道会连续报超时。");
        desc.setPadding(0, dp(6), 0, dp(8));
        card.addView(desc);

        probeView = AppUi.mono(context, "未开始", 10.5f, AppUi.MUTED);
        probeView.setLineSpacing(dp(4), 1f);
        probeView.setPadding(0, 0, 0, dp(10));
        card.addView(probeView);

        probeButton = AppUi.button(context, "开始油门读数", false);
        probeButton.setOnClickListener(view -> toggleProbe());
        card.addView(probeButton, new LinearLayout.LayoutParams(-1, dp(42)));
        return card;
    }

    private void toggleProbe() {
        if (probeRunning) {
            stopProbe("已停止油门读数。");
            return;
        }
        if (generating) {
            host.studioStatus("正在打包灯效，稍后再读油门");
            return;
        }
        probeSamples = 0;
        probeFailures = 0;
        probeStartMs = System.currentTimeMillis();
        for (int i = 0; i < 3; i++) {
            probeMin[i] = Integer.MAX_VALUE;
            probeMax[i] = Integer.MIN_VALUE;
        }
        probeRunning = true;
        probeButton.setText("停止油门读数");
        probeView.setText("正在读数…");
        host.studioLog("[THR] probe start");
        tickProbe();
    }

    private void tickProbe() {
        if (!probeRunning) return;
        host.studioReadThrottle(new ThrottleSink() {
            @Override public void onSample(ThrottleLightingProtocol.Inputs inputs) {
                if (!probeRunning) return;
                probeFailures = 0;
                probeSamples++;
                int[] raw = {inputs.mcuHandle, inputs.localHandleAd, inputs.vcuCanHandleAd};
                for (int i = 0; i < 3; i++) {
                    if (probeMin[i] > raw[i]) probeMin[i] = raw[i];
                    if (probeMax[i] < raw[i]) probeMax[i] = raw[i];
                }
                renderProbe(inputs, raw);
                probeHandler.postDelayed(LightingStudioPage.this::tickProbe, 120L);
            }

            @Override public void onFailure(String message) {
                if (!probeRunning) return;
                probeFailures++;
                if (probeFailures >= 3) {
                    stopProbe("读不到油门通道：" + message
                            + "\n说明这版 DIS 固件没有 F3 油门通道；灯效固件内部仍可按 0x44 取到油门百分比。");
                    host.studioLog("[THR] probe failed: " + message);
                    return;
                }
                probeView.setText("第 " + probeFailures + " 次读取失败：" + message + "\n继续重试…");
                probeHandler.postDelayed(LightingStudioPage.this::tickProbe, 300L);
            }
        });
    }

    private void stopProbe(String message) {
        probeRunning = false;
        probeHandler.removeCallbacksAndMessages(null);
        probeButton.setText("开始油门读数");
        if (message != null) probeView.setText(message);
        host.studioLog("[THR] probe stop samples=" + probeSamples);
    }

    private void renderProbe(ThrottleLightingProtocol.Inputs inputs, int[] raw) {
        long elapsed = (System.currentTimeMillis() - probeStartMs) / 1000L;
        StringBuilder text = new StringBuilder();
        text.append("已采样 ").append(probeSamples).append(" 次 · ").append(elapsed).append(" s\n");
        text.append("A  mcu_handle      ").append(pad5(raw[0])).append("   ").append(percent(0, raw[0])).append('\n');
        text.append("B  handle_ad_raw   ").append(pad5(raw[1])).append("   ").append(percent(1, raw[1])).append('\n');
        text.append("C  vcu_can_ad      ").append(pad5(raw[2])).append("   ").append(percent(2, raw[2])).append('\n');
        text.append("VCU 5V 参考          ").append(inputs.vcu5vAd).append('\n');
        text.append("百分比按本次采样到的最小/最大值换算，拧满一次才有意义。");
        probeView.setText(text.toString());
    }

    private String percent(int index, int value) {
        int span = probeMax[index] - probeMin[index];
        if (span < 8) return "-- %";
        int pct = (int) (((long) (value - probeMin[index]) * 100) / span);
        if (pct < 0) pct = 0;
        if (pct > 100) pct = 100;
        return pct + " %";
    }

    private String pad5(int value) {
        String raw = Integer.toString(value);
        StringBuilder builder = new StringBuilder();
        for (int i = raw.length(); i < 5; i++) builder.append(' ');
        return builder.append(raw).toString();
    }

    private int dp(int value) {
        return AppUi.dp(context, value);
    }
}
