package com.example.cn.ui.wall;

import android.content.Context;
import android.content.Intent;
import android.content.pm.ActivityInfo;
import android.os.Bundle;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.FrameLayout;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.example.cn.R;
import com.example.cn.core.App;
import com.example.cn.core.Backend;
import com.example.cn.core.Fmt;
import com.example.cn.core.RunLog;
import com.example.cn.core.RunService;
import com.example.cn.crawler.Graph;
import com.example.cn.crawler.GraphNode;
import com.example.cn.data.GraphStore;
import com.example.cn.data.RunRecord;
import com.example.cn.databinding.ActivityWallBinding;
import com.example.cn.ui.views.LogStreamView;


import java.util.Locale;

/**
 * WALL MODE — the four-panel operations wall from the reference footage.
 *
 * <p>Forced landscape, no system chrome: event stream, fabric map, pipeline graph and the
 * pipeline source sit side by side while a run streams through all four. This is the
 * "screenshot" surface of the app; the per-screen fragments remain the workspace.</p>
 */
public class WallActivity extends AppCompatActivity {

    private static final String EXTRA_GRAPH_ID = "graph_id";

    private ActivityWallBinding b;
    private LogStreamView stream;
    private Graph graph;
    private com.example.cn.core.RunLog.Listener logListener;
    /** rows reported by the engine, kept so the panel can be re-rendered after a run */
    private int rows;
    private final android.os.Handler tick = new android.os.Handler(android.os.Looper.getMainLooper());

