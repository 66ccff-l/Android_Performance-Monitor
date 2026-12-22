package com.floatmon.monitor;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.os.SystemClock;
import android.util.AttributeSet;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewConfiguration;

import java.util.List;
import java.util.Locale;

public final class StatsView extends View {
    public interface GestureListener {
        void onDragStart();

        void onDragBy(float dx, float dy);

        void onDragEnd();

        void onOpenSettings();

        void onToggleCompact(boolean compact);
    }

    private static final float DESIGN_W = 360f;
    private static final float BASE_H = 380f;
    private static final float ROW_TOP = 48f;
    private static final float ROW_GAP = 32f;
    private static final float CLUSTER_TOP = 150f;
    private static final float CLUSTER_H = 36f;
    private static final float LOWER_GAP = 20f;
    private static final float LOWER_ROW_H = 36f;

    private final Paint bgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint borderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dividerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringTrackPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint ringPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint labelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint hashPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint valuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint unitPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint extraPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint centerLabelPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint centerValuePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint underPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint footerPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint barPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint errorBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF tmpRect = new RectF();

    private int accent = 0xFF8FD3FF;
    private int accent2 = 0xFFA8E6C9;
    private int textMain = 0xFFF4F8EF;
    private int textDim = 0xFFB5C0B0;
    private int textFaint = 0xFF7A8677;
    private int warn = 0xFFFFC36B;
    private int ringTrackColor = 0x30FFFFFF;
    private int panelColor = 0xFF1A1F18;
    private int borderColor = 0x33FFFFFF;
    private int dividerColor = 0x18FFFFFF;
    private int barBgColor = 0x22FFFFFF;
    private int footerColor = 0x66FFFFFF;
    private int errorBgColor = 0x2EFFC36B;
    private boolean dark = true;

    private MonitorSnapshot snapshot;
    private GestureListener gestures;
    private float scale = 1f;
    private int bgOpacityPct = 88;
    private int contentOpacityPct = 100;
    private boolean compact;

    private float downRawX;
    private float downRawY;
    private boolean dragging;
    private boolean longPressFired;
    private int touchSlop;
    private int activePointerId = -1;
    private final Runnable longPressRunnable;

    public StatsView(Context context) {
        this(context, null);
    }

    public StatsView(Context context, AttributeSet attrs) {
        super(context, attrs);
        setClickable(true);
        setLongClickable(true);
        setFocusable(false);
        touchSlop = ViewConfiguration.get(context).getScaledTouchSlop();

        Typeface medium = Typeface.create("sans-serif-medium", Typeface.NORMAL);
        Typeface condensedBold = Typeface.create("sans-serif-condensed", Typeface.BOLD);
        Typeface regular = Typeface.create("sans-serif", Typeface.NORMAL);

        labelPaint.setTypeface(medium);
        labelPaint.setColor(textDim);
        hashPaint.setTypeface(medium);
        hashPaint.setColor(textFaint);
        valuePaint.setTypeface(condensedBold);
        valuePaint.setColor(textMain);
        valuePaint.setSubpixelText(true);
        unitPaint.setTypeface(regular);
        unitPaint.setColor(textFaint);
        extraPaint.setTypeface(medium);
        extraPaint.setColor(accent);
        centerLabelPaint.setTypeface(medium);
        centerLabelPaint.setColor(textDim);
        centerLabelPaint.setTextAlign(Paint.Align.CENTER);
        centerValuePaint.setTypeface(condensedBold);
        centerValuePaint.setColor(textMain);
        centerValuePaint.setTextAlign(Paint.Align.CENTER);
        centerValuePaint.setSubpixelText(true);
        underPaint.setTypeface(medium);
        underPaint.setColor(textDim);
        underPaint.setTextAlign(Paint.Align.CENTER);
        footerPaint.setTypeface(regular);
        footerPaint.setColor(0x66FFFFFF);
        footerPaint.setTextAlign(Paint.Align.RIGHT);
        ringTrackPaint.setStyle(Paint.Style.STROKE);
        ringTrackPaint.setStrokeCap(Paint.Cap.ROUND);
        ringTrackPaint.setColor(0x30FFFFFF);
        ringPaint.setStyle(Paint.Style.STROKE);
        ringPaint.setStrokeCap(Paint.Cap.ROUND);
        borderPaint.setStyle(Paint.Style.STROKE);
        dividerPaint.setStrokeWidth(1f);
        barBgPaint.setColor(0x22FFFFFF);
        barPaint.setColor(accent);
        errorBgPaint.setColor(errorBgColor);
        applyPalette(Prefs.darkMode(context));

        longPressRunnable = () -> {
            if (gestures != null && !dragging) {
                longPressFired = true;
                performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                gestures.onOpenSettings();
            }
        };
    }

