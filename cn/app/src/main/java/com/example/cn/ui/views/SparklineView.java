package com.example.cn.ui.views;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.Shader;
import android.util.AttributeSet;
import android.view.View;

import java.util.ArrayList;
import java.util.List;

/** Tiny area sparkline used inside the metric cards. */
public class SparklineView extends View {

    private final List<Float> points = new ArrayList<>();
    private final Paint line = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint dot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final Path areaPath = new Path();
    private int color = 0xFF22D3EE;
    private boolean installed;

    public SparklineView(Context c) {
        this(c, null);
    }

    public SparklineView(Context c, AttributeSet a) {
        super(c, a);
        line.setStyle(Paint.Style.STROKE);
        line.setStrokeWidth(dp(1.5f));
        line.setStrokeCap(Paint.Cap.ROUND);
        line.setStrokeJoin(Paint.Join.ROUND);
        if (a != null) {
            android.content.res.TypedArray ta = c.obtainStyledAttributes(a,
                    com.example.cn.R.styleable.SparklineView);
            color = ta.getColor(com.example.cn.R.styleable.SparklineView_sparkColor, color);
            ta.recycle();
        }
        line.setColor(color);
        install(new float[]{0.2f, 0.35f, 0.3f, 0.55f, 0.5f, 0.7f, 0.62f, 0.8f});
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    public void setColor(int c) {
        color = c;
        installed = false;
        installDefault();
        invalidate();
    }

    public void install(float[] seed) {
        points.clear();
        for (float f : seed) {
            points.add(f);
        }
        installed = true;
        invalidate();
    }

    private void installDefault() {
        install(new float[]{0.25f, 0.4f, 0.3f, 0.5f, 0.45f, 0.7f, 0.6f, 0.75f});
    }

    public void push(float value) {
        if (!installed) {
            installDefault();
        }
        points.add(Math.max(0.02f, Math.min(1f, value)));
        while (points.size() > 48) {
            points.remove(0);
        }
        invalidate();
    }

    public void reset() {
        points.clear();
        installDefault();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        if (points.size() < 2) {
            return;
        }
        float w = getWidth();
        float h = getHeight();
        float pad = dp(2);
        float stepX = (w - pad * 2) / (points.size() - 1);

        path.reset();
        areaPath.reset();
        for (int i = 0; i < points.size(); i++) {
            float x = pad + i * stepX;
            float y = h - pad - points.get(i) * (h - pad * 2);
            if (i == 0) {
                path.moveTo(x, y);
                areaPath.moveTo(x, h - pad);
                areaPath.lineTo(x, y);
            } else {
                path.lineTo(x, y);
                areaPath.lineTo(x, y);
            }
        }
        areaPath.lineTo(w - pad, h - pad);
        areaPath.close();

        fill.setShader(new LinearGradient(0, 0, 0, h,
                new int[]{withAlpha(color, 70), withAlpha(color, 0)}, null, Shader.TileMode.CLAMP));
        canvas.drawPath(areaPath, fill);
        line.setColor(color);
        canvas.drawPath(path, line);

        float lx = w - pad;
        float ly = h - pad - points.get(points.size() - 1) * (h - pad * 2);
        dot.setColor(color);
        canvas.drawCircle(lx, ly, dp(2.1f), dot);
    }

    private static int withAlpha(int c, int a) {
        return (Math.max(0, Math.min(255, a)) << 24) | (c & 0x00FFFFFF);
    }
}
