package com.example.cn.studio;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.example.cn.R;
import androidx.appcompat.widget.SwitchCompat;
import com.example.cn.core.App;
import com.example.cn.core.Backend;
import com.example.cn.core.Fmt;
import com.example.cn.core.RunLog;
import com.example.cn.core.RunService;
import com.example.cn.crawler.Graph;
import com.example.cn.crawler.GraphNode;
import com.example.cn.data.GraphStore;
import com.example.cn.databinding.ActivityEditorBinding;
import com.example.cn.databinding.ItemInspectFieldBinding;
import com.example.cn.databinding.ItemPaletteBinding;
import com.example.cn.ui.views.LogStreamView;
import com.example.cn.ui.views.NodeGraphView;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * GRAPH STUDIO — the visual pipeline editor.
 *
 * <p>Palette chips append nodes, the canvas supports tap-to-select / long-press-to-drag /
 * pinch zoom, and the inspector builds typed fields from each node type's declared schema.
 * Everything is written back into the model on edit, so SAVE and EXECUTE always reflect
 * exactly what is on screen.</p>
 */
public class EditorActivity extends AppCompatActivity implements NodeGraphView.Listener {

    public static final String EXTRA_GRAPH_ID = "graph_id";
    public static final String EXTRA_FOCUS_LAST = "focus_last";

    private ActivityEditorBinding b;
    private Graph graph;
    private GraphStore store;
    private GraphNode selected;
    private LogStreamView console;
    private boolean dirty;
    private boolean focusLast;

    public static void open(Context ctx, String graphId) {
        Intent i = new Intent(ctx, EditorActivity.class);
        i.putExtra(EXTRA_GRAPH_ID, graphId);
        ctx.startActivity(i);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        b = ActivityEditorBinding.inflate(getLayoutInflater());
        setContentView(b.getRoot());
        store = App.store();
        String id = getIntent().getStringExtra(EXTRA_GRAPH_ID);
        focusLast = getIntent().getBooleanExtra(EXTRA_FOCUS_LAST, false);
        graph = id == null || store == null ? null : store.load(id);
        if (graph == null) {
            graph = com.example.cn.crawler.SampleLibrary.blank();
            RunLog.warn("studio", "graph not found, starting from template");
        }
        b.edCanvas.setListener(this);
        b.edCanvas.setGraph(graph);
        RunService.get().observe(observer);
        buildPalette();
        mountConsole();
        wireChrome();
        if (focusLast && !graph.nodes.isEmpty()) {
            selectNode(graph.nodes.get(graph.nodes.size() - 1));
            b.edCanvas.focusSelected();
            RunLog.info("studio", "focusing the node pushed from the live scope");
        } else {
            selectNode(graph.nodes.isEmpty() ? null : graph.nodes.get(0));
        }
        refreshHeader();
        RunLog.sys("studio", "editing \"" + graph.name + "\" · " + graph.nodes.size() + " nodes");
    }

    private void wireChrome() {
        b.edBack.setOnClickListener(v -> finish());
        b.edSave.setOnClickListener(v -> save());
        b.edRun.setOnClickListener(v -> execute());
        b.edFit.setOnClickListener(v -> {
            b.edCanvas.resetView();
            RunLog.info("studio", "nodes re-flowed to grid");
        });
        b.edZoom.setOnClickListener(v -> b.edCanvas.zoomBy(1.25f));
        b.edAdd.setOnClickListener(v -> addNodePicker());
        b.edDelete.setOnClickListener(v -> {
            if (selected != null) {
                deleteSelected();
            }
        });
        b.edInspectorScroll.setOnTouchListener(new View.OnTouchListener() {
            private float downY;

            @Override
            public boolean onTouch(View v, android.view.MotionEvent e) {
                if (e.getActionMasked() == android.view.MotionEvent.ACTION_DOWN) {
                    downY = e.getY();
                }
                // let the canvas own the gesture when it starts outside a text field
                return false;
            }
        });
        b.edConsoleToggle.setOnClickListener(v -> {
            boolean hiding = b.edConsole.getVisibility() == View.VISIBLE;
            b.edConsole.setVisibility(hiding ? View.GONE : View.VISIBLE);
            b.edConsoleToggle.setText(hiding ? "SHOW" : "HIDE");
        });
        b.edTitle.setOnClickListener(v -> renameGraph());
    }

