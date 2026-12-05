package com.example.cn.ui.home;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.cn.MainActivity;
import com.example.cn.R;
import com.example.cn.core.App;
import com.example.cn.core.Backend;
import com.example.cn.core.Fmt;
import com.example.cn.core.RunLog;
import com.example.cn.core.RunService;
import com.example.cn.crawler.Graph;
import com.example.cn.data.GraphStore;
import com.example.cn.data.RunRecord;
import com.example.cn.databinding.FragmentHomeBinding;
import com.example.cn.ui.jobs.RunAdapter;
import com.example.cn.ui.views.LogStreamView;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * The operations deck: fabric map, health metrics, active pipeline control, feed list,
 * recent runs and a live event stream. This is the screen that mirrors the reference
 * command-centre footage.
 */
public class HomeFragment extends Fragment {

    private FragmentHomeBinding b;
    private FeedAdapter feedAdapter;
    private RunAdapter runAdapter;
    private LogStreamView stream;
    private final Handler pulse = new Handler(Looper.getMainLooper());
    private GraphStore store;
    private String activeGraphId;
    private com.example.cn.ui.views.SparklineView sparkPages;
    private com.example.cn.ui.views.SparklineView sparkRows;
    private com.example.cn.ui.views.SparklineView sparkReqs;

    private final RunService.Observer observer = new RunService.Observer() {
        @Override
        public void onStarted(Graph graph, RunRecord record) {
            b.tvActiveStatus.setText(R.string.st_running);
            b.tvActiveStatus.setBackgroundResource(R.drawable.bg_tag_amber);
            b.tvActiveStatus.setTextColor(0xFFFFB020);
            b.progressActive.setProgress(0);
            pulseTopology(graph.startUrlResolved());
        }

        @Override
        public void onProgress(int done, int total, String message, int rows, int pages) {
            b.progressActive.setProgress(total == 0 ? 0 : (int) (100f * done / total));
            b.tvActiveStatus.setText(done + "/" + total);
            b.metricRows.metricValue.setText(Fmt.num(rows));
            b.metricPages.metricValue.setText(Fmt.num(pages));
            b.progressActive.invalidate();
        }

        @Override
        public void onFinished(RunRecord record) {
            b.tvActiveStatus.setText(record.status.toUpperCase(Locale.US));
            b.tvActiveStatus.setBackgroundResource(record.errors > 0
                    ? R.drawable.bg_tag_amber : R.drawable.bg_tag_mint);
            b.tvActiveStatus.setTextColor(record.errors > 0 ? 0xFFFFB020 : 0xFF2EE6A8);
            b.progressActive.setProgress(record.status.equals("ok") ? 100 : b.progressActive.getProgress());
            reloadRuns();
            refreshDrawerStats();
        }
    };

