package com.ninebot.lab;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;
import android.view.View;

final class LightingColorWheel extends View {
    interface OnColorChangedListener {
        void onColorChanged(int color);
    }

    private static final int BITMAP_SIZE = 256;
    private static final float BITMAP_RADIUS = BITMAP_SIZE / 2f - 1f;

    private final Paint bitmapPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint edgePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerOuterPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint markerInnerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF destination = new RectF();
    private final float density;

    private Bitmap wheelBitmap;
    private OnColorChangedListener listener;
    private float hue = 335f;
    private float saturation = 0.75f;
    private float value = 1f;

    LightingColorWheel(Context context) {
        super(context);
        density = getResources().getDisplayMetrics().density;
        edgePaint.setStyle(Paint.Style.STROKE);
        edgePaint.setStrokeWidth(dp(1f));
        edgePaint.setColor(AppUi.BORDER);

        markerOuterPaint.setStyle(Paint.Style.STROKE);
        markerOuterPaint.setStrokeWidth(dp(4f));
        markerOuterPaint.setColor(AppUi.BG);

        markerInnerPaint.setStyle(Paint.Style.STROKE);
        markerInnerPaint.setStrokeWidth(dp(2f));
        markerInnerPaint.setColor(Color.WHITE);
        setContentDescription("RGB 色轮");
    }

    void setOnColorChangedListener(OnColorChangedListener listener) {
        this.listener = listener;
    }

    void setColor(int color, boolean notify) {
        float[] hsv = new float[3];
        Color.colorToHSV(color, hsv);
        hue = hsv[0] % 360f;
        saturation = clamp01(hsv[1]);
        value = clamp01(hsv[2]);
        invalidate();
        if (notify) {
            emitColor();
        }
    }

    void setBrightness(float brightness, boolean notify) {
        value = clamp01(brightness);
        invalidate();
        if (notify) {
            emitColor();
        }
    }

    int getSelectedColor() {
        return Color.HSVToColor(new float[]{hue, saturation, value});
    }

    private void ensureBitmap() {
        if (wheelBitmap != null) {
            return;
        }
        int[] pixels = new int[BITMAP_SIZE * BITMAP_SIZE];
        float center = BITMAP_SIZE / 2f;
        float[] hsv = new float[3];
        hsv[2] = 1f;
        for (int y = 0; y < BITMAP_SIZE; y++) {
            for (int x = 0; x < BITMAP_SIZE; x++) {
                float dx = x + 0.5f - center;
                float dy = y + 0.5f - center;
                float distance = (float) Math.hypot(dx, dy);
                if (distance > BITMAP_RADIUS) {
                    continue;
                }
                float angle = (float) Math.toDegrees(Math.atan2(dy, dx));
                hsv[0] = (angle + 360f) % 360f;
                hsv[1] = Math.min(1f, distance / BITMAP_RADIUS);
                pixels[y * BITMAP_SIZE + x] = Color.HSVToColor(hsv);
            }
        }
        wheelBitmap = Bitmap.createBitmap(
                pixels,
                BITMAP_SIZE,
                BITMAP_SIZE,
                Bitmap.Config.ARGB_8888
        );
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        ensureBitmap();
        float size = Math.min(getWidth(), getHeight()) - dp(8f);
        float left = (getWidth() - size) / 2f;
        float top = (getHeight() - size) / 2f;
        destination.set(left, top, left + size, top + size);
        canvas.drawBitmap(wheelBitmap, null, destination, bitmapPaint);
        canvas.drawOval(destination, edgePaint);

        float radius = size / 2f;
        float angle = (float) Math.toRadians(hue);
        float markerRadius = radius * saturation;
        float markerX = destination.centerX() + (float) Math.cos(angle) * markerRadius;
        float markerY = destination.centerY() + (float) Math.sin(angle) * markerRadius;
        canvas.drawCircle(markerX, markerY, dp(7f), markerOuterPaint);
        canvas.drawCircle(markerX, markerY, dp(7f), markerInnerPaint);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) {
            return false;
        }
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_MOVE:
                getParent().requestDisallowInterceptTouchEvent(true);
                updateFromTouch(event.getX(), event.getY());
                return true;
            case MotionEvent.ACTION_UP:
                updateFromTouch(event.getX(), event.getY());
                getParent().requestDisallowInterceptTouchEvent(false);
                performClick();
                return true;
            case MotionEvent.ACTION_CANCEL:
                getParent().requestDisallowInterceptTouchEvent(false);
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }

    @Override
    public boolean performClick() {
        super.performClick();
        return true;
    }

    private void updateFromTouch(float x, float y) {
        float radius = Math.min(getWidth(), getHeight()) / 2f - dp(4f);
        float dx = x - getWidth() / 2f;
        float dy = y - getHeight() / 2f;
        float distance = (float) Math.hypot(dx, dy);
        saturation = clamp01(distance / Math.max(1f, radius));
        hue = (float) ((Math.toDegrees(Math.atan2(dy, dx)) + 360.0) % 360.0);
        invalidate();
        emitColor();
    }

    private void emitColor() {
        if (listener != null) {
            listener.onColorChanged(getSelectedColor());
        }
    }

    private float dp(float value) {
        return value * density;
    }

    private static float clamp01(float value) {
        return Math.max(0f, Math.min(1f, value));
    }
}
