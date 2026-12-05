package com.example.cn.webview;

import android.os.Handler;
import android.os.Looper;

import com.example.cn.core.RunLog;
import com.example.cn.crawler.PageSession;
import com.example.cn.crawler.ResultCallback;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Page session backed by a real rendered {@link CrawlWebView}.
 *
 * <p>All WebView calls are marshalled onto the main looper; results are handed back on the
 * main looper too so the engine can be driven from a single thread.</p>
 */
public final class WebViewSession implements PageSession {

    private final CrawlWebView web;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final AtomicBoolean closed = new AtomicBoolean(false);
    /** set while a navigation is pending, so abort can release the js caller immediately */
    private volatile Runnable pendingDone;

    public WebViewSession(CrawlWebView web) {
        this.web = web;
    }

    private void onMain(Runnable r) {
        if (Looper.myLooper() == Looper.getMainLooper()) {
            r.run();
        } else {
            main.post(r);
        }
    }

    @Override
    public void navigate(String url, Runnable done) {
        onMain(() -> {
            final CrawlWebView.NavObserver previous = web.peekNavObserver();
            web.setNavObserver(new CrawlWebView.NavObserver() {
                @Override
                public void onProgress(int percent) {
                }

                @Override
                public void onLoaded(String u, String title) {
                    // restore the host observer (live scope progress bar) instead of nuking it
                    web.setNavObserver(previous);
                    RunLog.ok("page", "rendered · " + (title == null ? u : title));
                    finishNavigate();
                }

                @Override
                public void onFailed(String u, String reason) {
                    web.setNavObserver(previous);
                    RunLog.error("page", "failed · " + reason);
                    finishNavigate();
                }
            });
            pendingDone = done;
            web.load(url);
        });
    }

    /** release the engine thread exactly once per navigation */
    private synchronized void finishNavigate() {
        Runnable r = pendingDone;
        pendingDone = null;
        if (r != null) {
            r.run();
        }
    }

    @Override
    public void waitReady(int maxMs, Runnable done) {
        onMain(() -> web.postDelayed(done, Math.max(120, Math.min(maxMs, 12_000))));
    }

    @Override
    public void probeCount(String selector, ResultCallback<Integer> cb) {
        evaluateInternal("document.querySelectorAll(" + JSONObject.quote(selector)
                + ").length", value -> {
            int n = 0;
            try {
                n = (int) Double.parseDouble(value.trim());
            } catch (Exception ignored) {
            }
            cb.onResult(n, null);
        });
    }

    @Override
    public void probeTexts(String selector, int limit, ResultCallback<String[]> cb) {
        String js = "(function(){try{return JSON.stringify(Array.prototype.slice.call("
                + "document.querySelectorAll(" + JSONObject.quote(selector) + ")).slice(0," + limit
                + ").map(function(e){return (e.innerText||e.textContent||'').replace(/\\s+/g,' ').trim();}));"
                + "}catch(e){return '[]';}})()";
        evaluateInternal(js, value -> cb.onResult(toArray(value), null));
    }

    @Override
    public void probeAttr(String selector, String attr, int limit, ResultCallback<String[]> cb) {
        String js = "(function(){try{return JSON.stringify(Array.prototype.slice.call("
                + "document.querySelectorAll(" + JSONObject.quote(selector) + ")).slice(0," + limit
                + ").map(function(e){var v=e.getAttribute(" + JSONObject.quote(attr) + ")||'';"
                + "if(v&&(" + "\"href\"===" + JSONObject.quote(attr.toLowerCase())
                + "||" + "\"src\"===" + JSONObject.quote(attr.toLowerCase()) + ")){try{v=new URL(v,location.href).href}catch(x){}}"
                + "return v;}));}catch(e){return '[]';}})()";
        evaluateInternal(js, value -> cb.onResult(toArray(value), null));
    }

