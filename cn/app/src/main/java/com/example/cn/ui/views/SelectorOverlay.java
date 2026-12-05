package com.example.cn.ui.views;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.DashPathEffect;
import android.graphics.Paint;
import android.graphics.RectF;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Transparent overlay drawn above the crawling webview.
 *
 * <p>Renders bounding boxes for every element matching the current selector and the
 * crosshair reticle used while sampling. This is the visual half of "可视化爬虫": the user
 * sees exactly what the engine is about to read.</p>
 */
public class SelectorOverlay extends View {

    private final Paint boxStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint boxFill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tagBg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint tagText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint cross = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint reticle = new Paint(Paint.ANTI_ALIAS_FLAG);

    // 抓取蜘蛛：在这页命中的元素之间一个个跳过去
    private final SpiderPainter spider = new SpiderPainter();
    private float spiderX, spiderY, spiderHeading, spiderPhase;
    private int spiderTarget;
    private int spiderLinger;
    private boolean spiderVisible;

    private final List<RectF> boxes = new ArrayList<>();
    private final List<String> labels = new ArrayList<>();
    private int accent = 0xFF22D3EE;
    private boolean reticleVisible;
    private float rx, ry;
    private String caption = "";
    private float scaleFactor = 1f;
    private long phase;
    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            phase += 16;
            stepSpider();
            if (reticleVisible || spiderVisible) {
                invalidate();
                postOnAnimationDelayed(this, 33);
            }
        }
    };

    public SelectorOverlay(Context c) {
        this(c, null);
    }

    public SelectorOverlay(Context c, AttributeSet a) {
        super(c, a);
        setWillNotDraw(false);
        boxStroke.setStyle(Paint.Style.STROKE);
        boxStroke.setStrokeWidth(dp(1.4f));
        boxFill.setStyle(Paint.Style.FILL);
        tagText.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        tagText.setTextSize(dp(8.5f));
        cross.setStrokeWidth(dp(1f));
        cross.setStyle(Paint.Style.STROKE);
        reticle.setStyle(Paint.Style.STROKE);
        reticle.setStrokeWidth(dp(1.2f));
        reticle.setPathEffect(new DashPathEffect(new float[]{dp(5), dp(4)}, 0));
        setClickable(false);
        setFocusable(false);
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    public void setAccent(int c) {
        accent = c;
        boxStroke.setColor(c);
        boxFill.setColor(withAlpha(c, 26));
        tagBg.setColor(withAlpha(c, 235));
        tagText.setColor(0xFF04141A);
        invalidate();
    }

    /** Feed the raw json array produced by the page (see agent.js matchRects). */
    public void setMatches(String json, float scale) {
        boxes.clear();
        labels.clear();
        scaleFactor = scale <= 0 ? 1f : scale;
        if (json == null || json.trim().isEmpty()) {
            invalidate();
            return;
        }
        try {
            JSONArray arr = new JSONArray(json);
            for (int i = 0; i < arr.length() && i < 60; i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) {
                    continue;
                }
                float x = (float) o.optDouble("x", 0) * scaleFactor;
                float y = (float) o.optDouble("y", 0) * scaleFactor;
                float w = (float) o.optDouble("w", 0) * scaleFactor;
                float h = (float) o.optDouble("h", 0) * scaleFactor;
                if (w <= 0 || h <= 0) {
                    continue;
                }
                boxes.add(new RectF(x, y, x + w, y + h));
                labels.add(o.optString("tag", "").toUpperCase());
            }
        } catch (Exception ignored) {
        }
        resetSpider();
        invalidate();
    }

    public void clearMatches() {
        boxes.clear();
        labels.clear();
        resetSpider();
        invalidate();
    }

    private void resetSpider() {
        spiderTarget = 0;
        spiderLinger = 0;
        spiderVisible = !boxes.isEmpty();
        if (spiderVisible) {
            RectF r = boxes.get(0);
            spiderX = r.left + r.width() / 2f;
            spiderY = r.top;
        }
        removeCallbacks(ticker);
        if (spiderVisible || reticleVisible) {
            postOnAnimation(ticker);
        }
    }

    /** 蜘蛛沿着这一页的命中框逐个跳：跳到一个框上停一会儿，再跳下一个。 */
    private void stepSpider() {
        if (boxes.isEmpty()) {
            spiderVisible = false;
            return;
        }
        spiderVisible = true;
        if (spiderTarget >= boxes.size()) {
            spiderTarget = 0;
        }
        RectF r = boxes.get(spiderTarget);
        float tx = r.left + r.width() / 2f;
        float ty = r.top - dp(2);
        float dx = tx - spiderX;
        float dy = ty - spiderY;
        float dist = (float) Math.hypot(dx, dy);
        if (dist < dp(2)) {
            spiderPhase += 1f;
            if (++spiderLinger > 18) {
                spiderLinger = 0;
                spiderTarget++;
            }
        } else {
            float step = Math.min(dist, dp(9));
            spiderX += dx / dist * step;
            spiderY += dy / dist * step;
            spiderHeading = (float) Math.atan2(dy, dx);
            spiderPhase += step * 0.5f;
        }
    }

    public void setReticle(boolean visible, float x, float y) {
        reticleVisible = visible;
        rx = x;
        ry = y;
        removeCallbacks(ticker);
        if (visible) {
            postOnAnimation(ticker);
        }
        invalidate();
    }

    public void setCaption(String text) {
        caption = text == null ? "" : text;
        invalidate();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);

        for (int i = 0; i < boxes.size(); i++) {
            RectF r = boxes.get(i);
            canvas.drawRect(r, boxFill);
            canvas.drawRect(r, boxStroke);
            // corner nicks
            float n = Math.min(dp(6), Math.min(r.width(), r.height()) / 3f);
            boxStroke.setStrokeWidth(dp(2f));
            canvas.drawLine(r.left, r.top, r.left + n, r.top, boxStroke);
            canvas.drawLine(r.left, r.top, r.left, r.top + n, boxStroke);
            canvas.drawLine(r.right - n, r.bottom, r.right, r.bottom, boxStroke);
            canvas.drawLine(r.right, r.bottom - n, r.right, r.bottom, boxStroke);
            boxStroke.setStrokeWidth(dp(1.4f));

            if (i < 12) {
                String label = labels.get(i) + " " + (i + 1);
                float tw = tagText.measureText(label) + dp(6);
                float ty = Math.max(dp(2), r.top - dp(12));
                canvas.drawRoundRect(r.left, ty, r.left + tw, ty + dp(11), dp(2), dp(2), tagBg);
                canvas.drawText(label, r.left + dp(3), ty + dp(8.4f), tagText);
            }
        }

        if (spiderVisible && !boxes.isEmpty()) {
            RectF t = boxes.get(Math.min(spiderTarget, boxes.size() - 1));
            spider.draw(canvas, t.right - dp(7), Math.max(dp(6), t.top) - dp(4), dp(3.4f),
                    spiderPhase, spiderHeading, 0xFF9BE22D, 235);
        }

        if (reticleVisible) {
            float pulse = (float) (0.5 + 0.5 * Math.sin(phase / 180.0));
            cross.setColor(withAlpha(0xFF22D3EE, 120));
            canvas.drawLine(0, ry, getWidth(), ry, cross);
            canvas.drawLine(rx, 0, rx, getHeight(), cross);
            reticle.setColor(accent);
            float rad = dp(13) + pulse * dp(4);
            canvas.drawCircle(rx, ry, rad, reticle);
            canvas.drawCircle(rx, ry, dp(2f), tagBg);
        }

        if (!caption.isEmpty()) {
            float pad = dp(6);
            float tw = tagText.measureText(caption) + pad * 2;
            float th = dp(17);
            float x = dp(8);
            float y = dp(8);
            tagBg.setColor(0xE6000000);
            canvas.drawRoundRect(x, y, x + tw, y + th, dp(4), dp(4), tagBg);
            tagText.setColor(accent);
            canvas.drawText(caption, x + pad, y + th - dp(5), tagText);
            tagBg.setColor(withAlpha(accent, 235));
            tagText.setColor(0xFF04141A);
        }
    }

    private static int withAlpha(int c, int a) {
        return (Math.max(0, Math.min(255, a)) << 24) | (c & 0x00FFFFFF);
    }
}