    private void refreshHeader() {
        b.edTitle.setText(graph.name);
        b.edSub.setText(graph.nodes.size() + " nodes · " + (dirty ? "unsaved" : "saved")
                + " · " + Fmt.clip(graph.startUrlResolved(), 34));
    }

    // ------------------------------------------------------------------ palette

    private void buildPalette() {
        b.edPalette.removeAllViews();
        for (GraphNode.Type t : GraphNode.catalog()) {
            ItemPaletteBinding pb = ItemPaletteBinding.inflate(getLayoutInflater(), b.edPalette, false);
            pb.palTitle.setText(t.title);
            pb.palGlyph.setText(glyphFor(t.key));
            pb.palRail.setBackgroundColor(0xFF000000 | t.color);
            pb.getRoot().setOnClickListener(v -> {
                GraphNode n = graph.add(t.key);
                n.x = 24 + (graph.nodes.size() % 2) * 170;
                n.y = 26 + (graph.nodes.size() / 2) * 96;
                if (GraphNode.T_NAVIGATE.equals(t.key)) {
                    n.url = graph.startUrlResolved();
                }
                b.edCanvas.setGraph(graph);
                b.edCanvas.setSelected(n.id);
                selectNode(n);
                dirty = true;
                refreshHeader();
                RunLog.info("studio", "appended " + t.title + " · " + graph.nodes.size() + " nodes");
            });
            b.edPalette.addView(pb.getRoot());
        }
    }

    private String glyphFor(String type) {
        switch (type) {
            case GraphNode.T_NAVIGATE:
                return "↗";
            case GraphNode.T_WAIT:
                return "◷";
            case GraphNode.T_SELECT:
                return "◎";
            case GraphNode.T_EXTRACT:
                return "⇤";
            case GraphNode.T_ATTR:
                return "@";
            case GraphNode.T_PAGINATE:
                return "↻";
            case GraphNode.T_DETAIL:
                return "⤵";
            case GraphNode.T_SCROLL:
                return "⇣";
            case GraphNode.T_CLICK:
                return "⌖";
            case GraphNode.T_INPUT:
                return "⌨";
            case GraphNode.T_SCRIPT:
                return "{ }";
            case GraphNode.T_COND:
                return "⋔";
            default:
                return "+";
        }
    }

    private void addNodePicker() {
        String[] titles = new String[GraphNode.catalog().size()];
        List<GraphNode.Type> cat = GraphNode.catalog();
        for (int i = 0; i < cat.size(); i++) {
            titles[i] = cat.get(i).title + "  ·  " + cat.get(i).blurb;
        }
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("APPEND NODE")
                .setItems(titles, (d, which) -> {
                    GraphNode n = graph.add(cat.get(which).key);
                    b.edCanvas.setGraph(graph);
                    b.edCanvas.setSelected(n.id);
                    selectNode(n);
                    dirty = true;
                    refreshHeader();
                })
                .show();
    }

    // ------------------------------------------------------------------ inspector