    public void setGestureListener(GestureListener listener) {
        gestures = listener;
    }

    public void setDark(boolean dark) {
        if (this.dark == dark) return;
        applyPalette(dark);
        invalidate();
    }

    private void applyPalette(boolean dark) {
        this.dark = dark;
        if (dark) {
            accent = 0xFF8FD3FF;
            accent2 = 0xFFA8E6C9;
            textMain = 0xFFF4F8EF;
            textDim = 0xFFB5C0B0;
            textFaint = 0xFF7A8677;
            warn = 0xFFFFC36B;
            ringTrackColor = 0x30FFFFFF;
            panelColor = 0xFF1A1F18;
            borderColor = 0x33FFFFFF;
            dividerColor = 0x18FFFFFF;
            barBgColor = 0x22FFFFFF;
            footerColor = 0x66FFFFFF;
            errorBgColor = 0x2EFFC36B;
        } else {
            accent = 0xFF2F7DD1;
            accent2 = 0xFF2F8F5B;
            textMain = 0xFF172016;
            textDim = 0xFF5A6656;
            textFaint = 0xFF879384;
            warn = 0xFFB7791F;
            ringTrackColor = 0x22000000;
            panelColor = 0xF5FFFFFF;
            borderColor = 0x26000000;
            dividerColor = 0x18000000;
            barBgColor = 0x1A000000;
            footerColor = 0x77000000;
            errorBgColor = 0x33B7791F;
        }
        labelPaint.setColor(textDim);
        hashPaint.setColor(textFaint);
        valuePaint.setColor(textMain);
        unitPaint.setColor(textFaint);
        extraPaint.setColor(accent);
        centerLabelPaint.setColor(textDim);
        centerValuePaint.setColor(textMain);
        underPaint.setColor(textDim);
        footerPaint.setColor(footerColor);
        ringTrackPaint.setColor(ringTrackColor);
        barBgPaint.setColor(barBgColor);
        borderPaint.setColor(borderColor);
        dividerPaint.setColor(dividerColor);
        errorBgPaint.setColor(errorBgColor);
    }

    private int loadRingColor(float pct) {
        int stage = Math.max(0, Math.min(3, (int) (Math.max(0f, Math.min(100f, pct)) / 25f)));
        if (dark) {
            switch (stage) {
                case 0: return 0xFF3DDC84;
                case 1: return 0xFFC6D93B;
                case 2: return 0xFFF2A93B;
                default: return 0xFFFF5C5C;
            }
        }
        switch (stage) {
            case 0: return 0xFF1F9D55;
            case 1: return 0xFF8A9B1F;
            case 2: return 0xFFC77700;
            default: return 0xFFD93636;
        }
    }

    private int batteryRingColor(int pct) {
        if (pct < 0) return textFaint;
        int step = Math.max(0, Math.min(10, pct / 10));
        final int[] darkColors = {
                0xFFE53935, 0xFFE64A19, 0xFFF57C00, 0xFFF9A825, 0xFFC0CA33,
                0xFF9CCC65, 0xFF66BB6A, 0xFF43A047, 0xFF2E7D32, 0xFF1B5E20, 0xFF145A32
        };
        final int[] lightColors = {
                0xFFD32F2F, 0xFFE64A19, 0xFFEF6C00, 0xFFF9A825, 0xFFAFB42B,
                0xFF7CB342, 0xFF4CAF50, 0xFF388E3C, 0xFF2E7D32, 0xFF1B5E20, 0xFF0D4A23
        };
        return (dark ? darkColors : lightColors)[step];
    }

    private static long primeMhz(MonitorSnapshot s) {
        if (s == null || s.clusters == null || s.clusters.isEmpty()) return 0;
        long max = 0;
        for (MonitorSnapshot.Cluster c : s.clusters) {
            if (c.curMhz > max) max = c.curMhz;
        }
        return max;
    }

    public void setScalePercent(int pct) {
        float s = Math.max(0.5f, Math.min(1.1f, pct / 100f));
        if (Math.abs(s - scale) > 0.001f) {
            scale = s;
            requestLayout();
        }
    }

