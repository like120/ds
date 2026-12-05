package com.example.cn.core;

/** How a crawl executes: the fast local parser or a real rendered page. */
public final class Backend {

    public static final String HEADLESS = "headless";
    public static final String WEBVIEW = "webview";

    private static String mode = HEADLESS;

    private Backend() {
    }

    public static String mode() {
        return mode;
    }

    public static boolean webview() {
        return WEBVIEW.equals(mode);
    }

    public static void set(String m) {
        mode = WEBVIEW.equals(m) ? WEBVIEW : HEADLESS;
        RunLog.sys("backend", "crawl backend → " + mode.toUpperCase());
    }

    public static void toggle() {
        set(webview() ? HEADLESS : WEBVIEW);
    }
}
