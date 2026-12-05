package com.example.cn.ui.views;

import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Path;

/**
 * 一只用 Canvas 画出来的抓取蜘蛛（不依赖任何图片资源）。
 *
 * <p>身体的朝向跟着移动方向走，八条腿按相位来回摆，所以它看起来是在"爬"而不是被拖着滑。
 * 两种地方都用它：流程图上的蜘蛛在步骤之间走，网页上的蜘蛛在命中的元素之间跳。</p>
 */
public final class SpiderPainter {

    private final Paint leg = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint body = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint glow = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint eye = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();

    public SpiderPainter() {
        leg.setStyle(Paint.Style.STROKE);
        leg.setStrokeCap(Paint.Cap.ROUND);
        body.setStyle(Paint.Style.FILL);
        glow.setStyle(Paint.Style.FILL);
        eye.setStyle(Paint.Style.FILL);
        eye.setColor(0xFF08121C);
    }

    /**
     * @param x       身体中心 x（像素）
     * @param y       身体中心 y（像素）
     * @param size    身体半径（像素），腿长约为它的 2.2 倍
     * @param phase   动画相位，每帧 +1 左右即可看到腿在动
     * @param heading 朝向弧度（0 = 朝右）
     * @param accent  颜色
     * @param alpha   0~255 透明度
     */
    public void draw(Canvas c, float x, float y, float size, float phase, float heading,
                     int accent, int alpha) {
        if (size <= 0.5f || alpha <= 0) {
            return;
        }
        float bodyR = size;
        float abdomenR = size * 1.25f;

        // 光晕：让它在深色背景上浮起来
        glow.setColor(withAlpha(accent, (int) (alpha * 0.16f)));
        c.drawCircle(x, y, bodyR * 4.2f, glow);

        // ---- 腿：四对，左右各四根，相位错开
        leg.setColor(withAlpha(accent, alpha));
        leg.setStrokeWidth(Math.max(1f, size * 0.30f));
        float legLen = bodyR * 2.15f;
        for (int side = -1; side <= 1; side += 2) {
            for (int i = 0; i < 4; i++) {
                double base = (-0.62 + i * 0.41) * Math.PI * 0.9;  // 前腿到后腿的角度分布
                double swing = Math.sin(phase * 0.55 + i * 1.7 + (side > 0 ? 0 : Math.PI)) * 0.20;
                double a = heading + base * side * 0.55 + swing;
                float kx = x + (float) (Math.cos(a) * bodyR * 0.85);
                float ky = y + (float) (Math.sin(a) * bodyR * 0.85);
                // 关节：先向外上方折一次，再落地
                double a2 = a + 0.55 * side;
                float jx = kx + (float) (Math.cos(a2) * legLen * 0.58f);
                float jy = ky + (float) (Math.sin(a2) * legLen * 0.58f);
                double a3 = a2 - 0.85 * side;
                float tx = jx + (float) (Math.cos(a3) * legLen * 0.52f);
                float ty = jy + (float) (Math.sin(a3) * legLen * 0.52f);

                path.reset();
                path.moveTo(kx, ky);
                path.lineTo(jx, jy);
                path.lineTo(tx, ty);
                c.drawPath(path, leg);
            }
        }

        // ---- 腹部 + 头部
        float hx = x + (float) Math.cos(heading) * bodyR * 0.55f;
        float hy = y + (float) Math.sin(heading) * bodyR * 0.55f;
        float ax = x - (float) Math.cos(heading) * bodyR * 0.75f;
        float ay = y - (float) Math.sin(heading) * bodyR * 0.75f;

        body.setColor(withAlpha(darken(accent), alpha));
        c.drawCircle(ax, ay, abdomenR, body);
        body.setColor(withAlpha(accent, alpha));
        c.drawCircle(hx, hy, bodyR * 0.78f, body);

        // 腹部上的两点高光（蜘蛛的花纹感）
        body.setColor(withAlpha(0xFFFFFFFF & accent, (int) (alpha * 0.35f)));
        c.drawCircle(ax - abdomenR * 0.22f, ay - abdomenR * 0.22f, abdomenR * 0.22f, body);

        // ---- 眼睛
        float e = bodyR * 0.20f;
        c.drawCircle(hx - (float) Math.sin(heading) * e, hy + (float) Math.cos(heading) * e,
                e, eye);
        c.drawCircle(hx + (float) Math.sin(heading) * e, hy - (float) Math.cos(heading) * e,
                e, eye);
    }

    private static int withAlpha(int color, int alpha) {
        return (color & 0x00FFFFFF) | ((Math.max(0, Math.min(255, alpha))) << 24);
    }

    private static int darken(int color) {
        int r = (int) (((color >> 16) & 0xFF) * 0.55f);
        int g = (int) (((color >> 8) & 0xFF) * 0.55f);
        int b = (int) ((color & 0xFF) * 0.55f);
        return 0xFF000000 | (r << 16) | (g << 8) | b;
    }
}
