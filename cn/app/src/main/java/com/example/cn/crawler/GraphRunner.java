package com.example.cn.crawler;

import com.example.cn.core.Fmt;
import com.example.cn.core.RunLog;
import com.example.cn.data.RunRecord;
import com.example.cn.net.HttpFetcher;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Executes a {@link Graph} node by node against a {@link PageSession}.
 *
 * <p>Design notes (these are the parts that make it an engine rather than a demo):</p>
 * <ul>
 *   <li><b>Single-pass interpreter.</b> Nodes are executed in order; a node can request a
 *       jump back to an earlier index (pagination, detail drill), which is how loops are
 *       expressed without a separate scheduler.</li>
 *   <li><b>Bounded loops.</b> Every loop carries a hard page/node budget so a reachable
 *       infinite "next" link can never wedge a device.</li>
 *   <li><b>Deterministic columns.</b> SELECT/EXTRACT/ATTR/DETAIL write named columns into
 *       {@link RunContext}; rows are materialised at the end from aligned columns.</li>
 *   <li><b>Backpressure friendly.</b> Page operations are awaited with a timeout and the
 *       run aborts cleanly on user request, keeping a partial dataset.</li>
 *   <li><b>Auditable.</b> Every step emits into {@link RunLog} and the returned
 *       {@link RunRecord} keeps per-node timings, counters and a data preview.</li>
 * </ul>
 */
public final class GraphRunner {

    /** UI facing hooks. Implementations must marshal to the main thread themselves. */
    public interface Sink {
        void onNodeStart(GraphNode node, int index, int total);

        void onNodeDone(GraphNode node, int index, RunRecord.NodeTiming timing);

        void onProgress(int nodesDone, int total, String message, int rows, int pages);

        void onRow(int rows);

        void onFinished(RunRecord record);

        /** fired once when abort() is called, before the current node unwinds */
        default void onAbortRequested() {
        }
    }

    /** Supplies page sessions (headless or webview) and receives selector highlights. */
    public interface Backend {
        PageSession newSession(boolean preferWebView);

        void highlight(String selector);

        void scrollPreview();
    }

    private static final long PAGE_TIMEOUT_MS = 30_000L;
    private static final int HARD_NODE_BUDGET = 900;
    /** export the full dataset below this many cells, otherwise keep the sampled preview */
    private static final long EXPORT_MAX_CELLS = 120_000L;
    private static final int HARD_PAGE_CEILING = 400;

    private final Graph graph;
    private final Backend backend;
    private final Sink sink;
    private final boolean preferWebView;

    private final RunContext ctx = new RunContext();
    private final RunRecord record = new RunRecord();
    private final AtomicBoolean aborted = new AtomicBoolean(false);
    private final AtomicBoolean finished = new AtomicBoolean(false);
    private final java.util.Map<String, RunRecord.NodeTiming> timingIndex = new java.util.HashMap<>();

    private PageSession session;
    private String liveUrl = "";
    private int budgetPages;
    /** pages budget: from settings, clamped to the hard ceiling */
    private final int pageBudget = Math.max(2, Math.min(HARD_PAGE_CEILING,
            com.example.cn.core.Settings.num(com.example.cn.core.Settings.K_MAX_PAGES,
                    com.example.cn.core.Settings.DEFAULT_MAX_PAGES)));
    private int loopHops;

    {
        // honour the user's row ceiling (SETTINGS → max rows)
        ctx.maxRows = Math.max(0, com.example.cn.core.Settings.num(
                com.example.cn.core.Settings.K_MAX_ROWS,
                com.example.cn.core.Settings.DEFAULT_MAX_ROWS));
    }

    public GraphRunner(Graph graph, Backend backend, Sink sink, boolean preferWebView) {
        this.graph = graph;
        this.backend = backend;
        this.sink = sink;
        this.preferWebView = preferWebView;
        record.graphId = graph.id;
        record.graphName = graph.name;
        record.startUrl = graph.startUrlResolved();
        record.backend = preferWebView ? "webview" : "headless";
        record.nodes = graph.nodes.size();
    }

    public RunRecord record() {
        return record;
    }

    public RunContext context() {
        return ctx;
    }

