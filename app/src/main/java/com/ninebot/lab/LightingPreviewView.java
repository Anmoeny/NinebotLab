package com.ninebot.lab;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.View;

/** 三区灯效实时预览：常亮 / 爆闪 / 呼吸 / 双色交替 / 彩虹 / 双色呼吸。 */
final class LightingPreviewView extends View {
    private static final int[][] RAINBOW = {
            {0xFF, 0x00, 0x00}, {0xFF, 0x30, 0x00}, {0xFF, 0x60, 0x00}, {0xFF, 0x8F, 0x00},
            {0xFF, 0xBF, 0x00}, {0xFF, 0xEF, 0x00}, {0xDF, 0xFF, 0x00}, {0xAF, 0xFF, 0x00},
            {0x7F, 0xFF, 0x00}, {0x4F, 0xFF, 0x00}, {0x20, 0xFF, 0x00}, {0x00, 0xFF, 0x10},
            {0x00, 0xFF, 0x40}, {0x00, 0xFF, 0x70}, {0x00, 0xFF, 0x9F}, {0x00, 0xFF, 0xCF},
            {0x00, 0xFF, 0xFF}, {0x00, 0xCF, 0xFF}, {0x00, 0x9F, 0xFF}, {0x00, 0x70, 0xFF},
            {0x00, 0x40, 0xFF}, {0x00, 0x10, 0xFF}, {0x20, 0x00, 0xFF}, {0x4F, 0x00, 0xFF},
            {0x7F, 0x00, 0xFF}, {0xAF, 0x00, 0xFF}, {0xDF, 0x00, 0xFF}, {0xFF, 0x00, 0xEF},
            {0xFF, 0x00, 0xCF}, {0xFF, 0x00, 0x9F}, {0xFF, 0x00, 0x70}, {0xFF, 0x00, 0x40}
    };

    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glowPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private final String[] zoneLabels = {"P 档 / 低速", "正常行车", "高功率 / 氮气"};
    private LightingStudioConfig config;
    private long startMs;
    private boolean running;

    LightingPreviewView(Context context) {
        super(context);
        labelPaint.setColor(AppUi.MUTED);
        labelPaint.setTextSize(AppUi.dp(context, 11));
        valuePaint.setColor(AppUi.DIM);
        valuePaint.setTextSize(AppUi.dp(context, 10));
        glowPaint.setColor(0x22FFFFFF);
        startMs = System.currentTimeMillis();
    }

    void setConfig(LightingStudioConfig value) {
        this.config = value;
        invalidate();
    }

    void startAnimation() {
        if (running) return;
        running = true;
        startMs = System.currentTimeMillis();
        postInvalidateOnAnimation();
    }

    void stopAnimation() {
        running = false;
    }

    @Override protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        startAnimation();
    }

    @Override protected void onDetachedFromWindow() {
        stopAnimation();
        super.onDetachedFromWindow();
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (config == null) return;
        long now = System.currentTimeMillis() - startMs;
        LightingStudioConfig.Zone[] zones = {config.park, config.ride, config.nitro};
        int count = zones.length;
        float block = getHeight() / (float) count;
        float labelSize = labelPaint.getTextSize();
        float metaSize = valuePaint.getTextSize();
        float gap = AppUi.dp(getContext(), 3);
        float padding = AppUi.dp(getContext(), 12);
        float barHeight = Math.max(AppUi.dp(getContext(), 10),
                block - labelSize - metaSize - gap * 4f);
        for (int index = 0; index < count; index++) {
            float top = index * block + gap;
            canvas.save();
            canvas.clipRect(0, index * block, getWidth(), (index + 1) * block);
            canvas.drawText(zoneLabels[index], padding, top + labelSize, labelPaint);
            float barTop = top + labelSize + gap;
            rect.set(padding, barTop, getWidth() - padding, barTop + barHeight);
            int color = render(zones[index], now);
            barPaint.setColor(0xFF000000 | (color & 0xFFFFFF));
            glowPaint.setColor(0x1F000000 | (color & 0xFFFFFF));
            RectF glow = new RectF(rect);
            glow.inset(-AppUi.dp(getContext(), 2), -AppUi.dp(getContext(), 2));
            canvas.drawRoundRect(glow, barHeight * 0.6f, barHeight * 0.6f, glowPaint);
            canvas.drawRoundRect(rect, barHeight * 0.45f, barHeight * 0.45f, barPaint);
            String meta = LightingStudioConfig.MODE_LABELS[zones[index].mode]
                    + " · #" + String.format("%06X", zones[index].primaryRgb & 0xFFFFFF);
            canvas.drawText(meta, padding, rect.bottom + gap + metaSize, valuePaint);
            canvas.restore();
        }
        if (running) postInvalidateOnAnimation();
    }

    private int render(LightingStudioConfig.Zone zone, long nowMs) {
        int primary = zone.primaryRgb & 0xFFFFFF;
        int second = zone.secondRgb & 0xFFFFFF;
        switch (zone.mode) {
            case LightingStudioConfig.MODE_SOLID:
                return primary;
            case LightingStudioConfig.MODE_STROBE: {
                double phase = (nowMs / 1000.0) * zone.freqHz;
                return (phase - Math.floor(phase)) < 0.5 ? primary : scale(primary, 0.06f);
            }
            case LightingStudioConfig.MODE_BREATH: {
                float p = breathPhase(nowMs, zone.breathShift);
                return scale(primary, 0.05f + 0.95f * p * p);
            }
            case LightingStudioConfig.MODE_DUAL_ALT: {
                double phase = (nowMs / 1000.0) * zone.freqHz;
                return (phase - Math.floor(phase)) < 0.5 ? primary : second;
            }
            case LightingStudioConfig.MODE_RAINBOW: {
                int step = (int) ((nowMs % 4096) / 128);
                int[] rgb = RAINBOW[step % RAINBOW.length];
                return (rgb[0] << 16) | (rgb[1] << 8) | rgb[2];
            }
            case LightingStudioConfig.MODE_DUAL_BREATH:
            default: {
                float p = breathPhase(nowMs, zone.breathShift);
                float mixed = p * p;
                int r = (int) (lerp((primary >> 16) & 0xFF, (second >> 16) & 0xFF, mixed));
                int g = (int) (lerp((primary >> 8) & 0xFF, (second >> 8) & 0xFF, mixed));
                int b = (int) (lerp(primary & 0xFF, second & 0xFF, mixed));
                float global = 0.18f + 0.82f * mixed;
                return (clamp255(r * global) << 16) | (clamp255(g * global) << 8) | clamp255(b * global);
            }
        }
    }

    private float breathPhase(long nowMs, int shift) {
        long periodMs = 500L << Math.max(0, Math.min(4, shift - 1));
        double angle = (nowMs % periodMs) / (double) periodMs * Math.PI * 2.0;
        return (float) (0.5 - 0.5 * Math.cos(angle));
    }

    private static float lerp(int from, int to, float t) {
        return from + (to - from) * t;
    }

    private static int clamp255(float value) {
        int v = (int) value;
        return v < 0 ? 0 : (v > 255 ? 255 : v);
    }

    private static int scale(int rgb, float factor) {
        int r = clamp255(((rgb >> 16) & 0xFF) * factor);
        int g = clamp255(((rgb >> 8) & 0xFF) * factor);
        int b = clamp255((rgb & 0xFF) * factor);
        return (r << 16) | (g << 8) | b;
    }
}
