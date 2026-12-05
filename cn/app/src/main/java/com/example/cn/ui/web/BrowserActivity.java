package com.example.cn.ui.web;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.example.cn.R;
import com.example.cn.core.App;
import com.example.cn.core.Fmt;
import com.example.cn.core.RunLog;
import com.example.cn.core.RunService;
import com.example.cn.crawler.Graph;
import com.example.cn.crawler.GraphRunner;
import com.example.cn.data.RunRecord;
import com.example.cn.databinding.ActivityBrowserBinding;
import com.example.cn.ui.views.LogStreamView;
import com.example.cn.webview.CrawlWebView;

import org.json.JSONObject;

/**
 * Rendered crawl surface.
 *
 * <p>Two jobs:</p>
 * <ul>
 *   <li>{@link #runPipeline(Context, Graph)} — execute a graph on the webview backend so the
 *       user can literally watch the engine drive the page;</li>
 *   <li>{@link #open(Context, String)} — open a url in the instrumented browser with the
 *       sampler attached.</li>
 * </ul>
 */
public class BrowserActivity extends AppCompatActivity implements CrawlWebView.PickerHost {

    private static final String EXTRA_URL = "url";
    private static final String EXTRA_GRAPH_ID = "graph_id";

    private ActivityBrowserBinding b;
    private LogStreamView logs;
    private boolean showLogs = true;
    private boolean pickedOnce;
    /** true when this activity started and therefore owns the graph run */
    private boolean ownsRun;

    public static void open(Context ctx, String url) {
        Intent i = new Intent(ctx, BrowserActivity.class);
        i.putExtra(EXTRA_URL, url);
        ctx.startActivity(i);
    }

    public static void runPipeline(Context ctx, Graph graph) {
        Intent i = new Intent(ctx, BrowserActivity.class);
        i.putExtra(EXTRA_GRAPH_ID, graph.id);
        i.putExtra(EXTRA_URL, graph.startUrlResolved());
        ctx.startActivity(i);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        b = ActivityBrowserBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        b.brWeb.setPickerHost(this);
        mountLogs();
        wire();
        String url = getIntent().getStringExtra(EXTRA_URL);
        if (url == null || url.isEmpty()) {
            url = "https://quotes.toscrape.com/";
        }
        b.brTitle.setText(R.string.browser_title);
        b.brWeb.load(url);
        String graphId = getIntent().getStringExtra(EXTRA_GRAPH_ID);
        if (graphId != null) {
            Graph g = App.store() == null ? null : App.store().load(graphId);
            if (g != null) {
                b.brTitle.setText(Fmt.clip(g.name, 30));
                startCrawl(g);
            }
        }
    }

    private void wire() {
        b.brBack.setOnClickListener(v -> finish());
        b.brReload.setOnClickListener(v -> b.brWeb.reload());
        b.brPick.setOnClickListener(v -> {
            b.brWeb.startPick();
            b.brStatus.setText(R.string.live_picker_hint);
            pickedOnce = false;
        });
        b.brStop.setOnClickListener(v -> {
            if (ownsRun) {
                RunService.get().abort();
                b.brStatus.setText(R.string.live_abort_done);
            } else {
                b.brStatus.setText(R.string.live_no_owner);
            }
        });
        b.brLogs.setOnClickListener(v -> {
            showLogs = !showLogs;
            b.brLogContainer.setVisibility(showLogs ? View.VISIBLE : View.GONE);
            b.brLogs.setText(showLogs ? "LOGS ▲" : "LOGS ▼");
        });
        b.brWeb.setNavObserver(new CrawlWebView.NavObserver() {
            @Override
            public void onProgress(int percent) {
                b.brProgress.setProgress(percent);
                b.brProgress.setVisibility(percent >= 100 ? View.INVISIBLE : View.VISIBLE);
            }

            @Override
            public void onLoaded(String url, String title) {
                b.brUrl.setText(url);
                b.brProgress.setVisibility(View.INVISIBLE);
            }

            @Override
            public void onFailed(String url, String reason) {
                b.brStatus.setText(getString(R.string.live_loaded) + reason);
                b.brProgress.setVisibility(View.INVISIBLE);
            }
        });
    }

