package com.example.cn.ui.views;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RectF;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.View;

import com.example.cn.crawler.Graph;
import com.example.cn.crawler.GraphNode;
import com.example.cn.core.Fmt;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

/**
 * The visual pipeline canvas.
 *
 * <p>Renders the crawl graph as an instrumented node diagram: colour coded node cards with
 * animated bezier links, a targeting reticle on the selected node, live status rings while a
 * run is in flight, pinch zoom and drag-to-arrange. Positions are stored on the model in
 * canvas units (1 unit == 1dp at scale 1).</p>
 */
public class NodeGraphView extends View {

    public interface Listener {
        void onSelect(GraphNode node);

        void onMoved(GraphNode node);

        void onRequestAdd();

        void onDelete(GraphNode node);
    }

    public static final int ST_IDLE = 0;
    public static final int ST_RUNNING = 1;
    public static final int ST_OK = 2;
    public static final int ST_ERROR = 3;
    public static final int ST_SKIPPED = 4;

    private static final int C_BG = 0xFF080F18;
    private static final int C_GRID = 0x0DFFFFFF;
    private static final int C_TEXT = 0xFFDCEBF8;
    private static final int C_DIM = 0xFF6A8399;

    private Graph graph;
    private final Map<String, Integer> status = new HashMap<>();
    private String selectedId;
    private String runningId;

    private float scale = 1f;
    private float offX, offY;
    private static final float MIN_SCALE = 0.45f;
    private static final float MAX_SCALE = 2.4f;

    private final Paint pGrid = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pCard = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pCardStroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pAccent = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pSub = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pEdge = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pEdgeLive = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pBadge = new Paint(Paint.ANTI_ALIAS_FLAG);

    private final Path edgePath = new Path();
    private final RectF tmpRect = new RectF();

    private float nodeW = 138f;
    private float nodeH = 66f;
    private float gapX = 34f;
    private float gapY = 30f;

    private GestureDetector gestures;
    private ScaleGestureDetector pinch;

    private boolean dragging;
    private GraphNode dragNode;
    private float dragDX, dragDY;
    private float lastX, lastY;
    private long animPhase;
    private boolean animating;

    private final Runnable ticker = new Runnable() {
        @Override
        public void run() {
            animPhase += 16;
            steerSpider();
            invalidate();
            if (animating) {
                postOnAnimationDelayed(this, 16);
            }
        }
    };

    private Listener listener;

    // ---- 抓取蜘蛛：沿着流程里的步骤走，跑到哪一步就爬在哪个方块上
    private final SpiderPainter spider = new SpiderPainter();
    private float spiderX, spiderY;
    private float spiderTX, spiderTY;
    private float spiderHeading;
    private boolean spiderPlaced;
    private float spiderPhase;

    public NodeGraphView(Context c) {
        this(c, null);
    }

    public NodeGraphView(Context c, AttributeSet a) {
        super(c, a);
        setLayerType(LAYER_TYPE_HARDWARE, null);
        init();
    }

