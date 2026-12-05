package com.example.cn.ui.gallery;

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
import com.example.cn.core.Backend;
import com.example.cn.core.Fmt;
import com.example.cn.core.RunLog;
import com.example.cn.core.RunService;
import com.example.cn.crawler.Graph;
import com.example.cn.data.GraphStore;
import com.example.cn.databinding.FragmentGalleryBinding;
import com.example.cn.studio.EditorActivity;

import java.util.List;

/**
 * Pipeline library: a live mini-canvas preview of the selected graph plus the list of all
 * authored pipelines with run / edit actions.
 */
public class GalleryFragment extends Fragment {

    private FragmentGalleryBinding b;
    private GraphStore store;
    private Graph preview;
    private Adapter adapter;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        b = FragmentGalleryBinding.inflate(inflater, container, false);
        return b.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        store = App.store();
        b.gvPreview.setListener(new com.example.cn.ui.views.NodeGraphView.Listener() {
            @Override
            public void onSelect(com.example.cn.crawler.GraphNode node) {
            }

            @Override
            public void onMoved(com.example.cn.crawler.GraphNode node) {
            }

            @Override
            public void onRequestAdd() {
                newGraph();
            }

            @Override
            public void onDelete(com.example.cn.crawler.GraphNode node) {
            }
        });
        adapter = new Adapter();
        adapter.setHasStableIds(true);
        b.gvList.setLayoutManager(new LinearLayoutManager(getContext()));
        b.gvList.setAdapter(adapter);
        b.gvNew.setOnClickListener(v -> newGraph());
        b.gvPvEdit.setOnClickListener(v -> {
            if (preview != null) {
                EditorActivity.open(requireContext(), preview.id);
            }
        });
        b.gvPvRun.setOnClickListener(v -> {
            if (preview == null) {
                return;
            }
            if (Backend.webview()) {
                com.example.cn.ui.web.BrowserActivity.runPipeline(requireContext(), preview);
            } else {
                RunService.get().start(preview, null, false);
                goRuns();
            }
        });
        reload();
    }

    private void reload() {
        if (store == null) {
            return;
        }
        List<Graph> graphs = store.all();
        adapter.submit(graphs);
        b.gvSub.setText(graphs.size() + " graphs · " + Backend.mode().toUpperCase());
        if (graphs.isEmpty()) {
            preview = null;
            b.gvPreview.setGraph(null);
            b.gvPvName.setText(R.string.h_gallery_empty);
            b.gvPvFlow.setText(R.string.g_gallery_hint);
            return;
        }
        if (preview == null) {
            preview = graphs.get(0);
        } else {
            Graph refreshed = store.load(preview.id);
            preview = refreshed == null ? graphs.get(0) : refreshed;
        }
        showPreview(preview);
    }

    private void showPreview(Graph g) {
        preview = g;
        b.gvPreview.setGraph(g);
        b.gvPvName.setText(g.name);
        b.gvPvFlow.setText(g.summary());
    }

    private void newGraph() {
        Graph g = com.example.cn.crawler.SampleLibrary.blank();
        g.name = "pipeline " + (store.all().size() + 1);
        g.id = "g" + Long.toString(System.currentTimeMillis(), 36);
        store.save(g);
        RunLog.ok("library", "created \"" + g.name + "\"");
        reload();
        EditorActivity.open(requireContext(), g.id);
    }

    private void goRuns() {
        if (isAdded() && getActivity() instanceof MainActivity) {
            ((MainActivity) getActivity()).switchTo(R.id.nav_runs);
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        reload();
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        b = null;
    }

    private final class Adapter extends RecyclerView.Adapter<Adapter.VH> {

        private final java.util.List<Graph> data = new java.util.ArrayList<>();

        void submit(List<Graph> graphs) {
            data.clear();
            data.addAll(graphs);
            notifyDataSetChanged();
        }

        @Override
        public long getItemId(int position) {
            return data.get(position).id.hashCode();
        }

        @NonNull
        @Override
        public VH onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            return new VH(LayoutInflater.from(parent.getContext())
                    .inflate(R.layout.item_graph, parent, false));
        }

        @Override
        public void onBindViewHolder(@NonNull VH h, int position) {
            Graph g = data.get(position);
            h.name.setText(g.name);
            h.flow.setText(g.summary());
            h.meta.setText(g.nodes.size() + " nodes · updated " + Fmt.date(g.updatedAt));
            h.url.setText(g.startUrlResolved());
            boolean selected = preview != null && preview.id.equals(g.id);
            h.itemView.setBackgroundResource(selected ? R.drawable.bg_panel_hot : R.drawable.bg_input);
            h.itemView.setOnClickListener(v -> {
                int previous = h.getBindingAdapterPosition();
                showPreview(g);
                if (previous >= 0) {
                    notifyItemChanged(previous);
                }
            });
            h.edit.setOnClickListener(v -> EditorActivity.open(requireContext(), g.id));
            h.run.setOnClickListener(v -> {
                if (Backend.webview()) {
                    com.example.cn.ui.web.BrowserActivity.runPipeline(requireContext(), g);
                } else {
                    RunService.get().start(g, null, false);
                    goRuns();
                }
            });
            h.itemView.setOnLongClickListener(v -> {
                new com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
                        .setTitle(g.name)
                        .setItems(new String[]{"duplicate", "delete", "about this pipeline"},
                                (d, which) -> {
                                    if (which == 0) {
                                        Graph copy = store.duplicate(g);
                                        RunLog.ok("library", "duplicated as \"" + copy.name + "\"");
                                        reload();
                                    } else if (which == 1) {
                                        store.delete(g);
                                        preview = null;
                                        RunLog.warn("library", "deleted \"" + g.name + "\"");
                                        reload();
                                    } else {
                                        new com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
                                                .setTitle(g.name)
                                                .setMessage(g.summary() + "\n\nstart: "
                                                        + g.startUrlResolved()
                                                        + "\nid: " + g.id)
                                                .setPositiveButton(R.string.d_close, null)
                                                .show();
                                    }
                                })
                        .show();
                return true;
            });
        }

        @Override
        public int getItemCount() {
            return data.size();
        }

        final class VH extends RecyclerView.ViewHolder {
            final TextView name, flow, meta, url, edit, run;

            VH(View v) {
                super(v);
                name = v.findViewById(R.id.g_name);
                flow = v.findViewById(R.id.g_flow);
                meta = v.findViewById(R.id.g_meta);
                url = v.findViewById(R.id.g_url);
                edit = v.findViewById(R.id.g_edit);
                run = v.findViewById(R.id.g_run);
            }
        }
    }
}
