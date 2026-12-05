package com.example.cn.crawler;

/**
 * Abstraction over "a live document the engine can query".
 *
 * <p>Two implementations exist: {@link HeadlessSession} (an html string parsed locally,
 * works offline and on any page, no JS) and
 * {@link com.example.cn.webview.WebViewSession} (a real rendered page, required for SPA
 * sites). The runner only ever talks to this interface.</p>
 */
public interface PageSession {

    void navigate(String url, Runnable done);

    void waitReady(int maxMs, Runnable done);

    void probeCount(String selector, ResultCallback<Integer> cb);

    void probeTexts(String selector, int limit, ResultCallback<String[]> cb);

    void probeAttr(String selector, String attr, int limit, ResultCallback<String[]> cb);

    /**
     * Extract values for every element matching {@code selector} using a field template
     * (see {@link Extractor}). Headless evaluates it with the local DOM, the webview
     * implementation ships an equivalent javascript extractor into the page.
     */
    void probeExtract(String selector, String template, int limit, ResultCallback<String[]> cb);

    void evaluate(String script, ResultCallback<String> cb);

    String currentUrl();

    /** bytes / requests observed by the page layer (0 when unknown) */
    default long observedBytes() {
        return 0L;
    }

    default int observedRequests() {
        return 0;
    }

    void close();
}
