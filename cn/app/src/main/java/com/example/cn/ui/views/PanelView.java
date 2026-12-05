package com.example.cn.ui.views;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.RectF;
import android.util.AttributeSet;
import android.widget.FrameLayout;

/**
 * A framed instrument panel: hairline border, corner ticks and an optional colour rail,
 * matching the deck styling used throughout the app.
 */
public class PanelView extends FrameLayout {

    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tick = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint rail = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint wash = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final RectF rect = new RectF();
    private int accent = 0xFF22D3EE;
    private boolean showRail = true;
    private float radius;

    public PanelView(Context c) {
        this(c, null);
    }

    public PanelView(Context c, AttributeSet a) {
        super(c, a);
        setWillNotDraw(false);
        setLayerType(LAYER_TYPE_SOFTWARE, null);
        if (a != null) {
            android.content.res.TypedArray ta = c.obtainStyledAttributes(a,
                    com.example.cn.R.styleable.PanelView);
            accent = ta.getColor(com.example.cn.R.styleable.PanelView_panelAccent, accent);
            showRail = ta.getBoolean(com.example.cn.R.styleable.PanelView_panelRail, true);
            radius = ta.getDimension(com.example.cn.R.styleable.PanelView_panelRadius, dp(12));
            ta.recycle();
        }
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeWidth(dp(1f));
        stroke.setColor(0xFF17293B);
        tick.setStyle(Paint.Style.STROKE);
        tick.setStrokeWidth(dp(1.2f));
        rail.setStyle(Paint.Style.FILL);
        radius = dp(12);
        rail.setColor(accent);
        wash.setColor(withAlpha(accent, 14));
        stroke.setColor(0xFF17293B);
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    public void setAccent(int color) {
        accent = color;
        rail.setColor(color);
        wash.setColor(withAlpha(color, 14));
        invalidate();
    }

    public void setShowRail(boolean show) {
        showRail = show;
        invalidate();
    }

    public void setCornerRadius(float dpValue) {
        radius = dp(dpValue);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        int w = getWidth();
        int h = getHeight();
        float inset = dp(0.5f);
        rect.set(inset, inset, w - inset, h - inset);

        canvas.drawRoundRect(rect, radius, radius, wash);
        canvas.drawRoundRect(rect, radius, radius, stroke);

        float len = dp(10);
        tick.setColor(withAlpha(accent, 170));
        // corner brackets
        canvas.drawLine(rect.left, rect.top + len, rect.left, rect.top, tick);
        canvas.drawLine(rect.left, rect.top, rect.left + len, rect.top, tick);
        canvas.drawLine(rect.right - len, rect.top, rect.right, rect.top, tick);
        canvas.drawLine(rect.right, rect.top, rect.right, rect.top + len, tick);
        canvas.drawLine(rect.left, rect.bottom - len, rect.left, rect.bottom, tick);
        canvas.drawLine(rect.left, rect.bottom, rect.left + len, rect.bottom, tick);
        canvas.drawLine(rect.right - len, rect.bottom, rect.right, rect.bottom, tick);
        canvas.drawLine(rect.right, rect.bottom - len, rect.right, rect.bottom, tick);

        if (showRail) {
            canvas.drawRoundRect(rect.left, rect.top + dp(12), rect.left + dp(2.5f),
                    rect.bottom - dp(12), dp(2), dp(2), rail);
        }
    }

    private static int withAlpha(int c, int a) {
        return (Math.max(0, Math.min(255, a)) << 24) | (c & 0x00FFFFFF);
    }
}
