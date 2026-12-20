package com.ninebot.lab;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Bundle;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.File;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/** 固件下载：按选定的源（上游 / 自己的仓库）列出 .bin，按需下载到 data 目录。 */
public final class FirmwareDownloadActivity extends Activity {
    /** 固件分类：按体积区分 DIS（<1MB）与 TFT（≥1MB）。 */
    private static final int FILTER_ALL = 0;
    private static final int FILTER_DIS = 1;
    private static final int FILTER_TFT = 2;
    private static final long MB = 1024L * 1024L;

    private static final String PREFS = "ninebot_lab_download";
    private static final String KEY_SOURCE = "source_v1";
    private static final String KEY_FILTER = "filter_v1";

    private LinearLayout listHost;
    private ScrollView listScroll;
    /** 当前这一屏的数据源（刷新/切换源后才换），分类只在这里面筛，不再回读缓存或联网。 */
    private List<FirmwareRepository.Entry> currentEntries = new ArrayList<>();
    private TextView hintView;
    private TextView statusView;
    private TextView subtitleView;
    private TextView refreshButton;
    private LinearLayout sourceField;
    private TextView sourceValue;
    private LinearLayout filterBar;
    private List<FirmwareRepository.Source> sources = new ArrayList<>();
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
    private String sourceId = "";
    private int filter = FILTER_ALL;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window window = getWindow();
        window.setStatusBarColor(AppUi.BG);
        window.setNavigationBarColor(AppUi.BG);
        SharedPreferences prefs = getSharedPreferences(PREFS, MODE_PRIVATE);
        sources = new ArrayList<>(FirmwareRepository.sources(this));
        sourceId = resolveSourceId(prefs.getString(KEY_SOURCE, ""));
        filter = prefs.getInt(KEY_FILTER, FILTER_ALL);
        setContentView(createContentView());
        List<FirmwareRepository.Entry> cached = FirmwareRepository.cached(this, sourceId);
        renderList(cached);
        if (cached.isEmpty() || !FirmwareRepository.isFresh(this, sourceId, 3 * 60 * 1000L)) {
            refresh(cached.isEmpty(), false);
        } else {
            status("已缓存 " + cached.size() + " 个 · 3 分钟内不重复拉取");
        }
        if (!FirmwareRepository.nodesFresh(this, 6 * 60 * 60 * 1000L)) {
            loadNodes();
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
        hintView = AppUi.mono(this, FirmwareRepository.source(this, sourceId).hint(), 10, AppUi.DIM);
        bar.addView(hintView, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView folderButton = AppUi.chip(this, "打开下载文件夹", AppUi.INFO, 0x1F6FD3FF);
        folderButton.setOnClickListener(view ->
                startActivity(new Intent(this, FirmwareFolderActivity.class)));
        LinearLayout.LayoutParams folderParams = new LinearLayout.LayoutParams(-2, -2);
        folderParams.rightMargin = dp(8);
        bar.addView(folderButton, folderParams);

        refreshButton = AppUi.button(this, "刷新列表", false);
        refreshButton.setOnClickListener(view -> refresh(false, true));
        bar.addView(refreshButton, new LinearLayout.LayoutParams(-2, -2));
        root.addView(bar);

        root.addView(createSelectors());

        LinearLayout card = AppUi.card(this);
        card.setPadding(dp(4), dp(4), dp(4), dp(4));
        listHost = AppUi.column(this);

        listScroll = new LabScrollView(this);
        listScroll.addView(listHost, new LinearLayout.LayoutParams(-1, -2));
        // 高度按“可见 15 行”算，屏幕放不下时退到可用高度；条目本身不截断，框内滚动看全部
        int visibleRows = 15;
        int rowHeight = dp(56);
        int screenHeight = getResources().getDisplayMetrics().heightPixels;
        int listHeight = Math.min(rowHeight * visibleRows,
                Math.max(dp(200), screenHeight - dp(352)));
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
        subtitleView = AppUi.mono(this, "", 10, AppUi.DIM);
        subtitleView.setPadding(0, dp(4), 0, 0);
        titles.addView(subtitleView);

        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, -2, 1f);
        params.setMargins(dp(12), 0, 0, 0);
        header.addView(titles, params);
        return header;
    }

