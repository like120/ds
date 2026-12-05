package com.example.cn.core;

import java.text.DecimalFormat;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;

/** Small formatting helpers shared by the whole UI. */
public final class Fmt {

    private static final DecimalFormat ONE_DP = new DecimalFormat("0.0");
    private static final DecimalFormat ZERO_DP = new DecimalFormat("0");
    private static final SimpleDateFormat TIME = new SimpleDateFormat("HH:mm:ss", Locale.US);
    private static final SimpleDateFormat DATE = new SimpleDateFormat("MM-dd HH:mm", Locale.US);

    private Fmt() {
    }

    public static String num(long v) {
        if (v < 1000) {
            return Long.toString(v);
        }
        if (v < 1_000_000) {
            return ONE_DP.format(v / 1000.0) + "K";
        }
        return ONE_DP.format(v / 1_000_000.0) + "M";
    }

    public static String bytes(long v) {
        if (v < 1024) {
            return v + "B";
        }
        if (v < 1024 * 1024) {
            return ONE_DP.format(v / 1024.0) + "K";
        }
        return ONE_DP.format(v / (1024.0 * 1024.0)) + "M";
    }

    public static String pct(double v) {
        return ZERO_DP.format(v * 100) + "%";
    }

    public static String ms(long v) {
        if (v < 1000) {
            return v + "ms";
        }
        return ONE_DP.format(v / 1000.0) + "s";
    }

    public static String clock(long epochMs) {
        return TIME.format(new Date(epochMs));
    }

    public static String date(long epochMs) {
        return DATE.format(new Date(epochMs));
    }

    public static String clip(String s, int max) {
        if (s == null) {
            return "";
        }
        String t = s.replace('\n', ' ').replace('\r', ' ').trim();
        return t.length() <= max ? t : t.substring(0, Math.max(0, max - 1)) + "…";
    }

    public static String pad(String s, int width) {
        StringBuilder b = new StringBuilder(s == null ? "" : s);
        while (b.length() < width) {
            b.append(' ');
        }
        return b.toString();
    }

    public static String lpad(String s, int width) {
        StringBuilder b = new StringBuilder(s == null ? "" : s);
        while (b.length() < width) {
            b.insert(0, ' ');
        }
        return b.toString();
    }

    public static String hex(int color) {
        return String.format(Locale.US, "#%06X", color & 0xFFFFFF);
    }
}
