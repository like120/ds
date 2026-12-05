package com.example.cn.core;

import android.os.Handler;
import android.os.Looper;

import com.example.cn.crawler.Graph;
import com.example.cn.crawler.GraphRunner;
import com.example.cn.crawler.HeadlessSession;
import com.example.cn.crawler.PageSession;
import com.example.cn.data.RunRecord;
import com.example.cn.webview.CrawlWebView;
import com.example.cn.webview.WebViewSession;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Single owner of the "currently executing crawl" state.
 *
 * <p>The runner itself is backend agnostic; this class supplies the page session (headless
 * thread or a real webview), marshals callbacks onto the main thread and exposes a small
 * observable surface so decks, consoles and the live scope all stay in sync.</p>
 */
public final class RunService {

    public interface Observer {
        default void onStarted(Graph graph, RunRecord record) {
        }

        default void onNode(GraphRunner runner, int index, int total) {
        }

        /** a node finished; {@code status} is a NodeGraphView ST_* constant */
        default void onNodeDone(int index, int total, int status) {
        }

        default void onProgress(int done, int total, String message, int rows, int pages) {
        }

        default void onFinished(RunRecord record) {
        }

        /** the run was cancelled: hosts should release page surfaces/sessions now */
        default void onAborted() {
        }
    }

    private static final RunService INSTANCE = new RunService();

    private final Handler main = new Handler(Looper.getMainLooper());
    private android.content.Context app;
    private final ExecutorService exec = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "crawl-engine");
        t.setDaemon(true);
        return t;
    });
    private final List<Observer> observers = new ArrayList<>();

    /** copy under lock: observers register on the UI thread while the crawl thread notifies */
    private List<Observer> snapshotObservers() {
        synchronized (observers) {
            return new ArrayList<>(observers);
        }
    }

    private GraphRunner runner;
    private Thread thread;
    private volatile boolean running;
    /** the surface currently driven by this service (webview runs) */
    private CrawlWebView attached;

    private RunService() {
    }

    /** application context, injected by App at boot (used by the foreground service) */
    public void bind(android.content.Context ctx) {
        app = ctx == null ? null : ctx.getApplicationContext();
    }

    private void startForegroundService() {
        if (app != null) {
            CrawlService.start(app);
        }
    }

    private void stopForegroundService() {
        if (app != null) {
            CrawlService.stop(app);
        }
    }

    public static RunService get() {
        return INSTANCE;
    }

    public boolean isRunning() {
        return running;
    }

    public GraphRunner runner() {
        return runner;
    }

    public void observe(Observer o) {
        if (o == null) {
            return;
        }
        synchronized (observers) {
            if (!observers.contains(o)) {
                observers.add(o);
            }
        }
    }

    public void unobserve(Observer o) {
        if (o == null) {
            return;
        }
        synchronized (observers) {
            observers.remove(o);
        }
    }

    /**
     * Start a run.
     *
     * @param webView the surface to drive when {@code backend} is WEBVIEW (may be null for
     *                headless runs)
     */
    public synchronized boolean start(Graph graph, CrawlWebView webView, boolean preferWebView) {
        if (running) {
            RunLog.warn("runner", "a crawl is already in flight");
            return false;
        }
        running = true;
        startForegroundService();
        Graph g = graph.copy();
        final CrawlWebView visible = webView;
        final boolean web = preferWebView && webView != null;
        attached = web ? webView : null;

        GraphRunner.Backend backend = new GraphRunner.Backend() {
            @Override
            public PageSession newSession(boolean prefer) {
                if (web && visible != null) {
                    RunLog.sys("runner", "page session = webview (rendered)");
                    return new WebViewSession(visible);
                }
                RunLog.sys("runner", "page session = headless http+dom");
                return new HeadlessSession();
            }

            @Override
            public void highlight(String selector) {
                if (visible != null) {
                    visible.previewSelector(selector);
                }
            }

            @Override
            public void scrollPreview() {
                // webview already renders the page being crawled
            }
        };

        GraphRunner.Sink sink = new GraphRunner.Sink() {
            @Override
            public void onNodeStart(com.example.cn.crawler.GraphNode node, int index, int total) {
                main.post(() -> {
                    for (Observer o : snapshotObservers()) {
                        o.onNode(runner, index, total);
                    }
                });
            }

            @Override
            public void onNodeDone(com.example.cn.crawler.GraphNode node, int index,
                                   RunRecord.NodeTiming timing) {
                boolean failed = timing != null && timing.note != null
                        && !"ok".equals(timing.note) && !timing.note.isEmpty();
                final int status = failed
                        ? com.example.cn.ui.views.NodeGraphView.ST_ERROR
                        : com.example.cn.ui.views.NodeGraphView.ST_OK;
                main.post(() -> {
                    for (Observer o : snapshotObservers()) {
                        o.onNodeDone(index, -1, status);
                    }
                });
            }

            @Override
            public void onProgress(int done, int total, String message, int rows, int pages) {
                main.post(() -> {
                    for (Observer o : snapshotObservers()) {
                        o.onProgress(done, total, message, rows, pages);
                    }
                });
            }

            @Override
            public void onRow(int rows) {
            }

            @Override
            public void onAbortRequested() {
                main.post(() -> {
                    for (Observer o : snapshotObservers()) {
                        o.onAborted();
                    }
                });
            }

            @Override
            public void onFinished(RunRecord record) {
                running = false;
                attached = null;
                if (App.store() != null) {
                    App.store().saveRun(record);
                }
                main.post(() -> {
                    for (Observer o : snapshotObservers()) {
                        o.onFinished(record);
                    }
                });
            }
        };

        runner = new GraphRunner(g, backend, sink, web);
        main.post(() -> {
            for (Observer o : snapshotObservers()) {
                o.onStarted(g, runner.record());
            }
        });

        thread = new Thread(() -> {
            try {
                runner.run();
            } catch (Throwable t) {
                RunLog.error("runner", "fatal: " + t);
            } finally {
                running = false;
                stopForegroundService();
            }
        }, "crawl-run");
        thread.start();
        return true;
    }

    public void abort() {
        if (runner != null) {
            runner.abort();
        }
    }

    /** page surface currently driven by the service, or null for headless runs */
    public CrawlWebView attachedWebView() {
        return attached;
    }

    public void shutdown() {
        abort();
        exec.shutdownNow();
    }

    public Handler main() {
        return main;
    }
}