    private void selectNode(GraphNode n) {
        selected = n;
        b.edInspector.removeAllViews();
        if (n == null) {
            b.edInspectTitle.setText("INSPECTOR");
            b.edNodeType.setText("—");
            addInfoRow("Select a node on the canvas to configure it.");
            return;
        }
        GraphNode.Type meta = GraphNode.meta(n.type);
        b.edInspectTitle.setText(meta.title + " NODE");
        b.edNodeType.setText(n.id);
        addInfoRow(meta.blurb);

        addField("LABEL", n.label, value -> {
            n.label = value;
            touched();
        }, null);

        switch (n.type) {
            case GraphNode.T_NAVIGATE:
                addField("START URL", n.url, value -> {
                    n.url = value;
                    graph.startUrl = value;
                    touched();
                }, null);
                addField("WAIT (MS)", Integer.toString(n.waitMs), value -> {
                    n.waitMs = parseInt(value, n.waitMs);
                    touched();
                }, null);
                break;
            case GraphNode.T_WAIT:
                addField("WAIT (MS)", Integer.toString(n.waitMs), value -> {
                    n.waitMs = parseInt(value, n.waitMs);
                    touched();
                }, null);
                addField("READY SELECTOR (optional)", n.get("ready", ""), value -> {
                    n.extra.put("ready", value);
                    touched();
                }, null);
                break;
            case GraphNode.T_SELECT:
                addField("CSS SELECTOR", n.selector, value -> {
                    n.selector = value;
                    touched();
                }, null);
                addChips(new String[]{"div.quote", "article.product_pod", "tr.athing", "li.next a", "table.wikitable tbody tr"},
                        v -> {
                            n.selector = v;
                            touched();
                            rebuild();
                        });
                addField("MAX ITEMS", Integer.toString(n.maxItems), value -> {
                    n.maxItems = parseInt(value, n.maxItems);
                    touched();
                }, null);
                addField("STORE AS FIELD", n.get("field", "selection"), value -> {
                    n.extra.put("field", value);
                    touched();
                }, null);
                break;
            case GraphNode.T_EXTRACT:
                addField("CSS SELECTOR", n.selector, value -> {
                    n.selector = value;
                    touched();
                }, null);
                addField("TEMPLATE", n.template, value -> {
                    n.template = value;
                    touched();
                }, null);
                addChips(new String[]{"{{text}}", "{{.price}}", "{{href}}", "{{title}}", "{{td[0]}}", "{{el:h2 a}}"},
                        v -> {
                            n.template = n.template == null || n.template.isEmpty() ? v : n.template + " " + v;
                            touched();
                            rebuild();
                        });
                addField("COLUMN NAME", n.get("field", "field"), value -> {
                    n.extra.put("field", value);
                    touched();
                }, null);
                break;
            case GraphNode.T_ATTR:
                addField("CSS SELECTOR", n.selector, value -> {
                    n.selector = value;
                    touched();
                }, null);
                addField("ATTRIBUTE", n.get("attr", "href"), value -> {
                    n.extra.put("attr", value);
                    touched();
                }, null);
                addChips(new String[]{"href", "src", "data-id", "title", "content"},
                        v -> {
                            n.extra.put("attr", v);
                            touched();
                            rebuild();
                        });
                addField("COLUMN NAME", n.get("field", "link"), value -> {
                    n.extra.put("field", value);
                    touched();
                }, null);
                break;
            case GraphNode.T_PAGINATE:
                addField("NEXT SELECTOR", n.get("next", n.selector), value -> {
                    n.extra.put("next", value);
                    n.selector = value;
                    touched();
                }, null);
                addChips(new String[]{"a.morelink", "li.next a", "a[rel=next]", ".pagination .next"},
                        v -> {
                            n.extra.put("next", v);
                            n.selector = v;
                            touched();
                            rebuild();
                        });
                addField("MAX PAGES", n.get("maxPages", "3"), value -> {
                    n.extra.put("maxPages", value);
                    touched();
                }, null);
                break;
            case GraphNode.T_DETAIL:
                addField("URL COLUMN", n.get("column", ""), value -> {
                    n.extra.put("column", value);
                    touched();
                }, null);
                addField("DETAIL SELECTOR", n.get("selector", ""), value -> {
                    n.selector = value;
                    n.extra.put("selector", value);
                    touched();
                }, null);
                addField("DETAIL TEMPLATE", n.template, value -> {
                    n.template = value;
                    touched();
                }, null);
                addField("OUTPUT COLUMN", n.get("field", "detail"), value -> {
                    n.extra.put("field", value);
                    touched();
                }, null);
                addField("MAX ROWS", Integer.toString(n.maxItems), value -> {
                    n.maxItems = parseInt(value, n.maxItems);
                    touched();
                }, null);
                break;
            case GraphNode.T_SCROLL:
                addField("PASSES", n.get("passes", "2"), value -> {
                    n.extra.put("passes", value);
                    touched();
                }, null);
                addField("PAUSE (MS)", Integer.toString(n.waitMs), value -> {
                    n.waitMs = parseInt(value, n.waitMs);
                    touched();
                }, null);
                break;
            case GraphNode.T_CLICK:
                addField("CSS SELECTOR", n.selector, value -> {
                    n.selector = value;
                    touched();
                }, null);
                addField("INDEX", n.get("index", "0"), value -> {
                    n.extra.put("index", value);
                    touched();
                }, null);
                break;
            case GraphNode.T_INPUT:
                addField("CSS SELECTOR", n.selector, value -> {
                    n.selector = value;
                    touched();
                }, null);
                addField("TEXT TO TYPE", n.get("text", ""), value -> {
                    n.extra.put("text", value);
                    touched();
                }, null);
                addToggle("SUBMIT FORM", n.flag("submit"), value -> {
                    n.extra.put("submit", value ? "1" : "0");
                    touched();
                });
                break;
            case GraphNode.T_SCRIPT:
                addField("JAVASCRIPT (page scope)", n.get("script", ""), value -> {
                    n.extra.put("script", value);
                    touched();
                }, null);
                addChips(new String[]{"__meta", "__links", "__jsonld"},
                        v -> {
                            n.extra.put("script", v);
                            touched();
                            rebuild();
                        });
                addField("OUTPUT COLUMN", n.get("field", "script"), value -> {
                    n.extra.put("field", value);
                    touched();
                }, null);
                break;
            case GraphNode.T_COND:
                addField("EXPRESSION", n.get("expr", "rows > 0"), value -> {
                    n.extra.put("expr", value);
                    touched();
                }, null);
                addChips(new String[]{"rows > 0", "pages > 1", "matches > 10", "field:title > 0", "var:flag"},
                        v -> {
                            n.extra.put("expr", v);
                            touched();
                            rebuild();
                        });
                addToggle("STOP WHEN FALSE", "stop".equals(n.get("onFalse", "skip")), value -> {
                    n.extra.put("onFalse", value ? "stop" : "skip");
                    touched();
                });
                break;
            default:
                break;
        }

        addToggle("OPTIONAL (continue on failure)", n.optional, value -> {
            n.optional = value;
            touched();
        });

        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.topMargin = dp(10);
        actions.setLayoutParams(lp);

        TextView dup = pill("DUPLICATE", 0xFF22D3EE);
        dup.setOnClickListener(v -> {
            GraphNode copy = n.copy();
            copy.x += 30;
            copy.y += 30;
            graph.nodes.add(graph.indexOf(n.id) + 1, copy);
            graph.relink();
            b.edCanvas.setGraph(graph);
            selectNode(copy);
            touched();
        });
        TextView del = pill("DELETE", 0xFFFF4D6D);
        del.setOnClickListener(v -> deleteSelected());
        actions.addView(dup);
        actions.addView(del);
        b.edInspector.addView(actions);
    }