    private void init() {
        float d = getResources().getDisplayMetrics().density;
        nodeW *= d / 1.5f;
        nodeH *= d / 1.5f;
        pGrid.setColor(C_GRID);
        pGrid.setStrokeWidth(dp(0.6f));
        pCard.setColor(0xFF0D1A26);
        pCardStroke.setStyle(Paint.Style.STROKE);
        pCardStroke.setStrokeWidth(dp(1f));
        pAccent.setStyle(Paint.Style.FILL);
        pText.setColor(C_TEXT);
        pText.setTextSize(dp(11f));
        pText.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        pSub.setColor(C_DIM);
        pSub.setTextSize(dp(9f));
        pSub.setTypeface(Typeface.MONOSPACE);
        pEdge.setStyle(Paint.Style.STROKE);
        pEdge.setStrokeWidth(dp(1.4f));
        pEdge.setColor(0xFF1F3A52);
        pEdgeLive.setStyle(Paint.Style.STROKE);
        pEdgeLive.setStrokeWidth(dp(1.6f));
        pEdgeLive.setPathEffect(new DashPathEffect(new float[]{dp(7), dp(7)}, 0));
        pGlow.setStyle(Paint.Style.STROKE);
        pBadge.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        pBadge.setTextSize(dp(8f));

        gestures = new GestureDetector(getContext(), new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onDown(MotionEvent e) {
                return true;
            }

            @Override
            public boolean onSingleTapUp(MotionEvent e) {
                GraphNode hit = hitTest(e.getX(), e.getY());
                selectedId = hit == null ? null : hit.id;
                if (listener != null) {
                    listener.onSelect(hit);
                }
                invalidate();
                return true;
            }

            @Override
            public void onLongPress(MotionEvent e) {
                GraphNode hit = hitTest(e.getX(), e.getY());
                if (hit != null) {
                    dragNode = hit;
                    dragging = true;
                    float[] p = toCanvas(e.getX(), e.getY());
                    dragDX = p[0] - hit.x;
                    dragDY = p[1] - hit.y;
                    performHapticFeedback(android.view.HapticFeedbackConstants.LONG_PRESS);
                } else if (listener != null) {
                    listener.onRequestAdd();
                }
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                GraphNode hit = hitTest(e.getX(), e.getY());
                if (hit != null && listener != null) {
                    listener.onSelect(hit);
                }
                return true;
            }
        });
        pinch = new ScaleGestureDetector(getContext(), new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScale(ScaleGestureDetector d) {
                float ns = Math.max(MIN_SCALE, Math.min(MAX_SCALE, scale * d.getScaleFactor()));
                float fx = d.getFocusX(), fy = d.getFocusY();
                offX = fx - (fx - offX) * (ns / scale);
                offY = fy - (fy - offY) * (ns / scale);
                scale = ns;
                invalidate();
                return true;
            }
        });
    }

    public void setListener(Listener l) {
        this.listener = l;
    }

    public void setGraph(Graph g) {
        this.graph = g;
        this.status.clear();
        this.selectedId = g != null && !g.nodes.isEmpty() ? g.nodes.get(0).id : null;
        this.offX = dp(12);
        this.offY = dp(12);
        this.scale = 1f;
        autolayoutIfNeeded();
        invalidate();
    }

    public Graph getGraph() {
        return graph;
    }

    public void setSelected(String id) {
        selectedId = id;
        invalidate();
    }

    public void setNodeStatus(String id, int st) {
        status.put(id, st);
        invalidate();
    }

    public void clearStatus() {
        status.clear();
        runningId = null;
        invalidate();
    }

    public void setRunning(String id) {
        runningId = id;
        // 蜘蛛一直要动（没跑任务时也在原地摆腿），所以 ticker 常驻
        animating = true;
        removeCallbacks(ticker);
        postOnAnimation(ticker);
        invalidate();
    }

    public int getNodeStatus(String id) {
        Integer s = status.get(id);
        return s == null ? ST_IDLE : s;
    }

    private void autolayoutIfNeeded() {
        if (graph == null) {
            return;
        }
        for (GraphNode n : graph.nodes) {
            if (n.x <= 0 && n.y <= 0) {
                autolayout();
                return;
            }
        }
    }

    /** simple two-column flow layout in canvas units */
    public void autolayout() {
        if (graph == null) {
            return;
        }
        float x0 = 24, y0 = 26;
        for (int i = 0; i < graph.nodes.size(); i++) {
            GraphNode n = graph.nodes.get(i);
            int col = i % 2;
            int row = i / 2;
            n.x = x0 + col * (nodeW + gapX);
            n.y = y0 + row * (nodeH + gapY);
        }
        invalidate();
    }

    public void focusSelected() {
        if (graph == null) {
            return;
        }
        GraphNode n = null;
        for (GraphNode g : graph.nodes) {
            if (g.id.equals(selectedId)) {
                n = g;
            }
        }
        if (n == null) {
            return;
        }
        float cx = (getWidth() / 2f);
        float cy = (getHeight() / 2f);
        offX = cx - (n.x + nodeW / 2f) * scale;
        offY = cy - (n.y + nodeH / 2f) * scale;
        invalidate();
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    private float[] toCanvas(float sx, float sy) {
        return new float[]{(sx - offX) / scale, (sy - offY) / scale};
    }

    private GraphNode hitTest(float sx, float sy) {
        if (graph == null) {
            return null;
        }
        float[] p = toCanvas(sx, sy);
        for (int i = graph.nodes.size() - 1; i >= 0; i--) {
            GraphNode n = graph.nodes.get(i);
            if (p[0] >= n.x && p[0] <= n.x + nodeW && p[1] >= n.y && p[1] <= n.y + nodeH) {
                return n;
            }
        }
        return null;
    }

    @Override
    public boolean onTouchEvent(MotionEvent ev) {
        pinch.onTouchEvent(ev);
        if (!pinch.isInProgress()) {
            gestures.onTouchEvent(ev);
        }
        switch (ev.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastX = ev.getX();
                lastY = ev.getY();
                return true;
            case MotionEvent.ACTION_MOVE:
                if (dragging && dragNode != null) {
                    float[] p = toCanvas(ev.getX(), ev.getY());
                    float nx = Math.max(0, Math.min(1200, p[0] - dragDX));
                    float ny = Math.max(0, Math.min(1800, p[1] - dragDY));
                    dragNode.x = nx;
                    dragNode.y = ny;
                    invalidate();
                } else if (!pinch.isInProgress()) {
                    offX += ev.getX() - lastX;
                    offY += ev.getY() - lastY;
                    lastX = ev.getX();
                    lastY = ev.getY();
                    invalidate();
                }
                return true;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                if (dragging && dragNode != null && listener != null) {
                    listener.onMoved(dragNode);
                }
                dragging = false;
                dragNode = null;
                return true;
            default:
                return super.onTouchEvent(ev);
        }
    }

    // ------------------------------------------------------------------ drawing

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(C_BG);
        drawBackdrop(canvas);

        if (graph == null) {
            drawEmpty(canvas);
            return;
        }

        canvas.save();
        canvas.translate(offX, offY);
        canvas.scale(scale, scale);

        drawEdges(canvas);

        for (int i = 0; i < graph.nodes.size(); i++) {
            drawNode(canvas, graph.nodes.get(i), i);
        }
        drawSpider(canvas);
        canvas.restore();

        drawHud(canvas);
    }

    private void drawBackdrop(Canvas canvas) {
        float step = dp(22);
        int cols = (int) (getWidth() / step) + 2;
        int rows = (int) (getHeight() / step) + 2;
        for (int c = 0; c < cols; c++) {
            for (int r = 0; r < rows; r++) {
                canvas.drawCircle(c * step + 1, r * step + 1, dp(0.65f), pGrid);
            }
        }
        // horizon glow
        Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
        glow.setShader(new LinearGradient(0, 0, 0, getHeight(),
                new int[]{0x141A6B8A, 0x00000000, 0x0A0B2E3F}, new float[]{0f, 0.5f, 1f},
                Shader.TileMode.CLAMP));
        canvas.drawRect(0, 0, getWidth(), getHeight(), glow);
    }

    private void drawEmpty(Canvas canvas) {
        pText.setTextSize(dp(12));
        pText.setColor(C_DIM);
        canvas.drawText("NO PIPELINE", dp(20), dp(40), pText);
        pSub.setTextSize(dp(10));
        canvas.drawText("tap the palette to append a node", dp(20), dp(58), pSub);
    }

    private void drawEdges(Canvas canvas) {
        for (int i = 0; i + 1 < graph.nodes.size(); i++) {
            GraphNode a = graph.nodes.get(i);
            GraphNode b = graph.nodes.get(i + 1);
            boolean toRight = b.x >= a.x;
            float ax = a.x + (toRight ? nodeW : nodeW * 0.15f);
            float ay = a.y + nodeH / 2f;
            float bx = b.x + (toRight ? 0 : nodeW * 0.85f);
            float by = b.y + nodeH / 2f;
            float dx = Math.max(dp(28), Math.abs(bx - ax) * 0.5f);

            edgePath.reset();
            edgePath.moveTo(ax, ay);
            edgePath.cubicTo(ax + (toRight ? dx : -dx), ay, bx - (toRight ? dx : -dx), by, bx, by);

            boolean live = a.id.equals(runningId) || b.id.equals(runningId);
            if (live) {
                pEdgeLive.setColor(0xFF22D3EE);
                pEdgeLive.setPathEffect(new DashPathEffect(new float[]{dp(6), dp(6)}, animPhase * 0.06f));
                canvas.drawPath(edgePath, pEdgeLive);

                pGlow.setStrokeWidth(dp(5));
                pGlow.setColor(0x3322D3EE);
                pGlow.setPathEffect(null);
                canvas.drawPath(edgePath, pGlow);
            } else {
                pEdge.setColor(b.id.equals(selectedId) || a.id.equals(selectedId)
                        ? 0xFF2A5C77 : 0xFF1B3346);
                canvas.drawPath(edgePath, pEdge);
            }
            // direction pip
            pAccent.setColor(0x6622D3EE);
            canvas.drawCircle(bx, by, dp(1.8f), pAccent);
        }
    }

    private void drawNode(Canvas canvas, GraphNode n, int index) {
        GraphNode.Type meta = GraphNode.meta(n.type);
        int accent = meta.color;
        int st = getNodeStatus(n.id);
        boolean selected = n.id.equals(selectedId);
        boolean running = st == ST_RUNNING || n.id.equals(runningId);

        tmpRect.set(n.x, n.y, n.x + nodeW, n.y + nodeH);

        if (running) {
            float pulse = (float) (0.5 + 0.5 * Math.sin(animPhase / 220.0));
            pGlow.setColor(withAlpha(accent, (int) (60 + 70 * pulse)));
            pGlow.setStrokeWidth(dp(2 + 3 * pulse));
            pGlow.setPathEffect(null);
            canvas.drawRoundRect(tmpRect, dp(10), dp(10), pGlow);
        }

        // card body
        pCard.setColor(selected ? 0xFF112534 : 0xFF0C1825);
        canvas.drawRoundRect(tmpRect, dp(9), dp(9), pCard);
        pCardStroke.setColor(selected ? accent : 0xFF1D364A);
        pCardStroke.setStrokeWidth(selected ? dp(1.8f) : dp(1f));
        canvas.drawRoundRect(tmpRect, dp(9), dp(9), pCardStroke);

        // left accent bar
        pAccent.setColor(accent);
        canvas.drawRoundRect(n.x, n.y + dp(7), n.x + dp(3), n.y + nodeH - dp(7),
                dp(2), dp(2), pAccent);

        // index badge
        pBadge.setColor(accent);
        String idx = String.format(Locale.US, "%02d", index + 1);
        canvas.drawText(idx, n.x + dp(9), n.y + dp(15), pBadge);

        // type title
        pText.setColor(C_TEXT);
        pText.setTextSize(dp(11));
        canvas.drawText(meta.title, n.x + dp(9), n.y + dp(32), pText);

        // label
        pSub.setTextSize(dp(8.6f));
        pSub.setColor(0xFF8CA6BA);
        String label = n.label == null || n.label.isEmpty()
                ? (n.selector.isEmpty() ? meta.blurb : n.selector) : n.label;
        canvas.drawText(Fmt.clip(label, (int) (nodeW / dp(5.1f))), n.x + dp(9), n.y + dp(46), pSub);

        // footer: selector hint or wait
        pSub.setColor(C_DIM);
        String foot;
        if (!n.selector.isEmpty() && GraphNode.T_SELECT.equals(n.type)) {
            foot = Fmt.clip(n.selector, (int) (nodeW / dp(5.6f)));
        } else if (!n.selector.isEmpty()) {
            foot = Fmt.clip(n.selector, (int) (nodeW / dp(5.6f)));
        } else if (!n.extra.containsKey("__note")) {
            foot = n.waitMs + "ms";
        } else {
            foot = Fmt.clip(n.extra.get("__note"), (int) (nodeW / dp(5.6f)));
        }
        canvas.drawText(foot, n.x + dp(9), n.y + dp(58), pSub);

        // status dot
        int dotColor = statusColor(st);
        pAccent.setColor(dotColor);
        canvas.drawCircle(n.x + nodeW - dp(10), n.y + dp(12), dp(3.2f), pAccent);
        if (st == ST_RUNNING) {
            pGlow.setColor(withAlpha(0xFF22D3EE, 90));
            pGlow.setStrokeWidth(dp(1.2f));
            pGlow.setPathEffect(null);
            canvas.drawCircle(n.x + nodeW - dp(10), n.y + dp(12), dp(6f), pGlow);
        }

        // selection reticle corners
        if (selected) {
            pCardStroke.setColor(accent);
            pCardStroke.setStrokeWidth(dp(1.6f));
            float o = dp(4);
            float len = dp(9);
            RectF r = new RectF(n.x - o, n.y - o, n.x + nodeW + o, n.y + nodeH + o);
            // top-left
            canvas.drawLine(r.left, r.top, r.left + len, r.top, pCardStroke);
            canvas.drawLine(r.left, r.top, r.left, r.top + len, pCardStroke);
            // top-right
            canvas.drawLine(r.right - len, r.top, r.right, r.top, pCardStroke);
            canvas.drawLine(r.right, r.top, r.right, r.top + len, pCardStroke);
            // bottom-left
            canvas.drawLine(r.left, r.bottom - len, r.left, r.bottom, pCardStroke);
            canvas.drawLine(r.left, r.bottom, r.left + len, r.bottom, pCardStroke);
            // bottom-right
            canvas.drawLine(r.right - len, r.bottom, r.right, r.bottom, pCardStroke);
            canvas.drawLine(r.right, r.bottom - len, r.right, r.bottom, pCardStroke);
        }
    }

    /** 让蜘蛛朝"当前正在跑的那一步"移动，跑完一步就爬到下一个方块上。 */
    private void steerSpider() {
        if (graph == null || graph.nodes.isEmpty()) {
            return;
        }
        GraphNode target = null;
        for (GraphNode n : graph.nodes) {
            if (n.id.equals(runningId) || getNodeStatus(n.id) == ST_RUNNING) {
                target = n;
                break;
            }
        }
        if (target == null) {
            // 没有正在跑的：停在最后完成的那一步上，看着像"干完活了在歇着"
            for (int i = graph.nodes.size() - 1; i >= 0; i--) {
                if (getNodeStatus(graph.nodes.get(i).id) != ST_IDLE) {
                    target = graph.nodes.get(i);
                    break;
                }
            }
        }
        if (target == null) {
            target = graph.nodes.get(0);
        }

        // 目标点：方块顶部边缘，蜘蛛就"站"在卡片上
        spiderTX = target.x + nodeW * 0.5f;
        spiderTY = target.y - dp(4);

        if (!spiderPlaced) {
            spiderX = spiderTX;
            spiderY = spiderTY;
            spiderPlaced = true;
        }
        float dx = spiderTX - spiderX;
        float dy = spiderTY - spiderY;
        float dist = (float) Math.hypot(dx, dy);
        if (dist > 1f) {
            // 每帧最多走 6dp，看起来是"爬"过去而不是瞬移
            float stepLen = Math.min(dist, dp(6));
            spiderX += dx / dist * stepLen;
            spiderY += dy / dist * stepLen;
            float want = (float) Math.atan2(dy, dx);
            float diff = ((want - spiderHeading + (float) Math.PI * 3) % ((float) Math.PI * 2))
                    - (float) Math.PI;
            spiderHeading += diff * 0.25f;
            spiderPhase += stepLen * 0.55f;
        } else {
            spiderX = spiderTX;
            spiderY = spiderTY;
            // 到地方了就原地小幅摆动腿
            spiderPhase += 0.9f;
        }
    }

    private void drawSpider(Canvas canvas) {
        if (graph == null || graph.nodes.isEmpty() || !spiderPlaced) {
            return;
        }
        boolean busy = runningId != null;
        int accent = busy ? 0xFF22D3EE : 0xFF2EE6A8;
        float bodyR = dp(busy ? 5.2f : 4.2f);
        spider.draw(canvas, spiderX, spiderY, bodyR, spiderPhase, spiderHeading, accent,
                busy ? 255 : 190);
    }

    private void drawHud(Canvas canvas) {
        pSub.setColor(0xFF44596B);
        pSub.setTextSize(dp(8.5f));
        String hud = String.format(Locale.US, "ZOOM %.2fx  ·  %d NODES  ·  CANVAS %dx%d",
                scale, graph == null ? 0 : graph.nodes.size(),
                1200 / (int) Math.max(1, Math.round(dp(1))),
                1800 / (int) Math.max(1, Math.round(dp(1))));
        canvas.drawText(hud, dp(10), getHeight() - dp(10), pSub);

        if (graph != null && !graph.nodes.isEmpty()) {
            String path = "";
            int idx = 0;
            for (GraphNode n : graph.nodes) {
                if (n.id.equals(selectedId)) {
                    path = "NODE " + String.format(Locale.US, "%02d", idx + 1) + " / " + n.type.toUpperCase(Locale.US);
                    break;
                }
                idx++;
            }
            if (!path.isEmpty()) {
                pSub.setColor(0xFF22D3EE);
                pSub.setTextSize(dp(9f));
                float w = pSub.measureText(path);
                canvas.drawText(path, getWidth() - w - dp(10), getHeight() - dp(10), pSub);
            }
        }
    }

    private static int statusColor(int st) {
        switch (st) {
            case ST_RUNNING:
                return 0xFF22D3EE;
            case ST_OK:
                return 0xFF2EE6A8;
            case ST_ERROR:
                return 0xFFFF4D6D;
            case ST_SKIPPED:
                return 0xFFFFB020;
            default:
                return 0xFF2A4257;
        }
    }

    private static int withAlpha(int color, int alpha) {
        return (Math.max(0, Math.min(255, alpha)) << 24) | (color & 0x00FFFFFF);
    }

    @Override
    protected void onDetachedFromWindow() {
        animating = false;
        removeCallbacks(ticker);
        super.onDetachedFromWindow();
    }

    public void zoomBy(float factor) {
        float ns = Math.max(MIN_SCALE, Math.min(MAX_SCALE, scale * factor));
        float cx = getWidth() / 2f;
        float cy = getHeight() / 2f;
        offX = cx - (cx - offX) * (ns / scale);
        offY = cy - (cy - offY) * (ns / scale);
        scale = ns;
        invalidate();
    }

    public void resetView() {
        if (graph != null) {
            autolayout();
        }
        scale = 1f;
        offX = dp(8);
        offY = dp(8);
        invalidate();
    }

    @Override
    public void setBackgroundColor(int color) {
        super.setBackgroundColor(Color.TRANSPARENT);
    }
}
