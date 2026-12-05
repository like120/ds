package com.example.cn.crawler;

import com.example.cn.core.RunLog;
import com.example.cn.net.HttpFetcher;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/**
 * Page session backed by the built-in HTTP client + DOM parser.
 *
 * <p>Fast, thread friendly and works without any rendering surface, which makes it the
 * correct backend for batch crawls and for JSON feeds. It cannot execute page javascript;
 * the runner transparently falls back to {@code WebViewSession} when a graph needs it.</p>
 */
public final class HeadlessSession implements PageSession {

    private volatile CrawlPage page;
    private volatile String currentUrl = "";
    private volatile long bytes;
    private volatile int requests;

    public static boolean isWebView() {
        return false;
    }

    @Override
    public void navigate(String url, Runnable done) {
        currentUrl = url;
        Thread t = new Thread(() -> {
            HttpFetcher.Response r = HttpFetcher.get(url);
            page = new CrawlPage(url, r.url, r.status, r.body, r.bytes, r.elapsedMs, null);
            currentUrl = r.url;
            bytes += r.bytes;
            requests++;
            done.run();
        }, "headless-nav");
        t.setDaemon(true);
        t.start();
    }

    @Override
    public long observedBytes() {
        return bytes;
    }

    @Override
    public int observedRequests() {
        return requests;
    }

    @Override
    public void waitReady(int maxMs, Runnable done) {
        done.run();
    }

    @Override
    public void probeCount(String selector, ResultCallback<Integer> cb) {
        CrawlPage p = page;
        if (p == null) {
            cb.onResult(0, "no page");
            return;
        }
        cb.onResult(p.count(selector), null);
    }

    @Override
    public void probeTexts(String selector, int limit, ResultCallback<String[]> cb) {
        CrawlPage p = page;
        if (p == null) {
            cb.onResult(new String[0], "no page");
            return;
        }
        java.util.List<Dom.Element> els = p.root.findAll(selector);
        String[] out = new String[Math.min(limit, els.size())];
        for (int i = 0; i < out.length; i++) {
            out[i] = els.get(i).text();
        }
        RunLog.data("probe", "texts(" + selector + ") → " + out.length);
        cb.onResult(out, null);
    }

    @Override
    public void probeAttr(String selector, String attr, int limit, ResultCallback<String[]> cb) {
        CrawlPage p = page;
        if (p == null) {
            cb.onResult(new String[0], "no page");
            return;
        }
        java.util.List<Dom.Element> els = p.root.findAll(selector);
        String[] out = new String[Math.min(limit, els.size())];
        for (int i = 0; i < out.length; i++) {
            String v = els.get(i).attr(attr);
            out[i] = "href".equals(attr) || "src".equals(attr) ? p.resolve(v) : v;
        }
        RunLog.data("probe", "attr(" + selector + " @" + attr + ") → " + out.length);
        cb.onResult(out, null);
    }

    @Override
    public void probeExtract(String selector, String template, int limit, ResultCallback<String[]> cb) {
        CrawlPage p = page;
        if (p == null) {
            cb.onResult(new String[0], "no page");
            return;
        }
        java.util.List<Dom.Element> els = p.root.findAll(selector);
        java.util.List<String> out = new ArrayList<>();
        for (Dom.Element e : els) {
            if (out.size() >= Math.max(1, limit)) {
                break;
            }
            String v = Extractor.apply(template, e, p.url, p.ctx);
            if (v != null && !v.isEmpty()) {
                out.add(v);
            }
        }
        RunLog.data("probe", "extract(" + selector + " · " + template + ") → " + out.size());
        cb.onResult(out.toArray(new String[0]), null);
    }

    @Override
    public void evaluate(String script, ResultCallback<String> cb) {
        // headless mode cannot execute page javascript: emulate the documented probes
        CrawlPage p = page;
        if (p == null) {
            cb.onResult("", "no page");
            return;
        }
        String s = script == null ? "" : script.trim();
        try {
            if (s.startsWith("__meta")) {
                JSONObject o = new JSONObject();
                o.put("title", p.title());
                o.put("url", p.url);
                o.put("height", p.html.length());
                o.put("links", p.root.findAll("a").size());
                o.put("images", p.root.findAll("img").size());
                cb.onResult(o.toString(), null);
                return;
            }
            if (s.startsWith("__links")) {
                JSONArray arr = new JSONArray();
                java.util.List<Dom.Element> anchors = p.root.findAll("a");
                java.util.HashSet<String> seen = new java.util.HashSet<>();
                for (Dom.Element a : anchors) {
                    String href = p.resolve(a.attr("href"));
                    if (href.isEmpty() || !seen.add(href)) {
                        continue;
                    }
                    JSONObject o = new JSONObject();
                    o.put("url", href);
                    o.put("text", a.text());
                    arr.put(o);
                    if (arr.length() >= 200) {
                        break;
                    }
                }
                cb.onResult(arr.toString(), null);
                return;
            }
            if (s.startsWith("__jsonld")) {
                JSONObject o = new JSONObject();
                for (java.util.Map.Entry<String, String> e : Extractor.jsonLd(p.root).entrySet()) {
                    o.put(e.getKey(), e.getValue());
                }
                cb.onResult(o.toString(), null);
                return;
            }
        } catch (Exception e) {
            cb.onResult("", e.getMessage());
            return;
        }
        RunLog.warn("js", "headless engine cannot run arbitrary js: " + s);
        cb.onResult("", "headless engine: use a webview session for javascript");
    }

    @Override
    public String currentUrl() {
        return currentUrl;
    }

    @Override
    public void close() {
        page = null;
    }

    public CrawlPage page() {
        return page;
    }
}
