package com.ninebot.lab;

import android.app.Activity;
import android.app.Dialog;
import android.content.Context;
import android.text.Editable;
import android.text.InputFilter;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;

/** 首次启动的强制确认：红色免责声明 + README（markdown）+ 读完才能手动输入确认语。 */
final class FirstRunGate {

    private static final String PREFS = "ninebot_lab_terms";
    private static final String KEY_ACCEPTED = "accepted_v1";
    private static final String ASSET_README = "readme.md";

    static final String PHRASE = "我已知悉以上风险并同意继续使用软件";

    private static Dialog current;

    private FirstRunGate() { }

    static boolean isAccepted(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .getBoolean(KEY_ACCEPTED, false);
    }

    private static void markAccepted(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
                .edit().putBoolean(KEY_ACCEPTED, true).apply();
    }

    static void showIfNeeded(final Activity activity) {
        if (isAccepted(activity)) return;
        show(activity);
    }

    /** 页面销毁时收起，避免 WindowLeaked。 */
    static void dismiss() {
        Dialog dialog = current;
        current = null;
        if (dialog != null && dialog.isShowing()) {
            try {
                dialog.dismiss();
            } catch (Exception ignored) {
            }
        }
    }

    private static int dp(Context context, float value) {
        return AppUi.dp(context, value);
    }

    private static void show(final Activity activity) {
        final Dialog dialog = new Dialog(activity);
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE);
        dialog.setCancelable(false);
        dialog.setCanceledOnTouchOutside(false);
        dialog.setOnKeyListener((d, keyCode, event) ->
                keyCode == KeyEvent.KEYCODE_BACK && event.getAction() == KeyEvent.ACTION_UP);

        final boolean[] unlocked = {false};
        final EditText[] inputRef = new EditText[1];
        final TextView[] confirmRef = new TextView[1];
        final TextView[] hintRef = new TextView[1];

        final Runnable unlock = () -> {
            if (unlocked[0]) return;
            unlocked[0] = true;
            if (inputRef[0] != null) inputRef[0].setEnabled(true);
            if (hintRef[0] != null) {
                hintRef[0].setText("手动输入下面这句话（长按可复制）");
                hintRef[0].setTextColor(AppUi.MUTED);
            }
            if (inputRef[0] != null && confirmRef[0] != null) {
                boolean ok = inputRef[0].getText().toString().trim().equals(PHRASE);
                confirmRef[0].setEnabled(ok);
                confirmRef[0].setAlpha(ok ? 1f : .38f);
            }
        };

        LinearLayout root = AppUi.column(activity);
        root.setBackground(AppUi.backdrop(activity));
        root.setPadding(dp(activity, 20), dp(activity, 18), dp(activity, 20), dp(activity, 14));

        root.addView(header(activity));
        root.addView(AppUi.space(activity, 10));

        final ScrollView scroll = new ScrollView(activity);
        scroll.setVerticalScrollBarEnabled(false);
        scroll.setClipToPadding(false);

        LinearLayout body = AppUi.column(activity);

        // 红色免责声明块
        LinearLayout warn = AppUi.column(activity);
        warn.setPadding(dp(activity, 14), dp(activity, 13), dp(activity, 14), dp(activity, 14));
        warn.setBackground(AppUi.shape(activity, 0x1FFF6A6A, 0xFFC0392B, 16));

        TextView warnTitle = AppUi.text(activity, "免责声明 · 重要声明", 14, AppUi.ERROR);
        warnTitle.setTypeface(AppUi.MEDIUM);
        warn.addView(warnTitle);
        warn.addView(AppUi.space(activity, 8));

        String[] points = {
                "本软件是第三方工具，与九号（Ninebot / Segway）官方无关，未获授权或认可。",
                "软件会通过蓝牙向控制器（DIS）或仪表（TFT）写入固件字节，写什么由你自己决定。",
                "固件写错、车型不匹配、写入中断、断电、信号干扰，都可能让控制器或仪表无法启动，严重时需要返厂或更换硬件。",
                "刷写前请确认：电量充足、车型与固件对应、不要边充电边写、不要在骑行中操作。",
                "因使用本软件造成的设备损坏、数据丢失、保修失效、人身或财产损失，由使用者自行承担；作者不提供任何担保，也不对后果负责。"
        };
        for (String point : points) {
            LinearLayout line = AppUi.row(activity);
            line.setGravity(Gravity.TOP);
            TextView dot = AppUi.text(activity, "·", 12, AppUi.ERROR);
            line.addView(dot, new LinearLayout.LayoutParams(dp(activity, 10), -2));
            TextView text = AppUi.text(activity, point, 11.5f, 0xFFFFB3B3);
            text.setLineSpacing(dp(activity, 4), 1f);
            line.addView(text, new LinearLayout.LayoutParams(0, -2, 1f));
            warn.addView(line);
            warn.addView(AppUi.space(activity, 5));
        }
        body.addView(warn);
        body.addView(AppUi.space(activity, 12));

        // README（markdown）
        LinearLayout card = AppUi.card(activity);
        card.setPadding(dp(activity, 16), dp(activity, 14), dp(activity, 16), dp(activity, 16));
        MarkdownView markdown = new MarkdownView(activity);
        markdown.setMarkdown(readme(activity));
        card.addView(markdown, new LinearLayout.LayoutParams(-1, -2));
        body.addView(card);
        body.addView(AppUi.space(activity, 10));

        TextView tail = AppUi.mono(activity, "— 以上为全部声明与说明 —", 10, AppUi.DIM);
        tail.setGravity(Gravity.CENTER);
        body.addView(tail);

