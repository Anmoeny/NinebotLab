package com.ninebot.lab;

import android.app.Activity;
import android.app.Dialog;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

import java.io.File;

/** 更新相关弹窗：发现新版本、下载进度、已是最新。 */
final class UpdateUi {

    private UpdateUi() { }

    private static int dp(Activity activity, float value) {
        return AppUi.dp(activity, value);
    }

    /** 发现新版本。manual=true 表示用户主动点检测，取消也不记「忽略」。 */
    static void showAvailable(final Activity activity, final UpdateChecker.Release release,
                              final boolean manual, final Runnable onClosed) {
        StringBuilder message = new StringBuilder();
        message.append("当前版本 v").append(BuildConfig.VERSION_NAME)
                .append("\n最新版本 v").append(release.version)
                .append(release.apkSize > 0 ? "\n安装包 " + sizeLabel(release.apkSize) : "");
        String notes = release.notes == null ? "" : release.notes.trim();
        if (!notes.isEmpty()) {
            if (notes.length() > 420) notes = notes.substring(0, 420) + "…";
            message.append("\n\n").append(notes);
        }
        message.append("\n\n下载完成后会直接拉起系统安装器。");

        new AppDialog.Builder(activity)
                .setTitle("发现新版本 v" + release.version)
                .setMessage(message.toString())
                .setPositiveButton("立即更新", (dialog, which) -> {
                    startDownload(activity, release);
                    if (onClosed != null) onClosed.run();
                })
                .setNegativeButton(manual ? "关闭" : "暂不更新", (dialog, which) -> {
                    if (!manual) UpdateChecker.ignore(activity, release.tag);
                    UpdateChecker.clearBadge(activity);
                    if (onClosed != null) onClosed.run();
                })
                .setCancelable(false)
                .show();
    }

    static void startDownload(final Activity activity, final UpdateChecker.Release release) {
        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);

        LinearLayout root = AppUi.column(activity);
        root.setPadding(dp(activity, 22), dp(activity, 20), dp(activity, 22), dp(activity, 18));
        root.setBackground(AppUi.shape(activity, AppUi.SURFACE, AppUi.BORDER, 20));

        TextView title = AppUi.text(activity, "正在下载更新", 17, AppUi.TEXT);
        title.setTypeface(AppUi.MEDIUM);
        root.addView(title);

        final TextView sub = AppUi.mono(activity, "v" + release.version + " · 0%", 11, AppUi.MUTED);
        sub.setPadding(0, dp(activity, 8), 0, 0);
        root.addView(sub);

        final UiProgressView bar = new UiProgressView(activity);
        LinearLayout.LayoutParams barParams = new LinearLayout.LayoutParams(-1, dp(activity, 6));
        barParams.topMargin = dp(activity, 12);
        root.addView(bar, barParams);

        final TextView detail = AppUi.mono(activity, "准备中…", 10, AppUi.DIM);
        detail.setPadding(0, dp(activity, 10), 0, 0);
        root.addView(detail);

        TextView cancel = AppUi.text(activity, "取消下载", 12, AppUi.ERROR);
        cancel.setGravity(Gravity.CENTER);
        cancel.setPadding(0, dp(activity, 16), 0, dp(activity, 2));
        cancel.setClickable(true);
        root.addView(cancel);

        dialog.setContentView(root);
        dialog.setCancelable(false);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(.6f);
            window.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        dialog.show();
        cancel.setOnClickListener(view -> {
            UpdateInstaller.cancelDownload();
            dialog.dismiss();
        });