    public int getDesiredWidthPx() {
        float density = getResources().getDisplayMetrics().density;
        return Math.round(196f * density * scale);
    }

    public void setBackgroundOpacityPercent(int pct) {
        bgOpacityPct = Math.max(0, Math.min(100, pct));
        invalidate();
    }

    public void setContentOpacityPercent(int pct) {
        contentOpacityPct = Math.max(0, Math.min(100, pct));
        invalidate();
    }

    public void setSnapshot(MonitorSnapshot s) {
        MonitorSnapshot old = snapshot;
        snapshot = s;
        setContentDescription(s == null ? "负载监视器正在连接" : s.summary());
        if (old == null || s == null || old.clusters.size() != s.clusters.size()) {
            requestLayout();
        }
        invalidate();
    }

    private int clusterCount() {
        if (snapshot == null || snapshot.clusters.isEmpty()) return 2;
        return Math.max(1, Math.min(3, snapshot.clusters.size()));
    }

    private float designHeight() {
        if (compact) return 150f;
        int n = clusterCount();
        return BASE_H + Math.max(0, n - 2) * CLUSTER_H;
    }

    private float lowerTop() {
        return CLUSTER_TOP + clusterCount() * CLUSTER_H + LOWER_GAP;
    }

    @Override
    protected void onMeasure(int widthMeasureSpec, int heightMeasureSpec) {
        int desiredW = getDesiredWidthPx();
        int w = resolveSize(desiredW, widthMeasureSpec);
        int desiredH = Math.round(w * designHeight() / DESIGN_W);
        int h = resolveSize(desiredH, heightMeasureSpec);
        setMeasuredDimension(w, h);
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float u = getWidth() / DESIGN_W;
        float h = designHeight();
        if (u <= 0) return;

        drawPanel(canvas, u, h);
        int contentAlpha = Math.round(255f * contentOpacityPct / 100f);
        int layer = contentAlpha < 255
                ? canvas.saveLayerAlpha(0, 0, getWidth(), h * u, contentAlpha)
                : -1;
        if (compact) {
            drawCompact(canvas, u);
        } else {
            drawRings(canvas, u);
            drawRows(canvas, u);
        }
        drawFooter(canvas, u, h);
        if (layer >= 0) canvas.restoreToCount(layer);
    }

    private static int scaleAlpha(int color, int factor255) {
        int a = Math.round(Color.alpha(color) * factor255 / 255f);
        return (color & 0x00FFFFFF) | (a << 24);
    }