    private void enforceRowCap(RunContext.Column col) {
        if (ctx.maxRows <= 0 || col.values.size() <= ctx.maxRows) {
            return;
        }
        int drop = col.values.size() - ctx.maxRows;
        col.values.subList(ctx.maxRows, col.values.size()).clear();
        ctx.skipped += drop;
        RunLog.warn("engine", "row cap reached on \"" + col.field + "\" · dropped " + drop
                + " rows (limit " + ctx.maxRows + ")");
    }

    public void abort() {
        if (aborted.getAndSet(true)) {
            return;
        }
        ctx.aborted = true;
        // do NOT close the page session here: abort() is called from the UI thread while the
        // crawl thread is mid-navigation, and a torn-down webview/http client throws out of
        // the in-flight node. The loop checks the flag between nodes and run() closes the
        // session exactly once in its finally block.
        RunLog.warn("engine", "abort requested — stopping after the current step");
        if (sink != null) {
            try {
                sink.onAbortRequested();
            } catch (Throwable ignored) {
            }
        }
    }

    public boolean isAborted() {
        return aborted.get();
    }

    // ------------------------------------------------------------------ main loop

    public void run() {
        RunLog.resetCrawlLog();
        RunLog.sys("engine", "═══ run " + record.id + " · " + Fmt.clip(graph.name, 40)
                + " · backend=" + record.backend + " · nodes=" + graph.nodes.size());
        RunLog.sys("engine", "start " + graph.startUrlResolved());
        try {
            session = backend.newSession(preferWebView);
            if (session == null) {
                fail("no page backend available");
                return;
            }
            execute(graph);
        } catch (Throwable t) {
            RunLog.error("engine", t.getClass().getSimpleName() + ": " + t.getMessage());
            record.note = Fmt.clip(t.toString(), 160);
            record.errors++;
        } finally {
            try {
                if (session != null) {
                    session.close();
                }
            } catch (Throwable ignored) {
            }
            finish();
        }
    }

    private void execute(Graph graph) {
        List<GraphNode> nodes = graph.nodes;
        if (nodes.isEmpty()) {
            fail("pipeline has no nodes");
            return;
        }
        int i = 0;
        int budget = 0;
        int pages = 0;
        budgetPages = 0;
        loopHops = 0;
        long loopStart = System.currentTimeMillis();
        while (i >= 0 && i < nodes.size()) {
            if (aborted.get() || budget++ > HARD_NODE_BUDGET
                    || budgetPages > pageBudget || loopHops > pageBudget) {
                if (!aborted.get()) {
                    RunLog.warn("engine", "budget exhausted · nodes=" + budget
                            + " hops=" + loopHops + " fetched=" + budgetPages
                            + " budget=" + pageBudget);
                }
                break;
            }
            GraphNode n = nodes.get(i);
            if (sink != null) {
                sink.onNodeStart(n, i, nodes.size());
            }
            RunLog.info("node", "▸ [" + (i + 1) + "/" + nodes.size() + "] "
                    + GraphNode.meta(n.type).title + (n.label.isEmpty() ? "" : " · " + n.label));
            long t0 = System.currentTimeMillis();
            RunRecord.NodeTiming timing = new RunRecord.NodeTiming();
            timing.nodeId = n.id;
            timing.type = n.type;
            timing.label = n.label;
            int jump = -1;
            int matchesBefore = ctx.selectorMatches;
            int rowsBefore = ctx.rowCount();
            int pagesBefore = ctx.pages;
            try {
                jump = exec(n, i);
                timing.note = n.extra.getOrDefault("__note", "ok");
            } catch (Exception e) {
                String msg = e.getClass().getSimpleName() + ": " + e.getMessage();
                RunLog.error("node", "  ✕ " + msg);
                timing.note = Fmt.clip(msg, 90);
                record.errors++;
                if (!n.optional) {
                    record.note = Fmt.clip(msg, 150);
                    record.status = "failed";
                    break;
                }
            }
            timing.elapsedMs = System.currentTimeMillis() - t0;
            timing.matches = ctx.selectorMatches - matchesBefore;
            timing.rowsOut = ctx.rowCount() - rowsBefore;
            pages += ctx.pages - pagesBefore;
            mergeTiming(timing);
            if (sink != null) {
                sink.onNodeDone(n, i, timing);
                sink.onProgress(i + 1, nodes.size(), n.label, ctx.rowCount(), ctx.pages);
            }
            RunLog.ok("node", "  ↳ " + timing.elapsedMs + "ms · " + timing.matches + " match · "
                    + "rows=" + ctx.rowCount() + " · pages=" + ctx.pages);
            if (aborted.get()) {
                record.status = "aborted";
                break;
            }
            if (jump >= 0) {
                i = jump;
            } else {
                i++;
            }
        }
        RunLog.sys("engine", "pipeline complete in "
                + (System.currentTimeMillis() - loopStart) + "ms · loopHops=" + loopHops
                + " · fetchedPages=" + budgetPages);
        if ("running".equals(record.status) || record.status == null) {
            record.status = "ok";
        }
    }

