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

import com.example.cn.R;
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
                .setTitle(R.string.d_import_json)
                .setView(wrap)
                .setPositiveButton(R.string.d_import_go, (d, w) -> {
                    String id = store.importJson(et.getText().toString());
                    if (id == null) {
                        RunLog.error("scripts", "import rejected · malformed json");
                        return;
                    }
                    RunLog.ok("scripts", "pipeline imported as " + id);
                    refresh();
                })
                .setNegativeButton(R.string.d_cancel, null)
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
        String tokens = "抓取时能用的写法（写在“抓什么”那一格里）：\n\n"
                + "{{text}}            元素里看到的文字\n"
                + "{{html}}            元素里面的 HTML\n"
                + "{{outer}}           元素自己的 HTML（连标签一起）\n"
                + "{{title}}           标题：优先 h1/h2/h3，其次链接文字\n"
                + "{{href}}            第一个链接（自动补全成完整网址）\n"
                + "{{src}}             第一张图片的地址\n"
                + "{{attr:data-id}}    这个元素的某个属性\n"
                + "{{.price}}          按 class / itemprop 找里面的价格\n"
                + "{{td[2]}}           表格里的第 2 个格子\n"
                + "{{el:h2 a}}         元素里面某个子元素的文字\n"
                + "{{el:h2 a|href}}    子元素的某个属性\n"
                + "{{var:name}}        流程里存过的变量\n"
                + "{{row:0}}           前面某一行已经抓到的内容\n\n"
                + "浏览器模式下还能用这几个现成的检查：\n"
                + "__meta   网页标题、地址、高度、链接数\n"
                + "__links  页面上所有链接\n"
                + "__jsonld 网页里的 JSON-LD 数据";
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
