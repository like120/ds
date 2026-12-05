package com.example.cn.ui.views;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.util.AttributeSet;
import android.view.View;

/** Faint technical grid backdrop used behind panels that need texture. */
public class GridView extends View {

    private final Paint major = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint minor = new Paint(Paint.ANTI_ALIAS_FLAG);

    public GridView(Context c) {
        this(c, null);
    }

    public GridView(Context c, AttributeSet a) {
        super(c, a);
        major.setColor(0x0FFFFFFF);
        major.setStrokeWidth(dp(0.7f));
        minor.setColor(0x06FFFFFF);
        minor.setStrokeWidth(dp(0.5f));
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        float stepBig = dp(56);
        float stepSmall = dp(14);
        float w = getWidth();
        float h = getHeight();
        for (float x = 0; x <= w; x += stepSmall) {
            canvas.drawLine(x, 0, x, h, minor);
        }
        for (float y = 0; y <= h; y += stepSmall) {
            canvas.drawLine(0, y, w, y, minor);
        }
        for (float x = 0; x <= w; x += stepBig) {
            canvas.drawLine(x, 0, x, h, major);
        }
        for (float y = 0; y <= h; y += stepBig) {
            canvas.drawLine(0, y, w, y, major);
        }
    }
}