        scroll.addView(body);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1f));

        root.addView(footer(activity, dialog, unlocked, inputRef, confirmRef, hintRef));

        scroll.setOnScrollChangeListener((view, scrollX, scrollY, oldX, oldY) -> {
            if (!view.canScrollVertically(1)) unlock.run();
        });

        // 输入框拿到焦点时把内容顶到最底，键盘就不会压住声明传递区
        if (inputRef[0] != null) {
            inputRef[0].setOnFocusChangeListener((view, focused) -> {
                if (focused) scroll.post(() -> scroll.fullScroll(View.FOCUS_DOWN));
            });
        }

        dialog.setContentView(root);
        Window window = dialog.getWindow();
        if (window != null) {
            window.setBackgroundDrawableResource(android.R.color.transparent);
            window.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND);
            window.setDimAmount(.78f);
            window.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
            window.setLayout(LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.MATCH_PARENT);
        }
        current = dialog;
        dialog.show();

        // 内容不够一屏时无需滑动
        scroll.post(() -> {
            if (!scroll.canScrollVertically(1)) unlock.run();
        });
    }

    private static View header(Context context) {
        LinearLayout row = AppUi.row(context);
        row.setGravity(Gravity.CENTER_VERTICAL);

        UiIconView mark = new UiIconView(context, "shield", AppUi.ERROR);
        row.addView(mark, new LinearLayout.LayoutParams(dp(context, 26), dp(context, 26)));

        LinearLayout titles = AppUi.column(context);
        titles.setPadding(dp(context, 10), 0, 0, 0);
        TextView title = AppUi.text(context, "使用前必读", 16, AppUi.ERROR);
        title.setTypeface(AppUi.MEDIUM);
        titles.addView(title);
        TextView subtitle = AppUi.label(context, "TERMS · DISCLAIMER");
        subtitle.setPadding(0, dp(context, 3), 0, 0);
        titles.addView(subtitle);
        row.addView(titles, new LinearLayout.LayoutParams(0, -2, 1f));

        TextView version = AppUi.mono(context, "v" + BuildConfig.VERSION_NAME, 10, AppUi.DIM);
        row.addView(version);
        return row;
    }

    private static View footer(final Activity activity, final Dialog dialog,
                               final boolean[] unlocked, final EditText[] inputRef,
                               final TextView[] confirmRef, final TextView[] hintRef) {
        LinearLayout column = AppUi.column(activity);
        column.setPadding(0, dp(activity, 10), 0, 0);

        column.addView(AppUi.divider(activity));
        column.addView(AppUi.space(activity, 9));

        final TextView hint = AppUi.label(activity, "请先向下滑到底部读完声明");
        hint.setTextColor(AppUi.ERROR);
        hintRef[0] = hint;
        column.addView(hint);
        column.addView(AppUi.space(activity, 7));

        final TextView phrase = AppUi.text(activity, PHRASE, 13, AppUi.ACCENT);
        phrase.setTypeface(AppUi.MEDIUM);
        phrase.setTextIsSelectable(true);
        phrase.setPadding(dp(activity, 12), dp(activity, 10), dp(activity, 12), dp(activity, 10));
        phrase.setBackground(AppUi.shape(activity, 0x1FC9F451, 0xFF3A4527, 12));
        column.addView(phrase, new LinearLayout.LayoutParams(-1, -2));
        column.addView(AppUi.space(activity, 9));

        final EditText input = new EditText(activity);
        input.setHint("在此输入上面这句话");
        input.setSingleLine(false);
        input.setMaxLines(3);
        input.setTextSize(13f);
        input.setTypeface(AppUi.MEDIUM);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(60)});
        AppUi.input(input);
        input.setEnabled(false);
        inputRef[0] = input;
        column.addView(input, new LinearLayout.LayoutParams(-1, -2));
        column.addView(AppUi.space(activity, 10));

        final TextView confirm = AppUi.button(activity, "同意并继续", true);
        confirm.setEnabled(false);
        confirm.setAlpha(.38f);
        confirm.setOnClickListener(view -> {
            if (!unlocked[0]) return;
            markAccepted(activity);
            current = null;
            dialog.dismiss();
        });
        confirmRef[0] = confirm;
        column.addView(confirm, new LinearLayout.LayoutParams(-1, dp(activity, 52)));

        TextView quit = AppUi.text(activity, "不同意 · 退出软件", 12, AppUi.DIM);
        quit.setGravity(Gravity.CENTER);
        quit.setPadding(0, dp(activity, 12), 0, dp(activity, 4));
        quit.setClickable(true);
        quit.setOnClickListener(view -> activity.finish());
        column.addView(quit);

        input.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int a, int b, int c) { }

            @Override public void onTextChanged(CharSequence s, int a, int b, int c) { }

            @Override public void afterTextChanged(Editable editable) {
                boolean ok = unlocked[0] && editable.toString().trim().equals(PHRASE);
                confirm.setEnabled(ok);
                confirm.setAlpha(ok ? 1f : .38f);
            }
        });
        return column;
    }

    private static String readme(Context context) {
        StringBuilder builder = new StringBuilder();
        try (InputStream stream = context.getAssets().open(ASSET_README);
             BufferedReader reader = new BufferedReader(
                     new InputStreamReader(stream, StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                builder.append(line).append('\n');
            }
        } catch (Exception error) {
            builder.setLength(0);
            builder.append("读取 `assets/").append(ASSET_README).append("` 失败。\n");
        }
        return builder.toString();
    }
}
