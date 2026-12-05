package com.example.cn.crawler;

/**
 * A captured page inside a crawl run: url, final url, html, parsed tree and size.
 * Used by the headless engine; RunContext keeps the data columns.
 */
public final class CrawlPage {

    public final String requestedUrl;
    public final String url;
    public final int status;
    public final String html;
    public final long bytes;
    public final long elapsedMs;
    public final Dom.Element root;
    public final RunContext ctx;

    public CrawlPage(String requestedUrl, String url, int status, String html,
                     long bytes, long elapsedMs, RunContext ctx) {
        this.requestedUrl = requestedUrl;
        this.url = url;
        this.status = status;
        this.html = html == null ? "" : html;
        this.bytes = bytes;
        this.elapsedMs = elapsedMs;
        this.ctx = ctx;
        this.root = Dom.parse(this.html);
    }

    public int count(String selector) {
        return root.findAll(selector).size();
    }

    /** resolve a possibly-relative url against this page */
    public String resolve(String href) {
        return com.example.cn.net.HttpFetcher.resolve(url, href);
    }

    public String title() {
        Dom.Element t = root.findFirst("title");
        return t == null ? "" : t.text();
    }
}