    private void mergeTiming(RunRecord.NodeTiming t) {
        RunRecord.NodeTiming prev = timingIndex.get(t.nodeId);
        if (prev == null) {
            timingIndex.put(t.nodeId, t);
            record.timings.add(t);
        } else {
            prev.elapsedMs += t.elapsedMs;
            prev.matches += t.matches;
            prev.rowsOut += t.rowsOut;
            prev.note = t.note;
        }
    }

    // ------------------------------------------------------------------ node executors

    private int exec(GraphNode n, int index) {
        switch (n.type) {
            case GraphNode.T_NAVIGATE:
                return doNavigate(n);
            case GraphNode.T_WAIT:
                return doWait(n);
            case GraphNode.T_SELECT:
                return doSelect(n);
            case GraphNode.T_EXTRACT:
                return doExtract(n, index);
            case GraphNode.T_ATTR:
                return doAttr(n, index);
            case GraphNode.T_PAGINATE:
                return doPaginate(n, index);
            case GraphNode.T_DETAIL:
                return doDetail(n, index);
            case GraphNode.T_SCROLL:
                return doScroll(n);
            case GraphNode.T_CLICK:
                return doClick(n);
            case GraphNode.T_INPUT:
                return doInput(n);
            case GraphNode.T_SCRIPT:
                return doScript(n);
            case GraphNode.T_COND:
                return doCond(n, index);
            default:
                RunLog.warn("node", "unknown node type " + n.type);
                return -1;
        }
    }

    private int doNavigate(GraphNode n) {
        String override = ctx.vars.remove("__nextUrl");
        String url = override != null && !override.isEmpty() ? override
                : (n.url != null && !n.url.trim().isEmpty() ? n.url.trim() : graph.startUrlResolved());
        navigate(url);
        ctx.pages++;
        budgetPages++;
        n.extra.put("__note", "loaded " + Fmt.clip(liveUrl, 60));
        return -1;
    }

    private void navigate(String url) {
        int delay = com.example.cn.core.Settings.num(com.example.cn.core.Settings.K_DELAY,
                com.example.cn.core.Settings.DEFAULT_DELAY_MS);
        if (delay > 0 && budgetPages > 0) {
            sleep(Math.min(delay, 1500));
        }
        final CountDownLatch latch = new CountDownLatch(1);
        session.navigate(url, latch::countDown);
        boolean ok = awaitLatch(latch, PAGE_TIMEOUT_MS);
        liveUrl = session.currentUrl() == null || session.currentUrl().isEmpty() ? url : session.currentUrl();
        ctx.lastUrl = liveUrl;
        ctx.visited.add(stripHash(liveUrl));
        record.requests++;
        ctx.requests++;
        if (session.observedBytes() > 0) {
            ctx.bytes = session.observedBytes();
        }
        if (!ok) {
            throw new IllegalStateException("navigation timeout: " + Fmt.clip(url, 70));
        }
        if (backend != null) {
            backend.scrollPreview();
        }
        RunLog.net("page", "at " + Fmt.clip(liveUrl, 110));
    }

    private int doWait(GraphNode n) {
        int ms = Math.max(0, Math.min(n.waitMs, 12_000));
        String ready = n.get("ready", "");
        if (!ready.isEmpty()) {
            long deadline = System.currentTimeMillis() + Math.max(2000, ms * 4);
            int found = 0;
            while (System.currentTimeMillis() < deadline && !aborted.get()) {
                found = awaitCount(ready, 4000);
                if (found > 0) {
                    break;
                }
                sleep(220);
            }
            RunLog.info("wait", "ready \"" + ready + "\" → " + found + " node(s)");
            n.extra.put("__note", "ready " + found);
            if (found == 0 && !n.optional) {
                RunLog.warn("wait", "ready selector never appeared, continuing");
            }
            return -1;
        }
        final CountDownLatch latch = new CountDownLatch(1);
        session.waitReady(ms, latch::countDown);
        awaitLatch(latch, ms + 8000L);
        n.extra.put("__note", "waited " + ms + "ms");
        return -1;
    }