    @Override
    public void probeExtract(String selector, String template, int limit, ResultCallback<String[]> cb) {
        String js = "(function(){try{var s=window.__sdeck;"
                + "var out=s.extract(" + JSONObject.quote(selector) + ","
                + JSONObject.quote(template) + "," + limit + ");"
                + "return JSON.stringify(out||[]);}catch(e){return JSON.stringify([]);}})()";
        evaluateInternal(js, value -> cb.onResult(toArray(value), null));
    }

    @Override
    public void evaluate(String script, ResultCallback<String> cb) {
        String s = script == null ? "" : script.trim();
        if ("__meta".equals(s)) {
            evaluateInternal("JSON.stringify(window.__sdeck?window.__sdeck.meta():" + "'{}'", v -> cb.onResult(v, null));
            return;
        }
        if ("__links".equals(s)) {
            evaluateInternal("JSON.stringify(window.__sdeck?window.__sdeck.harvestLinks(250):[]", v -> cb.onResult(v, null));
            return;
        }
        if ("__jsonld".equals(s)) {
            evaluateInternal("(function(){try{var o={};"
                    + "Array.prototype.slice.call(document.querySelectorAll('script[type=\"application/ld+json\"]')).forEach(function(s){"
                    + "try{o['ld'+Object.keys(o).length]=s.textContent.slice(0,800)}catch(x){}});"
                    + "return JSON.stringify(o)}catch(e){return '{}'}})()", v -> cb.onResult(v, null));
            return;
        }
        String wrapped = "(function(){try{return JSON.stringify(eval(" + JSONObject.quote(s) + "));}"
                + "catch(e){return JSON.stringify({__error:String(e)});}})()";
        evaluateInternal(wrapped, value -> cb.onResult(value, null));
    }

    /**
     * {@code WebView.evaluateJavascript} takes a {@code ValueCallback<String>} — a single
     * argument — so the internal plumbing is its own functional interface rather than the
     * two-argument {@link ResultCallback} used by the rest of the page layer.
     */
    private interface JsResult {
        void onJs(String value);
    }

    /** js-facing entry point: {@code ValueCallback<String>} semantics (one argument). */
    private void evaluateInternal(String js, JsResult then) {
        evaluateJs(js, then, (value, error) -> { });
    }

    private void evaluateJs(String js, JsResult then, ResultCallback<String> err) {
        if (closed.get()) {
            err.onResult("", "session closed");
            return;
        }
        onMain(() -> {
            try {
                web.evaluateJavascript(js, value -> {
                    String v = value;
                    if (v != null && v.length() >= 2 && v.startsWith("\"") && v.endsWith("\"")) {
                        // unwrap the extra json string layer
                        try {
                            v = new org.json.JSONTokener(v).nextValue().toString();
                        } catch (Exception ignored) {
                        }
                    }
                    then.onJs(v == null ? "" : v);
                });
            } catch (Throwable t) {
                err.onResult("", t.getMessage());
            }
        });
    }

    private static String[] toArray(String json) {
        if (json == null || json.trim().isEmpty()) {
            return new String[0];
        }
        try {
            JSONArray arr = new JSONArray(json);
            String[] out = new String[arr.length()];
            for (int i = 0; i < arr.length(); i++) {
                out[i] = arr.optString(i);
            }
            return out;
        } catch (Exception e) {
            return new String[0];
        }
    }

    @Override
    public long observedBytes() {
        return web.bytesObserved;
    }

    @Override
    public int observedRequests() {
        return web.resourceCount;
    }

    @Override
    public String currentUrl() {
        return web.getUrl() == null ? "" : web.getUrl();
    }

    @Override
    public void close() {
        closed.set(true);
        onMain(() -> {
            web.stopPick();
            web.stopLoading();
        });
        finishNavigate();
        RunLog.debug("session", "webview session closed");
    }

    public String snapshotTitle() {
        String t = web.getTitle();
        return t == null ? "" : t;
    }

    public static boolean isWebView() {
        return true;
    }

    /** quick liveness probe used before reusing a session */
    public boolean alive() {
        return !closed.get() && web.getUrl() != null;
    }
}
