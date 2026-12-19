package com.ninebot.lab;

import android.app.Activity;
import android.os.Bundle;
import android.text.TextUtils;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

/** 更多 → 运行日志：读 {@link RunLog} 的全局缓冲，实时追加。 */
public final class RunLogActivity extends Activity {

    private TextView subtitleView;
    private TextView logView;
    private ScrollView logScroll;
    private boolean autoScroll = true;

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
