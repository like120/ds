package com.example.cn.ui.live;

import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.KeyEvent;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.view.inputmethod.EditorInfo;
import android.widget.FrameLayout;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.fragment.app.Fragment;

import com.example.cn.R;
import com.example.cn.core.App;
import com.example.cn.core.Fmt;
import com.example.cn.core.RunLog;
import com.example.cn.crawler.Graph;
import com.example.cn.crawler.GraphNode;
import com.example.cn.data.GraphStore;
import com.example.cn.databinding.FragmentLiveScopeBinding;
import com.example.cn.ui.views.LogStreamView;
import com.example.cn.webview.CrawlWebView;

import org.json.JSONObject;

import java.util.Locale;

/**
 * LIVE SCOPE — the real browser with the visual sampler.
 *
 * <p>Flow: type a url → the instrumented webview renders it → tap PICK → tap any element →
 * the page agent derives a stable CSS selector, counts sibling matches and shows the
 * bounding boxes → the sample can be previewed, extracted immediately or pushed into the
 * graph studio as a node.</p>
 */
public class LiveScopeFragment extends Fragment implements CrawlWebView.PickerHost {

    public static final String ARG_URL = "url";

    private FragmentLiveScopeBinding b;
    private LogStreamView stream;
    private final Handler main = new Handler(Looper.getMainLooper());
    private String pendingSelector = "";
    private String pendingText = "";
    private int pixelWidth = 0;

