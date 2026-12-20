package com.ninebot.lab;

import android.app.Dialog;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.view.WindowManager;
import android.widget.LinearLayout;
import android.widget.TextView;

/** 自绘取色面板：色轮 + 亮度 + 预设色 + 十六进制回显。 */
final class LightingColorSheet extends Dialog {
    interface OnPicked {
        void onPicked(int color);
    }

    private static final int[] PRESETS = {
            0xFF69B4, 0x00D7FF, 0x87CEFA, 0xFF4FD8, 0xFFFFFF, 0xFFD700,
            0x00FF7F, 0x7B68EE, 0xFF3B30, 0x00CED1, 0xFF7F50, 0x9ACD32
    };

    private final LightingColorWheel wheel;
    private final View swatch;
    private final TextView hexView;

    LightingColorSheet(Context context, int initial, final OnPicked callback) {
        super(context);
        requestWindowFeature(Window.FEATURE_NO_TITLE);
        LinearLayout root = AppUi.column(context);
        root.setPadding(dp(20), dp(18), dp(20), dp(18));
        root.setBackground(AppUi.shape(context, AppUi.SURFACE, AppUi.BORDER, 20));

        TextView title = AppUi.text(context, "选择颜色", 18, AppUi.TEXT);
        title.setTypeface(AppUi.MEDIUM);
        root.addView(title);
        root.addView(AppUi.space(context, 12));

        wheel = new LightingColorWheel(context);
        LinearLayout.LayoutParams wheelLp = new LinearLayout.LayoutParams(-1, dp(230));
        root.addView(wheel, wheelLp);
        wheel.setColor(initial, false);
        root.addView(AppUi.space(context, 12));

        LinearLayout preview = AppUi.row(context);
        preview.setGravity(Gravity.CENTER_VERTICAL);
        swatch = new View(context);
        preview.addView(swatch, new LinearLayout.LayoutParams(dp(44), dp(26)));
        hexView = AppUi.mono(context, "#000000", 13, AppUi.MUTED);
        LinearLayout.LayoutParams hexLp = new LinearLayout.LayoutParams(-2, -2);
        hexLp.leftMargin = dp(12);
        preview.addView(hexView, hexLp);
        root.addView(preview);
        root.addView(AppUi.space(context, 12));

        LinearLayout brightnessRow = AppUi.row(context);
        int[] levels = {25, 50, 75, 100};
        for (int level : levels) {
            TextView chip = AppUi.chip(context, level + "%", AppUi.TEXT, AppUi.SURFACE_ALT);
            chip.setPadding(dp(10), dp(6), dp(10), dp(6));
            chip.setClickable(true);
            AppMotion.pressFeedback(chip);
            chip.setOnClickListener(view -> wheel.setBrightness(level / 100f, true));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, -2, 1f);
            lp.rightMargin = dp(6);
            brightnessRow.addView(chip, lp);
        }
        root.addView(brightnessRow);
        root.addView(AppUi.space(context, 12));

        LinearLayout presetsRow = AppUi.row(context);
        for (int i = 0; i < PRESETS.length; i++) {
            View dot = new View(context);
            dot.setBackground(AppUi.shape(context, 0xFF000000 | PRESETS[i], AppUi.BORDER, 8));
            dot.setClickable(true);
            AppMotion.pressFeedback(dot);
            dot.setOnClickListener(view -> wheel.setColor(0xFF000000 | PRESETS[view.getId()], true));
            dot.setId(i);
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0, dp(28), 1f);
            lp.rightMargin = dp(5);
            presetsRow.addView(dot, lp);
            if ((i + 1) % 6 == 0 && i != PRESETS.length - 1) {
                root.addView(presetsRow);
                root.addView(AppUi.space(context, 6));
                presetsRow = AppUi.row(context);
            }
        }
        if (presetsRow.getParent() == null) root.addView(presetsRow);
        root.addView(AppUi.space(context, 16));

        LinearLayout actions = AppUi.row(context);
        TextView cancel = AppUi.button(context, "取消", false);
        cancel.setOnClickListener(view -> dismiss());
        TextView confirm = AppUi.button(context, "使用该颜色", true);
        confirm.setOnClickListener(view -> {
            if (callback != null) callback.onPicked(wheel.getSelectedColor());
            dismiss();
        });
        LinearLayout.LayoutParams cancelLp = new LinearLayout.LayoutParams(0, dp(44), 1f);
        cancelLp.rightMargin = dp(8);
        actions.addView(cancel, cancelLp);
        actions.addView(confirm, new LinearLayout.LayoutParams(0, dp(44), 1f));
        root.addView(actions);

        wheel.setOnColorChangedListener(color -> {
            swatch.setBackground(AppUi.shape(context, 0xFF000000 | (color & 0xFFFFFF), AppUi.BORDER, 8));
            hexView.setText(String.format("#%06X", color & 0xFFFFFF));
        });
        swatch.setBackground(AppUi.shape(context, 0xFF000000 | (initial & 0xFFFFFF), AppUi.BORDER, 8));
        hexView.setText(String.format("#%06X", initial & 0xFFFFFF));

        setContentView(root);
        Window window = getWindow();
        if (window != null) {
            window.setBackgroundDrawable(new ColorDrawable(Color.TRANSPARENT));
            window.setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.WRAP_CONTENT);
            window.setGravity(Gravity.BOTTOM);
        }
    }

    private int dp(int value) {
        return AppUi.dp(getContext(), value);
    }
}
