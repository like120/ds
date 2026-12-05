package com.example.cn.ui.views;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

/** Segmented level meter used for fabric health / throughput readouts. */
public class MeterView extends View {

    private final Paint bg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private float value = 0.62f;
    private int color = 0xFF2EE6A8;
    private int segments = 18;

    public MeterView(Context c) {
        this(c, null);
    }

    public MeterView(Context c, AttributeSet a) {
        super(c, a);
        bg.setColor(0xFF132433);
        fill.setStyle(Paint.Style.FILL);
        if (a != null) {
            android.content.res.TypedArray ta = c.obtainStyledAttributes(a,
                    com.example.cn.R.styleable.MeterView);
            color = ta.getColor(com.example.cn.R.styleable.MeterView_meterColor, color);
            value = ta.getFloat(com.example.cn.R.styleable.MeterView_meterValue, value);
            segments = ta.getInt(com.example.cn.R.styleable.MeterView_meterSegments, segments);
            ta.recycle();
        }
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    public void setValue(float v) {
        value = Math.max(0f, Math.min(1f, v));
        invalidate();
    }

    public void setColor(int c) {
        color = c;
        invalidate();
    }

    public void setSegments(int n) {
        segments = Math.max(4, n);
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float w = getWidth();
        float h = getHeight();
        float gap = dp(2);
        float segW = (w - gap * (segments - 1)) / segments;
        int lit = (int) Math.ceil(segments * value);
        fill.setShader(new LinearGradient(0, 0, w, 0,
                new int[]{color, withAlpha(color, 140)}, null, Shader.TileMode.CLAMP));
        for (int i = 0; i < segments; i++) {
            float x = i * (segW + gap);
            if (i < lit) {
                canvas.drawRect(x, 0, x + segW, h, fill);
            } else {
                canvas.drawRect(x, 0, x + segW, h, bg);
            }
        }
    }

    private static int withAlpha(int c, int a) {
        return (Math.max(0, Math.min(255, a)) << 24) | (c & 0x00FFFFFF);
    }
}