    private int doSelect(GraphNode n) {
        String selector = n.selector == null ? "" : n.selector.trim();
        if (selector.isEmpty()) {
            selector = "body";
            RunLog.warn("select", "no selector set, probing document body");
        }
        int count = awaitCount(selector, 8000);
        ctx.selectorMatches += count;
        String field = n.get("field", "selection");
        List<String> preview = awaitList(n, selector, "{{text}}", Math.min(n.maxItems, 200), 8000);
        RunContext.Column col = ctx.column(field);
        // the selection column is a snapshot of the current page (it feeds the inspector and
        // the row count), so it is intentionally replaced on every pagination pass; the
        // extract/attr columns are the ones that accumulate
        col.values.clear();
        col.values.addAll(preview);
        ctx.vars.put("rowSelector", selector);
        ctx.vars.put("rowCount", Integer.toString(count));
        RunLog.data("select", selector + " → " + count + " elements, captured " + preview.size());
        if (backend != null) {
            backend.highlight(selector);
        }
        if (count == 0 && !n.optional) {
            throw new IllegalStateException("selector matched nothing: " + selector);
        }
        n.extra.put("__note", count + " matches");
        if (sink != null) {
            sink.onRow(ctx.rowCount());
        }
        return -1;
    }

    private int doExtract(GraphNode n, int index) {
        String selector = n.selector == null ? "" : n.selector.trim();
        String template = n.template == null || n.template.trim().isEmpty() ? "{{text}}" : n.template.trim();
        String field = n.get("field", "field" + index);
        if (selector.isEmpty()) {
            // extract from the whole document
            selector = "body";
        }
        int limit = n.maxItems <= 0 ? 200 : Math.min(n.maxItems, 400);
        List<String> values = awaitList(n, selector, template, limit, 10_000);
        ctx.selectorMatches += values.size();
        RunContext.Column col = ctx.column(field);
        // pagination replays the same nodes on the next page, so the natural semantic of a
        // second pass is "add to what we already collected". "replace" is still available for
        // re-reading a single page (e.g. after a click changed the layout).
        if ("replace".equals(n.get("mode", "append"))) {
            col.values.clear();
            col.values.addAll(values);
        } else {
            col.values.addAll(values);
        }
        enforceRowCap(col);
        RunLog.data("extract", field + " ← " + selector + " · " + values.size() + " values"
                + (values.isEmpty() ? "" : " · e.g. \"" + Fmt.clip(values.get(0), 54) + "\""));
        if (values.isEmpty() && !n.optional) {
            RunLog.warn("extract", "no values for " + field);
        }
        n.extra.put("__note", values.size() + " values");
        if (backend != null) {
            backend.highlight(selector);
        }
        if (sink != null) {
            sink.onRow(ctx.rowCount());
        }
        return -1;
    }

    private int doAttr(GraphNode n, int index) {
        String selector = n.selector == null ? "" : n.selector.trim();
        String attr = n.get("attr", "href");
        String field = n.get("field", "attr" + index);
        if (selector.isEmpty()) {
            throw new IllegalArgumentException("attr node without a selector");
        }
        int limit = n.maxItems <= 0 ? 200 : Math.min(n.maxItems, 400);
        final CountDownLatch latch = new CountDownLatch(1);
        final List<String> out = new ArrayList<>();
        final String[] err = {null};
        session.probeAttr(selector, attr, limit, (value, error) -> {
            if (value != null) {
                for (String v : value) {
                    if (v != null && !v.isEmpty()) {
                        out.add(v);
                    }
                }
            }
            err[0] = error;
            latch.countDown();
        });
        awaitLatch(latch, 12_000);
        if (err[0] != null) {
            throw new IllegalStateException(err[0]);
        }
        RunContext.Column col = ctx.column(field);
        if ("replace".equals(n.get("mode", "append"))) {
            col.values.clear();
        }
        col.values.addAll(out);
        enforceRowCap(col);
        ctx.selectorMatches += out.size();
        RunLog.data("attr", field + " ← @" + attr + " · " + out.size() + " values"
                + (out.isEmpty() ? "" : " · e.g. " + Fmt.clip(out.get(0), 54)));
        n.extra.put("__note", out.size() + " @" + attr);
        if (out.isEmpty() && !n.optional) {
            RunLog.warn("attr", "no values for @" + attr);
        }
        if (sink != null) {
            sink.onRow(ctx.rowCount());
        }
        return -1;
    }

