package com.example.cn.crawler;

import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** An ordered crawl pipeline: nodes plus the edges that link them. */
public final class Graph {

    public String id;
    public String name;
    public long updatedAt;
    public String startUrl = "https://example.com";
    public final List<GraphNode> nodes = new ArrayList<>();
    /** edge = [fromIndex, toIndex] resolved at load time; edges are implicit in order */
    public final List<int[]> edges = new ArrayList<>();

    public Graph() {
        this.id = "g" + Long.toString(System.currentTimeMillis(), 36);
        this.name = "untitled pipeline";
        this.updatedAt = System.currentTimeMillis();
    }

    public GraphNode add(String type) {
        GraphNode n = new GraphNode(type);
        int i = nodes.size();
        n.x = 90 + (i % 2) * 300;
        n.y = 90 + (i / 2) * 170;
        nodes.add(n);
        relink();
        return n;
    }

    public void remove(String nodeId) {
        for (int i = nodes.size() - 1; i >= 0; i--) {
            if (nodes.get(i).id.equals(nodeId)) {
                nodes.remove(i);
                relink();
                return;
            }
        }
    }

    public int indexOf(String nodeId) {
        for (int i = 0; i < nodes.size(); i++) {
            if (nodes.get(i).id.equals(nodeId)) {
                return i;
            }
        }
        return -1;
    }

    public GraphNode byId(String nodeId) {
        int i = indexOf(nodeId);
        return i < 0 ? null : nodes.get(i);
    }

    /** the default execution topology is a linear chain; edges are derived */
    public void relink() {
        edges.clear();
        for (int i = 0; i + 1 < nodes.size(); i++) {
            edges.add(new int[]{i, i + 1});
        }
    }

    public String startUrlResolved() {
        if (startUrl != null && !startUrl.trim().isEmpty()) {
            return startUrl.trim();
        }
        for (GraphNode n : nodes) {
            if (GraphNode.T_NAVIGATE.equals(n.type) && n.url != null && !n.url.isEmpty()) {
                return n.url;
            }
        }
        return "https://example.com";
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id);
            o.put("name", name);
            o.put("updatedAt", updatedAt);
            o.put("startUrl", startUrl);
            JSONArray arr = new JSONArray();
            for (GraphNode n : nodes) {
                arr.put(n.toJson());
            }
            o.put("nodes", arr);
        } catch (JSONException ignored) {
        }
        return o;
    }

    public static Graph fromJson(JSONObject o) {
        Graph g = new Graph();
        g.id = o.optString("id", g.id);
        g.name = o.optString("name", g.name);
        g.updatedAt = o.optLong("updatedAt", System.currentTimeMillis());
        g.startUrl = o.optString("startUrl", "https://example.com");
        JSONArray arr = o.optJSONArray("nodes");
        if (arr != null) {
            for (int i = 0; i < arr.length(); i++) {
                JSONObject no = arr.optJSONObject(i);
                if (no != null) {
                    g.nodes.add(GraphNode.fromJson(no));
                }
            }
        }
        g.relink();
        return g;
    }

    public Graph copy() {
        return fromJson(toJson());
    }

    /** Human readable one-liner for lists. */
    public String summary() {
        StringBuilder b = new StringBuilder();
        for (GraphNode n : nodes) {
            if (b.length() > 0) {
                b.append(" › ");
            }
            b.append(GraphNode.meta(n.type).title);
        }
        return b.length() == 0 ? "(empty pipeline)" : b.toString();
    }
}
