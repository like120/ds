package com.example.cn.ui.jobs;

import android.os.Bundle;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.example.cn.MainActivity;
import com.example.cn.R;
import com.example.cn.core.App;
import com.example.cn.core.Fmt;
import com.example.cn.core.RunLog;
import com.example.cn.core.RunService;
import com.example.cn.crawler.Graph;
import com.example.cn.data.GraphStore;
import com.example.cn.data.RunRecord;

import java.util.ArrayList;
import java.util.List;

/** Run archive: every execution with its counters, openable for the full report. */
public class RunsFragment extends Fragment {

    private RecyclerView rv;
    private TextView sub;
    private TextView empty;
    private RunAdapter adapter;
    private GraphStore store;

    private final RunService.Observer observer = new RunService.Observer() {
        @Override
        public void onFinished(RunRecord record) {
            reload();
        }
    };

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        return inflater.inflate(R.layout.fragment_runs, container, false);
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        store = App.store();
        rv = view.findViewById(R.id.rv_runs);
        sub = view.findViewById(R.id.tv_runs_sub);
        empty = view.findViewById(R.id.tv_empty);
        adapter = new RunAdapter(r -> RunDetailActivity.open(requireContext(), r.id));
        rv.setLayoutManager(new LinearLayoutManager(getContext()));
        rv.setAdapter(adapter);
        view.findViewById(R.id.btn_new_run).setOnClickListener(v -> {
            if (getActivity() instanceof MainActivity && isAdded()) {
                List<Graph> all = store == null ? new ArrayList<>() : store.all();
                ((MainActivity) getActivity()).launchSheet(all.isEmpty() ? null : all.get(0));
            }
        });
        view.findViewById(R.id.btn_clear_runs).setOnClickListener(v -> confirmClear());
        RunService.get().observe(observer);
        reload();
    }

    private void confirmClear() {
        if (store == null || !isAdded()) {
            return;
        }
        int n = store.runs().size();
        if (n == 0) {
            RunLog.info("runs", "archive already empty");
            return;
        }
        new androidx.appcompat.app.AlertDialog.Builder(requireContext())
                .setTitle("Clear run archive?")
                .setMessage(n + " run record(s) will be deleted. Pipelines and exports are kept.")
                .setNegativeButton("cancel", null)
                .setPositiveButton("clear", (d, w) -> {
                    store.clearRuns();
                    reload();
                    if (getActivity() instanceof MainActivity) {
                        ((MainActivity) getActivity()).refreshDrawerStats();
                    }
                })
                .show();
    }

    private void reload() {
        if (store == null || adapter == null) {
            return;
        }
        List<RunRecord> runs = store.runs();
        adapter.submit(runs);
        int rows = 0;
        for (RunRecord r : runs) {
            rows += r.rows;
        }
        sub.setText(runs.size() + " runs · " + Fmt.num(rows) + " rows");
        empty.setVisibility(runs.isEmpty() ? View.VISIBLE : View.GONE);
        rv.setVisibility(runs.isEmpty() ? View.GONE : View.VISIBLE);
        RunLog.debug("runs", "archive refreshed · " + runs.size());
    }

    @Override
    public void onResume() {
        super.onResume();
        reload();
    }

    @Override
    public void onDestroyView() {
        RunService.get().unobserve(observer);
        super.onDestroyView();
    }
}