    private int doPaginate(GraphNode n, int index) {
        String next = n.get("next", n.selector);
        if (next == null || next.trim().isEmpty()) {
            throw new IllegalArgumentException("paginate node without a next selector");
        }
        int maxPages;
        try {
            maxPages = Integer.parseInt(n.get("maxPages", "3"));
        } catch (Exception e) {
            maxPages = 3;
        }
        String loopKey = "__loop_" + n.id;
        int cycles = Integer.parseInt(ctx.vars.getOrDefault(loopKey, "0"));
        maxPages = Math.max(1, Math.min(maxPages, pageBudget));
        if (cycles >= maxPages) {
            RunLog.info("pager", "page budget reached (" + cycles + "/" + maxPages + ")");
            return -1;
        }
        String url = resolveNext(next.trim(), n);
        if (url == null || url.isEmpty()) {
            RunLog.info("pager", "no next page found after " + cycles + " hop(s)");
            return -1;
        }
        if (ctx.visited.contains(stripHash(url))) {
            RunLog.warn("pager", "next url already visited, stopping: " + Fmt.clip(url, 70));
            return -1;
        }
        ctx.vars.put(loopKey, Integer.toString(cycles + 1));
        ctx.vars.put("__nextUrl", url);
        loopHops++;
        n.extra.put("__note", "hop " + (cycles + 1) + "/" + maxPages + " → " + Fmt.clip(url, 44));
        RunLog.info("pager", "↻ hop " + (cycles + 1) + "/" + maxPages + " → " + Fmt.clip(url, 90));
        // jump back to the first page-loading node
        return firstPageNodeIndex(index);
    }

    /** fragment identifiers do not change the document; dedupe without them */
    private static String stripHash(String url) {
        if (url == null) {
            return "";
        }
        int h = url.indexOf('#');
        return h < 0 ? url : url.substring(0, h);
    }

    private int firstPageNodeIndex(int from) {
        for (int i = 0; i <= from && i < graph.nodes.size(); i++) {
            GraphNode n = graph.nodes.get(i);
            if (GraphNode.T_NAVIGATE.equals(n.type) || GraphNode.T_WAIT.equals(n.type)) {
                if (GraphNode.T_NAVIGATE.equals(n.type)) {
                    return i;
                }
            }
        }
        return Math.max(0, from - 3);
    }

    private String resolveNext(String selector, GraphNode n) {
        // explicit url template e.g. "https://x/page/{{page}}"
        String tpl = n.get("urlTemplate", "");
        if (!tpl.isEmpty()) {
            int cycle = Integer.parseInt(ctx.vars.getOrDefault("__loop_" + n.id, "1"));
            return HttpFetcher.resolve(graph.startUrlResolved(),
                    tpl.replace("{{page}}", Integer.toString(cycle + 1)));
        }
        final CountDownLatch latch = new CountDownLatch(1);
        final String[] out = {null};
        session.probeAttr(selector, "href", 1, (value, error) -> {
            if (value != null && value.length > 0) {
                out[0] = value[0];
            }
            latch.countDown();
        });
        awaitLatch(latch, 6000);
        String href = out[0];
        if (href == null || href.isEmpty()) {
            // fall back to a relative guess from the selector's text
            return null;
        }
        return HttpFetcher.resolve(liveUrl, href);
    }

