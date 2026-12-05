package com.example.cn.crawler;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Mutable state shared by nodes during one crawl execution.
 *
 * <p>Holds the datasets produced by SELECT / EXTRACT / ATTR nodes, per-row detail fields,
 * visited-url dedupe sets, counters and the abort flag. Everything a node writes is visible
 * to downstream nodes, which is what makes the visual topology useful.</p>
 */
public final class RunContext {

    public static final class Column {
        public final String field;
        public final List<String> values = new ArrayList<>();

        Column(String field) {
            this.field = field;
        }
    }

    public final List<Column> columns = new ArrayList<>();
    /** nested rows captured by DETAIL nodes: field -> list of values aligned by row */
    public final Map<String, Column> detailColumns = new LinkedHashMap<>();
    public final Set<String> visited = new LinkedHashSet<>();
    public final List<String> queue = new ArrayList<>();
    public final Map<String, String> vars = new LinkedHashMap<>();
    public final List<Map<String, String>> rows = new ArrayList<>();

    public int requests;
    public int pages;
    public long bytes;
    public int apiCalls;
    public int scriptRuns;
    public int selectorMatches;
    public int skipped;
    public volatile boolean aborted;
    public String lastUrl = "";

    /** hard cap on collected rows (from settings); 0 disables the cap */
    public int maxRows = 5000;

    public Column column(String field) {
        for (Column c : columns) {
            if (c.field.equals(field)) {
                return c;
            }
        }
        Column c = new Column(field);
        columns.add(c);
        return c;
    }

    public void put(String field, String value) {
        column(field).values.add(value == null ? "" : value);
    }

    public void putRow(int rowIndex, String field, String value) {
        Column c = detailColumns.get(field);
        if (c == null) {
            c = new Column(field);
            detailColumns.put(field, c);
        }
        while (c.values.size() <= rowIndex) {
            c.values.add("");
        }
        c.values.set(rowIndex, value == null ? "" : value);
    }

    /** Aligns every column (including DETAIL outputs) into row maps. */
    public void commitRow() {
        int size = rowCount();
        rows.clear();
        for (int i = 0; i < size; i++) {
            Map<String, String> r = new LinkedHashMap<>();
            for (Column c : columns) {
                r.put(c.field, i < c.values.size() ? c.values.get(i) : "");
            }
            for (Column c : detailColumns.values()) {
                r.put(c.field, i < c.values.size() ? c.values.get(i) : "");
            }
            rows.add(r);
        }
    }

    public int rowCount() {
        int size = 0;
        for (Column c : columns) {
            size = Math.max(size, c.values.size());
        }
        for (Column c : detailColumns.values()) {
            size = Math.max(size, c.values.size());
        }
        return size;
    }

    public Set<String> fieldNames() {
        Set<String> s = new LinkedHashSet<>();
        for (Column c : columns) {
            s.add(c.field);
        }
        s.addAll(detailColumns.keySet());
        return s;
    }

    public void resetCounters() {
        requests = 0;
        pages = 0;
        bytes = 0;
        apiCalls = 0;
        scriptRuns = 0;
        selectorMatches = 0;
        skipped = 0;
    }
}
