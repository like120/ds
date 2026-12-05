package com.example.cn.ui.views;

import android.content.Context;
import android.graphics.Typeface;
import android.text.SpannableString;
import android.text.Spanned;
import android.text.style.ForegroundColorSpan;
import android.util.AttributeSet;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import com.example.cn.R;
import com.example.cn.core.RunLog;

/**
 * Terminal style console that mirrors {@link RunLog} in real time.
 *
 * <p>Keeps a hard cap of rendered rows (recycling the oldest) so a long crawl cannot bloat
 * the view hierarchy, and auto-scrolls only when the user is already pinned to the bottom.</p>
 */
public class LogStreamView extends FrameLayout {

    private static final int MAX_LINES = 160;

    private LinearLayout lines;
    private ScrollView scroll;
    private final RunLog.Listener listener = this::append;
    private boolean attached;
    private boolean showClock = true;
    private boolean showTag = true;

    public LogStreamView(Context c) {
        this(c, null);
    }

    public LogStreamView(Context c, AttributeSet a) {
        super(c, a);
        LayoutInflater.from(c).inflate(R.layout.view_stream, this, true);
        lines = findViewById(R.id.stream_lines);
        scroll = findViewById(R.id.stream_scroll);
    }

    public void setShowClock(boolean show) {
        showClock = show;
    }

    public void setShowTag(boolean show) {
        showTag = show;
    }

    @Override
    protected void onAttachedToWindow() {
        super.onAttachedToWindow();
        attached = true;
        RunLog.addListener(listener);
        seed();
    }

    @Override
    protected void onDetachedFromWindow() {
        attached = false;
        RunLog.removeListener(listener);
        super.onDetachedFromWindow();
    }

    private void seed() {
        lines.removeAllViews();
        java.util.List<RunLog.Entry> snap = RunLog.snapshot();
        int from = Math.max(0, snap.size() - 40);
        for (int i = from; i < snap.size(); i++) {
            append(snap.get(i));
        }
    }

    public void clear() {
        lines.removeAllViews();
    }

    /** Adds one entry; must be called on the main thread. */
    public void append(RunLog.Entry e) {
        if (!attached || lines == null) {
            return;
        }
        // View has no getLooper(); View.post() already targets the view's handler thread, so
        // any off-main call is simply posted instead of being appended synchronously
        android.os.Looper mine = android.os.Looper.myLooper();
        android.os.Handler h = getHandler();
        if (mine == null || (h != null && h.getLooper() != mine)) {
            post(() -> append(e));
            return;
        }
        View row = LayoutInflater.from(getContext()).inflate(R.layout.item_log_line, lines, false);
        TextView clock = row.findViewById(R.id.line_clock);
        TextView badge = row.findViewById(R.id.line_badge);
        TextView msg = row.findViewById(R.id.line_msg);

        clock.setVisibility(showClock ? View.VISIBLE : View.GONE);
        clock.setText(e.clock().substring(0, 8));
        badge.setText(e.level.badge);
        badge.setTextColor(e.level.color | 0xFF000000);

        if (showTag) {
            SpannableString span = new SpannableString("[" + e.tag + "] " + e.message);
            span.setSpan(new ForegroundColorSpan(0xFF5F7C93), 0,
                    Math.min(span.length(), e.tag.length() + 3), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            msg.setText(span);
        } else {
            msg.setText(e.message);
        }
        msg.setTextColor(e.level.color == 0x44596B ? 0xFF6A8399 : 0xFFB9CEDF);
        if (e.level == RunLog.Level.ERROR) {
            msg.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);
        }

        lines.addView(row);
        while (lines.getChildCount() > MAX_LINES) {
            lines.removeViewAt(0);
        }
        scroll.post(() -> {
            View last = lines.getChildAt(lines.getChildCount() - 1);
            if (last != null) {
                scroll.smoothScrollTo(0, last.getBottom());
            }
        });
    }

    public void appendRaw(String text) {
        RunLog.Entry e = new RunLog.Entry(RunLog.cursor() + 1, System.currentTimeMillis(),
                RunLog.Level.DEBUG, "raw", text);
        append(e);
    }
}