    @Nullable
    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
                             @Nullable Bundle savedInstanceState) {
        b = FragmentLiveScopeBinding.inflate(inflater, container, false);
        return b.getRoot();
    }

    @Override
    public void onViewCreated(@NonNull View view, @Nullable Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        b.web.setPickerHost(this);
        b.web.setNavObserver(new CrawlWebView.NavObserver() {
            @Override
            public void onProgress(int percent) {
                b.progressPage.setProgress(percent);
                b.progressPage.setVisibility(percent >= 100 ? View.INVISIBLE : View.VISIBLE);
            }

            @Override
            public void onLoaded(String url, String title) {
                b.etUrl.setText(url);
                b.progressPage.setVisibility(View.INVISIBLE);
                b.tvMatches.setText(R.string.live_ready);
                main.post(LiveScopeFragment.this::measurePage);
            }

            @Override
            public void onFailed(String url, String reason) {
                b.progressPage.setVisibility(View.INVISIBLE);
                setBanner(getString(R.string.t_load_failed) + reason, 0xFFFF4D6D);
            }
        });

        mountStream();
        wireActions();

        String start = getArguments() == null ? null : getArguments().getString(ARG_URL);
        if (start == null || start.isEmpty()) {
            start = com.example.cn.core.Settings.str(com.example.cn.core.Settings.K_LAST_SCOPE_URL,
                    "https://quotes.toscrape.com/");
        }
        b.etUrl.setText(start);
        applyUrlLock();
        b.web.load(start);
        banner(false);
    }

    private void mountStream() {
        b.liveStream.removeAllViews();
        stream = new LogStreamView(requireContext());
        stream.setShowTag(false);
        b.liveStream.addView(stream, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    /**
     * 地址栏默认锁死：只显示当前网页地址，不能自己输入任意站点。
     * 要自己输网址，得去“设置 → 允许自己输入网址”打开（默认关闭）。
     */
    private void applyUrlLock() {
        boolean free = com.example.cn.core.Settings.flag(
                com.example.cn.core.Settings.K_ALLOW_FREE_URL, false);
        b.etUrl.setFocusable(free);
        b.etUrl.setFocusableInTouchMode(free);
        b.etUrl.setCursorVisible(free);
        b.etUrl.setLongClickable(free);
        b.btnGo.setEnabled(free);
        b.btnGo.setAlpha(free ? 1f : 0.35f);
        if (!free) {
            b.etUrl.clearFocus();
            setBanner(getString(R.string.live_url_locked), 0xFF6A8399);
        }
    }

    private void wireActions() {
        b.btnGo.setOnClickListener(v -> navigate());
        b.etUrl.setOnEditorActionListener((tv, actionId, event) -> {
            if (actionId == EditorInfo.IME_ACTION_GO
                    || (event != null && event.getKeyCode() == KeyEvent.KEYCODE_ENTER)) {
                navigate();
                return true;
            }
            return false;
        });
        b.btnPick.setOnClickListener(v -> startPick());
        b.bannerCancel.setOnClickListener(v -> {
            b.web.stopPick();
            banner(false);
            RunLog.warn("picker", "sampling cancelled");
        });
        b.btnPreview.setOnClickListener(v -> previewSelector());
        b.btnExtract.setOnClickListener(v -> extractNow());
        b.btnAddNode.setOnClickListener(v -> pushToGraph());
        b.btnHtml.setOnClickListener(v -> dumpPageInfo());
    }

    private void navigate() {
        if (!com.example.cn.core.Settings.flag(
                com.example.cn.core.Settings.K_ALLOW_FREE_URL, false)) {
            // 锁着的时候按“前往”只提示，不发请求
            setBanner(getString(R.string.live_url_locked), 0xFF6A8399);
            return;
        }
        String url = b.etUrl.getText().toString().trim();
        if (url.isEmpty()) {
            return;
        }
        if (!url.startsWith("http")) {
            url = "https://" + url;
        }
        com.example.cn.core.Settings.put(com.example.cn.core.Settings.K_LAST_SCOPE_URL, url);
        b.etUrl.setText(url);
        b.web.load(url);
        RunLog.net("scope", "navigate " + Fmt.clip(url, 100));
    }

    private void measurePage() {
        b.web.evaluateJavascript(
                "(function(){return JSON.stringify({w:document.documentElement.clientWidth,"
                        + "h:document.body?document.body.scrollHeight:0,"
                        + "t:document.title,l:document.links.length,"
                        + "i:document.images.length,f:document.forms.length});})()",
                value -> {
                    try {
                        String json = value;
                        if (json != null && json.startsWith("\"")) {
                            json = new org.json.JSONTokener(json).nextValue().toString();
                        }
                        JSONObject o = new JSONObject(json == null ? "{}" : json);
                        pixelWidth = o.optInt("w", 0);
                        b.tvMatches.setText(String.format(Locale.US, "%d links · %d img",
                                o.optInt("l"), o.optInt("i")));
                        b.tvSample.setText(getString(R.string.live_captured_title) + Fmt.clip(o.optString("t"), 50)
                                + " · doc " + pixelWidth + "px");
                    } catch (Exception ignored) {
                    }
                });
    }

    // ------------------------------------------------------------------ picker

    private void startPick() {
        b.web.startPick();
        banner(true);
        RunLog.pick("picker", "tap any element on the page");
    }

    private void banner(boolean visible) {
        b.banner.setVisibility(visible ? View.VISIBLE : View.GONE);
    }

    private void setBanner(String text, int color) {
        b.banner.setVisibility(View.VISIBLE);
        b.bannerText.setText(text);
        b.bannerText.setTextColor(color);
    }

    @Override
    public void onPageEvent(JSONObject event) {
        String type = event.optString("type");
        if ("pick".equals(type)) {
            JSONObject info = event.optJSONObject("info");
            if (info == null) {
                return;
            }
            pendingSelector = info.optString("selector");
            pendingText = info.optString("text");
            int siblings = info.optInt("siblings", 1);
            b.tvSelector.setText(pendingSelector);
            b.tvSample.setText(fmtSample(info));
            b.tvMatches.setText(String.format(Locale.US, "%d matches", Math.max(1, siblings)));
            b.tvMatches.setTextColor(siblings > 1 ? 0xFF2EE6A8 : 0xFFFFB020);
            banner(false);
            RunLog.pick("picker", "captured " + pendingSelector + " · "
                    + Math.max(1, siblings) + " matches");
            main.postDelayed(this::previewSelector, 180);
        } else if ("pick-start".equals(type)) {
            banner(true);
        } else if ("agent-ready".equals(type)) {
            RunLog.ok("scope", "page agent attached");
        }
    }

    private String fmtSample(JSONObject info) {
        StringBuilder sb = new StringBuilder();
        sb.append('<').append(info.optString("tag")).append("> ");
        JSONObject attrs = info.optJSONObject("attrs");
        if (attrs != null) {
            int n = 0;
            for (java.util.Iterator<String> it = attrs.keys(); it.hasNext() && n < 3; n++) {
                String k = it.next();
                sb.append(k).append("=\"").append(Fmt.clip(attrs.optString(k), 26)).append("\" ");
            }
        }
        String text = info.optString("text");
        if (!text.isEmpty()) {
            sb.append("· \"").append(Fmt.clip(text, 40)).append('"');
        }
        return sb.toString();
    }

    private void previewSelector() {
        if (pendingSelector.isEmpty()) {
            toastLog(getString(R.string.t_nothing_sampled));
            return;
        }
        String js = "(function(){try{var els=document.querySelectorAll("
                + JSONObject.quote(pendingSelector) + ");var out=[];"
                + "for(var i=0;i<els.length&&i<60;i++){var r=els[i].getBoundingClientRect();"
                + "if(r.width<1||r.height<1)continue;"
                + "out.push({x:r.left,y:r.top,w:r.width,h:r.height,tag:els[i].tagName});}"
                + "return JSON.stringify(out);}catch(e){return '[]';}})()";
        b.web.evaluateJavascript(js, value -> {
            String json = unwrap(value);
            b.overlay.setMatches(json, 1f);
            int n = countEntries(json);
            b.tvMatches.setText(n + " matches");
            RunLog.data("overlay", n + " bounding boxes drawn for " + pendingSelector);
        });
    }

    private static String unwrap(String value) {
        if (value == null) {
            return "[]";
        }
        String v = value;
        if (v.startsWith("\"") && v.endsWith("\"") && v.length() > 2) {
            try {
                v = new org.json.JSONTokener(v).nextValue().toString();
            } catch (Exception ignored) {
            }
        }
        return v;
    }

    private static int countEntries(String json) {
        try {
            return new org.json.JSONArray(json).length();
        } catch (Exception e) {
            return 0;
        }
    }

    private void extractNow() {
        if (pendingSelector.isEmpty()) {
            toastLog(getString(R.string.t_pick_first));
            return;
        }
        String js = "(function(){try{var s=window.__sdeck;"
                + "return JSON.stringify(s.extract(" + JSONObject.quote(pendingSelector)
                + ",'{{text}}',24));}catch(e){return '[]';}})()";
        b.web.evaluateJavascript(js, value -> {
            String json = unwrap(value);
            try {
                org.json.JSONArray arr = new org.json.JSONArray(json);
                RunLog.data("extract", pendingSelector + " → " + arr.length() + " values");
                StringBuilder sb = new StringBuilder();
                for (int i = 0; i < Math.min(arr.length(), 8); i++) {
                    sb.append(i + 1).append(". ").append(Fmt.clip(arr.optString(i), 70)).append('\n');
                }
                b.tvSample.setText(sb.toString().trim());
                b.tvMatches.setText(arr.length() + " values");
                b.tvMatches.setTextColor(0xFF2EE6A8);
            } catch (Exception e) {
                toastLog(getString(R.string.t_extract_failed) + e.getMessage());
            }
        });
    }

    private void pushToGraph() {
        if (pendingSelector.isEmpty()) {
            toastLog(getString(R.string.t_pick_first));
            return;
        }
        GraphStore store = App.store();
        if (store == null) {
            return;
        }
        java.util.List<Graph> all = store.all();
        Graph g = all.isEmpty() ? com.example.cn.crawler.SampleLibrary.blank() : all.get(0);
        // a picked element is only useful after the page is loaded, so make sure the graph
        // opens with a navigate node for the page we are actually looking at
        String url = b.web.getUrl() == null ? "" : b.web.getUrl();
        if (!url.isEmpty() && (g.nodes.isEmpty()
                || !GraphNode.T_NAVIGATE.equals(g.nodes.get(0).type))) {
            GraphNode nav = g.add(GraphNode.T_NAVIGATE);
            nav.selector = "";
            nav.extra.put("url", url);
            nav.label = "sampled entry";
        }
        GraphNode node = g.add(GraphNode.T_EXTRACT);
        node.selector = pendingSelector;
        node.template = "{{text}}";
        node.extra.put("field", "field" + (g.nodes.size()));
        node.extra.put("mode", "append");
        node.optional = true;
        node.label = "sampled · " + Fmt.clip(pendingText.isEmpty() ? pendingSelector : pendingText, 22);
        node.x = 24 + (g.nodes.size() % 2) * 170;
        node.y = 26 + (g.nodes.size() / 2) * 96;
        g.relink();
        store.save(g);
        toastLog(getString(R.string.t_append_ok) + g.name + getString(R.string.t_append_ok_tail));
        RunLog.ok("studio", "picked selector pushed into graph " + g.id);
        android.content.Intent i = new android.content.Intent(requireContext(),
                com.example.cn.studio.EditorActivity.class);
        i.putExtra(com.example.cn.studio.EditorActivity.EXTRA_GRAPH_ID, g.id);
        i.putExtra(com.example.cn.studio.EditorActivity.EXTRA_FOCUS_LAST, true);
        startActivity(i);
    }

    private void dumpPageInfo() {
        b.web.evaluateJavascript(
                "(function(){try{var m=window.__sdeck?window.__sdeck.meta():{};"
                        + "m.agentOk=!!window.__sdeck;"
                        + "return JSON.stringify(m);}catch(e){return '{}';}})()",
                value -> {
                    String json = unwrap(value);
                    RunLog.info("scope", "page info " + Fmt.clip(json, 220));
                    b.tvSample.setText(Fmt.clip(json, 160));
                });
    }

    private void toastLog(String message) {
        RunLog.warn("scope", message);
    }

    /** @return true when the back press was consumed by the scope */
    public boolean handleBack() {
        if (b != null && b.web.isPickMode()) {
            b.web.stopPick();
            banner(false);
            return true;
        }
        if (b != null && b.web.canGoBack()) {
            b.web.goBack();
            return true;
        }
        return false;
    }

    @Override
    public void onResume() {
        super.onResume();
        if (b != null) {
            // 用户可能刚从设置里改了“允许自己输入网址”
            applyUrlLock();
            b.web.onResume();
            b.web.resumeTimers();
        }
    }

    @Override
    public void onPause() {
        super.onPause();
        if (b != null) {
            // do not pauseTimers() here: WebView timers are process global and would freeze a
            // rendered crawl running in another window
            b.web.onPause();
        }
    }

    @Override
    public void onDestroyView() {
        com.example.cn.core.Settings.put(com.example.cn.core.Settings.K_LAST_SCOPE_URL,
                b.etUrl.getText().toString());
        b.web.destroyQuietly();
        super.onDestroyView();
        b = null;
    }
}
