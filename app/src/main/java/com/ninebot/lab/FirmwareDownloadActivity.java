package com.ninebot.lab;

import android.app.Activity;
import android.app.AlertDialog;
import android.os.Bundle;
import android.view.Gravity;
import android.view.MotionEvent;
import android.view.View;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 固件下载：列出上游仓库 assets 里的 .bin，按需下载到 data 目录。 */
public final class FirmwareDownloadActivity extends Activity {
    /** 可视高度按手机剩余的列表区来，条目全部列出、框内滚动。 */

    private LinearLayout listHost;
    private TextView hintView;
    private TextView statusView;
    private static final int MAX_PARALLEL = 3;
    private static final int MAX_TASK_ROWS = 3;

    private final Map<String, TextView> chips = new HashMap<>();
    private final Map<String, Integer> progress = new ConcurrentHashMap<>();
    private final Map<String, View> taskRows = new HashMap<>();
    private final Map<String, UiProgressView> taskBars = new HashMap<>();
    private final Map<String, TextView> taskPercents = new HashMap<>();
    private android.widget.ScrollView taskScroll;
    private LinearLayout taskHost;
    private LinearLayout taskCard;
    private TextView taskTitle;
    private boolean loading;
    private TextView subtitleView;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window window = getWindow();
        window.setStatusBarColor(AppUi.BG);
        window.setNavigationBarColor(AppUi.BG);
        setContentView(createContentView());
        List<FirmwareRepository.Entry> cached = FirmwareRepository.cached(this);
        renderList(cached);
        if (cached.isEmpty()) {
            refresh(true);
        } else {
            status("已缓存 " + cached.size() + " 个 · 正在核对上游更新…");
            refresh(true);
        }
    }

    private int dp(float value) {
        return AppUi.dp(this, value);
    }

    private View createContentView() {
        LinearLayout root = AppUi.column(this);
        root.setBackground(AppUi.backdrop(this));
        root.setPadding(dp(20), dp(14), dp(20), dp(14));

        root.addView(createHeader());

        LinearLayout bar = AppUi.row(this);
        bar.setPadding(0, 0, 0, dp(6));
        hintView = AppUi.mono(this, "来源 EVWD1337/NinebotDebug · assets", 10, AppUi.DIM);
        bar.addView(hintView, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView refresh = AppUi.button(this, "刷新列表", false);
        refresh.setOnClickListener(view -> refresh(false));
        bar.addView(refresh, new LinearLayout.LayoutParams(-2, -2));
        root.addView(bar);

        LinearLayout card = AppUi.card(this);
        card.setPadding(dp(4), dp(4), dp(4), dp(4));
        listHost = AppUi.column(this);

        ScrollView listScroll = new LabScrollView(this);
        listScroll.addView(listHost, new LinearLayout.LayoutParams(-1, -2));
        // 高度按“可见 15 行”算，屏幕放不下时退到可用高度；条目本身不截断，框内滚动看全部
        int visibleRows = 15;
        int rowHeight = dp(56);
        int screenHeight = getResources().getDisplayMetrics().heightPixels;
        int listHeight = Math.min(rowHeight * visibleRows,
                Math.max(dp(200), screenHeight - dp(236)));
        card.addView(listScroll, new LinearLayout.LayoutParams(-1, listHeight));
        root.addView(card, new LinearLayout.LayoutParams(-1, -2));

        taskCard = AppUi.card(this);
        taskCard.setPadding(dp(12), dp(10), dp(12), dp(10));
        taskCard.setVisibility(View.GONE);

        LinearLayout taskHeader = AppUi.row(this);
        taskHeader.setPadding(0, 0, 0, dp(6));
        taskTitle = AppUi.label(this, "下载任务");
        taskHeader.addView(taskTitle, new LinearLayout.LayoutParams(0, -2, 1f));
        taskCard.addView(taskHeader);

        taskHost = AppUi.column(this);
        taskScroll = new LabScrollView(this);
        taskScroll.addView(taskHost, new LinearLayout.LayoutParams(-1, -2));
        taskCard.addView(taskScroll, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout.LayoutParams taskParams = new LinearLayout.LayoutParams(-1, -2);
        taskParams.setMargins(0, dp(8), 0, 0);
        root.addView(taskCard, taskParams);

        statusView = AppUi.mono(this, "", 10, AppUi.MUTED);
        statusView.setPadding(0, dp(8), 0, 0);
        statusView.setMaxLines(2);
        root.addView(statusView);
        return root;
    }

    private View createHeader() {
        LinearLayout header = AppUi.row(this);
        header.setPadding(0, 0, 0, dp(12));

        UiIconView back = new UiIconView(this, "back", AppUi.TEXT);
        back.setOnClickListener(view -> finish());
        header.addView(back, new LinearLayout.LayoutParams(dp(26), dp(26)));

        LinearLayout titles = AppUi.column(this);
        TextView title = AppUi.text(this, "固件下载", 20, AppUi.TEXT);
        title.setTypeface(AppUi.MEDIUM);
        titles.addView(title);
        subtitleView = AppUi.mono(this,
                "上游 assets · 保存到 data/firmware", 10, AppUi.DIM);
        subtitleView.setPadding(0, dp(4), 0, 0);
        titles.addView(subtitleView);

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1f);
        params.setMargins(dp(12), 0, 0, 0);
        header.addView(titles, params);
        return header;
    }

    private void renderList(List<FirmwareRepository.Entry> entries) {
        if (listHost == null) return;
        listHost.removeAllViews();
        chips.clear();
        if (entries.isEmpty()) {
            if (subtitleView != null) subtitleView.setText("上游 assets · 保存到 data/firmware");
            TextView empty = AppUi.text(this, loading ? "正在加载固件列表…" : "无可用固件 · 点刷新重试", 12.5f, AppUi.DIM);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(12), dp(24), dp(12), dp(24));
            listHost.addView(empty);
            return;
        }
        int count = entries.size();
        if (subtitleView != null) {
            subtitleView.setText("上游 assets · 共 " + count + " 个 · data/firmware");
        }
        for (int index = 0; index < count; index++) {
            FirmwareRepository.Entry entry = entries.get(index);
            listHost.addView(createRow(entry));
            if (index < count - 1) {
                View divider = new View(this);
                divider.setBackgroundColor(AppUi.BORDER);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(1));
                params.setMargins(dp(12), 0, dp(12), 0);
                listHost.addView(divider, params);
            }
        }
        for (Map.Entry<String, Integer> item : progress.entrySet()) {
            updateChip(item.getKey(), item.getValue() + "%");
        }

        if (count > 0) {
            TextView more = AppUi.mono(this, "共 " + count + " 个 · 列表框内上下滑动查看", 10, AppUi.DIM);
            more.setPadding(dp(12), dp(8), dp(12), dp(8));
            listHost.addView(more);
        }
    }

    private View createRow(final FirmwareRepository.Entry entry) {
        LinearLayout row = AppUi.row(this);
        row.setPadding(dp(12), dp(11), dp(12), dp(11));
        row.setMinimumHeight(dp(56));
        boolean downloaded = FirmwareRepository.isDownloaded(this, entry.name);
        row.setBackground(AppUi.shape(this,
                downloaded ? 0x0FC9F451 : 0x00000000,
                downloaded ? 0x66C9F451 : 0, 12));

        LinearLayout column = AppUi.column(this);
        TextView title = AppUi.text(this, entry.name, 13, downloaded ? AppUi.ACCENT : AppUi.TEXT);
        title.setTypeface(AppUi.MEDIUM);
        title.setMaxLines(1);
        title.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        column.addView(title);
        TextView meta = AppUi.mono(this, entry.displaySize()
                + (downloaded ? " · 已保存到 data/firmware" : " · 未下载"), 10, AppUi.MUTED);
        meta.setPadding(0, dp(4), 0, 0);
        column.addView(meta);
        row.addView(column, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView chip = AppUi.chip(this, chipLabel(entry.name, downloaded),
                downloaded ? AppUi.ACCENT : AppUi.TEXT,
                downloaded ? 0x1FC9F451 : AppUi.SURFACE_ALT);
        chips.put(entry.name, chip);
        row.addView(chip);

        if (downloaded) {
            TextView remove = AppUi.chip(this, "删除", AppUi.ERROR, 0x1FFF8A8A);
            LinearLayout.LayoutParams removeParams = new LinearLayout.LayoutParams(-2, -2);
            removeParams.setMargins(dp(6), 0, 0, 0);
            row.addView(remove, removeParams);
            remove.setClickable(true);
            remove.setOnClickListener(view -> confirmDelete(entry));
        }

        row.setClickable(true);
        row.setFocusable(true);
        AppMotion.pressFeedback(row);
        row.setOnClickListener(view -> onRowTap(entry));
        return row;
    }

    private void confirmDelete(final FirmwareRepository.Entry entry) {
        new AlertDialog.Builder(this)
                .setTitle("删除固件")
                .setMessage(entry.name + "\n\n只删除 data/firmware 里的这份副本。")
                .setPositiveButton("删除", (dialog, which) -> {
                    File target = FirmwareRepository.file(this, entry.name);
                    if (target.delete()) {
                        status("已删除 " + entry.name);
                    } else {
                        status("删除失败：" + entry.name);
                    }
                    renderList(FirmwareRepository.cached(this));
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private String chipLabel(String name, boolean downloaded) {
        if (progress.containsKey(name)) return progress.get(name) + "%";
        return downloaded ? "已下载" : "下载";
    }

    private void onRowTap(FirmwareRepository.Entry entry) {
        if (FirmwareRepository.isDownloaded(this, entry.name)) {
            askLoad(entry.name);
            return;
        }
        if (progress.containsKey(entry.name)) {
            status(entry.name + " 正在下载…");
            return;
        }
        if (progress.size() >= MAX_PARALLEL) {
            status("同时最多 " + MAX_PARALLEL + " 个下载任务，等一个完成再点。");
            return;
        }
        startDownload(entry);
    }

    private void askLoad(final String name) {
        new AlertDialog.Builder(this)
                .setTitle(name)
                .setMessage("这个固件已经保存在 data/firmware，要回首页载入吗？")
                .setPositiveButton("载入 DIS", (dialog, which) -> {
                    setResult(RESULT_OK);
                    MainActivity.pendingLocalFirmware = name;
                    MainActivity.pendingLocalFirmwareTft = false;
                    finish();
                })
                .setNeutralButton("载入 TFT", (dialog, which) -> {
                    setResult(RESULT_OK);
                    MainActivity.pendingLocalFirmware = name;
                    MainActivity.pendingLocalFirmwareTft = true;
                    finish();
                })
                .setNegativeButton("关闭", null)
                .show();
    }

    private void startDownload(final FirmwareRepository.Entry entry) {
        progress.put(entry.name, 0);
        addTaskRow(entry.name);
        updateChip(entry.name, "0%");
        status("开始下载 " + entry.name + " …");
        new Thread(() -> FirmwareRepository.download(this, entry, new FirmwareRepository.Progress() {
            @Override public void onProgress(int percent) {
                progress.put(entry.name, percent);
                runOnUiThread(() -> updateTask(entry.name, percent));
            }

            @Override public void onDone(File file) {
                progress.remove(entry.name);
                runOnUiThread(() -> {
                    progress.remove(entry.name);
                    removeTaskRow(entry.name);
                    status("已下载 " + entry.name + " · " + FirmwareRepository.sizeLabel(file.length()));
                    renderList(FirmwareRepository.cached(FirmwareDownloadActivity.this));
                });
            }

            @Override public void onError(Exception error) {
                progress.remove(entry.name);
                runOnUiThread(() -> {
                    progress.remove(entry.name);
                    removeTaskRow(entry.name);
                    status("下载失败：" + entry.name + " · "
                            + (error == null ? "未知错误" : error.getMessage()));
                    updateChip(entry.name, "重试");
                });
            }
        }), "firmware-download").start();
    }

    private void addTaskRow(String name) {
        if (taskHost == null) return;
        LinearLayout row = AppUi.column(this);
        row.setPadding(dp(2), dp(6), dp(2), dp(6));

        LinearLayout line = AppUi.row(this);
        TextView label = AppUi.mono(this, name, 10, AppUi.TEXT);
        label.setSingleLine(true);
        label.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        line.addView(label, new LinearLayout.LayoutParams(0, -2, 1f));
        TextView percent = AppUi.mono(this, "0%", 10, AppUi.ACCENT);
        percent.setPadding(dp(8), 0, 0, 0);
        line.addView(percent);
        row.addView(line);

        UiProgressView bar = new UiProgressView(this);
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(-1, dp(4));
        barParams.setMargins(0, dp(5), 0, 0);
        row.addView(bar, barParams);

        taskRows.put(name, row);
        taskBars.put(name, bar);
        taskPercents.put(name, percent);
        taskHost.addView(row);
        updateTaskHeight();
        taskCard.setVisibility(View.VISIBLE);
    }

    private void updateTask(String name, int percent) {
        UiProgressView bar = taskBars.get(name);
        if (bar != null) bar.setProgress(percent);
        TextView label = taskPercents.get(name);
        if (label != null) label.setText(percent + "%");
        updateChip(name, percent + "%");
    }

    private void removeTaskRow(String name) {
        View row = taskRows.remove(name);
        taskBars.remove(name);
        taskPercents.remove(name);
        if (row != null && taskHost != null) taskHost.removeView(row);
        if (taskRows.isEmpty() && taskCard != null) taskCard.setVisibility(View.GONE);
        updateTaskHeight();
    }

    /** 行数变多时跟着长高，但最多露 {@link #MAX_TASK_ROWS} 行，再多就在框内滑动。 */
    private void updateTaskHeight() {
        if (taskScroll == null || taskHost == null) return;
        int rows = Math.max(1, Math.min(taskRows.size(), MAX_TASK_ROWS));
        int height = rows * dp(44);
        LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) taskScroll.getLayoutParams();
        if (params.height != height) {
            params.height = height;
            taskScroll.setLayoutParams(params);
        }
        if (taskTitle != null) {
            taskTitle.setText(taskRows.size() > 1 ? "下载任务 · " + taskRows.size() : "下载任务");
        }
    }

    private void updateChip(String name, String text) {
        TextView chip = chips.get(name);
        if (chip != null) chip.setText(text);
    }

    private void refresh(final boolean silent) {
        if (loading) return;
        loading = true;
        if (!silent) {
            status("正在拉取固件列表…");
        } else {
            renderList(FirmwareRepository.cached(this));
        }
        new Thread(() -> {
            try {
                List<FirmwareRepository.Entry> entries = FirmwareRepository.refresh(this);
                runOnUiThread(() -> {
                    loading = false;
                    renderList(entries);
                    status("已更新 " + entries.size() + " 个固件 · 索引 "
                            + FirmwareRepository.lastSource + " · "
                            + timeLabel(FirmwareRepository.cachedAt(this)));
                    if (hintView != null) {
                        hintView.setText("EVWD1337/NinebotDebug · 索引 "
                                + FirmwareRepository.lastSource + " · 更新于 "
                                + timeLabel(FirmwareRepository.cachedAt(this)));
                    }
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    loading = false;
                    List<FirmwareRepository.Entry> cached = FirmwareRepository.cached(this);
                    if (!cached.isEmpty()) {
                        renderList(cached);
                        status("刷新失败，沿用缓存 " + cached.size() + " 个：" + error.getMessage());
                    } else {
                        renderList(cached);
                        status("刷新失败：" + error.getMessage());
                    }
                });
            }
        }, "firmware-index").start();
    }

    private static String timeLabel(long millis) {
        if (millis <= 0) return "未更新";
        return new SimpleDateFormat("MM-dd HH:mm", Locale.US).format(new Date(millis));
    }

    private void status(String message) {
        if (statusView != null) statusView.setText(message == null ? "" : message);
    }
}
