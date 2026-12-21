package com.ninebot.lab;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** 更多：导航到固件下载、车型过滤列表与关于。 */
public final class MoreActivity extends Activity {

    private View aboutDot;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        VehicleModelCatalog.load(this);
        Window window = getWindow();
        window.setStatusBarColor(AppUi.BG);
        window.setNavigationBarColor(AppUi.BG);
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
        body.setPadding(0, dp(2), 0, dp(20));

        LinearLayout card = AppUi.card(this);
        card.setPadding(dp(4), dp(4), dp(4), dp(4));
        card.addView(navRow("download", "固件下载",
                "上游 assets · 保存到 data/firmware",
                FirmwareDownloadActivity.class));
        card.addView(dividerRow());
        card.addView(navRow("info", "运行日志",
                "蓝牙 / 鉴权 / 刷写事件 · 可清空",
                RunLogActivity.class));
        card.addView(dividerRow());
        card.addView(navRow("bluetooth", "BLE 调试台",
                "读寄存器 · 手工发帧 · 报文手册",
                BleConsoleActivity.class));
        card.addView(dividerRow());
        card.addView(navRow("firmware", "过滤车型列表",
                "内置表 + 本地表 · 加入 / 移除车型",
                ModelFilterActivity.class));
        card.addView(dividerRow());
        card.addView(navRow("settings", "高级设置",
                "原始 BLE 抓包 · 诊断开关",
                AdvancedSettingsActivity.class));
        card.addView(dividerRow());
        View aboutRow = navRow("info", "关于",
                "版本信息 · README · 检查更新",
                AboutActivity.class, UpdateChecker.hasBadge(this));
        aboutDot = aboutRow.findViewWithTag("badge");
        card.addView(aboutRow);
        body.addView(card);

        body.addView(AppUi.space(this, 14));
        TextView note = AppUi.mono(this,
                "本地车型表：data/" + VehicleModelCatalog.STORE_NAME + "\n下载固件：data/firmware", 10, AppUi.DIM);
        note.setPadding(dp(4), 0, 0, 0);
        body.addView(note);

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
        TextView title = AppUi.text(this, "更多", 16, AppUi.TEXT);
        title.setTypeface(AppUi.MEDIUM);
        titles.addView(title);
        TextView subtitle = AppUi.label(this, "DEBUG TOOL · MODEL FILTER · ABOUT");
        subtitle.setPadding(0, dp(3), 0, 0);
        titles.addView(subtitle);
        header.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));

        header.addView(AppUi.mono(this, "v" + BuildConfig.VERSION_NAME, 10, AppUi.DIM));
        return header;
    }

    private View navRow(String icon, String title, String subtitle, Class<?> target) {
        return navRow(icon, title, subtitle, target, false);
    }

    private View navRow(String icon, String title, String subtitle, Class<?> target, boolean badge) {
        LinearLayout row = AppUi.row(this);
        row.setPadding(dp(14), dp(15), dp(12), dp(15));
        row.setClickable(true);
        row.setFocusable(true);
        row.setBackground(AppUi.shape(this, AppUi.SURFACE, 0, 12));
        AppMotion.pressFeedback(row);

        UiIconView glyph = new UiIconView(this, icon, AppUi.TEXT);
        row.addView(glyph, new LinearLayout.LayoutParams(dp(22), dp(22)));

        LinearLayout texts = AppUi.column(this);
        texts.setPadding(dp(13), 0, 0, 0);
        TextView titleView = AppUi.text(this, title, 15, AppUi.TEXT);
        titleView.setTypeface(AppUi.MEDIUM);
        texts.addView(titleView);
        TextView subtitleView = AppUi.mono(this, subtitle, 10, AppUi.DIM);
        subtitleView.setPadding(0, dp(4), 0, 0);
        texts.addView(subtitleView);
        row.addView(texts, new LinearLayout.LayoutParams(0, -2, 1f));

        if (badge) {
            View dot = new View(this);
            dot.setTag("badge");
            dot.setBackground(AppUi.dot(this, AppUi.ERROR));
            LinearLayout.LayoutParams dotParams = new LinearLayout.LayoutParams(dp(7), dp(7));
            dotParams.setMargins(0, 0, dp(8), 0);
            dotParams.gravity = android.view.Gravity.CENTER_VERTICAL;
            row.addView(dot, dotParams);
        }

        UiIconView chevron = new UiIconView(this, "next", AppUi.DIM);
        row.addView(chevron, new LinearLayout.LayoutParams(dp(18), dp(18)));

        row.setOnClickListener(view -> startActivity(new Intent(this, target)));
        return row;
    }

    @Override protected void onResume() {
        super.onResume();
        if (aboutDot != null) {
            aboutDot.setVisibility(UpdateChecker.hasBadge(this) ? View.VISIBLE : View.GONE);
        }
        UpdateInstaller.resumePending(this);
    }

    private View dividerRow() {
        View divider = new View(this);
        divider.setBackgroundColor(AppUi.BORDER);
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(1));
        params.setMargins(dp(14), 0, dp(14), 0);
        divider.setLayoutParams(params);
        return divider;
    }
}
