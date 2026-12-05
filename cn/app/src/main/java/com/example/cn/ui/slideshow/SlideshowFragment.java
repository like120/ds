package com.example.cn.ui.slideshow;

import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.example.cn.R;
import com.example.cn.databinding.FragmentSlideshowBinding;
import com.example.cn.core.App;
import com.example.cn.core.Fmt;
import com.example.cn.crawler.Graph;
import com.example.cn.crawler.GraphNode;
import com.example.cn.data.GraphStore;
import com.example.cn.data.RunRecord;

import org.json.JSONObject;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/** Aggregate telemetry over the whole run archive. */
public class SlideshowFragment extends Fragment {

    private static final int[] PALETTE = {
            0xFF22D3EE, 0xFF2EE6A8, 0xFF9BE22D, 0xFFFFB020, 0xFF8B5CF6,
            0xFFFF2D95, 0xFF3B82F6, 0xFFA5F3FC, 0xFFFF7A1A, 0xFFF472B6
    };

    private FragmentSlideshowBinding b;
    private GraphStore store;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        b = FragmentSlideshowBinding.inflate(inflater, container, false);
        return b.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        store = App.store();
        b.tpMap.setRunning(true);
        bindMetrics();
        bindDistribution();
        bindDomains();
        bindThroughput();
    }

    private void bindMetrics() {
        b.tpMetricRuns.metricLabel.setText(R.string.m_runs);
        b.tpMetricRuns.metricValue.setText(R.string.m_zero);
        b.tpMetricRuns.metricSpark.install(new float[]{0.2f, 0.5f, 0.35f, 0.7f, 0.55f, 0.85f});
        b.tpMetricRuns.metricSpark.setColor(0xFF22D3EE);

        b.tpMetricRows.metricLabel.setText(R.string.m_rows);
        b.tpMetricRows.metricValue.setText(R.string.m_zero);
        b.tpMetricRows.metricSpark.install(new float[]{0.3f, 0.4f, 0.6f, 0.5f, 0.8f, 0.95f});
        b.tpMetricRows.metricSpark.setColor(0xFF2EE6A8);

        b.tpMetricBytes.metricLabel.setText(R.string.m_traffic);
        b.tpMetricBytes.metricValue.setText(R.string.m_zero);
        b.tpMetricBytes.metricSpark.install(new float[]{0.15f, 0.35f, 0.45f, 0.4f, 0.65f, 0.7f});
        b.tpMetricBytes.metricSpark.setColor(0xFFFF2D95);

        if (store == null) {
            return;
        }
        JSONObject agg = store.aggregate();
        b.tpMetricRuns.metricValue.setText(Fmt.num(agg.optInt("runs")));
        b.tpMetricRows.metricValue.setText(Fmt.num(agg.optInt("rows")));
        b.tpMetricBytes.metricValue.setText(Fmt.bytes(agg.optLong("bytes")));
    }

    private void bindDistribution() {
        b.tpDistribution.removeAllViews();
        Map<String, Integer> dist = new LinkedHashMap<>();
        if (store != null) {
            for (Graph g : store.all()) {
                for (GraphNode n : g.nodes) {
                    dist.merge(n.type, 1, Integer::sum);
                }
            }
        }
        if (dist.isEmpty()) {
            addEmpty(b.tpDistribution, "no graphs authored yet");
            return;
        }
        int max = 1;
        for (int v : dist.values()) {
            max = Math.max(max, v);
        }
        int i = 0;
        for (Map.Entry<String, Integer> e : dist.entrySet()) {
            addBar(b.tpDistribution, GraphNode.meta(e.getKey()).title,
                    e.getValue(), max, PALETTE[i % PALETTE.length], e.getValue() + "");
            i++;
        }
    }

    private void bindDomains() {
        b.tpDomains.removeAllViews();
        if (store == null) {
            return;
        }
        List<RunRecord> runs = store.runs();
        Map<String, Integer> domains = new LinkedHashMap<>();
        for (RunRecord r : runs) {
            String d = com.example.cn.net.HttpFetcher.domain(r.startUrl);
            if (!d.isEmpty()) {
                domains.merge(d, r.pages, Integer::sum);
            }
        }
        if (domains.isEmpty()) {
            addEmpty(b.tpDomains, "no runs recorded yet");
            return;
        }
        int max = 1;
        for (int v : domains.values()) {
            max = Math.max(max, v);
        }
        int i = 0;
        for (Map.Entry<String, Integer> e : domains.entrySet()) {
            addBar(b.tpDomains, e.getKey(), e.getValue(), max,
                    PALETTE[(i + 3) % PALETTE.length], e.getValue() + "p");
            i++;
        }
        b.tpMap.setHosts(new java.util.ArrayList<>(domains.keySet()));
    }

    private void bindThroughput() {
        if (store == null) {
            return;
        }
        List<RunRecord> runs = store.runs();
        double best = 0;
        float[] seed = new float[8];
        for (int i = 0; i < seed.length; i++) {
            if (i < runs.size()) {
                double rps = runs.get(runs.size() - 1 - i).rowsPerSecond();
                best = Math.max(best, rps);
                seed[i] = (float) Math.min(1, rps / 20.0);
            } else {
                seed[i] = 0.2f;
            }
        }
        b.tpThroughput.install(seed);
        b.tpThroughput.setColor(0xFF2EE6A8);
        b.tpThroughputLabel.setText(String.format(Locale.US,
                "peak %.2f rows/s · avg %.2f rows/s · %d runs",
                best, runs.isEmpty() ? 0 : avg(runs), runs.size()));
    }

    private double avg(List<RunRecord> runs) {
        double sum = 0;
        for (RunRecord r : runs) {
            sum += r.rowsPerSecond();
        }
        return runs.isEmpty() ? 0 : sum / runs.size();
    }

    private void addBar(LinearLayout parent, String label, int value, int max, int color, String suffix) {
        LinearLayout row = new LinearLayout(requireContext());
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        row.setPadding(0, dp(3), 0, dp(3));

        TextView name = new TextView(requireContext());
        name.setText(label);
        name.setTextSize(8.5f);
        name.setTextColor(0xFF9CB6CB);
        name.setTypeface(Typeface.MONOSPACE);
        name.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 2.1f));

        com.example.cn.ui.views.MeterView meter = new com.example.cn.ui.views.MeterView(requireContext());
        meter.setSegments(14);
        meter.setColor(color);
        meter.setValue((float) value / max);
        LinearLayout.LayoutParams mp = new LinearLayout.LayoutParams(0, dp(6), 3f);
        mp.rightMargin = dp(8);
        meter.setLayoutParams(mp);

        TextView val = new TextView(requireContext());
        val.setText(suffix);
        val.setTextSize(8.5f);
        val.setTextColor(color);
        val.setTypeface(Typeface.MONOSPACE);
        val.setGravity(Gravity.END);
        val.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 0.7f));

        row.addView(name);
        row.addView(meter);
        row.addView(val);
        parent.addView(row);
    }

    private void addEmpty(LinearLayout parent, String text) {
        TextView tv = new TextView(requireContext());
        tv.setText(text);
        tv.setTextSize(9f);
        tv.setTextColor(0xFF44596B);
        tv.setTypeface(Typeface.MONOSPACE);
        tv.setPadding(0, dp(6), 0, dp(6));
        parent.addView(tv);
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onPause() {
        super.onPause();
        if (b != null) {
            b.tpMap.setRunning(false);
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        if (b != null) {
            b.tpMap.setRunning(true);
            bindMetrics();
            bindDistribution();
            bindDomains();
            bindThroughput();
        }
    }
}
