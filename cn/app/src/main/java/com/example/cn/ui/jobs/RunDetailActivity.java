package com.example.cn.ui.jobs;

import android.content.Context;
import android.content.Intent;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.content.FileProvider;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.cn.R;
import com.example.cn.core.App;
import com.example.cn.core.Fmt;
import com.example.cn.core.RunLog;
import com.example.cn.data.GraphStore;
import com.example.cn.data.RunRecord;
import com.example.cn.databinding.ActivityRunDetailBinding;
import com.example.cn.databinding.ItemTimingBinding;
import com.example.cn.ui.views.LogStreamView;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/** Full report for a single run: metrics, data preview grid, node timings, raw log. */
public class RunDetailActivity extends AppCompatActivity {

    private static final String EXTRA_ID = "run_id";

    private ActivityRunDetailBinding b;
    private RunRecord record;
    private GraphStore store;

    public static void open(Context ctx, String runId) {
        Intent i = new Intent(ctx, RunDetailActivity.class);
        i.putExtra(EXTRA_ID, runId);
        ctx.startActivity(i);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        b = ActivityRunDetailBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        store = App.store();
        String id = getIntent().getStringExtra(EXTRA_ID);
        record = store == null || id == null ? null : store.run(id);
        b.rdBack.setOnClickListener(v -> finish());
        if (record == null) {
            b.rdTitle.setText("run not found");
            RunLog.warn("report", "missing run " + id);
            return;
        }
        bindHeader();
        renderNote();
        bindSummary();
        bindTable();
        bindTimings();
        bindLog();
        b.rdCsv.setOnClickListener(v -> export(false));
        b.rdJson.setOnClickListener(v -> export(true));
        b.rdShare.setOnClickListener(v -> share());
    }

    private void bindHeader() {
        b.rdTitle.setText(record.graphName == null || record.graphName.isEmpty()
                ? record.id : record.graphName);
        b.rdSub.setText(record.id + " · " + Fmt.date(record.startedAt) + " · "
                + (record.backend == null ? "?" : record.backend) + " · " + record.status);
    }

    private void bindSummary() {
        b.rdSummary.removeAllViews();
        addMetric("ROWS", Integer.toString(record.rows), 0xFF2EE6A8);
        addMetric("PAGES", Integer.toString(record.pages), 0xFF22D3EE);
        addMetric("REQS", Integer.toString(record.requests), 0xFFFF2D95);
        addMetric("TIME", Fmt.ms(record.durationMs()), 0xFF8B5CF6);
    }

    private void addMetric(String label, String value, int color) {
        LinearLayout box = new LinearLayout(this);
        box.setOrientation(LinearLayout.VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        lp.rightMargin = dp(7);
        box.setLayoutParams(lp);
        box.setBackgroundResource(R.drawable.bg_panel);
        box.setPadding(dp(10), dp(9), dp(10), dp(9));

        TextView v = new TextView(this);
        v.setText(value);
        v.setTextColor(color);
        v.setTextSize(18f);
        v.setTypeface(Typeface.create(Typeface.MONOSPACE, Typeface.BOLD));
        TextView l = new TextView(this);
        l.setText(label);
        l.setTextSize(8f);
        l.setTextColor(0xFF6A8399);
        l.setTypeface(Typeface.MONOSPACE);
        l.setLetterSpacing(0.12f);
        box.addView(v);
        box.addView(l);
        b.rdSummary.addView(box);
    }

    private void bindTable() {
        List<String> cols = new ArrayList<>(record.preview.keySet());
        if (cols.isEmpty()) {
            TextView tv = new TextView(this);
            tv.setText("no tabular output captured");
            tv.setTextColor(0xFF44596B);
            tv.setTextSize(9.5f);
            b.rdTable.setVisibility(View.GONE);
            ((ViewGroup) b.rdTable.getParent()).addView(tv);
            return;
        }
        int rows = 0;
        for (List<String> v : record.preview.values()) {
            rows = Math.max(rows, v.size());
        }
        final int rowCount = Math.min(rows, 12);
        b.rdTable.setLayoutManager(new LinearLayoutManager(this));
        b.rdTable.setNestedScrollingEnabled(false);
        b.rdTable.setAdapter(new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            @NonNull
            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
                LinearLayout row = new LinearLayout(RunDetailActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setPadding(0, dp(3), 0, dp(3));
                RecyclerView.LayoutParams lp = new RecyclerView.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
                row.setLayoutParams(lp);
                for (int i = 0; i < cols.size(); i++) {
                    TextView cell = new TextView(RunDetailActivity.this);
                    cell.setTypeface(Typeface.MONOSPACE);
                    cell.setTextSize(8.5f);
                    cell.setPadding(dp(4), 0, dp(4), 0);
                    LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(0,
                            ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
                    cell.setLayoutParams(cp);
                    cell.setTag("c" + i);
                    row.addView(cell);
                }
                return new RecyclerView.ViewHolder(row) {
                };
            }

            @Override
            public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
                LinearLayout row = (LinearLayout) holder.itemView;
                boolean header = position == 0;
                for (int i = 0; i < cols.size(); i++) {
                    TextView cell = (TextView) row.findViewWithTag("c" + i);
                    String field = cols.get(i);
                    List<String> values = record.preview.get(field);
                    String text = header ? field
                            : (values != null && position - 1 < values.size()
                            ? values.get(position - 1) : "");
                    cell.setText(Fmt.clip(text, 44));
                    cell.setTextColor(header ? 0xFF22D3EE : 0xFFB9CEDF);
                    cell.setTypeface(Typeface.MONOSPACE, header ? Typeface.BOLD : Typeface.NORMAL);
                }
            }

            @Override
            public int getItemCount() {
                return rowCount + 1;
            }
        });
    }