    private int doDetail(GraphNode n, int index) {
        String column = n.get("column", "");
        String selector = n.get("selector", "");
        String field = n.get("field", "detail");
        if (column.isEmpty()) {
            throw new IllegalArgumentException("detail node needs a column to drill into");
        }
        RunContext.Column src = null;
        for (RunContext.Column c : ctx.columns) {
            if (c.field.equals(column)) {
                src = c;
                break;
            }
        }
        if (src == null || src.values.isEmpty()) {
            RunLog.warn("detail", "no rows in column \"" + column + "\", skipping drill");
            return -1;
        }
        // maxItems unset (0) used to truncate the drill to zero pages; fall back to a sane
        // default and never exceed the hard visit ceiling per node execution
        int want = n.maxItems <= 0 ? 8 : n.maxItems;
        RunContext.Column drilled = ctx.detailColumns.get(field);
        int from = drilled == null ? 0 : drilled.values.size();
        int limit = Math.max(0, Math.min(Math.min(want, src.values.size() - from), 8));
        if (limit == 0) {
            RunLog.info("detail", "column \"" + column + "\" already drilled ("
                    + from + " row(s))");
            return -1;
        }
        String returnUrl = liveUrl;
        RunLog.info("detail", "drilling " + limit + " page(s) from column \"" + column + "\""
                + (from == 0 ? "" : " starting at row " + (from + 1)));
        int done = 0;
        for (int k = 0; k < limit; k++) {
            if (aborted.get()) {
                break;
            }
            int i = from + k;
            if (budgetPages >= pageBudget) {
                RunLog.warn("detail", "page budget reached, stopping drill");
                break;
            }
            String url = HttpFetcher.resolve(liveUrl, src.values.get(i));
            if (url == null || url.isEmpty()) {
                continue;
            }
            try {
                navigate(url);
                List<String> values = awaitList(n, selector, n.template == null || n.template.isEmpty()
                        ? "{{text}}" : n.template, 1, 8000);
                String v = values.isEmpty() ? "" : values.get(0);
                ctx.putRow(i, field, v);
                RunLog.data("detail", "row " + (i + 1) + " · " + field + " = \"" + Fmt.clip(v, 48) + "\"");
                done++;
            } catch (Exception e) {
                RunLog.warn("detail", "row " + (i + 1) + " failed: " + e.getMessage());
            }
        }
        n.extra.put("__note", done + " details");
        // restore the listing page so later nodes still see the list
        if (!returnUrl.isEmpty() && !returnUrl.equals(liveUrl)) {
            try {
                navigate(returnUrl);
            } catch (Exception ignored) {
            }
        }
        if (sink != null) {
            sink.onRow(ctx.rowCount());
        }
        return -1;
    }

    private int doScroll(GraphNode n) {
        int passes;
        try {
            passes = Integer.parseInt(n.get("passes", "2"));
        } catch (Exception e) {
            passes = 2;
        }
        final CountDownLatch latch = new CountDownLatch(1);
        session.evaluate("(function(){var s=window.__sdeck;return s?String(s.scroll(" + passes + ")):'0';})()",
                (value, error) -> latch.countDown());
        awaitLatch(latch, 6000);
        session.waitReady(Math.max(400, n.waitMs), () -> {
        });
        sleep(180L * passes);
        n.extra.put("__note", passes + " passes");
        RunLog.info("scroll", "scrolled " + passes + " screen(s)");
        return -1;
    }

    private int doClick(GraphNode n) {
        String selector = n.selector;
        if (selector == null || selector.trim().isEmpty()) {
            throw new IllegalArgumentException("click node without a selector");
        }
        int idx;
        try {
            idx = Integer.parseInt(n.get("index", "0"));
        } catch (Exception e) {
            idx = 0;
        }
        final CountDownLatch latch = new CountDownLatch(1);
        session.evaluate("(function(){var s=window.__sdeck;return s&&s.click("
                + JSONObject.quote(selector) + "," + idx + ")?'1':'0';})()", (v, e) -> latch.countDown());
        awaitLatch(latch, 6000);
        session.waitReady(Math.max(700, n.waitMs), () -> {
        });
        sleep(Math.max(300, n.waitMs));
        n.extra.put("__note", "clicked " + Fmt.clip(selector, 40));
        RunLog.info("click", selector + "[" + idx + "]");
        return -1;
    }

    private int doInput(GraphNode n) {
        String selector = n.selector;
        String text = n.get("text", "");
        boolean submit = n.flag("submit");
        if (selector == null || selector.trim().isEmpty()) {
            throw new IllegalArgumentException("input node without a selector");
        }
        final CountDownLatch latch = new CountDownLatch(1);
        session.evaluate("(function(){var s=window.__sdeck;return s&&s.typeInto("
                + JSONObject.quote(selector) + "," + JSONObject.quote(text) + ","
                + (submit ? "true" : "false") + ")?'1':'0';})()", (v, e) -> latch.countDown());
        awaitLatch(latch, 6000);
        session.waitReady(Math.max(900, n.waitMs), () -> {
        });
        n.extra.put("__note", "typed " + Fmt.clip(text, 20));
        RunLog.info("input", selector + " ← \"" + Fmt.clip(text, 40) + "\"" + (submit ? " + submit" : ""));
        return -1;
    }

