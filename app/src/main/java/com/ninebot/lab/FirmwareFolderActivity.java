package com.ninebot.lab;

import android.app.Activity;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.net.Uri;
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
import java.util.Arrays;
import java.util.Comparator;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * 下载文件夹：把 data/firmware 里的固件摊开给用户看，
 * 支持单个打开 / 分享 / 删除，也能一键复制路径或整包导出。
 */
public final class FirmwareFolderActivity extends Activity {

    private static final int VISIBLE_ROWS = 6;

    private LinearLayout rowsHost;
    private TextView countView;
    private TextView statusView;

    @Override protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        Window window = getWindow();
        window.setStatusBarColor(AppUi.BG);
        window.setNavigationBarColor(AppUi.BG);
        setContentView(createContentView());
        renderRows();
    }

    @Override protected void onResume() {
        super.onResume();
        renderRows();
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
        body.setPadding(0, dp(2), 0, dp(18));

        LinearLayout head = AppUi.row(this);
        head.addView(AppUi.label(this, "固件文件"), new LinearLayout.LayoutParams(0, -2, 1f));
        countView = AppUi.mono(this, "", 10, AppUi.DIM);
        head.addView(countView);
        body.addView(head);

        TextView path = AppUi.mono(this, FirmwareRepository.dir(this).getAbsolutePath(), 10, AppUi.DIM);
        path.setTextIsSelectable(true);
        path.setPadding(0, dp(6), 0, dp(10));
        body.addView(path);

        LinearLayout actions = AppUi.row(this);
        TextView copy = AppUi.chip(this, "复制路径", AppUi.INFO, 0x1F6FD3FF);
        copy.setOnClickListener(view -> {
            ClipboardManager manager =
                    (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            if (manager != null) {
                manager.setPrimaryClip(ClipData.newPlainText(
                        "firmware path", FirmwareRepository.dir(this).getAbsolutePath()));
                status("路径已复制到剪贴板");
            }
        });
        actions.addView(copy);
        TextView reload = AppUi.chip(this, "刷新", AppUi.MUTED, 0x14FFFFFF);
        reload.setOnClickListener(view -> {
            renderRows();
            status("已刷新 · " + files().size() + " 个文件");
        });
        LinearLayout.LayoutParams chipParams = new LinearLayout.LayoutParams(-2, -2);
        chipParams.leftMargin = dp(8);
        actions.addView(reload, chipParams);
        actions.setPadding(0, 0, 0, dp(12));
        body.addView(actions);

        LinearLayout card = AppUi.card(this);
        card.setPadding(dp(4), dp(4), dp(4), dp(4));
        rowsHost = AppUi.column(this);
        LabScrollView rowsScroll = new LabScrollView(this);
        rowsScroll.addView(rowsHost, new LinearLayout.LayoutParams(-1, -2));
        card.addView(rowsScroll, new LinearLayout.LayoutParams(-1, dp(VISIBLE_ROWS * 62)));
        body.addView(card);

        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        statusView = AppUi.mono(this, "", 10, AppUi.MUTED);
        statusView.setPadding(0, dp(8), 0, 0);
        statusView.setMaxLines(2);
        root.addView(statusView);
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
        TextView title = AppUi.text(this, "下载文件夹", 16, AppUi.TEXT);
        title.setTypeface(AppUi.MEDIUM);
        titles.addView(title);
        TextView subtitle = AppUi.label(this, "FIRMWARE FOLDER");
        subtitle.setPadding(0, dp(3), 0, 0);
        titles.addView(subtitle);
        header.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));
        return header;
    }

    private List<File> files() {
        File[] all = FirmwareRepository.dir(this).listFiles();
        List<File> list = new ArrayList<>();
        if (all == null) return list;
        for (File file : all) {
            if (file.isFile() && file.length() > 0) list.add(file);
        }
        list.sort(new Comparator<File>() {
            @Override public int compare(File left, File right) {
                return Long.compare(right.lastModified(), left.lastModified());
            }
        });
        return list;
    }

    private void renderRows() {
        if (rowsHost == null) return;
        rowsHost.removeAllViews();
        List<File> list = files();
        long total = 0L;
        for (File file : list) total += file.length();
        if (countView != null) {
            countView.setText(list.size() + " 个 · " + humanSize(total));
        }
        if (list.isEmpty()) {
            TextView empty = AppUi.mono(this, "这里还没有固件，去“固件下载”里下载几个", 11, AppUi.DIM);
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(0, dp(24), 0, dp(24));
            rowsHost.addView(empty);
            return;
        }
        int index = 0;
        for (File file : list) {
            if (index > 0) {
                View divider = AppUi.divider(this);
                LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, dp(1));
                params.leftMargin = dp(10);
                params.rightMargin = dp(10);
                rowsHost.addView(divider, params);
            }
            rowsHost.addView(createRow(file));
            index++;
        }
    }

    private View createRow(final File file) {
        LinearLayout row = AppUi.row(this);
        row.setPadding(dp(10), dp(9), dp(10), dp(9));
        row.setGravity(Gravity.CENTER_VERTICAL);

        LinearLayout column = AppUi.column(this);
        TextView name = AppUi.text(this, file.getName(), 12.5f, AppUi.TEXT);
        name.setTypeface(AppUi.MEDIUM);
        column.addView(name);
        TextView meta = AppUi.mono(this,
                humanSize(file.length()) + " · "
                        + new SimpleDateFormat("MM-dd HH:mm", Locale.US)
                        .format(new Date(file.lastModified())),
                9.5f, AppUi.DIM);
        meta.setPadding(0, dp(3), 0, 0);
        column.addView(meta);
        row.addView(column, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView open = AppUi.chip(this, "打开", AppUi.INFO, 0x1F6FD3FF);
        open.setOnClickListener(view -> openFile(file));
        row.addView(open);

        TextView share = AppUi.chip(this, "分享", AppUi.MUTED, 0x14FFFFFF);
        share.setOnClickListener(view -> shareFile(file));
        LinearLayout.LayoutParams shareParams = new LinearLayout.LayoutParams(-2, -2);
        shareParams.leftMargin = dp(6);
        row.addView(share, shareParams);

        TextView delete = AppUi.chip(this, "删除", AppUi.ERROR, 0x1FFF8A8A);
        delete.setOnClickListener(view -> confirmDelete(file));
        LinearLayout.LayoutParams deleteParams = new LinearLayout.LayoutParams(-2, -2);
        deleteParams.leftMargin = dp(6);
        row.addView(delete, deleteParams);
        return row;
    }

    private void openFile(File file) {
        try {
            Uri uri = ApkFileProvider.firmwareUri(this, file);
            Intent intent = new Intent(Intent.ACTION_VIEW);
            intent.setDataAndType(uri, ApkFileProvider.firmwareMime(file.getName()));
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(intent, "打开 " + file.getName()));
        } catch (Exception error) {
            status("没有能打开 .bin 的应用，可以改用“分享”发到电脑");
        }
    }

    private void shareFile(File file) {
        try {
            Uri uri = ApkFileProvider.firmwareUri(this, file);
            Intent intent = new Intent(Intent.ACTION_SEND);
            intent.setType(ApkFileProvider.firmwareMime(file.getName()));
            intent.putExtra(Intent.EXTRA_STREAM, uri);
            intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(intent, "分享 " + file.getName()));
        } catch (Exception error) {
            status("没有可用的分享入口");
        }
    }

    private void confirmDelete(final File file) {
        new AppDialog.Builder(this)
                .setTitle("删除固件")
                .setMessage(file.getName() + "\n\n只删本地这一份，仓库里的不会动。")
                .setNegativeButton("取消", null)
                .setPositiveButton("删除", (dialog, which) -> {
                    boolean ok = file.delete();
                    renderRows();
                    status(ok ? "已删除 " + file.getName() : "删除失败，文件可能被占用");
                })
                .show();
    }

    private void status(String text) {
        if (statusView != null) statusView.setText(text == null ? "" : text);
    }

    private static String humanSize(long bytes) {
        if (bytes >= 1024 * 1024) return String.format(Locale.US, "%.1f MB", bytes / 1048576.0);
        if (bytes >= 1024) return String.format(Locale.US, "%.0f KB", bytes / 1024.0);
        return bytes + " B";
    }
}
