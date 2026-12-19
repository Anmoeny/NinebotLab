package com.ninebot.lab;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.graphics.drawable.StateListDrawable;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.style.AbsoluteSizeSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.StyleSpan;
import android.util.AttributeSet;
import android.view.Gravity;
import android.widget.Button;

/**
 * Operation entry used across the console: a bold title line, an optional muted
 * caption line, a leading glyph and a trailing chevron. It derives from Button
 * so all existing enable/disable logic keeps working unchanged.
 */
final class LabActionButton extends Button {
    static final int MODE_TILE = 0;
    static final int MODE_LIST = 1;

    private final int mode;
    private final boolean primary;
    private CharSequence rawText = "";

    LabActionButton(Context context, int mode, int iconRes, boolean primary) {
        super(context);
        this.mode = mode;
        this.primary = primary;
        setAllCaps(false);
        setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        setIncludeFontPadding(false);
        setTypeface(AppUi.MEDIUM);
        setTextSize(14.5f);
        setLineSpacing(AppUi.dp(context, 3), 1f);
        setMaxLines(3);
        setEllipsize(android.text.TextUtils.TruncateAt.END);
        int horizontal = AppUi.dp(context, 14);
        setPadding(horizontal, AppUi.dp(context, 12), AppUi.dp(context, 12), AppUi.dp(context, 12));
        setMinHeight(AppUi.dp(context, mode == MODE_TILE ? 74 : 62));
        setMinimumHeight(AppUi.dp(context, mode == MODE_TILE ? 74 : 62));
        setBackground(background(context));
        setTextColor(new ColorStateList(
                new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}},
                new int[]{primary ? 0x8011170A : AppUi.DIM, primary ? AppUi.INK : AppUi.TEXT}));
        if (iconRes != 0) {
            setCompoundDrawablesWithIntrinsicBounds(iconRes, 0, R.drawable.ic_row_chevron, 0);
            setCompoundDrawablePadding(AppUi.dp(context, 13));
            setCompoundDrawableTintList(new ColorStateList(
                    new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}},
                    new int[]{primary ? 0x8011170A : (mode == MODE_TILE ? AppUi.MUTED : AppUi.ACCENT),
                            primary ? AppUi.INK : (mode == MODE_TILE ? AppUi.TEXT : AppUi.ACCENT)}));
        } else {
            setCompoundDrawablesWithIntrinsicBounds(0, 0, R.drawable.ic_row_chevron, 0);
            setCompoundDrawablePadding(AppUi.dp(context, 10));
            setCompoundDrawableTintList(new ColorStateList(
                    new int[][]{new int[]{-android.R.attr.state_enabled}, new int[]{}},
                    new int[]{primary ? 0x8011170A : AppUi.DIM, primary ? AppUi.INK : AppUi.MUTED}));
        }
        setClickable(true);
        setFocusable(true);
        AppMotion.pressFeedback(this);
    }

    private android.graphics.drawable.Drawable background(Context context) {
        if (primary) {
            StateListDrawable states = new StateListDrawable();
            states.addState(new int[]{-android.R.attr.state_enabled},
                    AppUi.shape(context, 0xFF3A441F, 0, 14));
            states.addState(new int[]{}, AppUi.shape(context, AppUi.ACCENT, 0, 14));
            return new RippleDrawable(ColorStateList.valueOf(0x3311170A), states, null);
        }
        if (mode == MODE_TILE) {
            StateListDrawable states = new StateListDrawable();
            states.addState(new int[]{-android.R.attr.state_enabled},
                    AppUi.shape(context, 0xFF0F1216, AppUi.BORDER, 14));
            states.addState(new int[]{android.R.attr.state_pressed},
                    AppUi.shape(context, AppUi.SURFACE_ALT, AppUi.BORDER, 14));
            states.addState(new int[]{}, AppUi.shape(context, AppUi.SURFACE, AppUi.BORDER, 14));
            return states;
        }
        GradientDrawable mask = AppUi.shape(context, Color.WHITE, 0, 12);
        return new RippleDrawable(ColorStateList.valueOf(0x18FFFFFF), null, mask);
    }

    @Override
    public void setText(CharSequence text, BufferType type) {
        if (text == null) {
            rawText = "";
            super.setText(null, type);
            return;
        }
        rawText = text;
        String[] lines = text.toString().split("\n");
        SpannableStringBuilder builder = new SpannableStringBuilder();
        for (int index = 0; index < lines.length; index++) {
            int start = builder.length();
            builder.append(lines[index]);
            int end = builder.length();
            if (index == 0) {
                builder.setSpan(new AbsoluteSizeSpan(15, true), start, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                builder.setSpan(new StyleSpan(Typeface.BOLD), start, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            } else {
                builder.setSpan(new AbsoluteSizeSpan(11, true), start, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                builder.setSpan(new ForegroundColorSpan(
                                primary ? 0x9911170A : AppUi.MUTED), start, end,
                        Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            if (index < lines.length - 1) builder.append('\n');
        }
        super.setText(builder, BufferType.SPANNABLE);
    }

    @Override
    public void setEnabled(boolean enabled) {
        super.setEnabled(enabled);
        setAlpha(enabled ? 1f : .55f);
    }

    CharSequence rawText() {
        return rawText;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (mode != MODE_LIST || !primary) return;
        android.graphics.Paint paint = new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
        paint.setColor(AppUi.ACCENT);
        canvas.drawRoundRect(0, AppUi.dp(getContext(), 10), AppUi.dp(getContext(), 3),
                getHeight() - AppUi.dp(getContext(), 10), 2, 2, paint);
    }
}
