package com.ninebot.lab;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** Thin, quiet progress indicator used for long-running app operations. */
final class UiProgressView extends View {
    private final Paint paint = new Paint(3);
    private int progress;
    UiProgressView(Context context) {
        super(context);
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_YES);
    }
    void setProgress(int value) {
        progress = Math.max(0, Math.min(100, value));
        setContentDescription(progress + "%");
        invalidate();
    }
    int getProgress() { return progress; }
    @Override protected void onMeasure(int width, int height) {
        setMeasuredDimension(resolveSize(AppUi.dp(getContext(), 240), width), resolveSize(AppUi.dp(getContext(), 6), height));
    }
    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float radius = getHeight()/2f;
        paint.setColor(AppUi.BORDER);
        canvas.drawRoundRect(new RectF(0, 0, getWidth(), getHeight()), radius, radius, paint);
        if (progress <= 0) return;
        paint.setColor(AppUi.ACCENT);
        canvas.drawRoundRect(new RectF(0, 0, getWidth()*progress/100f, getHeight()), radius, radius, paint);
    }
}
