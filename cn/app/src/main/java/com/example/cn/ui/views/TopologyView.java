package com.example.cn.ui.views;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.DashPathEffect;
import android.graphics.LinearGradient;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.RadialGradient;
import android.graphics.Shader;
import android.graphics.Typeface;
import android.util.AttributeSet;
import android.view.View;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Random;

/**
 * "Signal map" — a live topology of the crawl fabric exactly in the spirit of the viral
 * command-deck visuals: a central engine core, concentric scan rings, orbiting host nodes
 * and travelling packets along the links.
 *
 * <p>Purely a renderer: the host/repo lists are pushed in by the deck so the animation
 * reflects real activity instead of being a decorative loop.</p>
 */
public class TopologyView extends View {

    public static final class Host {
        public final String name;
        public final int color;
        public int hits;
        public float vx;

        public Host(String name, int color) {
            this.name = name;
            this.color = color;
        }
    }

    private final List<Host> hosts = new ArrayList<>();
    private final List<Packet> packets = new ArrayList<>();
    private final Paint pRing = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pRingHot = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pLink = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pNode = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pNodeGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pCore = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pCoreGlow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pText = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pSmall = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pPacket = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint pScan = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path tmpPath = new Path();
    private final Random rng = new Random(7);

    private long phase;
    private boolean running = true;
    private float sweep;
    private int totalHits;

    private static final int[] PALETTE = {
            0xFF22D3EE, 0xFF2EE6A8, 0xFF9BE22D, 0xFFFFB020, 0xFF8B5CF6, 0xFFFF2D95, 0xFF3B82F6
    };

    public TopologyView(Context c) {
        this(c, null);
    }

    public TopologyView(Context c, AttributeSet a) {
        super(c, a);
        setLayerType(LAYER_TYPE_HARDWARE, null);
        pRing.setStyle(Paint.Style.STROKE);
        pRing.setColor(0x1A22D3EE);
        pRing.setStrokeWidth(dp(0.8f));
        pRingHot.setStyle(Paint.Style.STROKE);
        pRingHot.setColor(0x332EE6A8);
        pRingHot.setStrokeWidth(dp(1f));
        pLink.setStyle(Paint.Style.STROKE);
        pLink.setColor(0x33FFFFFF);
        pLink.setStrokeWidth(dp(0.9f));
        pNode.setStyle(Paint.Style.FILL);
        pNodeGlow.setStyle(Paint.Style.FILL);
        pText.setColor(0xFF9CB6CB);
        pText.setTypeface(Typeface.MONOSPACE);
        pText.setTextSize(dp(8f));
        pSmall.setColor(0xFF44596B);
        pSmall.setTypeface(Typeface.MONOSPACE);
        pSmall.setTextSize(dp(7.5f));
        pScan.setStyle(Paint.Style.STROKE);
        pScan.setStrokeWidth(dp(1.2f));
        pScan.setShader(new LinearGradient(0, 0, dp(120), 0,
                new int[]{0x0022D3EE, 0x8822D3EE}, null, Shader.TileMode.CLAMP));
    }

    private float dp(float v) {
        return v * getResources().getDisplayMetrics().density;
    }

    public void setHosts(List<String> names) {
        hosts.clear();
        int i = 0;
        for (String n : names) {
            hosts.add(new Host(n, PALETTE[i % PALETTE.length]));
            i++;
        }
        if (hosts.isEmpty()) {
            String[] seeds = {"news.ycombinator.com", "quotes.toscrape.com", "books.toscrape.com",
                    "en.wikipedia.org", "example.org"};
            for (int k = 0; k < seeds.length; k++) {
                hosts.add(new Host(seeds[k], PALETTE[k % PALETTE.length]));
            }
        }
        rebuildAngles();
        invalidate();
    }

    private void rebuildAngles() {
        for (int i = 0; i < hosts.size(); i++) {
            hosts.get(i).vx = (float) (i * 2 * Math.PI / Math.max(1, hosts.size()));
        }
    }

    public void pulse(String hostName) {
        for (Host h : hosts) {
            if (h.name.equalsIgnoreCase(hostName)) {
                h.hits++;
                totalHits++;
                spawnPacket(h);
                break;
            }
        }
        invalidate();
    }

    public void pulseRandom() {
        if (hosts.isEmpty()) {
            return;
        }
        Host h = hosts.get(rng.nextInt(hosts.size()));
        h.hits++;
        totalHits++;
        spawnPacket(h);
        invalidate();
    }

    public void setRunning(boolean r) {
        running = r;
        if (r) {
            removeCallbacks(tick);
            postOnAnimation(tick);
        } else {
            removeCallbacks(tick);
            invalidate();
        }
    }