    /** 两行选择：下载源 + 固件分类。 */
    private View createSelectors() {
        LinearLayout card = AppUi.card(this);
        card.setPadding(dp(12), dp(10), dp(12), dp(10));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(0, 0, 0, dp(10));

        LinearLayout sourceRow = AppUi.row(this);
        sourceRow.addView(AppUi.label(this, "下载源"), new LinearLayout.LayoutParams(dp(52), -2));
        sourceField = AppUi.row(this);
        sourceField.setPadding(dp(12), 0, dp(10), 0);
        sourceField.setMinimumHeight(dp(42));
        sourceField.setBackground(AppUi.shape(this, AppUi.SURFACE_ALT, AppUi.BORDER, 12));
        sourceValue = AppUi.text(this, currentSourceLabel(), 13, AppUi.TEXT);
        sourceValue.setTypeface(AppUi.MEDIUM);
        sourceValue.setSingleLine(true);
        sourceValue.setEllipsize(android.text.TextUtils.TruncateAt.END);
        sourceField.addView(sourceValue, new LinearLayout.LayoutParams(0, -2, 1f));
        UiIconView chevron = new UiIconView(this, "chevron-down", AppUi.MUTED);
        LinearLayout.LayoutParams chevronParams = new LinearLayout.LayoutParams(dp(18), dp(18));
        chevronParams.setMargins(dp(8), 0, 0, 0);
        sourceField.addView(chevron, chevronParams);
        sourceField.setClickable(true);
        sourceField.setFocusable(true);
        AppMotion.pressFeedback(sourceField);
        sourceField.setOnClickListener(view -> showSourcePicker());
        sourceRow.addView(sourceField, new LinearLayout.LayoutParams(0, -2, 1f));
        card.addView(sourceRow);

        LinearLayout filterRow = AppUi.row(this);
        filterRow.setPadding(0, dp(8), 0, 0);
        filterRow.addView(AppUi.label(this, "分类"), new LinearLayout.LayoutParams(dp(52), -2));
        filterBar = AppUi.row(this);
        filterRow.addView(filterBar, new LinearLayout.LayoutParams(0, -2, 1f));
        card.addView(filterRow);

        updateSourceLabel();
        buildFilterChips();
        card.setLayoutParams(params);
        return card;
    }

    /** 下拉框里显示的当前节点名。 */
    private String currentSourceLabel() {
        for (FirmwareRepository.Source item : sources) {
            if (item.id.equals(sourceId)) return item.label;
        }
        return sources.isEmpty() ? "未配置节点" : sources.get(0).label;
    }

    /** 记住的选中项如果已经不在节点清单里，退到第一个可用节点。 */
    private String resolveSourceId(String stored) {
        if (sources.isEmpty()) return stored == null ? "" : stored;
        for (FirmwareRepository.Source item : sources) {
            if (item.id.equals(stored)) return stored;
        }
        return sources.get(0).id;
    }

    private void showSourcePicker() {
        if (sources.isEmpty()) {
            status("节点清单还没加载出来，稍等一下再点。");
            loadNodes();
            return;
        }
        CharSequence[] names = new CharSequence[sources.size()];
        int checked = 0;
        for (int i = 0; i < sources.size(); i++) {
            FirmwareRepository.Source item = sources.get(i);
            names[i] = item.label + " · " + item.repo;
            if (item.id.equals(sourceId)) checked = i;
        }
        new AppDialog.Builder(this)
                .setTitle("选择下载源")
                .setSingleChoiceItems(names, checked, (dialog, index) -> {
                    FirmwareRepository.Source picked = sources.get(index);
                    if (picked.id.equals(sourceId)) return;
                    sourceId = picked.id;
                    getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                            .putString(KEY_SOURCE, sourceId).apply();
                    updateSourceLabel();
                    List<FirmwareRepository.Entry> cached = FirmwareRepository.cached(this, sourceId);
                    renderList(cached);
                    refresh(cached.isEmpty(), false);
                })
                .setNegativeButton("取消", null)
                .show();
    }