    private void mountLogs() {
        b.brLogContainer.removeAllViews();
        logs = new LogStreamView(this);
        logs.setShowClock(false);
        b.brLogContainer.addView(logs, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void startCrawl(Graph g) {
        if (RunService.get().isRunning()) {
            RunLog.warn("browser", "a crawl is already running · this window is scope-only");
            b.brStatus.setText(R.string.live_only_scope);
            return;
        }
        b.brStatus.setText(getString(R.string.live_launch) + g.nodes.size() + getString(R.string.n_nodes_suffix));
        RunService.get().observe(observer);
        ownsRun = RunService.get().start(g, b.brWeb, true);
    }

    /** a graph run handed off from the studio/deck while this activity is alive */
    public void attachPipeline(Graph g) {
        if (ownsRun) {
            return;
        }
        startCrawl(g);
        b.brTitle.setText(Fmt.clip(g.name, 30));
    }

    private final RunService.Observer observer = new RunService.Observer() {
        @Override
        public void onAborted() {
            // tear the webview session down so the engine thread leaves its await loop
            RunLog.warn("browser", "abort propagated to page session");
        }

        @Override
        public void onStarted(Graph graph, RunRecord record) {
            b.brStatus.setText(getString(R.string.n_runs_prefix) + record.id + " · " + graph.nodes.size() + getString(R.string.n_nodes_suffix));
        }

        @Override
        public void onProgress(int done, int total, String message, int rows, int pages) {
            b.brRunProgress.setProgress(total == 0 ? 0 : (int) (100f * done / total));
            b.brStatus.setText("[" + done + "/" + total + "] " + Fmt.clip(message, 26)
                    + " · rows=" + rows + " · pg=" + pages);
        }

        @Override
        public void onFinished(RunRecord record) {
            b.brStatus.setText(getString(R.string.st_finished) + " · " + record.status.toUpperCase() + " · "
                    + record.rows + " rows · " + Fmt.ms(record.durationMs()));
            b.brRunProgress.setProgress(record.errors == 0 ? 100 : 60);
            b.brStatus.setTextColor(record.errors == 0 ? 0xFF2EE6A8 : 0xFFFFB020);
            RunLog.sys("browser", "run complete, opening report");
            com.example.cn.ui.jobs.RunDetailActivity.open(BrowserActivity.this, record.id);
        }
    };

    @Override
    public void onPageEvent(JSONObject event) {
        String type = event.optString("type");
        if ("pick".equals(type)) {
            JSONObject info = event.optJSONObject("info");
            if (info == null) {
                return;
            }
            String selector = info.optString("selector");
            b.brStatus.setText(getString(R.string.live_captured_title) + Fmt.clip(selector, 44));
            pickedOnce = true;
            String js = "(function(){try{var els=document.querySelectorAll("
                    + JSONObject.quote(selector) + ");var out=[];"
                    + "for(var i=0;i<els.length&&i<50;i++){var r=els[i].getBoundingClientRect();"
                    + "if(r.width<1)continue;out.push({x:r.left,y:r.top,w:r.width,h:r.height,tag:els[i].tagName});}"
                    + "return JSON.stringify(out);}catch(e){return '[]';}})()";
            b.brWeb.evaluateJavascript(js, value -> {
                String json = value;
                if (json != null && json.startsWith("\"") && json.length() > 2) {
                    try {
                        json = new org.json.JSONTokener(json).nextValue().toString();
                    } catch (Exception ignored) {
                    }
                }
                b.brOverlay.setMatches(json, 1f);
                b.brOverlay.setCaption(selector);
            });
            RunLog.pick("browser", "selector captured " + selector);
        }
    }

    @Override
    public void onBackPressed() {
        if (b.brWeb.isPickMode()) {
            b.brWeb.stopPick();
            return;
        }
        if (b.brWeb.canGoBack() && getIntent().getStringExtra(EXTRA_GRAPH_ID) == null) {
            b.brWeb.goBack();
            return;
        }
        super.onBackPressed();
    }

    @Override
    protected void onPause() {
        super.onPause();
        // the webview keeps rendering while a crawl drives it; only pause media
        if (b != null && !RunService.get().isRunning()) {
            b.brWeb.onPause();
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (b != null) {
            b.brWeb.onResume();
        }
    }

    @Override
    protected void onDestroy() {
        RunService.get().unobserve(observer);
        if (ownsRun) {
            RunService.get().abort();
        }
        b.brWeb.destroyQuietly();
        super.onDestroy();
    }

    /** keeps a reference for future "attach to graph" workflows */
    public GraphRunner currentRunner() {
        return RunService.get().runner();
    }
}
