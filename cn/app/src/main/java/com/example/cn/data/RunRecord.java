package com.example.cn.data;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/** Persisted summary of one crawl execution. */
public final class RunRecord {

    public String id;
    public String graphId;
    public String graphName;
    public String startUrl;
    public String backend;
    public long startedAt;
    public long finishedAt;
    public String status;          // ok | failed | aborted
    public String note = "";
    public int nodes;
    public int pages;
    public int rows;
    public int requests;
    public long bytes;
    public int apiCalls;
    public int scriptRuns;
    public int selectorMatches;
    public int errors;
    public final List<NodeTiming> timings = new ArrayList<>();
    public final Map<String, List<String>> preview = new LinkedHashMap<>();

    /** rows sampled for the in-app report/table (preview map) */
    public static final int PREVIEW_ROWS = 12;

    /** full dataset for exports, only written when it fits {@link #EXPORT_MAX_CELLS} */
    public final Map<String, List<String>> dataset = new LinkedHashMap<>();
    /** true when the export contains fewer rows than the crawl produced */
    public boolean exportSampled;
    public final List<String> log = new ArrayList<>();

    public static final class NodeTiming {
        public String nodeId;
        public String type;
        public String label;
        public long elapsedMs;
        public int matches;
        public int rowsOut;
        public String note = "";

        public JSONObject toJson() {
            JSONObject o = new JSONObject();
            try {
                o.put("nodeId", nodeId);
                o.put("type", type);
                o.put("label", label);
                o.put("elapsedMs", elapsedMs);
                o.put("matches", matches);
                o.put("rowsOut", rowsOut);
                o.put("note", note);
            } catch (Exception ignored) {
            }
            return o;
        }

        public static NodeTiming fromJson(JSONObject o) {
            NodeTiming t = new NodeTiming();
            t.nodeId = o.optString("nodeId");
            t.type = o.optString("type");
            t.label = o.optString("label");
            t.elapsedMs = o.optLong("elapsedMs");
            t.matches = o.optInt("matches");
            t.rowsOut = o.optInt("rowsOut");
            t.note = o.optString("note");
            return t;
        }
    }

    public RunRecord() {
        this.id = "r" + Long.toString(System.currentTimeMillis(), 36);
        this.startedAt = System.currentTimeMillis();
        this.status = "running";
    }

    public long durationMs() {
        return Math.max(0, (finishedAt == 0 ? System.currentTimeMillis() : finishedAt) - startedAt);
    }

    public double rowsPerSecond() {
        long d = durationMs();
        return d <= 0 ? 0 : rows * 1000.0 / d;
    }

    public JSONObject toJson() {
        JSONObject o = new JSONObject();
        try {
            o.put("id", id);
            o.put("graphId", graphId);
            o.put("graphName", graphName);
            o.put("startUrl", startUrl);
            o.put("backend", backend);
            o.put("startedAt", startedAt);
            o.put("finishedAt", finishedAt);
            o.put("status", status);
            o.put("note", note);
            o.put("nodes", nodes);
            o.put("pages", pages);
            o.put("rows", rows);
            o.put("requests", requests);
            o.put("bytes", bytes);
            o.put("apiCalls", apiCalls);
            o.put("scriptRuns", scriptRuns);
            o.put("selectorMatches", selectorMatches);
            o.put("errors", errors);
            JSONArray t = new JSONArray();
            for (NodeTiming nt : timings) {
                t.put(nt.toJson());
            }
            o.put("timings", t);
            JSONObject p = new JSONObject();
            for (Map.Entry<String, List<String>> e : preview.entrySet()) {
                p.put(e.getKey(), new JSONArray(e.getValue()));
            }
            o.put("preview", p);
            if (!dataset.isEmpty()) {
                JSONObject d = new JSONObject();
                for (Map.Entry<String, List<String>> e : dataset.entrySet()) {
                    d.put(e.getKey(), new JSONArray(e.getValue()));
                }
                o.put("dataset", d);
            }
            o.put("log", new JSONArray(log));
        } catch (Exception ignored) {
        }
        return o;
    }

