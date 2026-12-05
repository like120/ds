package com.example.cn.crawler;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/**
 * A single node of a visual crawl graph.
 *
 * <p>The node model is deliberately string/JSON based: graphs are authored on-device by
 * tapping a palette, persisted as JSON, and executed by {@link GraphRunner}. Each node type
 * documents the config keys it consumes and the fields it emits into the run context.</p>
 */
public final class GraphNode {

    public static final String T_NAVIGATE = "navigate";
    public static final String T_WAIT = "wait";
    public static final String T_SELECT = "select";
    public static final String T_EXTRACT = "extract";
    public static final String T_ATTR = "attr";
    public static final String T_PAGINATE = "paginate";
    public static final String T_DETAIL = "detail";
    public static final String T_SCROLL = "scroll";
    public static final String T_CLICK = "click";
    public static final String T_INPUT = "input";
    public static final String T_SCRIPT = "script";
    public static final String T_COND = "cond";

    /** canvas is virtual: 1000 x 1400 design space, panned/zoomed by GraphCanvasView */
    public float x;
    public float y;
    public String id;
    public String type;
    public String label;
    public String selector = "";
    public String template = "";
    public String url = "";
    public String join = "\n";
    public int waitMs = 800;
    public int maxItems = 60;
    public boolean optional;
    public final Map<String, String> extra = new LinkedHashMap<>();

    public GraphNode(String type) {
        this.id = newId();
        this.type = type;
        this.label = type;
        this.waitMs = defaultWait(type);
    }

    private static String newId() {
        return "n" + UUID.randomUUID().toString().replace("-", "").substring(0, 8);
    }

    private static int defaultWait(String type) {
        switch (type) {
            case T_NAVIGATE:
                return 1200;
            case T_WAIT:
                return 900;
            case T_SELECT:
                return 400;
            case T_SCROLL:
                return 600;
            default:
                return 500;
        }
    }

    public String get(String key, String fallback) {
        String v = extra.get(key);
        return v == null ? fallback : v;
    }

    public boolean flag(String key) {
        return "1".equals(extra.get(key)) || "true".equalsIgnoreCase(extra.get(key));
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id);
            o.put("type", type);
            o.put("label", label);
            o.put("x", x);
            o.put("y", y);
            o.put("selector", selector);
            o.put("template", template);
            o.put("url", url);
            o.put("join", join);
            o.put("waitMs", waitMs);
            o.put("maxItems", maxItems);
            o.put("optional", optional);
            o.put("extra", new JSONObject(extra));
        } catch (JSONException ignored) {
        }
        return o;
    }

    public static GraphNode fromJson(JSONObject o) {
        GraphNode n = new GraphNode(o.optString("type", T_SELECT));
        n.id = o.optString("id", n.id);
        n.label = o.optString("label", n.type);
        n.x = (float) o.optDouble("x", 120);
        n.y = (float) o.optDouble("y", 120);
        n.selector = o.optString("selector", "");
        n.template = o.optString("template", "");
        n.url = o.optString("url", "");
        n.join = o.optString("join", "\n");
        n.waitMs = o.optInt("waitMs", 500);
        n.maxItems = o.optInt("maxItems", 60);
        n.optional = o.optBoolean("optional", false);
        JSONObject ex = o.optJSONObject("extra");
        if (ex != null) {
            JSONArray keys = ex.names();
            if (keys != null) {
                for (int i = 0; i < keys.length(); i++) {
                    String k = keys.optString(i);
                    n.extra.put(k, ex.optString(k));
                }
            }
        }
        return n;
    }

    public GraphNode copy() {
        return fromJson(toJson());
    }

    // ------------------------------------------------------------------ catalog

    public static final class Type {
        public final String key;
        public final String title;
        public final String glyph;
        public final int color;
        public final String blurb;
        public final String[] fields;

        Type(String key, String title, String glyph, int color, String blurb, String... fields) {
            this.key = key;
            this.title = title;
            this.glyph = glyph;
            this.color = color;
            this.blurb = blurb;
            this.fields = fields;
        }
    }

    private static final List<Type> CATALOG = new ArrayList<>();

    static {
        CATALOG.add(new Type(T_NAVIGATE, "打开网页", "globe", 0x22D3EE,
                "先打开一个网址，后面的步骤都在这个页面上做", "url", "waitMs"));
        CATALOG.add(new Type(T_WAIT, "等一等", "timer", 0x6A8399,
                "停一会儿，等网页加载完（或等某个元素出现）", "waitMs", "ready"));
        CATALOG.add(new Type(T_SELECT, "找列表", "target", 0xFF2D95,
                "按选择器把页面上的一批元素圈出来（比如所有商品卡片）", "selector", "field", "maxItems"));
        CATALOG.add(new Type(T_EXTRACT, "抓数据", "layers", 0x9BE22D,
                "从每个匹配到的元素里取文字 / HTML / 属性，存成一列",
                "selector", "template", "field", "mode"));
        CATALOG.add(new Type(T_ATTR, "取链接", "link", 0x3B82F6,
                "只取某个属性，比如链接 href、图片地址 src", "selector", "attr", "field"));
        CATALOG.add(new Type(T_PAGINATE, "翻页", "loop", 0xFFB020,
                "自动点“下一页”，或者按页码地址一页页翻下去", "next", "maxPages", "urlTemplate"));
        CATALOG.add(new Type(T_DETAIL, "进详情页", "scope", 0x8B5CF6,
                "把每行里的链接挨个打开，进去再抓更细的内容",
                "column", "selector", "template", "field"));
        CATALOG.add(new Type(T_SCROLL, "往下滚", "chevron", 0x2EE6A8,
                "模拟手指往下滑，把“滑到才加载”的内容逼出来", "passes", "waitMs"));
        CATALOG.add(new Type(T_CLICK, "点一下", "bolt", 0xFF7A1A,
                "点页面上的东西：标签页、加载更多、关弹窗", "selector", "index"));
        CATALOG.add(new Type(T_INPUT, "输入文字", "cmd", 0x22D3EE,
                "往搜索框里打字，可以顺手回车提交", "selector", "text", "submit"));
        CATALOG.add(new Type(T_SCRIPT, "跑脚本", "js", 0xFFD83D,
                "在网页里执行一段 JavaScript，把结果存下来", "script", "field"));
        CATALOG.add(new Type(T_COND, "条件判断", "branch", 0xF472B6,
                "满足条件才继续往下走，否则就此打住", "expr", "onFalse"));
    }

    public static List<Type> catalog() {
        return new ArrayList<>(CATALOG);
    }

    public static Type meta(String type) {
        for (Type t : CATALOG) {
            if (t.key.equals(type)) {
                return t;
            }
        }
        return CATALOG.get(0);
    }
}