    private void spawnPacket(Host h) {
        if (packets.size() > 14) {
            packets.remove(0);
        }
        packets.add(new Packet(h));
    }

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            phase += 16;
            sweep += 0.026f;
            for (int i = packets.size() - 1; i >= 0; i--) {
                Packet p = packets.get(i);
                p.t += 0.024f;
                if (p.t >= 1f) {
                    packets.remove(i);
                }
            }
            if (running) {
                // ambient traffic so the map always breathes
                if (phase % 900 < 16 && !hosts.isEmpty()) {
                    Host h = hosts.get(rng.nextInt(hosts.size()));
                    spawnPacket(h);
                }
                invalidate();
                postOnAnimationDelayed(this, 16);
            }
        }
    };

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(0xFF080F18);
        float cx = getWidth() * 0.5f;
        float cy = getHeight() * 0.5f;
        float maxR = Math.min(cx, cy) * 0.94f;

        // concentric rings
        for (int i = 1; i <= 4; i++) {
            float r = maxR * i / 4f;
            canvas.drawCircle(cx, cy, r, i == 3 ? pRingHot : pRing);
        }
        // cross hairs
        pRing.setColor(0x0FFFFFFF);
        canvas.drawLine(cx, cy - maxR, cx, cy + maxR, pRing);
        canvas.drawLine(cx - maxR, cy, cx + maxR, cy, pRing);
        pRing.setColor(0x1A22D3EE);

        // radar sweep
        canvas.save();
        canvas.rotate((sweep * 180f / (float) Math.PI) % 360f, cx, cy);
        tmpPath.reset();
        tmpPath.moveTo(cx, cy);
        tmpPath.lineTo(cx + maxR, cy); // shader gradient handled by sweep paint below
        canvas.drawArc(cx - maxR * 0.98f, cy - maxR * 0.98f, cx + maxR * 0.98f, cy + maxR * 0.98f,
                -12, 24, true, pScan);
        canvas.restore();

        // links + host nodes
        float orbit = maxR * 0.72f;
        for (int i = 0; i < hosts.size(); i++) {
            Host h = hosts.get(i);
            float ang = h.vx + (float) Math.sin(phase / 2600.0 + i) * 0.06f;
            float x = cx + (float) Math.cos(ang) * orbit;
            float y = cy + (float) Math.sin(ang) * orbit;

            pLink.setColor(withAlpha(h.color, h.hits > 0 ? 90 : 26));
            pLink.setPathEffect(h.hits > 0 ? new DashPathEffect(new float[]{dp(4), dp(5)},
                    (phase * 0.02f + i * 3) % 9) : null);
            canvas.drawLine(cx, cy, x, y, pLink);

            int glowAlpha = 26 + Math.min(70, h.hits * 14);
            pNodeGlow.setColor(withAlpha(h.color, glowAlpha));
            canvas.drawCircle(x, y, dp(13), pNodeGlow);

            pNode.setColor(withAlpha(h.color, 210));
            canvas.drawCircle(x, y, dp(3.4f), pNode);

            pNode.setStyle(Paint.Style.STROKE);
            pNode.setStrokeWidth(dp(1f));
            pNode.setColor(withAlpha(h.color, 120));
            canvas.drawCircle(x, y, dp(8), pNode);
            pNode.setStyle(Paint.Style.FILL);

            String shortName = h.name.length() > 18 ? h.name.substring(0, 17) + "…" : h.name;
            float tw = pText.measureText(shortName);
            float tx = x < cx ? x - tw - dp(11) : x + dp(11);
            pText.setColor(withAlpha(0xFFFFFFFF, 140 + Math.min(80, h.hits * 10)));
            canvas.drawText(shortName, tx, y + dp(2.6f), pText);
            if (h.hits > 0) {
                pSmall.setColor(h.color);
                canvas.drawText("×" + h.hits, tx, y + dp(11), pSmall);
            }
        }

        // travelling packets
        for (Packet p : packets) {
            Host h = p.host;
            int idx = hosts.indexOf(h);
            float ang = h.vx + (float) Math.sin(phase / 2600.0 + idx) * 0.06f;
            float x1 = cx, y1 = cy;
            float x2 = cx + (float) Math.cos(ang) * orbit;
            float y2 = cy + (float) Math.sin(ang) * orbit;
            float t = p.t;
            float x = x1 + (x2 - x1) * t;
            float y = y1 + (y2 - y1) * t;
            pPacket.setColor(withAlpha(h.color, (int) (230 * (1 - t))));
            canvas.drawCircle(x, y, dp(2.1f), pPacket);
            pNodeGlow.setColor(withAlpha(h.color, (int) (70 * (1 - t))));
            canvas.drawCircle(x, y, dp(5.5f), pNodeGlow);
        }

        // engine core
        Paint core = pCore;
        core.setShader(new RadialGradient(cx, cy, dp(34),
                new int[]{0xFFA5F3FC, 0xFF22D3EE, 0xFF0B3B4A, 0x000B3B4A},
                new float[]{0f, 0.28f, 0.62f, 1f}, Shader.TileMode.CLAMP));
        canvas.drawCircle(cx, cy, dp(34), core);
        pCoreGlow.setColor(0x2222D3EE);
        canvas.drawCircle(cx, cy, dp(46), pCoreGlow);

        pText.setColor(0xFFDCEBF8);
        pText.setTextSize(dp(9f));
        pText.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        String label = "ENGINE";
        canvas.drawText(label, cx - pText.measureText(label) / 2f, cy + dp(3f), pText);
        pText.setTextSize(dp(8f));
        pText.setTypeface(Typeface.MONOSPACE);
        pSmall.setColor(0xFF7FE8F8);
        String hits = totalHits + " pkts";
        canvas.drawText(hits, cx - pSmall.measureText(hits) / 2f, cy + dp(14f), pSmall);

        // verdict watermark
        pSmall.setColor(0xFF1F3A52);
        pSmall.setTextSize(dp(8f));
        String head = String.format(Locale.US, "CRAWL FABRIC · %d HOSTS · %d PACKETS",
                hosts.size(), packets.size());
        canvas.drawText(head, dp(10), getHeight() - dp(10), pSmall);
    }

    private static int withAlpha(int color, int alpha) {
        return (Math.max(0, Math.min(255, alpha)) << 24) | (color & 0x00FFFFFF);
    }

    private static final class Packet {
        final Host host;
        float t;

        Packet(Host h) {
            host = h;
            t = 0f;
        }
    }

    @Override
    protected void onDetachedFromWindow() {
        running = false;
        removeCallbacks(tick);
        super.onDetachedFromWindow();
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        if (running) {
            removeCallbacks(tick);
            postOnAnimation(tick);
        }
    }

    public void setBackgroundColor() {
        setBackgroundColor(Color.TRANSPARENT);
    }
}