    public static RunRecord fromJson(JSONObject o) {
        RunRecord r = new RunRecord();
        r.id = o.optString("id", r.id);
        r.graphId = o.optString("graphId");
        r.graphName = o.optString("graphName");
        r.startUrl = o.optString("startUrl");
        r.backend = o.optString("backend");
        r.startedAt = o.optLong("startedAt", r.startedAt);
        r.finishedAt = o.optLong("finishedAt");
        r.status = o.optString("status", "ok");
        r.note = o.optString("note");
        r.nodes = o.optInt("nodes");
        r.pages = o.optInt("pages");
        r.rows = o.optInt("rows");
        r.requests = o.optInt("requests");
        r.bytes = o.optLong("bytes");
        r.apiCalls = o.optInt("apiCalls");
        r.scriptRuns = o.optInt("scriptRuns");
        r.selectorMatches = o.optInt("selectorMatches");
        r.errors = o.optInt("errors");
        JSONArray t = o.optJSONArray("timings");
        if (t != null) {
            for (int i = 0; i < t.length(); i++) {
                JSONObject no = t.optJSONObject(i);
                if (no != null) {
                    r.timings.add(NodeTiming.fromJson(no));
                }
            }
        }
        JSONObject p = o.optJSONObject("preview");
        if (p != null) {
            for (java.util.Iterator<String> it = p.keys(); it.hasNext(); ) {
                String k = it.next();
                JSONArray arr = p.optJSONArray(k);
                List<String> vals = new ArrayList<>();
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        vals.add(arr.optString(i));
                    }
                }
                r.preview.put(k, vals);
            }
        }
        JSONObject d = o.optJSONObject("dataset");
        if (d != null) {
            for (java.util.Iterator<String> it = d.keys(); it.hasNext(); ) {
                String k = it.next();
                JSONArray arr = d.optJSONArray(k);
                List<String> vals = new ArrayList<>();
                if (arr != null) {
                    for (int i = 0; i < arr.length(); i++) {
                        vals.add(arr.optString(i));
                    }
                }
                r.dataset.put(k, vals);
            }
        }
        JSONArray log = o.optJSONArray("log");
        if (log != null) {
            for (int i = 0; i < log.length(); i++) {
                r.log.add(log.optString(i));
            }
        }
        return r;
    }

    public String csvHeader() {
        Map<String, List<String>> src = exportSource();
        if (src.isEmpty()) {
            return "url\n";
        }
        StringBuilder b = new StringBuilder();
        for (String col : src.keySet()) {
            if (b.length() > 0) {
                b.append(',');
            }
            b.append(csvCell(col));
        }
        return b.append('\n').toString();
    }

    /** the complete dataset when it is small enough, otherwise the sampled preview */
    public Map<String, List<String>> exportSource() {
        return dataset.isEmpty() ? preview : dataset;
    }

    public boolean exportTruncated() {
        return dataset.isEmpty() && !preview.isEmpty() && rows > PREVIEW_ROWS;
    }

    public String toCsv() {
        Map<String, List<String>> src = exportSource();
        StringBuilder b = new StringBuilder(csvHeader());
        int rows = 0;
        for (List<String> v : src.values()) {
            rows = Math.max(rows, v.size());
        }
        List<String> cols = new ArrayList<>(src.keySet());
        for (int i = 0; i < rows; i++) {
            for (int c = 0; c < cols.size(); c++) {
                if (c > 0) {
                    b.append(',');
                }
                List<String> vals = src.get(cols.get(c));
                String v = vals != null && i < vals.size() ? vals.get(i) : "";
                b.append(csvCell(v));
            }
            b.append('\n');
        }
        return b.toString();
    }

    public static String csvCell(String v) {
        String s = v == null ? "" : v.replace("\r", " ").replace("\n", " ");
        if (s.contains(",") || s.contains("\"") || s.contains(";")) {
            return '"' + s.replace("\"", "\"\"") + '"';
        }
        return s;
    }
}