    private void deleteSelected() {
        if (selected == null) {
            return;
        }
        String id = selected.id;
        graph.remove(id);
        b.edCanvas.setGraph(graph);
        selectNode(graph.nodes.isEmpty() ? null : graph.nodes.get(0));
        dirty = true;
        refreshHeader();
        RunLog.warn("studio", "node removed · " + graph.nodes.size() + " left");
    }

    private void rebuild() {
        if (selected != null) {
            selectNode(selected);
        }
    }

    private void touched() {
        dirty = true;
        b.edCanvas.invalidate();
        refreshHeader();
    }

    // ------------------------------------------------------------------ field builders

    private interface FieldSink {
        void accept(String value);
    }

    private interface ToggleSink {
        void accept(boolean value);
    }

    private void addInfoRow(String text) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(9.5f);
        tv.setTextColor(0xFF6A8399);
        tv.setTypeface(android.graphics.Typeface.MONOSPACE);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(9);
        tv.setLayoutParams(lp);
        b.edInspector.addView(tv);
    }

    private void addField(String label, String value, FieldSink sink, String hint) {
        ItemInspectFieldBinding fb = ItemInspectFieldBinding.inflate(getLayoutInflater(),
                b.edInspector, false);
        fb.fLabel.setText(label);
        fb.fInput.setText(value == null ? "" : value);
        if (hint != null) {
            fb.fInput.setHint(hint);
        }
        fb.fInput.setTag(label);
        fb.fInput.setOnFocusChangeListener((v, hasFocus) -> {
            if (!hasFocus) {
                sink.accept(fb.fInput.getText().toString());
            }
        });
        fb.fInput.setOnEditorActionListener((v, actionId, event) -> {
            sink.accept(fb.fInput.getText().toString());
            return false;
        });
        b.edInspector.addView(fb.getRoot());
    }

    private void addChips(String[] values, FieldSink sink) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.bottomMargin = dp(9);
        row.setLayoutParams(lp);
        android.widget.HorizontalScrollView hs = new android.widget.HorizontalScrollView(this);
        hs.setHorizontalScrollBarEnabled(false);
        LinearLayout inner = new LinearLayout(this);
        inner.setOrientation(LinearLayout.HORIZONTAL);
        for (String v : values) {
            TextView chip = pill(v, 0xFF7FE8F8);
            chip.setTextSize(8.5f);
            chip.setOnClickListener(view -> sink.accept(v));
            LinearLayout.LayoutParams cp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.WRAP_CONTENT, dp(26));
            cp.rightMargin = dp(6);
            chip.setLayoutParams(cp);
            inner.addView(chip);
        }
        hs.addView(inner);
        row.addView(hs);
        b.edInspector.addView(row);
    }

    private void addToggle(String label, boolean value, ToggleSink sink) {
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(42));
        lp.bottomMargin = dp(6);
        row.setLayoutParams(lp);

        TextView tv = new TextView(this);
        tv.setText(label);
        tv.setTextSize(9.5f);
        tv.setTextColor(0xFF9CB6CB);
        tv.setTypeface(android.graphics.Typeface.MONOSPACE);
        tv.setLayoutParams(new LinearLayout.LayoutParams(0,
                ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        androidx.appcompat.widget.SwitchCompat sw =
                new androidx.appcompat.widget.SwitchCompat(this);
        sw.setChecked(value);
        sw.setOnCheckedChangeListener((buttonView, isChecked) -> sink.accept(isChecked));
        row.addView(tv);
        row.addView(sw);
        b.edInspector.addView(row);
    }

    private TextView pill(String text, int color) {
        TextView tv = new TextView(this);
        tv.setText(text);
        tv.setTextSize(9f);
        tv.setTypeface(android.graphics.Typeface.MONOSPACE);
        tv.setTextColor(color);
        tv.setGravity(Gravity.CENTER);
        tv.setBackgroundResource(R.drawable.bg_button_ghost);
        tv.setPadding(dp(11), 0, dp(11), 0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT);
        lp.rightMargin = dp(7);
        tv.setLayoutParams(lp);
        tv.setMinHeight(dp(34));
        return tv;
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    private static int parseInt(String v, int fallback) {
        try {
            return Integer.parseInt(v.trim());
        } catch (Exception e) {
            return fallback;
        }
    }

    // ------------------------------------------------------------------ console

    private void mountConsole() {
        b.edConsole.removeAllViews();
        console = new LogStreamView(this);
        console.setShowClock(false);
        b.edConsole.addView(console, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    // ------------------------------------------------------------------ actions

    private void save() {
        if (store == null) {
            return;
        }
        if (graph.nodes.isEmpty()) {
            RunLog.warn("studio", "cannot save an empty pipeline");
            return;
        }
        store.save(graph);
        dirty = false;
        refreshHeader();
        RunLog.ok("studio", "saved \"" + graph.name + "\" · " + graph.nodes.size() + " nodes");
    }

    private void renameGraph() {
        EditText et = new EditText(this);
        et.setText(graph.name);
        et.setTypeface(android.graphics.Typeface.MONOSPACE);
        et.setInputType(InputType.TYPE_CLASS_TEXT);
        et.setTextColor(0xFFDCEBF8);
        FrameLayout wrap = new FrameLayout(this);
        wrap.setPadding(dp(18), dp(6), dp(18), 0);
        wrap.addView(et);
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(this)
                .setTitle("PIPELINE NAME")
                .setView(wrap)
                .setPositiveButton("RENAME", (d, w) -> {
                    graph.name = et.getText().toString().trim();
                    dirty = true;
                    refreshHeader();
                })
                .show();
    }

    private void execute() {
        if (RunService.get().isRunning()) {
            RunLog.warn("studio", "a crawl is already in flight");
            return;
        }
        if (graph.nodes.isEmpty()) {
            RunLog.warn("studio", "nothing to execute");
            return;
        }
        save();
        b.edCanvas.clearStatus();
        if (Backend.webview()) {
            com.example.cn.ui.web.BrowserActivity.runPipeline(this, graph);
            RunLog.sys("studio", "handed off to rendered webview runner");
        } else {
            RunService.get().start(graph.copy(), null, false);
        }
        RunLog.ok("studio", "executing on " + Backend.mode().toUpperCase(Locale.US) + " backend");
    }

    private final RunService.Observer observer = new RunService.Observer() {
        @Override
        public void onNode(com.example.cn.crawler.GraphRunner runner, int index, int total) {
            if (graph.nodes.isEmpty() || index >= graph.nodes.size()) {
                return;
            }
            GraphNode n = graph.nodes.get(index);
            b.edCanvas.setNodeStatus(n.id, NodeGraphView.ST_RUNNING);
            b.edCanvas.setRunning(n.id);
            b.edCanvas.setSelected(n.id);
        }

        @Override
        public void onNodeDone(int index, int total, int status) {
            if (graph.nodes.isEmpty() || index < 0 || index >= graph.nodes.size()) {
                return;
            }
            b.edCanvas.setNodeStatus(graph.nodes.get(index).id, status);
        }

        @Override
        public void onFinished(com.example.cn.data.RunRecord record) {
            b.edCanvas.setRunning(null);
            b.edCanvas.clearStatus();
            RunLog.sys("studio", "run " + record.id + " " + record.status + " in "
                    + Fmt.ms(record.durationMs()));
        }
    };

    @Override
    protected void onDestroy() {
        RunService.get().unobserve(observer);
        if (dirty && store != null && !graph.nodes.isEmpty()) {
            store.save(graph);
            RunLog.debug("studio", "auto-saved on exit");
        }
        super.onDestroy();
    }

    // ------------------------------------------------------------------ NodeGraphView.Listener

    @Override
    public void onSelect(GraphNode node) {
        selectNode(node);
        if (node != null) {
            RunLog.debug("studio", "selected " + node.type + " (" + node.id + ")");
        }
    }

    @Override
    public void onMoved(GraphNode node) {
        dirty = true;
        RunLog.debug("studio", "moved " + node.id
                + String.format(Locale.US, " → (%.0f, %.0f)", node.x, node.y));
    }

    @Override
    public void onRequestAdd() {
        addNodePicker();
    }

    @Override
    public void onDelete(GraphNode node) {
        selectNode(node);
        deleteSelected();
    }

    /** Per-node type field schema, exposed for documentation and future codegen. */
    public static Map<String, String[]> schema() {
        Map<String, String[]> m = new LinkedHashMap<>();
        for (GraphNode.Type t : GraphNode.catalog()) {
            m.put(t.key, t.fields);
        }
        return m;
    }
}