    private final Runnable ambient = new Runnable() {
        @Override
        public void run() {
            if (b == null) {
                return;
            }
            b.topology.pulseRandom();
            if (sparkPages != null) {
                sparkPages.push(0.3f + (float) Math.random() * 0.6f);
            }
            if (sparkRows != null) {
                sparkRows.push(0.25f + (float) Math.random() * 0.7f);
            }
            pulse.postDelayed(this, 2600);
        }
    };

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        b = FragmentHomeBinding.inflate(inflater, container, false);
        store = App.store();
        return b.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        wireMetrics();
        wireFeeds();
        wireRuns();
        mountStream();
        wireActions();
        RunService.get().observe(observer);
        reloadAll();
    }

    private void wireMetrics() {
        b.metricPages.metricLabel.setText(R.string.m_pages);
        b.metricPages.metricValue.setText(R.string.m_zero);
        b.metricPages.metricRail.setBackgroundColor(0xFF22D3EE);
        sparkPages = b.metricPages.metricSpark;
        sparkPages.setColor(0xFF22D3EE);

        b.metricRows.metricLabel.setText(R.string.m_rows);
        b.metricRows.metricValue.setText(R.string.m_zero);
        b.metricRows.metricRail.setBackgroundColor(0xFF2EE6A8);
        sparkRows = b.metricRows.metricSpark;
        sparkRows.setColor(0xFF2EE6A8);

        b.metricReq.metricLabel.setText(R.string.m_reqs);
        b.metricReq.metricValue.setText(R.string.m_zero);
        b.metricReq.metricRail.setBackgroundColor(0xFFFF2D95);
        sparkReqs = b.metricReq.metricSpark;
        sparkReqs.setColor(0xFFFF2D95);
        b.meterHealth.setSegments(20);
        b.meterHealth.setValue(0.82f);
    }

    private void wireFeeds() {
        feedAdapter = new FeedAdapter(new FeedAdapter.Callback() {
            @Override
            public void onOpen(Graph g) {
                activeGraphId = g.id;
                b.tvActiveName.setText(g.name);
                b.tvActiveNodes.setText(g.nodes.size() + getString(R.string.n_nodes_suffix));
                b.tvActiveFlow.setText(g.summary());
                b.tvActiveUrl.setText(g.startUrlResolved());
            }

            @Override
            public void onRun(Graph g) {
                activeGraphId = g.id;
                b.tvActiveName.setText(g.name);
                b.tvActiveFlow.setText(g.summary());
                b.tvActiveUrl.setText(g.startUrlResolved());
                execute(g);
            }
        });
        b.rvFeeds.setLayoutManager(new LinearLayoutManager(getContext()));
        b.rvFeeds.setAdapter(feedAdapter);
        b.tvFeedsMore.setOnClickListener(v ->
                ((MainActivity) requireActivity()).switchTo(R.id.nav_gallery));
    }

    private void wireRuns() {
        runAdapter = new RunAdapter(r -> {
            com.example.cn.ui.jobs.RunDetailActivity.open(requireContext(), r.id);
        });
        b.rvRuns.setLayoutManager(new LinearLayoutManager(getContext()));
        b.rvRuns.setAdapter(runAdapter);
        b.tvRunsMore.setOnClickListener(v ->
                ((MainActivity) requireActivity()).switchTo(R.id.nav_runs));
    }

    private void mountStream() {
        b.streamContainer.removeAllViews();
        stream = new LogStreamView(requireContext());
        stream.setShowClock(true);
        b.streamContainer.addView(stream, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        b.tvStreamClear.setOnClickListener(v -> {
            RunLog.clear();
            stream.clear();
        });
    }

    private void wireActions() {
        b.actionRun.setOnClickListener(v -> openRunSheet());
        b.actionScope.setOnClickListener(v ->
                ((MainActivity) requireActivity()).switchTo(R.id.nav_live));
        b.actionGraph.setOnClickListener(v ->
                ((MainActivity) requireActivity()).switchTo(R.id.nav_gallery));
        b.btnExecute.setOnClickListener(v -> {
            Graph g = currentGraph();
            if (g == null) {
                return;
            }
            execute(g);
        });
        b.btnEdit.setOnClickListener(v -> {
            Graph g = currentGraph();
            if (g != null) {
                com.example.cn.studio.EditorActivity.open(requireContext(), g.id);
            }
        });
        b.btnAbort.setOnClickListener(v -> {
            RunService.get().abort();
            b.tvActiveStatus.setText(R.string.st_aborting);
            b.tvActiveStatus.setBackgroundResource(R.drawable.bg_tag_red);
            b.tvActiveStatus.setTextColor(0xFFFF4D6D);
        });
        b.panelTopology.setOnClickListener(v ->
                ((MainActivity) requireActivity()).switchTo(R.id.nav_slideshow));
    }

    private void refreshDrawerStats() {
        if (getActivity() instanceof MainActivity && isAdded()) {
            ((MainActivity) getActivity()).refreshDrawerStats();
        }
    }

    private void openRunSheet() {
        if (getActivity() instanceof MainActivity) {
            MainActivity activity = (MainActivity) getActivity();
            Graph g = currentGraph();
            if (g != null) {
                activeGraphId = g.id;
                activity.launchSheet(g);
            }
        }
    }

    private void execute(Graph g) {
        if (RunService.get().isRunning()) {
            b.tvActiveStatus.setText(R.string.st_busy);
            RunLog.warn("deck", "crawl already in flight · abort first");
            return;
        }
        if (g.nodes.isEmpty()) {
            b.tvActiveStatus.setText(R.string.st_empty);
            RunLog.warn("deck", "pipeline has no nodes · open the studio");
            return;
        }
        b.progressActive.setProgress(0);
        b.tvActiveStatus.setText(R.string.st_running);
        pulseTopology(g.startUrlResolved());
        if (Backend.webview()) {
            com.example.cn.ui.web.BrowserActivity.runPipeline(requireContext(), g);
            b.tvActiveStatus.setText(R.string.st_webview);
        } else {
            RunService.get().start(g, null, false);
        }
        if (sparkReqs != null) {
            sparkReqs.push(0.5f);
        }
    }

    private Graph currentGraph() {
        if (store == null) {
            return null;
        }
        List<Graph> all = store.all();
        if (all.isEmpty()) {
            return null;
        }
        if (activeGraphId != null) {
            for (Graph g : all) {
                if (g.id.equals(activeGraphId)) {
                    return g;
                }
            }
        }
        return all.get(0);
    }

    private void pulseTopology(String url) {
        String host = com.example.cn.net.HttpFetcher.domain(url);
        if (host != null && !host.isEmpty()) {
            b.topology.pulse(host);
        }
    }

    private void reloadAll() {
        reloadFeeds();
        reloadRuns();
        reloadAggregate();
        Graph g = currentGraph();
        if (g != null) {
            activeGraphId = g.id;
            b.tvActiveName.setText(g.name);
            b.tvActiveNodes.setText(g.nodes.size() + getString(R.string.n_nodes_suffix));
            b.tvActiveFlow.setText(g.summary());
            b.tvActiveUrl.setText(g.startUrlResolved());
            b.tvActiveStatus.setText(R.string.st_ready);
        }
        b.tvTopoSub.setText(store == null ? getString(R.string.ui_dash) :
                Math.max(3, store.all().size() + 2) + getString(R.string.n_hosts_live));
        b.topology.setHosts(store == null ? new ArrayList<>() : store.recentDomains(6));
        b.topology.setRunning(true);
        refreshDrawerStats();
    }

    private void reloadFeeds() {
        if (store == null) {
            return;
        }
        List<Graph> graphs = store.all();
        feedAdapter.submit(graphs, store);
        if (graphs.isEmpty()) {
            b.rvFeeds.setVisibility(View.GONE);
        } else {
            b.rvFeeds.setVisibility(View.VISIBLE);
        }
    }

    private void reloadRuns() {
        if (store == null) {
            return;
        }
        List<RunRecord> runs = store.runs();
        List<RunRecord> top = runs.size() > 3 ? runs.subList(0, 3) : runs;
        runAdapter.submit(new ArrayList<>(top));
        b.rvRuns.setVisibility(top.isEmpty() ? View.GONE : View.VISIBLE);
    }

    private void reloadAggregate() {
        if (store == null) {
            return;
        }
        JSONObject agg = store.aggregate();
        b.metricPages.metricValue.setText(Fmt.num(agg.optInt("pages")));
        b.metricRows.metricValue.setText(Fmt.num(agg.optInt("rows")));
        b.metricReq.metricValue.setText(Fmt.num(agg.optInt("requests")));
        int runs = agg.optInt("runs");
        int errors = agg.optInt("errors");
        float health = runs == 0 ? 0.82f : Math.max(0.15f, 1f - (float) errors / Math.max(1, runs * 3));
        b.meterHealth.setValue(health);
        b.meterHealth.setColor(health > 0.7f ? 0xFF2EE6A8 : health > 0.4f ? 0xFFFFB020 : 0xFFFF4D6D);
        b.tvHealth.setText(Math.round(health * 100) + "% OK");
        b.tvHealth.setTextColor(health > 0.7f ? 0xFF2EE6A8 : 0xFFFFB020);
        b.badgeUptime.setText(getString(R.string.n_runs_count, runs));
    }

    @Override
    public void onResume() {
        super.onResume();
        reloadAll();
        pulse.removeCallbacks(ambient);
        pulse.postDelayed(ambient, 1200);
    }

    @Override
    public void onPause() {
        super.onPause();
        pulse.removeCallbacks(ambient);
        if (b != null) {
            b.topology.setRunning(false);
        }
    }

    @Override
    public void onDestroyView() {
        RunService.get().unobserve(observer);
        pulse.removeCallbacks(ambient);
        super.onDestroyView();
        b = null;
    }

    // ------------------------------------------------------------------ adapters

    static final class FeedAdapter extends RecyclerView.Adapter<FeedAdapter.VH> {

        interface Callback {
            void onOpen(Graph g);

            void onRun(Graph g);
        }

        private final List<Graph> data = new ArrayList<>();
        private final Callback cb;
        private GraphStore store;

        FeedAdapter(Callback cb) {
            this.cb = cb;
        }

        void submit(List<Graph> graphs, GraphStore store) {
            data.clear();
            data.addAll(graphs);
            this.store = store;
            notifyDataSetChanged();
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_feed, parent, false);
            return new VH(v);
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int position) {
            Graph g = data.get(position);
            h.name.setText(g.name);
            h.flow.setText(g.summary());
            h.meta1.setText(g.nodes.size() + " nodes");
            RunRecord last = null;
            if (store != null) {
                for (RunRecord r : store.runs()) {
                    if (g.id.equals(r.graphId)) {
                        last = r;
                        break;
                    }
                }
            }
            if (last != null) {
                h.meta2.setText(last.rows + " rows");
                h.meta3.setText(Fmt.date(last.startedAt) + " · " + last.status);
                h.state.setText(last.status.toUpperCase(Locale.US));
                h.state.setTextColor("ok".equals(last.status) ? 0xFF2EE6A8
                        : "aborted".equals(last.status) ? 0xFFFFB020 : 0xFFFF4D6D);
                h.dot.setBackgroundResource("ok".equals(last.status)
                        ? R.drawable.bg_circle_dot
                        : "aborted".equals(last.status) ? R.drawable.bg_dot_amber : R.drawable.bg_dot_red);
            } else {
                h.meta2.setText(R.string.e_never_run);
                h.meta3.setText(g.startUrlResolved());
                h.state.setText(R.string.st_new);
                h.state.setTextColor(0xFF6A8399);
                h.dot.setBackgroundResource(R.drawable.bg_circle_dot);
            }
            h.itemView.setOnClickListener(v -> cb.onOpen(g));
            h.run.setOnClickListener(v -> cb.onRun(g));
        }

        @Override
        public int getItemCount() {
            return data.size();
        }

        static final class VH extends RecyclerView.ViewHolder {
            final TextView name, state, flow, meta1, meta2, meta3;
            final View dot, run;

            VH(View v) {
                super(v);
                name = v.findViewById(R.id.feed_name);
                state = v.findViewById(R.id.feed_state);
                flow = v.findViewById(R.id.feed_flow);
                meta1 = v.findViewById(R.id.feed_meta1);
                meta2 = v.findViewById(R.id.feed_meta2);
                meta3 = v.findViewById(R.id.feed_meta3);
                dot = v.findViewById(R.id.feed_dot);
                run = v.findViewById(R.id.feed_run);
            }
        }
    }
}