    private void drawPanel(Canvas canvas, float u, float h) {
        int bgAlpha = Math.round(255f * bgOpacityPct / 100f);
        if (bgAlpha <= 0) return;
        bgPaint.setShader(null);
        bgPaint.setColor(scaleAlpha(panelColor, bgAlpha));
        tmpRect.set(0, 0, getWidth(), h * u);
        canvas.drawRoundRect(tmpRect, 27 * u, 27 * u, bgPaint);

        Paint shade = new Paint(Paint.ANTI_ALIAS_FLAG);
        shade.setShader(new LinearGradient(0, 0, 0, h * u,
                dark ? new int[]{0x00000000, scaleAlpha(0x38000000, bgAlpha)}
                        : new int[]{0x00FFFFFF, scaleAlpha(0x10000000, bgAlpha)},
                new float[]{0.35f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawRoundRect(tmpRect, 27 * u, 27 * u, shade);

        borderPaint.setStrokeWidth(1.1f * u);
        borderPaint.setColor(scaleAlpha(borderColor, bgAlpha));
        tmpRect.set(0.7f * u, 0.7f * u, getWidth() - 0.7f * u, h * u - 0.7f * u);
        canvas.drawRoundRect(tmpRect, 27 * u, 27 * u, borderPaint);

        Paint highlight = new Paint(Paint.ANTI_ALIAS_FLAG);
        highlight.setStrokeWidth(1.0f * u);
        highlight.setShader(new LinearGradient(20 * u, 0, (DESIGN_W - 20) * u, 0,
                dark ? new int[]{0x00FFFFFF, scaleAlpha(0x35FFFFFF, bgAlpha), 0x00FFFFFF}
                        : new int[]{0x00FFFFFF, scaleAlpha(0x66FFFFFF, bgAlpha), 0x00FFFFFF},
                new float[]{0f, 0.5f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawLine(22 * u, 1.2f * u, (DESIGN_W - 22) * u, 1.2f * u, highlight);

        if (!compact) {
            dividerPaint.setColor(scaleAlpha(dividerColor, bgAlpha));
            dividerPaint.setStrokeWidth(1f * u);
            canvas.drawLine(140 * u, 26 * u, 140 * u, (h - 26) * u, dividerPaint);
        }
    }

    private void drawRings(Canvas canvas, float u) {
        MonitorSnapshot s = snapshot;
        float cpuLoad = s == null ? 0 : s.cpuLoadPct;
        float gpuLoad = s == null ? 0 : s.gpuLoadPct;
        int battery = s == null ? -1 : s.batteryPct;

        drawRing(canvas, u, 68 * u, 72 * u, 40 * u, cpuLoad, loadRingColor(cpuLoad), "CPU",
                pct(cpuLoad, false));
        drawRing(canvas, u, 68 * u, 188 * u, 40 * u, gpuLoad, loadRingColor(gpuLoad), "GPU",
                pct(gpuLoad, false));
        drawRing(canvas, u, 68 * u, 300 * u, 44 * u, battery, batteryRingColor(battery), "BAT",
                battery >= 0 ? battery + "%" : "--");

        underPaint.setTextSize(16 * u);
        underPaint.setColor(textDim);
        canvas.drawText(primeMhz(s) <= 0 ? "--" : primeMhz(s) + " MHz",
                68 * u, 133 * u, underPaint);
        canvas.drawText(s == null || s.gpuMhz <= 0 ? "--" : s.gpuMhz + " MHz",
                68 * u, 249 * u, underPaint);
        underPaint.setColor(textFaint);
        canvas.drawText(s == null || s.batteryTempC < 0 ? "--" :
                        String.format(Locale.US, "%.1f°C", s.batteryTempC),
                68 * u, 368 * u, underPaint);
    }

    private void drawRing(Canvas canvas, float u, float cx, float cy, float r,
                          float pct, int color, String label, String centerValue) {
        ringTrackPaint.setStrokeWidth(6.5f * u);
        ringTrackPaint.setColor(ringTrackColor);
        canvas.drawCircle(cx, cy, r, ringTrackPaint);

        float value = Math.max(0f, Math.min(100f, pct));
        ringPaint.setStrokeWidth(6.5f * u);
        ringPaint.setColor(color);
        tmpRect.set(cx - r, cy - r, cx + r, cy + r);
        float sweep = Math.max(2.5f, value * 3.6f);
        canvas.drawArc(tmpRect, -90f, sweep, false, ringPaint);

        double end = Math.toRadians(-90 + sweep);
        Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
        dot.setColor(color);
        canvas.drawCircle((float) (cx + Math.cos(end) * r), (float) (cy + Math.sin(end) * r),
                2.2f * u, dot);

        centerLabelPaint.setTextSize(14.5f * u);
        centerLabelPaint.setColor(textFaint);
        canvas.drawText(label, cx, cy - 7 * u, centerLabelPaint);

        centerValuePaint.setTextSize(20f * u);
        centerValuePaint.setColor(textMain);
        canvas.drawText(centerValue, cx, cy + 18 * u, centerValuePaint);
    }

    private void drawCompact(Canvas canvas, float u) {
        MonitorSnapshot s = snapshot;
        float cpuLoad = s == null ? 0 : s.cpuLoadPct;
        float gpuLoad = s == null ? 0 : s.gpuLoadPct;
        int battery = s == null ? -1 : s.batteryPct;

        drawRing(canvas, u, 60 * u, 64 * u, 40 * u, cpuLoad, loadRingColor(cpuLoad), "CPU",
                pct(cpuLoad, false));
        drawRing(canvas, u, 180 * u, 64 * u, 40 * u, gpuLoad, loadRingColor(gpuLoad), "GPU",
                pct(gpuLoad, false));
        drawRing(canvas, u, 300 * u, 64 * u, 40 * u, battery, batteryRingColor(battery), "BAT",
                battery >= 0 ? battery + "%" : "--");

        underPaint.setTextSize(14.5f * u);
        underPaint.setColor(textDim);
        canvas.drawText(primeMhz(s) <= 0 ? "--" : primeMhz(s) + " MHz",
                60 * u, 132 * u, underPaint);
        canvas.drawText(s == null || s.gpuMhz <= 0 ? "--" : s.gpuMhz + " MHz",
                180 * u, 132 * u, underPaint);
        underPaint.setColor(textFaint);
        canvas.drawText(s == null || s.batteryTempC < 0 ? "--" :
                        String.format(Locale.US, "%.1f°C", s.batteryTempC),
                300 * u, 132 * u, underPaint);
    }

    private void drawRows(Canvas canvas, float u) {
        MonitorSnapshot s = snapshot;
        float labelSize = 21 * u;
        float valueSize = 28 * u;
        float unitSize = 13.5f * u;
        float extraSize = 17 * u;
        float y = ROW_TOP * u;

        setTextSizes(labelSize, valueSize, unitSize, extraSize);

        drawRow(canvas, u, y, "RAM", pct(s == null ? -1 : s.ramPct, false), null,
                gb(s == null ? -1 : s.ramUsedGb), accent);
        y += ROW_GAP * u;
        drawRow(canvas, u, y, "DDR", mhz(s == null ? 0 : s.ddrMts), "MT/s", null, accent);
        y += ROW_GAP * u;
        drawRow(canvas, u, y, "CPU", temp(s == null ? -1 : s.cpuTempC), "°C", null, accent);

        float cy = CLUSTER_TOP * u;
        if (s != null && !s.clusters.isEmpty()) {
            int n = Math.min(3, s.clusters.size());
            for (int i = 0; i < n; i++) {
                MonitorSnapshot.Cluster c = s.clusters.get(i);
                drawRow(canvas, u, cy, c.label().substring(1), mhz(c.curMhz), "MHz",
                        pct(c.loadPct, false), accent);
                float barY = cy + 11 * u;
                float barX = 222 * u;
                float barW = 120 * u;
                tmpRect.set(barX, barY, barX + barW, barY + 2.2f * u);
                canvas.drawRoundRect(tmpRect, 1.5f * u, 1.5f * u, barBgPaint);
                float fill = barW * Math.max(0f, Math.min(100f, c.loadPct)) / 100f;
                if (fill > 0) {
                    tmpRect.set(barX, barY, barX + fill, barY + 2.2f * u);
                    canvas.drawRoundRect(tmpRect, 1.5f * u, 1.5f * u, barPaint);
                }
                cy += CLUSTER_H * u;
            }
        } else {
            drawRow(canvas, u, cy, "0~7", "--", "MHz", "--", accent);
            cy += CLUSTER_H * u;
        }

        y = lowerTop() * u;
        drawRow(canvas, u, y, "GPU", mhz(s == null ? 0 : s.gpuMhz), "MHz",
                pct(s == null ? -1 : s.gpuLoadPct, false), accent2);
        y += LOWER_ROW_H * u;
        drawRow(canvas, u, y, "FPS", s == null ? "--" : s.fps, null, null, accent);
        y += LOWER_ROW_H * u;
        drawRow(canvas, u, y, "PWR", watts(s == null ? Float.NaN : s.batteryWatts), null, null, warn);
        y += LOWER_ROW_H * u;
        drawRow(canvas, u, y, "SWAP", pct(s == null ? -1 : s.swapPct, false), null,
                gb(s == null ? -1 : s.swapUsedGb), accent);
    }

    private void setTextSizes(float label, float value, float unit, float extra) {
        labelPaint.setTextSize(label);
        hashPaint.setTextSize(label * 0.92f);
        valuePaint.setTextSize(value);
        unitPaint.setTextSize(unit);
        extraPaint.setTextSize(extra);
    }

    private void drawRow(Canvas canvas, float u, float y, String label, String value,
                         String unit, String extra, int extraColor) {
        float x = 150 * u;
        hashPaint.setColor(textFaint);
        canvas.drawText("#", x, y, hashPaint);
        float hw = hashPaint.measureText("#");
        labelPaint.setColor(textDim);
        canvas.drawText(label, x + hw, y, labelPaint);

        float vx = 222 * u;
        valuePaint.setColor(textMain);
        canvas.drawText(value, vx, y, valuePaint);
        if (unit != null) {
            float vw = valuePaint.measureText(value);
            unitPaint.setColor(textFaint);
            canvas.drawText(unit, vx + vw + 4f * u, y, unitPaint);
        }
        if (extra != null) {
            extraPaint.setColor(extraColor);
            float ew = extraPaint.measureText(extra);
            canvas.drawText(extra, 344 * u - ew, y, extraPaint);
        }
    }

    private void drawFooter(Canvas canvas, float u, float h) {
        MonitorSnapshot s = snapshot;
        footerPaint.setTextSize(10.5f * u);
        if (s != null && s.error != null) {
            footerPaint.setColor(warn);
            footerPaint.setTextAlign(Paint.Align.LEFT);
            String msg = s.error;
            if (footerPaint.measureText(msg) > 190 * u) msg = "ROOT 未授权";
            tmpRect.set(150 * u, (h - 34) * u, 344 * u, (h - 12) * u);
            canvas.drawRoundRect(tmpRect, 8 * u, 8 * u, errorBgPaint);
            canvas.drawText(msg, 158 * u, (h - 19) * u, footerPaint);
            footerPaint.setTextAlign(Paint.Align.RIGHT);
            return;
        }
        if (s == null) {
            footerPaint.setColor(accent);
            footerPaint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText("正在连接…", 344 * u, (h - 13) * u, footerPaint);
            return;
        }
        long age = System.currentTimeMillis() - s.timestampMs;
        if (age > 6000) {
            footerPaint.setColor(warn);
            footerPaint.setTextAlign(Paint.Align.RIGHT);
            canvas.drawText("数据延迟 " + (age / 1000) + "s", 344 * u, (h - 13) * u, footerPaint);
        }
    }

    private static String pct(float v, boolean withSign) {
        if (v < 0) return "--";
        return Math.round(v) + "%";
    }

    private static String mhz(long v) {
        return v <= 0 ? "--" : Long.toString(v);
    }

    private static String temp(float v) {
        if (v < 0) return "--";
        return String.format(Locale.US, "%.1f", v);
    }

    private static String gb(float v) {
        if (v < 0) return "--";
        return String.format(Locale.US, "%.1fG", v);
    }

    private static String watts(float v) {
        if (Float.isNaN(v)) return "--";
        return String.format(Locale.US, "%+.2fW", v);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (!isEnabled()) return false;
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN: {
                activePointerId = event.getPointerId(0);
                downRawX = event.getRawX();
                downRawY = event.getRawY();
                dragging = false;
                longPressFired = false;
                if (gestures != null) gestures.onDragStart();
                removeCallbacks(longPressRunnable);
                postDelayed(longPressRunnable, 620);
                return true;
            }
            case MotionEvent.ACTION_MOVE: {
                int idx = event.findPointerIndex(activePointerId);
                if (idx < 0) return true;
                float dx = event.getRawX() - downRawX;
                float dy = event.getRawY() - downRawY;
                if (!dragging && Math.hypot(dx, dy) > touchSlop) {
                    dragging = true;
                    removeCallbacks(longPressRunnable);
                }
                if (dragging && gestures != null) gestures.onDragBy(dx, dy);
                return true;
            }
            case MotionEvent.ACTION_UP: {
                removeCallbacks(longPressRunnable);
                if (dragging && gestures != null) gestures.onDragEnd();
                if (!dragging && !longPressFired) performClick();
                activePointerId = -1;
                return true;
            }
            case MotionEvent.ACTION_CANCEL: {
                removeCallbacks(longPressRunnable);
                if (dragging && gestures != null) gestures.onDragEnd();
                activePointerId = -1;
                return true;
            }
            default:
                return true;
        }
    }

    @Override
    public boolean performClick() {
        super.performClick();
        compact = !compact;
        performHapticFeedback(android.view.HapticFeedbackConstants.KEYBOARD_TAP);
        if (gestures != null) gestures.onToggleCompact(compact);
        requestLayout();
        invalidate();
        post(() -> {
            setPivotX(getWidth() / 2f);
            setPivotY(getHeight() / 2f);
            animate().cancel();
            setScaleX(0.955f);
            setScaleY(0.955f);
            animate().scaleX(1f).scaleY(1f)
                    .setDuration(190)
                    .setInterpolator(new android.view.animation.OvershootInterpolator(1.1f))
                    .start();
        });
        return true;
    }

    @Override
    public boolean performLongClick() {
        if (gestures != null) {
            gestures.onOpenSettings();
            return true;
        }
        return super.performLongClick();
    }

    @Override
    protected void onDetachedFromWindow() {
        removeCallbacks(longPressRunnable);
        super.onDetachedFromWindow();
    }
}