        UpdateInstaller.download(activity, release, (percent, done, total) -> {
            if (!dialog.isShowing()) return;
            bar.setProgress(percent);
            sub.setText("v" + release.version + " · " + percent + "%");
            detail.setText(sizeLabel(done) + " / " + sizeLabel(total));
        }, new UpdateInstaller.Done() {
            @Override public void onDone(File apk) {
                if (dialog.isShowing()) dialog.dismiss();
                if (activity.isFinishing() || activity.isDestroyed()) return;
                if (UpdateInstaller.install(activity, apk)) {
                    return;
                }
                UpdateInstaller.openInstallPermission(activity);
                new AppDialog.Builder(activity)
                        .setTitle("需要安装权限")
                        .setMessage("系统还没允许本应用安装 APK。\n\n"
                                + "去「安装未知应用」里打开九号仪控，返回后会自动继续安装。\n"
                                + "安装包已放在 data/updates：" + apk.getName())
                        .setPositiveButton("去授权", (d, which) ->
                                UpdateInstaller.openInstallPermission(activity))
                        .setNegativeButton("稍后", null)
                        .show();
            }

            @Override public void onError(String error) {
                if (dialog.isShowing()) dialog.dismiss();
                if (activity.isFinishing() || activity.isDestroyed()) return;
                new AppDialog.Builder(activity)
                        .setTitle("下载失败")
                        .setMessage(error + "\n\n可以稍后再试，或直接去 GitHub Release 手动下载。")
                        .setPositiveButton("重试", (d, which) -> startDownload(activity, release))
                        .setNegativeButton("关闭", null)
                        .show();
            }
        });
    }

    static void showLatest(final Activity activity) {
        new AppDialog.Builder(activity)
                .setTitle("已是最新版本")
                .setMessage("当前 v" + BuildConfig.VERSION_NAME + " 已是 GitHub 上的最新版本。")
                .setPositiveButton("好", null)
                .show();
    }

    static void showCheckFailed(final Activity activity, String error) {
        new AppDialog.Builder(activity)
                .setTitle("检查更新失败")
                .setMessage((error == null ? "网络不可用" : error)
                        + "\n\n当前 v" + BuildConfig.VERSION_NAME
                        + "\n可稍后重试，或直接访问 GitHub Release。")
                .setPositiveButton("重试", (dialog, which) -> UpdateUi.manualCheck(activity))
                .setNegativeButton("关闭", null)
                .show();
    }

    /** 手动检测：无论是否被忽略，都给出结果。 */
    static void manualCheck(final Activity activity) {
        final Dialog waiting = new Dialog(activity);
        waiting.requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = AppUi.column(activity);
        root.setPadding(dp(activity, 22), dp(activity, 20), dp(activity, 22), dp(activity, 20));
        root.setBackground(AppUi.shape(activity, AppUi.SURFACE, AppUi.BORDER, 20));
        TextView title = AppUi.text(activity, "正在检查更新", 16, AppUi.TEXT);
        title.setTypeface(AppUi.MEDIUM);
        root.addView(title);
        TextView detail = AppUi.mono(activity, "读取 GitHub 最新 Release…", 10.5f, AppUi.MUTED);
        detail.setPadding(0, dp(activity, 8), 0, 0);
        root.addView(detail);
        waiting.setContentView(root);
        Window waitingWindow = waiting.getWindow();
        if (waitingWindow != null) {
            waitingWindow.setBackgroundDrawableResource(android.R.color.transparent);
            waitingWindow.setLayout(android.view.ViewGroup.LayoutParams.MATCH_PARENT,
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT);
        }
        waiting.show();

        UpdateChecker.check(activity, (release, error) -> {
            if (waiting.isShowing()) waiting.dismiss();
            if (activity.isFinishing() || activity.isDestroyed()) return;
            if (error != null) {
                showCheckFailed(activity, error);
                return;
            }
            if (release == null) {
                showLatest(activity);
                return;
            }
            showAvailable(activity, release, true, null);
        });
    }

    static String sizeLabel(long bytes) {
        if (bytes <= 0) return "未知大小";
        if (bytes < 1024) return bytes + " B";
        if (bytes < 1024 * 1024) return String.format(java.util.Locale.US, "%.0f KB", bytes / 1024f);
        return String.format(java.util.Locale.US, "%.1f MB", bytes / (1024f * 1024f));
    }
}
