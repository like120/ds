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
        CATALOG.add(new Type(T_NAVIGATE, "NAVIGATE", "globe", 0x22D3EE,
                "open a url inside the instrumented webview", "url", "waitMs"));
        CATALOG.add(new Type(T_WAIT, "WAIT", "timer", 0x6A8399,
                "hold the engine until the page settles", "waitMs", "ready"));
        CATALOG.add(new Type(T_SELECT, "SELECT", "target", 0xFF2D95,
                "collect a list of page elements by selector", "selector", "field", "maxItems"));
        CATALOG.add(new Type(T_EXTRACT, "EXTRACT", "layers", 0x9BE22D,
                "read text / html / attr off each matched element",
                "selector", "template", "field", "mode"));
        CATALOG.add(new Type(T_ATTR, "ATTR", "link", 0x3B82F6,
                "read an attribute (href/src/data-*) from matches", "selector", "attr", "field"));
        CATALOG.add(new Type(T_PAGINATE, "PAGINATE", "loop", 0xFFB020,
                "follow next-page links or url templates", "next", "maxPages", "urlTemplate"));
        CATALOG.add(new Type(T_DETAIL, "DETAIL", "scope", 0x8B5CF6,
                "visit each row url and extract nested fields",
                "column", "selector", "template", "field"));
        CATALOG.add(new Type(T_SCROLL, "SCROLL", "chevron", 0x2EE6A8,
                "scroll to trigger lazy content, N passes", "passes", "waitMs"));
        CATALOG.add(new Type(T_CLICK, "CLICK", "bolt", 0xFF7A1A,
                "click matches (tabs, load-more, modals)", "selector", "index"));
        CATALOG.add(new Type(T_INPUT, "INPUT", "cmd", 0x22D3EE,
                "type text into a field and optionally submit", "selector", "text", "submit"));
        CATALOG.add(new Type(T_SCRIPT, "JS EVAL", "js", 0xFFD83D,
                "run javascript in page scope, store the result", "script", "field"));
        CATALOG.add(new Type(T_COND, "BRANCH", "branch", 0xF472B6,
                "gate downstream nodes on a condition", "expr", "onFalse"));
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