    private void bindTimings() {
        b.rdTimings.removeAllViews();
        if (record.timings.isEmpty()) {
            TextView tv = new TextView(this);
            tv.setText("no node timings recorded");
            tv.setTextColor(0xFF44596B);
            tv.setTextSize(9f);
            b.rdTimings.addView(tv);
            return;
        }
        long max = 1;
        for (RunRecord.NodeTiming t : record.timings) {
            max = Math.max(max, t.elapsedMs);
        }
        for (RunRecord.NodeTiming t : record.timings) {
            ItemTimingBinding tb = ItemTimingBinding.inflate(LayoutInflater.from(this), b.rdTimings, false);
            tb.tName.setText(com.example.cn.crawler.GraphNode.meta(t.type).title
                    + (t.label.isEmpty() ? "" : " · " + Fmt.clip(t.label, 18)));
            tb.tMatches.setText(t.matches + "↔");
            tb.tMs.setText(Fmt.ms(t.elapsedMs));
            float ratio = (float) t.elapsedMs / max;
            tb.tRail.setBackgroundColor(ratio > 0.66f ? 0xFFFF4D6D
                    : ratio > 0.33f ? 0xFFFFB020 : 0xFF22D3EE);
            int w = (int) (dp(2) + dp(3) * ratio);
            tb.tRail.getLayoutParams().height = dp(16);
            tb.tRail.setMinimumWidth(w);
            b.rdTimings.addView(tb.getRoot());
        }
        TextView footer = new TextView(this);
        footer.setText(record.selectorMatches + " selector matches · "
                + record.scriptRuns + " script runs · "
                + Fmt.bytes(record.bytes) + " transferred");
        footer.setTextSize(8.5f);
        footer.setTextColor(0xFF6A8399);
        footer.setTypeface(Typeface.MONOSPACE);
        footer.setPadding(0, dp(8), 0, 0);
        b.rdTimings.addView(footer);
    }

    private void bindLog() {
        b.rdLog.removeAllViews();
        LogStreamView stream = new LogStreamView(this);
        stream.setShowClock(false);
        b.rdLog.addView(stream, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        for (String line : record.log) {
            RunLog.Level level = line.contains("ERR") ? RunLog.Level.ERROR
                    : line.contains("WRN") ? RunLog.Level.WARN
                    : line.contains("NET") ? RunLog.Level.NET : RunLog.Level.DEBUG;
            stream.append(new RunLog.Entry(0, record.startedAt, level, "", line));
        }
        if (record.log.isEmpty()) {
            stream.append(new RunLog.Entry(0, record.startedAt, RunLog.Level.WARN, "report",
                    "log was not captured for this run"));
        }
    }

    private void renderNote() {
        TextView note = b.rdNote;
        if (note == null) {
            return;
        }
        String text = record.note == null ? "" : record.note.trim();
        if (text.isEmpty()) {
            note.setVisibility(android.view.View.GONE);
            return;
        }
        note.setText("! " + text);
        note.setVisibility(android.view.View.VISIBLE);
    }

    private void export(boolean json) {
        File f = json ? store.writeJson(record) : store.writeCsv(record);
        if (f == null) {
            RunLog.error("report", "export failed");
            return;
        }
        RunLog.ok("report", "wrote " + f.getAbsolutePath());
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("EXPORT READY")
                .setMessage(f.getName() + "\n\n" + Fmt.bytes(f.length()) + " · "
                        + exportRows() + "\n\n"
                        + (record.exportSampled
                        ? "note: dataset exceeded the export budget, sampled "
                        + com.example.cn.data.RunRecord.PREVIEW_ROWS + " rows/column"
                        : "full dataset included")
                        + "\n" + f.getAbsolutePath())
                .setPositiveButton("SHARE", (d, w) -> shareFile(f))
                .setNegativeButton("CLOSE", null)
                .show();
    }

    private void share() {
        File f = store.writeCsv(record);
        if (f != null) {
            shareFile(f);
        }
    }

    private void shareFile(File f) {
        try {
            Uri uri = FileProvider.getUriForFile(this, getPackageName() + ".fileprovider", f);
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType(f.getName().endsWith(".json") ? "application/json" : "text/csv");
            i.putExtra(Intent.EXTRA_STREAM, uri);
            i.putExtra(Intent.EXTRA_SUBJECT, "crawl run " + record.id);
            i.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(Intent.createChooser(i, "share export"));
        } catch (Exception e) {
            RunLog.error("report", "share failed: " + e.getMessage());
        }
    }

    private String exportRows() {
        int cols = record.exportSource().size();
        int rows = 0;
        for (java.util.List<String> v : record.exportSource().values()) {
            rows = Math.max(rows, v.size());
        }
        return rows + " rows × " + cols + " columns";
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }
}
