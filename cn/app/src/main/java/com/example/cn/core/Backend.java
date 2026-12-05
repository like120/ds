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

    /** 界面上显示的名字（内部值仍是 headless / webview，存储和日志不变）。 */
    public static String label() {
        return webview() ? "浏览器模式" : "极速模式";
    }

    public static String label(String m) {
        return WEBVIEW.equals(m) ? "浏览器模式" : "极速模式";
    }

    public static boolean webview() {
        return WEBVIEW.equals(mode);
    }

    public static void set(String m) {
        mode = WEBVIEW.equals(m) ? WEBVIEW : HEADLESS;
        RunLog.sys("backend", "抓取方式 → " + label());
    }

    public static void toggle() {
        set(webview() ? HEADLESS : WEBVIEW);
    }
}
