package com.example.cn.ui.scripts;

import android.graphics.Typeface;
import android.os.Bundle;
import android.view.Gravity;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.example.cn.core.App;
import com.example.cn.core.RunLog;
import com.example.cn.crawler.Graph;
import com.example.cn.crawler.GraphNode;
import com.example.cn.crawler.SampleLibrary;
import com.example.cn.data.GraphStore;
import com.example.cn.databinding.FragmentScriptsBinding;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.List;

/** Pipeline source inspector, importer and node/template reference. */
public class ScriptsFragment extends Fragment {

    private FragmentScriptsBinding b;
    private GraphStore store;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        b = FragmentScriptsBinding.inflate(inflater, container, false);
        return b.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        store = App.store();
        b.scExport.setOnClickListener(v -> {
            if (store == null) {
                return;
            }
            JSONArray arr = new JSONArray();
            for (Graph g : store.all()) {
                arr.put(g.toJson());
            }
            String json = arr.toString();
            b.scJson.setText(pretty(json));
            RunLog.ok("scripts", "exported " + arr.length() + " pipelines · " + json.length() + " bytes");
            share(json);
        });
        b.scImport.setOnClickListener(v -> importDialog());
        b.scSamples.setOnClickListener(v -> {
            if (store == null) {
                return;
            }
            int before = store.all().size();
            Graph g = SampleLibrary.hackerNews();
            g.id = "g" + Long.toString(System.currentTimeMillis(), 36);
            store.save(g);
            RunLog.ok("scripts", "sample installed · " + (store.all().size() - before) + " new");
            refresh();
        });
        buildReference();
        buildTokens();
        refresh();
    }

    private void refresh() {
        if (store == null) {
            return;
        }
        List<Graph> all = store.all();
        JSONArray arr = new JSONArray();
        for (Graph g : all) {
            arr.put(g.toJson());
        }
        b.scJson.setText(pretty(arr.toString()));
    }

    private void importDialog() {
        EditText et = new EditText(requireContext());
        et.setHint("{\"name\":\"...\",\"nodes\":[...]}");
        et.setTextColor(0xFFDCEBF8);
        et.setTextSize(9f);
        et.setTypeface(Typeface.MONOSPACE);
        et.setMinLines(8);
        et.setGravity(Gravity.TOP | Gravity.START);
        et.setInputType(android.text.InputType.TYPE_CLASS_TEXT
                | android.text.InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        FrameLayout wrap = new FrameLayout(requireContext());
        wrap.setPadding(dp(16), dp(8), dp(16), 0);
        wrap.addView(et);
        new com.google.android.material.dialog.MaterialAlertDialogBuilder(requireContext())
                .setTitle("IMPORT PIPELINE JSON")
                .setView(wrap)
                .setPositiveButton("IMPORT", (d, w) -> {
                    String id = store.importJson(et.getText().toString());
                    if (id == null) {
                        RunLog.error("scripts", "import rejected · malformed json");
                        return;
                    }
                    RunLog.ok("scripts", "pipeline imported as " + id);
                    refresh();
                })
                .setNegativeButton("CANCEL", null)
                .show();
    }

    private void share(String json) {
        try {
            java.io.File f = new java.io.File(store.exportDir(), "pipelines.json");
            java.io.FileOutputStream fos = new java.io.FileOutputStream(f);
            fos.write(json.getBytes("UTF-8"));
            fos.close();
            android.net.Uri uri = androidx.core.content.FileProvider.getUriForFile(
                    requireContext(), requireContext().getPackageName() + ".fileprovider", f);
            android.content.Intent i = new android.content.Intent(android.content.Intent.ACTION_SEND);
            i.setType("application/json");
            i.putExtra(android.content.Intent.EXTRA_STREAM, uri);
            i.addFlags(android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(android.content.Intent.createChooser(i, "share pipelines"));
        } catch (Exception e) {
            RunLog.error("scripts", "share failed: " + e.getMessage());
        }
    }

    private void buildReference() {
        b.scReference.removeAllViews();
        for (GraphNode.Type t : GraphNode.catalog()) {
            LinearLayout row = new LinearLayout(requireContext());
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(0, dp(4), 0, dp(6));

            TextView title = new TextView(requireContext());
            title.setText(t.title + "  ·  " + t.key);
            title.setTextSize(9.5f);
            title.setTextColor(0xFF000000 | t.color);
            title.setTypeface(Typeface.MONOSPACE, Typeface.BOLD);

            TextView blurb = new TextView(requireContext());
            blurb.setText(t.blurb + "\nfields: " + android.text.TextUtils.join(", ", t.fields));
            blurb.setTextSize(8.5f);
            blurb.setTextColor(0xFF6A8399);
            blurb.setTypeface(Typeface.MONOSPACE);

            row.addView(title);
            row.addView(blurb);
            b.scReference.addView(row);
        }
    }

    private void buildTokens() {
        String tokens = "{{text}}            visible text of the match\n"
                + "{{html}}            inner html\n"
                + "{{outer}}           outer html\n"
                + "{{title}}           h1/h2/h3/a fallback\n"
                + "{{href}}            first link (absolute)\n"
                + "{{src}}             first image source\n"
                + "{{attr:data-id}}    attribute of the match\n"
                + "{{.price}}          itemprop/class lookup\n"
                + "{{td[2]}}           nth table cell\n"
                + "{{el:h2 a}}         text of a descendant\n"
                + "{{el:h2 a|href}}    attribute of a descendant\n"
                + "{{var:name}}        run variable\n"
                + "{{row:0}}           earlier row summary\n"
                + "\nJS probes (webview backend)\n"
                + "__meta   page title/url/height/link counts\n"
                + "__links  harvested anchors\n"
                + "__jsonld JSON-LD payloads";
        b.scTokens.setText(tokens);
    }

    private static String pretty(String json) {
        try {
            return new JSONArray(json).toString(2);
        } catch (Exception e) {
            try {
                return new JSONObject(json).toString(2);
            } catch (Exception e2) {
                return json;
            }
        }
    }

    private int dp(int v) {
        return Math.round(v * getResources().getDisplayMetrics().density);
    }

    @Override
    public void onResume() {
        super.onResume();
        refresh();
    }
}