    private void updateSourceLabel() {
        if (sourceValue != null) sourceValue.setText(currentSourceLabel());
        FirmwareRepository.Source source = FirmwareRepository.source(this, sourceId);
        if (hintView != null) hintView.setText(source.hint());
    }

    /** 拉一遍 node_url.xml，节点有变化就刷新下拉框，命中的节点消失了就切到第一个。 */
    private void loadNodes() {
        new Thread(() -> {
            try {
                List<FirmwareRepository.Source> latest = FirmwareRepository.loadSources(this);
                runOnUiThread(() -> {
                    if (latest.isEmpty()) return;
                    String previous = sourceId;
                    sources = new ArrayList<>(latest);
                    sourceId = resolveSourceId(previous);
                    updateSourceLabel();
                    if (!sourceId.equals(previous)) {
                        getSharedPreferences(PREFS, MODE_PRIVATE).edit()
                                .putString(KEY_SOURCE, sourceId).apply();
                        List<FirmwareRepository.Entry> cached = FirmwareRepository.cached(this, sourceId);
                        renderList(cached);
                        refresh(cached.isEmpty(), false);
                    }
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    if (sources.isEmpty()) {
                        status("节点清单加载失败：" + (error.getMessage() == null ? "网络异常" : error.getMessage()));
                    }
                });
            }
        }, "node-list").start();
    }

    private void buildFilterChips() {
        if (filterBar == null) return;
        filterBar.removeAllViews();
        String[] labels = {"全部", "DIS <1MB", "TFT ≥1MB"};
        for (int index = 0; index < labels.length; index++) {
            final int value = index;
            TextView chip = segment(labels[index], filter == value);
            LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(0, dp(32), 1f);
            if (index > 0) params.setMargins(dp(8), 0, 0, 0);
            chip.setOnClickListener(view -> {
                if (filter == value) return;
                filter = value;
                getSharedPreferences(PREFS, MODE_PRIVATE).edit().putInt(KEY_FILTER, value).apply();
                buildFilterChips();
                renderFiltered();
            });
            filterBar.addView(chip, params);
        }
    }

    private TextView segment(CharSequence text, boolean selected) {
        TextView chip = AppUi.chip(this, text, selected ? AppUi.INK : AppUi.MUTED,
                selected ? AppUi.ACCENT : AppUi.SURFACE_ALT);
        chip.setTextSize(11);
        chip.setGravity(Gravity.CENTER);
        chip.setClickable(true);
        chip.setFocusable(true);
        AppMotion.pressFeedback(chip);
        return chip;
    }

    private List<FirmwareRepository.Entry> filtered(List<FirmwareRepository.Entry> entries) {
        if (filter == FILTER_ALL) return entries;
        List<FirmwareRepository.Entry> list = new ArrayList<>();
        for (FirmwareRepository.Entry entry : entries) {
            long size = entry.classifySize();
            if (filter == FILTER_DIS && size > 0 && size < MB) list.add(entry);
            else if (filter == FILTER_TFT && size >= MB) list.add(entry);
        }
        return list;
    }

    /** 换一屏数据（首次进页、刷新成功、切源、下载完成）。 */
    private void renderList(List<FirmwareRepository.Entry> all) {
        currentEntries = all == null ? new ArrayList<>() : all;
        renderFiltered();
    }

