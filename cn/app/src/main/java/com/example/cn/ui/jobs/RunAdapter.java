package com.example.cn.ui.jobs;

import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import com.example.cn.R;
import com.example.cn.core.Fmt;
import com.example.cn.data.RunRecord;
import com.example.cn.ui.views.SparklineView;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/** Binds run records into the archive / deck lists. */
public class RunAdapter extends RecyclerView.Adapter<RunAdapter.VH> {

    public interface Callback {
        void onClick(RunRecord record);
    }

    private final List<RunRecord> data = new ArrayList<>();
    private final Callback cb;

    public RunAdapter(Callback cb) {
        this.cb = cb;
    }

    public void submit(List<RunRecord> runs) {
        data.clear();
        data.addAll(runs);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new VH(LayoutInflater.from(parent.getContext())
                .inflate(R.layout.item_run, parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull VH h, int position) {
        RunRecord r = data.get(position);
        h.name.setText(r.graphName == null || r.graphName.isEmpty() ? r.id : r.graphName);
        h.status.setText(r.status == null ? "?" : r.status.toUpperCase(Locale.US));
        int color = "ok".equals(r.status) ? 0xFF2EE6A8
                : "aborted".equals(r.status) ? 0xFFFFB020 : 0xFFFF4D6D;
        h.status.setTextColor(color);
        h.meta.setText(r.rows + " rows · " + r.pages + " pages · " + Fmt.ms(r.durationMs())
                + " · " + Fmt.date(r.startedAt) + " · " + (r.backend == null ? "?" : r.backend));
        float[] seed = new float[Math.max(3, Math.min(10, r.timings.size()))];
        for (int i = 0; i < seed.length; i++) {
            if (i < r.timings.size()) {
                long max = 1;
                for (RunRecord.NodeTiming t : r.timings) {
                    max = Math.max(max, t.elapsedMs);
                }
                seed[i] = Math.max(0.15f, (float) r.timings.get(i).elapsedMs / max);
            } else {
                seed[i] = 0.35f;
            }
        }
        h.spark.setColor(color);
        h.spark.install(seed);
        h.itemView.setOnClickListener(v -> cb.onClick(r));
    }

    @Override
    public int getItemCount() {
        return data.size();
    }

    static final class VH extends RecyclerView.ViewHolder {
        final TextView name, status, meta;
        final SparklineView spark;

        VH(View v) {
            super(v);
            name = v.findViewById(R.id.run_name);
            status = v.findViewById(R.id.run_status);
            meta = v.findViewById(R.id.run_meta);
            spark = v.findViewById(R.id.run_spark);
        }
    }
}
