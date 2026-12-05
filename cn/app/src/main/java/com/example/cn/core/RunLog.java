package com.example.cn.core;

import android.util.Log;

import java.text.SimpleDateFormat;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Locale;

/**
 * Unified, thread-safe, bounded log bus used by every layer of the studio.
 *
 * <p>Every crawler event (network, page, selector match, JS evals, engine state changes)
 * flows through here so that the UI console, the run-detail screen and logcat all see the
 * exact same ordered stream. Entries are kept in a bounded ring buffer so a long crawl
 * cannot exhaust memory on a phone.</p>
 */
public final class RunLog {

    public enum Level {
        TRACE("TRC", 0x44596B),
        DEBUG("DBG", 0x6A8399),
        INFO("INF", 0x22D3EE),
        OK("OK ", 0x2EE6A8),
        NET("NET", 0x3B82F6),
        DATA("DAT", 0x9BE22D),
        PICK("SEL", 0xFF2D95),
        WARN("WRN", 0xFFB020),
        ERROR("ERR", 0xFF4D6D),
        SYS("SYS", 0x8B5CF6);

        public final String badge;
        public final int color;

        Level(String badge, int color) {
            this.badge = badge;
            this.color = color;
        }
    }

    public static final class Entry {
        public final long seq;
        public final long wallClock;
        public final Level level;
        public final String tag;
        public final String message;

        public Entry(long seq, long wallClock, Level level, String tag, String message) {
            this.seq = seq;
            this.wallClock = wallClock;
            this.level = level;
            this.tag = tag;
            this.message = message;
        }

        public String clock() {
            return new SimpleDateFormat("HH:mm:ss.SSS", Locale.US).format(new Date(wallClock));
        }

        public String line() {
            return clock() + "  " + level.badge + "  [" + tag + "]  " + message;
        }
    }

    public interface Listener {
        void onEntry(Entry entry);
    }

    private static final int CAPACITY = 2400;
    private static final Object LOCK = new Object();
    private static final ArrayDeque<Entry> BUFFER = new ArrayDeque<>(CAPACITY);
    private static final List<Listener> LISTENERS = new ArrayList<>(4);
    private static final List<String> CRAWL_LOG = new ArrayList<>(8);
    private static long seq = 1;

    private RunLog() {
    }

    public static Entry log(Level level, String tag, String message) {
        Entry e;
        synchronized (LOCK) {
            e = new Entry(seq++, System.currentTimeMillis(), level, tag == null ? "app" : tag,
                    message == null ? "" : message);
            BUFFER.addLast(e);
            while (BUFFER.size() > CAPACITY) {
                BUFFER.removeFirst();
            }
            if (level == Level.ERROR) {
                Log.e("SIGNAL", e.line());
            } else if (level == Level.WARN) {
                Log.w("SIGNAL", e.line());
            } else {
                Log.d("SIGNAL", e.line());
            }
        }
        Listener[] snapshot;
        synchronized (LOCK) {
            snapshot = LISTENERS.toArray(new Listener[0]);
        }
        for (Listener l : snapshot) {
            try {
                l.onEntry(e);
            } catch (RuntimeException ignored) {
                // a broken subscriber must never break the crawl
            }
        }
        return e;
    }

    public static void trace(String tag, String msg) {
        log(Level.TRACE, tag, msg);
    }

    public static void debug(String tag, String msg) {
        log(Level.DEBUG, tag, msg);
    }

    public static void info(String tag, String msg) {
        log(Level.INFO, tag, msg);
    }

    public static void ok(String tag, String msg) {
        log(Level.OK, tag, msg);
    }

    public static void net(String tag, String msg) {
        log(Level.NET, tag, msg);
    }

    public static void data(String tag, String msg) {
        log(Level.DATA, tag, msg);
    }

    public static void pick(String tag, String msg) {
        log(Level.PICK, tag, msg);
    }

    public static void warn(String tag, String msg) {
        log(Level.WARN, tag, msg);
    }

    public static void error(String tag, String msg) {
        log(Level.ERROR, tag, msg);
    }

    public static void sys(String tag, String msg) {
        log(Level.SYS, tag, msg);
    }

    public static void addListener(Listener listener) {
        synchronized (LOCK) {
            if (listener != null && !LISTENERS.contains(listener)) {
                LISTENERS.add(listener);
            }
        }
    }

    public static void removeListener(Listener listener) {
        synchronized (LOCK) {
            LISTENERS.remove(listener);
        }
    }

    /** newest-last snapshot */
    public static List<Entry> snapshot() {
        synchronized (LOCK) {
            return new ArrayList<>(BUFFER);
        }
    }

    public static void clear() {
        synchronized (LOCK) {
            BUFFER.clear();
        }
    }

    public static long cursor() {
        synchronized (LOCK) {
            return seq - 1;
        }
    }

    // ------------------------------------------------------------------ crawl log export

    public static void resetCrawlLog() {
        synchronized (LOCK) {
            CRAWL_LOG.clear();
        }
    }

    public static void appendCrawlLine(String line) {
        synchronized (LOCK) {
            if (CRAWL_LOG.size() < 2000) {
                CRAWL_LOG.add(line);
            }
        }
    }

    public static List<String> crawlLog() {
        synchronized (LOCK) {
            return new ArrayList<>(CRAWL_LOG);
        }
    }
}
