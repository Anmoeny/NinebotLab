package com.ninebot.lab;

import android.app.Activity;
import android.content.Intent;
import android.net.Uri;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/** 更多 → 运行日志：读 {@link RunLog} 的全局缓冲，实时追加。 */
public final class RunLogActivity extends Activity {

    private TextView subtitleView;
    private TextView logView;
    private ScrollView logScroll;
    private boolean autoScroll = true;
    private LinearLayout exportRow;
    private TextView exportButton;

    private final Runnable refresh = new Runnable() {
        @Override public void run() {
            runOnUiThread(RunLogActivity.this::render);
        }
    };

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window window = getWindow();
        window.setStatusBarColor(AppUi.BG);
        window.setNavigationBarColor(AppUi.BG);
        setContentView(createContentView());
        render();
    }

    @Override protected void onResume() {
        super.onResume();
        RunLog.addListener(refresh);
        render();
        if (exportRow != null) {
            exportRow.setVisibility(AdvancedOptions.rawBle(this) ? View.VISIBLE : View.GONE);
        }
    }

    @Override protected void onPause() {
        RunLog.removeListener(refresh);
        RunLog.flush();
        updateSubtitle();
        super.onPause();
    }

    private int dp(float value) {
        return AppUi.dp(this, value);
    }

    private View createContentView() {
        LinearLayout root = AppUi.column(this);
        root.setBackground(AppUi.backdrop(this));
        root.setPadding(dp(20), dp(14), dp(20), dp(14));

        root.addView(createHeader());
        root.addView(createExportRow());

        LinearLayout card = AppUi.card(this);
        card.setPadding(dp(14), dp(12), dp(14), dp(12));

        logView = AppUi.mono(this, "", 10.5f, AppUi.MUTED);
        logView.setLineSpacing(dp(4), 1f);
        logView.setTextIsSelectable(true);

        logScroll = new ScrollView(this);
        logScroll.setFillViewport(false);
        logScroll.setVerticalScrollBarEnabled(true);
        logScroll.addView(logView, new LinearLayout.LayoutParams(-1, -2));
        card.addView(logScroll, new LinearLayout.LayoutParams(-1, 0, 1f));
        root.addView(card, new LinearLayout.LayoutParams(-1, 0, 1f));
        return root;
    }

    /** 只有打开原始 BLE 抓包开关时，才显示导出入口。 */
    private View createExportRow() {
        exportRow = AppUi.row(this);
        exportRow.setGravity(Gravity.CENTER_VERTICAL);
        exportRow.setPadding(0, 0, 0, dp(10));

        TextView hint = AppUi.mono(this, "", 10, AppUi.DIM);
        hint.setText("BLE 抓包已开启 · data/ble_logs " + RawBleLog.count(this) + "/10 份");
        exportRow.addView(hint, new LinearLayout.LayoutParams(0, -2, 1f));

        exportButton = AppUi.chip(this, "导出 BLE 日志", AppUi.INFO, 0x1F6FD3FF);
        exportButton.setPadding(dp(12), dp(7), dp(12), dp(7));
        exportButton.setOnClickListener(view -> exportBleLogs());
        exportRow.addView(exportButton);

        exportRow.setVisibility(AdvancedOptions.rawBle(this) ? View.VISIBLE : View.GONE);
        return exportRow;
    }

    private void exportBleLogs() {
        RawBleLog.flush();
        List<File> files = RawBleLog.filesForExport(this);
        if (files.isEmpty()) {
            if (subtitleView != null) {
                subtitleView.setText("还没有 BLE 日志 · 断开一次车辆连接后自动生成");
            }
            return;
        }
        if (exportButton != null) exportButton.setEnabled(false);
        new Thread(() -> {
            File target = null;
            String stamp = new SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(new Date());
            try {
                target = new File(ApkFileProvider.exportDir(this), "ble-logs-" + stamp + ".zip");
                try (ZipOutputStream zip = new ZipOutputStream(new FileOutputStream(target))) {
                    byte[] buffer = new byte[8192];
                    for (File file : files) {
                        zip.putNextEntry(new ZipEntry(file.getName()));
                        try (FileInputStream input = new FileInputStream(file)) {
                            int read;
                            while ((read = input.read(buffer)) > 0) zip.write(buffer, 0, read);
                        }
                        zip.closeEntry();
                    }
                }
            } catch (Exception error) {
                target = null;
            }
            final File result = target != null && target.length() > 0 ? target : null;
            runOnUiThread(() -> {
                if (exportButton != null) exportButton.setEnabled(true);
                if (result == null) {
                    if (subtitleView != null) subtitleView.setText("导出失败 · 压缩包是空的，请重试");
                    return;
                }
                if (subtitleView != null) {
                    subtitleView.setText("已导出 " + humanSize(result.length())
                            + " · " + files.size() + " 份会话日志");
                }
                try {
                    Uri uri = ApkFileProvider.shareUri(this, result);
                    Intent intent = new Intent(Intent.ACTION_SEND);
                    intent.setType("application/zip");
                    intent.putExtra(Intent.EXTRA_STREAM, uri);
                    intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                    startActivity(Intent.createChooser(intent, "导出 BLE 日志"));
                } catch (Exception error) {
                    if (subtitleView != null) subtitleView.setText("没有可用的分享入口");
                }
            });
        }, "ble-log-export").start();
    }

    private static String humanSize(long bytes) {
        if (bytes >= 1024 * 1024) return String.format(Locale.US, "%.1f MB", bytes / 1048576.0);
        if (bytes >= 1024) return String.format(Locale.US, "%.1f KB", bytes / 1024.0);
        return bytes + " B";
    }

    private View createHeader() {
        LinearLayout header = AppUi.row(this);
        header.setPadding(0, 0, 0, dp(12));

        UiIconView back = new UiIconView(this, "back", AppUi.TEXT);
        back.setOnClickListener(view -> finish());
        header.addView(back, new LinearLayout.LayoutParams(dp(26), dp(26)));

        LinearLayout titles = AppUi.column(this);
        TextView title = AppUi.text(this, "运行日志", 20, AppUi.TEXT);
        title.setTypeface(AppUi.MEDIUM);
        titles.addView(title);
        subtitleView = AppUi.mono(this, "蓝牙 / 鉴权 / 刷写事件 · 上限 500 行", 10, AppUi.DIM);
        subtitleView.setPadding(0, dp(4), 0, 0);
        titles.addView(subtitleView);
        updateSubtitle();
        LinearLayout.LayoutParams titleParams = new LinearLayout.LayoutParams(0, -2, 1f);
        titleParams.setMargins(dp(12), 0, dp(8), 0);
        header.addView(titles, titleParams);

        TextView clear = AppUi.button(this, "清空", false);
        clear.setOnClickListener(view -> {
            RunLog.clear(this);
            autoScroll = true;
            render();
        });
        header.addView(clear);
        return header;
    }

    private void updateSubtitle() {
        if (subtitleView == null) return;
        subtitleView.setText("蓝牙 / 鉴权 / 刷写事件 · 上限 500 行 · data/logs "
                + RunLog.dumpCount(this) + "/10 个");
    }

    private void render() {
        if (logView == null) return;
        StringBuilder builder = new StringBuilder();
        for (String line : RunLog.snapshot(this)) {
            if (builder.length() > 0) builder.append('\n');
            builder.append(line);
        }
        if (builder.length() == 0) {
            logView.setText("暂无日志 · 连接车辆后这里会出现事件");
            logView.setTextColor(AppUi.DIM);
            return;
        }
        logView.setTextColor(AppUi.MUTED);
        logView.setText(builder.toString());
        if (autoScroll && logScroll != null) {
            logScroll.post(() -> logScroll.fullScroll(View.FOCUS_DOWN));
        }
    }

    @Override public void onBackPressed() {
        finish();
    }
}
