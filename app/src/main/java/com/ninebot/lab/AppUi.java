package com.ninebot.lab;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.view.Gravity;
import android.view.View;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Visual foundation of the instrument-console look: graphite surfaces, hairline
 * borders, one lime signal colour and monospaced technical figures.
 */
final class AppUi {
    static final int BG = 0xFF08090B;
    static final int BG_TOP = 0xFF0D1014;
    static final int SURFACE = 0xFF12151A;
    static final int SURFACE_ALT = 0xFF1A1F26;
    static final int BORDER = 0xFF252B35;
    static final int TEXT = 0xFFEDF1F7;
    static final int MUTED = 0xFF8B94A3;
    static final int DIM = 0xFF5A626E;
    static final int ACCENT = 0xFFC9F451;
    static final int INK = 0xFF11170A;
    static final int INFO = 0xFF6FD3FF;
    static final int WARN = 0xFFFFB44D;
    static final int ERROR = 0xFFFF8A8A;

    static final Typeface MEDIUM = Typeface.create("sans-serif-medium", Typeface.NORMAL);
    static final Typeface MONO = Typeface.create("monospace", Typeface.NORMAL);

    private AppUi() { }

    static int dp(Context context, float value) {
        return Math.round(context.getResources().getDisplayMetrics().density * value);
    }

    static TextView text(Context context, CharSequence value, float size, int color) {
        TextView view = new TextView(context);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(color);
        view.setIncludeFontPadding(false);
        view.setGravity(Gravity.CENTER_VERTICAL);
        view.setFontFeatureSettings("kern");
        return view;
    }

    /** Monospaced technical figure, used for serials, versions and counters. */
    static TextView mono(Context context, CharSequence value, float size, int color) {
        TextView view = text(context, value, size, color);
        view.setTypeface(MONO);
        view.setLetterSpacing(.02f);
        return view;
    }

    /** Small upper-case caption with wide tracking. */
    static TextView label(Context context, CharSequence value) {
        TextView view = text(context, value, 10, MUTED);
        view.setTypeface(MEDIUM);
        view.setLetterSpacing(.18f);
        return view;
    }

    static TextView chip(Context context, CharSequence value, int foreground, int background) {
        TextView view = text(context, value, 10, foreground);
        view.setTypeface(MEDIUM);
        view.setLetterSpacing(.08f);
        view.setGravity(Gravity.CENTER);
        view.setPadding(dp(context, 10), dp(context, 5), dp(context, 10), dp(context, 5));
        view.setBackground(shape(context, background, 0, 8));
        return view;
    }

    static LinearLayout column(Context context) {
        LinearLayout view = new LinearLayout(context);
        view.setOrientation(LinearLayout.VERTICAL);
        return view;
    }

    static LinearLayout row(Context context) {
        LinearLayout view = new LinearLayout(context);
        view.setOrientation(LinearLayout.HORIZONTAL);
        view.setGravity(Gravity.CENTER_VERTICAL);
        return view;
    }

    static LinearLayout card(Context context) {
        LinearLayout view = column(context);
        int inset = dp(context, 18);
        view.setPadding(inset, inset, inset, inset);
        view.setBackground(shape(context, SURFACE, BORDER, 18));
        return view;
    }

    static GradientDrawable shape(Context context, int fill, int border, float radius) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setColor(fill);
        drawable.setCornerRadius(dp(context, radius));
        if (border != 0) drawable.setStroke(dp(context, 1), border);
        return drawable;
    }

    /** 小圆点（更新提示用）。 */
    static GradientDrawable dot(Context context, int color) {
        GradientDrawable drawable = new GradientDrawable();
        drawable.setShape(GradientDrawable.OVAL);
        drawable.setColor(color);
        return drawable;
    }

    static GradientDrawable backdrop(Context context) {
        GradientDrawable drawable = new GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM, new int[]{BG_TOP, BG});
        drawable.setGradientType(GradientDrawable.LINEAR_GRADIENT);
        return drawable;
    }

    static TextView button(Context context, CharSequence label, boolean accent) {
        TextView view = text(context, label, 14, accent ? INK : TEXT);
        styleControl(view, accent);
        return view;
    }

    static void styleButton(Button view, boolean accent) {
        view.setAllCaps(false);
        view.setStateListAnimator(null);
        view.setBackgroundTintList(null);
        styleControl(view, accent);
    }

    private static void styleControl(TextView view, boolean accent) {
        Context context = view.getContext();
        view.setGravity(Gravity.CENTER);
        view.setTextSize(14);
        view.setTypeface(MEDIUM);
        view.setLetterSpacing(.02f);
        view.setMinHeight(dp(context, 50));
        view.setMinimumHeight(dp(context, 50));
        view.setPadding(dp(context, 16), dp(context, 11), dp(context, 16), dp(context, 11));
        view.setIncludeFontPadding(false);
        view.setTextColor(new ColorStateList(
                new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}},
                new int[]{DIM, accent ? INK : TEXT}));
        StateListDrawable states = new StateListDrawable();
        states.addState(new int[]{-android.R.attr.state_enabled},
                shape(context, accent ? 0xFF39421F : SURFACE_ALT, accent ? 0 : BORDER, 12));
        states.addState(new int[]{},
                shape(context, accent ? ACCENT : SURFACE_ALT, accent ? 0 : BORDER, 12));
        view.setBackground(new RippleDrawable(
                ColorStateList.valueOf(accent ? 0x3311170A : 0x1FFFFFFF), states, null));
        view.setClickable(true);
        view.setFocusable(true);
        AppMotion.pressFeedback(view);
    }

    static void input(EditText input) {
        Context context = input.getContext();
        input.setBackground(shape(context, SURFACE_ALT, BORDER, 12));
        input.setTextColor(TEXT);
        input.setHintTextColor(MUTED);
        input.setTextSize(16);
        input.setPadding(dp(context, 16), dp(context, 12), dp(context, 16), dp(context, 12));
        input.setMinHeight(dp(context, 50));
        input.setIncludeFontPadding(false);
        input.setSelectAllOnFocus(true);
        input.setHighlightColor(0x66C9F451);
    }

    static View divider(Context context) {
        View view = new View(context);
        view.setBackgroundColor(BORDER);
        view.setLayoutParams(new LinearLayout.LayoutParams(-1, dp(context, 1)));
        return view;
    }

    static View verticalDivider(Context context) {
        View view = new View(context);
        view.setBackgroundColor(BORDER);
        view.setLayoutParams(new LinearLayout.LayoutParams(dp(context, 1), -1));
        return view;
    }

    static View space(Context context, float height) {
        View view = new View(context);
        view.setLayoutParams(new LinearLayout.LayoutParams(1, dp(context, height)));
        return view;
    }
}