    /** 只在 {@link #currentEntries} 上按分类筛，纯内存操作，不刷新不联网。 */
    private void renderFiltered() {
        if (listHost == null) return;
        final int scrollY = listScroll == null ? 0 : listScroll.getScrollY();
        listHost.removeAllViews();
        chips.clear();
        List<FirmwareRepository.Entry> all = currentEntries;
        List<FirmwareRepository.Entry> entries = filtered(all);
        String sourceTag = FirmwareRepository.source(this, sourceId).label;
        if (all.isEmpty()) {
            if (subtitleView != null) subtitleView.setText(sourceTag + " · data/firmware");
            TextView empty = AppUi.text(this, loading ? "正在加载固件列表…" : "无可用固件 · 点刷新重试",
                    12.5f, AppUi.DIM);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(12), dp(24), dp(12), dp(24));
            listHost.addView(empty);
            return;
        }
        int count = entries.size();
        if (subtitleView != null) {
            subtitleView.setText(filter == FILTER_ALL
                    ? sourceTag + " · 共 " + count + " 个 · data/firmware"
                    : sourceTag + " · " + filterLabel() + " " + count + "/" + all.size() + " 个 · data/firmware");
        }
        if (entries.isEmpty()) {
            TextView empty = AppUi.text(this, filterLabel() + " 分类下没有固件 · 换分类或点刷新",
                    12.5f, AppUi.DIM);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(12), dp(24), dp(12), dp(24));
            listHost.addView(empty);
            return;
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

        int unknown = 0;
        for (FirmwareRepository.Entry entry : all) {
            if (entry.classifySize() <= 0) unknown++;
        }
        String footer = "共 " + count + " 个 · 列表框内上下滑动查看";
        if (unknown > 0 && filter == FILTER_ALL) footer += " · " + unknown + " 个体积未知（只在此分类显示）";
        TextView more = AppUi.mono(this, footer, 10, AppUi.DIM);
        more.setPadding(dp(12), dp(8), dp(12), dp(8));
        listHost.addView(more);

        if (listScroll != null && scrollY > 0) {
            listScroll.post(() -> listScroll.scrollTo(0, scrollY));
        }
    }

    private String filterLabel() {
        if (filter == FILTER_DIS) return "DIS";
        if (filter == FILTER_TFT) return "TFT";
        return "全部";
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
                    renderFiltered();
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
                    renderFiltered();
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

    private void refresh(final boolean silent, final boolean force) {
        if (loading) return;
        final String requestSource = sourceId;
        if (!force && FirmwareRepository.isFresh(this, requestSource, 3 * 60 * 1000L)) {
            List<FirmwareRepository.Entry> cached = FirmwareRepository.cached(this, requestSource);
            if (!cached.isEmpty()) {
                status("已缓存 " + cached.size() + " 个 · 3 分钟内不重复拉取，要更新点刷新");
                return;
            }
        }
        loading = true;
        if (!silent) {
            status("正在拉取 " + FirmwareRepository.source(this, requestSource).label + " 固件列表…");
        } else {
            renderList(FirmwareRepository.cached(this, requestSource));
        }
        new Thread(() -> {
            try {
                List<FirmwareRepository.Entry> entries = FirmwareRepository.refresh(this, requestSource);
                runOnUiThread(() -> {
                    loading = false;
                    if (!requestSource.equals(sourceId)) return;
                    renderList(entries);
                    status("已更新 " + entries.size() + " 个固件 · 索引 "
                            + FirmwareRepository.lastSource + " · "
                            + timeLabel(FirmwareRepository.cachedAt(this, requestSource)));
                    if (hintView != null) {
                        hintView.setText(FirmwareRepository.source(this, requestSource).hint() + " · 更新于 "
                                + timeLabel(FirmwareRepository.cachedAt(this, requestSource)));
                    }
                });
            } catch (Exception error) {
                runOnUiThread(() -> {
                    loading = false;
                    if (!requestSource.equals(sourceId)) return;
                    List<FirmwareRepository.Entry> cached = FirmwareRepository.cached(this, requestSource);
                    renderList(cached);
                    if (cached.isEmpty()) {
                        status("刷新失败：" + (error.getMessage() == null ? "网络异常" : error.getMessage()));
                    } else {
                        status("刷新失败，沿用缓存 " + cached.size() + " 个："
                                + (error.getMessage() == null ? "网络异常" : error.getMessage()));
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