    private int doScript(GraphNode n) {
        String script = n.get("script", "");
        String field = n.get("field", "script");
        if (script.isEmpty()) {
            throw new IllegalArgumentException("script node without code");
        }
        final CountDownLatch latch = new CountDownLatch(1);
        final String[] out = {""};
        session.evaluate(script, (value, error) -> {
            out[0] = value == null ? "" : value;
            latch.countDown();
        });
        awaitLatch(latch, 12_000);
        ctx.scriptRuns++;
        record.scriptRuns++;
        String v = out[0];
        RunContext.Column col = ctx.column(field);
        // same rule as extract/attr: a scripted value collected on every page accumulates,
        // unless the node explicitly asks to replace
        if ("replace".equals(n.get("mode", "append"))) {
            col.values.clear();
        }
        col.values.add(Fmt.clip(v, 500));
        enforceRowCap(col);
        RunLog.data("js", field + " ⇐ " + Fmt.clip(v, 120));
        n.extra.put("__note", Fmt.clip(v, 40));
        return -1;
    }

    private int doCond(GraphNode n, int index) {
        String expr = n.get("expr", "");
        boolean ok = CondEval.eval(expr, ctx);
        RunLog.info("branch", expr + " ⇒ " + ok);
        n.extra.put("__note", ok ? "true" : "false");
        if (ok) {
            return -1;
        }
        if ("stop".equals(n.get("onFalse", "skip"))) {
            RunLog.info("branch", "condition failed, stopping pipeline");
            return graph.nodes.size();
        }
        return -1;
    }

    // ------------------------------------------------------------------ helpers

    private List<String> awaitList(GraphNode n, String selector, String template, int limit, long timeoutMs) {
        final CountDownLatch latch = new CountDownLatch(1);
        final List<String> out = new ArrayList<>();
        session.probeExtract(selector, template, limit, (values, error) -> {
            if (values != null) {
                for (String v : values) {
                    if (v != null && !v.trim().isEmpty()) {
                        out.add(v.trim());
                    }
                }
            }
            latch.countDown();
        });
        awaitLatch(latch, timeoutMs);
        return out;
    }

    private int awaitCount(String selector, long timeoutMs) {
        final CountDownLatch latch = new CountDownLatch(1);
        final int[] out = {0};
        session.probeCount(selector, (value, error) -> {
            out[0] = value == null ? 0 : value;
            latch.countDown();
        });
        awaitLatch(latch, timeoutMs);
        return out[0];
    }