    public static void open(Context ctx, String graphId) {
        Intent i = new Intent(ctx, WallActivity.class);
        i.putExtra(EXTRA_GRAPH_ID, graphId);
        ctx.startActivity(i);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        b = ActivityWallBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        hideSystemBars();

        GraphStore store = App.store();
        String id = getIntent().getStringExtra(EXTRA_GRAPH_ID);
        graph = store == null ? null : store.load(id);
        if (graph == null && store != null) {
            java.util.List<Graph> all = store.all();
            graph = all.isEmpty() ? null : all.get(0);
        }

        b.wallStream.removeAllViews();
        stream = new LogStreamView(this);
        stream.setShowClock(false);
        b.wallStream.addView(stream, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        // the wall console mirrors the global log bus so it is alive before a run starts
        for (com.example.cn.core.RunLog.Entry e
                : com.example.cn.core.RunLog.snapshot()) {
            stream.append(e);
        }
        logListener = entry -> tick.post(() -> {
            if (stream != null && !isFinishing()) {
                stream.append(entry);
            }
        });
        com.example.cn.core.RunLog.addListener(logListener);

        b.wallClose.setOnClickListener(v -> finish());
        b.wallRun.setOnClickListener(v -> startRun());

        RunService.get().observe(observer);
        bindGraph();
        bindAggregate();
        b.wallMap.setRunning(true);
        RunLog.sys("wall", "operations wall online");
    }

    private void hideSystemBars() {
        View decor = getWindow().getDecorView();
        decor.setSystemUiVisibility(View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                | View.SYSTEM_UI_FLAG_FULLSCREEN
                | View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
                | View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
    }

    private void bindGraph() {
        if (graph == null) {
            b.wallPipeline.setText(R.string.wall_no_pipeline);
            b.wallSource.setText("—");
            return;
        }
        b.wallPipeline.setText(graph.name + " · " + graph.nodes.size() + " nodes · "
                + Backend.mode().toUpperCase(Locale.US));
        b.wallGraph.setGraph(graph);
        b.wallGraph.setSelected(graph.nodes.isEmpty() ? null : graph.nodes.get(0).id);

        StringBuilder sb = new StringBuilder();
        sb.append("{\n  \"name\": \"").append(graph.name).append("\",\n");
        sb.append("  \"startUrl\": \"").append(graph.startUrlResolved()).append("\",\n");
        sb.append("  \"nodes\": [\n");
        for (int i = 0; i < graph.nodes.size(); i++) {
            GraphNode n = graph.nodes.get(i);
            sb.append("    {\"type\": \"").append(n.type).append("\"")
                    .append(n.selector.isEmpty() ? "" : ", \"selector\": \"" + Fmt.clip(n.selector, 34) + "\"")
                    .append(n.template.isEmpty() ? "" : ", \"template\": \"" + Fmt.clip(n.template, 24) + "\"")
                    .append("}");
            if (i + 1 < graph.nodes.size()) {
                sb.append(',');
            }
            sb.append('\n');
        }
        sb.append("  ]\n}");
        b.wallSource.setText(sb.toString());
    }

    private void bindAggregate() {
        GraphStore store = App.store();
        if (store == null) {
            return;
        }
        org.json.JSONObject agg = store.aggregate();
        b.wallM1.setText(getString(R.string.n_pages_count, agg.optInt("pages")));
        b.wallM2.setText(getString(R.string.n_rows_count, agg.optInt("rows")));
        b.wallM3.setText(getString(R.string.n_req_count, agg.optInt("requests")));
        int runs = agg.optInt("runs");
        int errors = agg.optInt("errors");
        float health = runs == 0 ? 0.82f : Math.max(0.15f, 1f - (float) errors / Math.max(1, runs * 3));
        b.wallHealth.setText(Math.round(health * 100) + "% OK");
        b.wallHealth.setTextColor(health > 0.7f ? 0xFF2EE6A8 : 0xFFFFB020);
        b.wallMap.setHosts(store.recentDomains(6));
    }

    private void startRun() {
        if (graph == null) {
            b.wallStatus.setText(R.string.wall_no_selection);
            return;
        }
        if (RunService.get().isRunning()) {
            b.wallStatus.setText(R.string.wall_in_flight);
            return;
        }
        if (Backend.webview()) {
            b.wallStatus.setText(R.string.wall_need_window);
            RunLog.warn("wall", "webview backend drives a visible page; run from the studio");
            return;
        }
        b.wallStatus.setText(R.string.st_running_lower);
        b.wallGraph.clearStatus();
        RunService.get().start(graph.copy(), null, false);
    }

    private final RunService.Observer observer = new RunService.Observer() {
        @Override
        public void onStarted(Graph g, RunRecord record) {
            b.wallStatus.setText(getString(R.string.n_runs_prefix) + record.id);
            b.wallStatus.setTextColor(0xFF22D3EE);
            b.wallMap.pulse(com.example.cn.net.HttpFetcher.domain(g.startUrlResolved()));
        }

        @Override
        public void onNode(com.example.cn.crawler.GraphRunner runner, int index, int total) {
            if (graph == null || index < 0 || index >= graph.nodes.size()) {
                return;
            }
            GraphNode n = graph.nodes.get(index);
            b.wallGraph.setNodeStatus(n.id, com.example.cn.ui.views.NodeGraphView.ST_RUNNING);
            b.wallGraph.setRunning(n.id);
            b.wallStatus.setText("[" + (index + 1) + "/" + total + "] "
                    + GraphNode.meta(n.type).title);
        }

        @Override
        public void onNodeDone(int index, int total, int status) {
            if (graph == null || index < 0 || index >= graph.nodes.size()) {
                return;
            }
            b.wallGraph.setNodeStatus(graph.nodes.get(index).id, status);
        }

        @Override
        public void onProgress(int done, int total, String message, int rowsNow, int pages) {
            b.wallM1.setText(getString(R.string.n_pages_count, pages));
            b.wallM2.setText(getString(R.string.n_rows_count, rowsNow));
            rows = rowsNow;
        }

        @Override
        public void onFinished(RunRecord record) {
            b.wallGraph.setRunning(null);
            b.wallStatus.setText(record.status.toUpperCase(Locale.US) + " · " + record.rows
                    + " rows · " + Fmt.ms(record.durationMs()));
            b.wallStatus.setTextColor(record.errors == 0 ? 0xFF2EE6A8 : 0xFFFFB020);
            bindAggregate();
        }
    };

    @Override
    protected void onResume() {
        super.onResume();
        hideSystemBars();
        if (b != null) {
            b.wallMap.setRunning(true);
            bindAggregate();
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (b != null) {
            b.wallMap.setRunning(false);
        }
    }

    @Override
    protected void onDestroy() {
        RunService.get().unobserve(observer);
        com.example.cn.core.RunLog.removeListener(logListener);
        tick.removeCallbacksAndMessages(null);
        super.onDestroy();
    }
}