    private boolean awaitLatch(CountDownLatch latch, long ms) {
        try {
            return latch.await(ms, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    private static void sleep(long ms) {
        try {
            Thread.sleep(ms);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    private void fail(String reason) {
        record.status = "failed";
        record.note = reason;
        record.errors++;
        RunLog.error("engine", reason);
    }

    private void finish() {
        if (!finished.compareAndSet(false, true)) {
            return;
        }
        ctx.commitRow();
        record.finishedAt = System.currentTimeMillis();
        if ("running".equals(record.status)) {
            record.status = aborted.get() ? "aborted" : "ok";
        }
        record.rows = ctx.rowCount();
        record.pages = ctx.pages;
        record.requests = ctx.requests;
        record.bytes = Math.max(ctx.bytes, session == null ? 0 : session.observedBytes());
        record.requests = Math.max(record.requests,
                session == null ? 0 : session.observedRequests());
        record.apiCalls = ctx.apiCalls;
        record.scriptRuns = ctx.scriptRuns;
        record.selectorMatches = ctx.selectorMatches;
        if (ctx.skipped > 0) {
            String note = "row cap · " + ctx.skipped + " row(s) truncated";
            record.note = record.note == null || record.note.isEmpty() ? note
                    : record.note + " · " + note;
            RunLog.warn("engine", note);
        }
        int previewLimit = RunRecord.PREVIEW_ROWS;
        long cells = 0;
        List<RunContext.Column> cols = new ArrayList<>(ctx.columns);
        cols.addAll(ctx.detailColumns.values());
        for (RunContext.Column c : cols) {
            cells += c.values.size();
        }
        boolean keepAll = cells > 0 && cells <= EXPORT_MAX_CELLS;
        for (RunContext.Column c : cols) {
            List<String> vals = new ArrayList<>();
            for (int i = 0; i < Math.min(previewLimit, c.values.size()); i++) {
                vals.add(c.values.get(i));
            }
            record.preview.put(c.field, vals);
            if (keepAll) {
                record.dataset.put(c.field, new ArrayList<>(c.values));
            }
        }
        record.exportSampled = !keepAll;
        if (!keepAll) {
            RunLog.warn("export", "dataset too large for full export (" + cells + " cells) · sampled "
                    + previewLimit + " rows per column");
        }
        record.log.addAll(RunLog.crawlLog().isEmpty() ? tailLines() : RunLog.crawlLog());
        RunLog.sys("engine", "═══ finished · status=" + record.status + " rows=" + record.rows
                + " pages=" + record.pages + " in " + Fmt.ms(record.durationMs()));
        if (sink != null) {
            sink.onFinished(record);
        }
    }

    private List<String> tailLines() {
        List<String> out = new ArrayList<>();
        List<RunLog.Entry> entries = RunLog.snapshot();
        int from = Math.max(0, entries.size() - 300);
        for (int i = from; i < entries.size(); i++) {
            out.add(entries.get(i).line());
        }
        return out;
    }

    /** Supported condition expressions, documented in the inspector help text. */
    public static final class CondEval {
        private CondEval() {
        }

        public static boolean eval(String expr, RunContext ctx) {
            if (expr == null || expr.trim().isEmpty()) {
                return true;
            }
            String e = expr.trim();
            try {
                if (e.startsWith("rows")) {
                    return compare(num(e.substring(4)), ctx.rowCount());
                }
                if (e.startsWith("pages")) {
                    return compare(num(e.substring(5)), ctx.pages);
                }
                if (e.startsWith("matches")) {
                    return compare(num(e.substring(7)), ctx.selectorMatches);
                }
                if (e.startsWith("field:")) {
                    String body = e.substring(6);
                    String field = body.replaceAll("[<>=!].*$", "").trim();
                    RunContext.Column col = null;
                    for (RunContext.Column c : ctx.columns) {
                        if (c.field.equals(field)) {
                            col = c;
                            break;
                        }
                    }
                    int size = col == null ? 0 : col.values.size();
                    return compare(num(body), size);
                }
                if (e.startsWith("var:")) {
                    String key = e.substring(4).trim();
                    String v = ctx.vars.get(key);
                    return v != null && !v.isEmpty() && !"0".equals(v) && !"false".equalsIgnoreCase(v);
                }
                return Boolean.parseBoolean(e);
            } catch (Exception ex) {
                RunLog.warn("branch", "cannot evaluate \"" + expr + "\": " + ex.getMessage());
                return false;
            }
        }

        private static String num(String s) {
            return s.replaceAll("^[^0-9]+", "").replaceAll("[^0-9].*$", "");
        }

        private static boolean compare(String num, int value) {
            java.util.regex.Matcher m = java.util.regex.Pattern
                    .compile("([<>]=?|=)\\s*(\\d+)").matcher(num + " ");
            if (!m.find()) {
                return value > 0;
            }
            String op = m.group(1);
            int want = Integer.parseInt(m.group(2));
            switch (op) {
                case ">":
                    return value > want;
                case ">=":
                    return value >= want;
                case "<":
                    return value < want;
                case "<=":
                    return value <= want;
                default:
                    return value == want;
            }
        }
    }

    /** Convenience: unique domains touched during a run (used by the telemetry panel). */
    public static List<String> domains(RunContext ctx) {
        Set<String> out = new LinkedHashSet<>();
        for (String u : ctx.visited) {
            String d = HttpFetcher.domain(u);
            if (!d.isEmpty()) {
                out.add(d);
            }
        }
        return new ArrayList<>(out);
    }

    /** Lower-case export of the run context, handy for debugging in logcat. */
    public static String dumpCtx(RunContext ctx) {
        StringBuilder b = new StringBuilder();
        for (RunContext.Column c : ctx.columns) {
            b.append(c.field).append('=').append(c.values.size()).append(' ');
        }
        return b.toString().toLowerCase(Locale.US);
    }
}
