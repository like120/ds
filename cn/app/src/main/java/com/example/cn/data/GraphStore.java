package com.example.cn.data;

import android.content.Context;

import com.example.cn.core.RunLog;
import com.example.cn.crawler.Graph;
import com.example.cn.crawler.SampleLibrary;

import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * File backed persistence for graphs and run records.
 *
 * <p>Layout (app private storage, exported through the share sheet):</p>
 * <pre>
 *   files/graphs/&lt;id&gt;.json
 *   files/runs/&lt;id&gt;.json
 *   files/exports/&lt;name&gt;.csv
 * </pre>
 */
public final class GraphStore {

    private final File graphsDir;
    private final File runsDir;
    private final File exportDir;

    public GraphStore(Context ctx) {
        File base = ctx.getFilesDir();
        graphsDir = new File(base, "graphs");
        runsDir = new File(base, "runs");
        exportDir = new File(base, "exports");
        graphsDir.mkdirs();
        runsDir.mkdirs();
        exportDir.mkdirs();
        sweepTmp(graphsDir);
        sweepTmp(runsDir);
    }

    /** drop half-written files left behind by a killed process */
    private static void sweepTmp(File dir) {
        File[] fs = dir.listFiles((d, n) -> n.endsWith(".tmp"));
        if (fs == null) {
            return;
        }
        for (File f : fs) {
            if (f.delete()) {
                RunLog.debug("store", "removed stale " + f.getName());
            }
        }
    }

    public File exportDir() {
        return exportDir;
    }

    public File graphDir() {
        return graphsDir;
    }

    public File runDir() {
        return runsDir;
    }

    // ------------------------------------------------------------------ graphs

    public boolean save(Graph g) {
        g.updatedAt = System.currentTimeMillis();
        try {
            write(new File(graphsDir, g.id + ".json"), g.toJson().toString());
            RunLog.debug("store", "saved graph " + g.name + " (" + g.nodes.size() + " nodes)");
            return true;
        } catch (Exception e) {
            RunLog.error("store", "save graph failed: " + e.getMessage());
            return false;
        }
    }

    public void delete(Graph g) {
        File f = new File(graphsDir, g.id + ".json");
        if (f.exists() && f.delete()) {
            RunLog.debug("store", "deleted graph " + g.name);
        }
    }

    public Graph load(String id) {
        File f = new File(graphsDir, id + ".json");
        try {
            JSONObject o = new JSONObject(read(f));
            return Graph.fromJson(o);
        } catch (Exception e) {
            return null;
        }
    }

    public List<Graph> all() {
        List<Graph> out = new ArrayList<>();
        File[] files = graphsDir.listFiles((dir, name) -> name.endsWith(".json"));
        if (files != null) {
            for (File f : files) {
                try {
                    out.add(Graph.fromJson(new JSONObject(read(f))));
                } catch (Exception ignored) {
                }
            }
        }
        out.sort((a, b) -> Long.compare(b.updatedAt, a.updatedAt));
        return out;
    }

    public Graph duplicate(Graph src) {
        Graph g = src.copy();
        g.id = "g" + Long.toString(System.currentTimeMillis(), 36);
        g.name = src.name + " copy";
        save(g);
        return g;
    }

    /** Install the bundled sample library exactly once. */
    public void seedSamplesIfEmpty() {
        if (!all().isEmpty()) {
            return;
        }
        List<Graph> samples = new ArrayList<>();
        samples.add(SampleLibrary.hackerNews());
        samples.add(SampleLibrary.quotesToScrape());
        samples.add(SampleLibrary.booksToScrape());
        samples.add(SampleLibrary.wikiTable());
        for (Graph g : samples) {
            g.id = "g" + Long.toString(System.currentTimeMillis() + samples.indexOf(g), 36);
            save(g);
        }
        RunLog.sys("store", "installed " + samples.size() + " sample pipelines");
    }

    public String importJson(String json) {
        try {
            Graph g = Graph.fromJson(new JSONObject(json));
            g.id = "g" + Long.toString(System.currentTimeMillis(), 36);
            save(g);
            return g.id;
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ runs

    /** keep the archive bounded; newest records survive */
    public static final int MAX_RUNS = 200;

    private void trimRuns() {
        List<RunRecord> runs = runs();
        if (runs.size() <= MAX_RUNS) {
            return;
        }
        int dropped = 0;
        for (int i = MAX_RUNS; i < runs.size(); i++) {
            File f = new File(runsDir, runs.get(i).id + ".json");
            if (f.delete()) {
                dropped++;
            }
        }
        if (dropped > 0) {
            RunLog.debug("store", "retention: dropped " + dropped + " old run record(s)");
        }
    }

    public void saveRun(RunRecord r) {
        if (r == null) {
            return;
        }
        try {
            write(new File(runsDir, r.id + ".json"), r.toJson().toString());
            trimRuns();
        } catch (Exception e) {
            RunLog.warn("store", "run save failed: " + e.getMessage());
        }
    }

    public List<RunRecord> runs() {
        List<RunRecord> out = new ArrayList<>();
        File[] files = runsDir.listFiles((dir, name) -> name.endsWith(".json"));
        if (files != null) {
            for (File f : files) {
                try {
                    out.add(RunRecord.fromJson(new JSONObject(read(f))));
                } catch (Exception ignored) {
                }
            }
        }
        out.sort((a, b) -> Long.compare(b.startedAt, a.startedAt));
        return out;
    }

    public RunRecord lastRun() {
        List<RunRecord> all = runs();
        return all.isEmpty() ? null : all.get(0);
    }

    public RunRecord run(String id) {
        File f = new File(runsDir, id + ".json");
        try {
            return RunRecord.fromJson(new JSONObject(read(f)));
        } catch (Exception e) {
            return null;
        }
    }

    /** wipe every run report (keeps pipeline definitions) */
    public void clearRuns() {
        File[] fs = runDir().listFiles();
        if (fs == null) {
            return;
        }
        for (File f : fs) {
            if (f.getName().endsWith(".json")) {
                f.delete();
            }
        }
    }

    /** wipe exported csv/json artifacts */
    public int clearExports() {
        File[] fs = exportDir().listFiles();
        if (fs == null) {
            return 0;
        }
        int n = 0;
        for (File f : fs) {
            if (f.delete()) {
                n++;
            }
        }
        return n;
    }

    public long storageBytes() {
        long total = 0;
        for (File dir : new File[]{graphDir(), runDir(), exportDir()}) {
            total += sizeOf(dir);
        }
        return total;
    }

    private static long sizeOf(File dir) {
        long n = 0;
        File[] fs = dir == null ? null : dir.listFiles();
        if (fs == null) {
            return 0;
        }
        for (File f : fs) {
            n += f.isDirectory() ? sizeOf(f) : f.length();
        }
        return n;
    }

    public void deleteRun(String id) {
        File f = new File(runsDir, id + ".json");
        if (f.exists()) {
            f.delete();
        }
    }

    /** wipe the run archive (keeps the graphs themselves) */
    public int clearRuns() {
        int n = 0;
        File[] files = runsDir.listFiles((dir, name) -> name.endsWith(".json"));
        if (files != null) {
            for (File f : files) {
                if (f.delete()) {
                    n++;
                }
            }
        }
        RunLog.info("store", "run archive cleared · " + n + " record(s)");
        return n;
    }

    public File writeCsv(RunRecord r) {
        try {
            File f = new File(exportDir, "run-" + r.id + ".csv");
            // BOM: spreadsheet apps need it to read utf-8 crawls (cjk titles etc.)
            write(f, "\ufeff" + r.toCsv());
            RunLog.ok("store", "csv exported · " + f.getName());
            return f;
        } catch (Exception e) {
            RunLog.error("store", "csv export failed: " + e.getMessage());
            return null;
        }
    }

    public File writeJson(RunRecord r) {
        try {
            File f = new File(exportDir, "run-" + r.id + ".json");
            write(f, r.toJson().toString(2));
            return f;
        } catch (Exception e) {
            return null;
        }
    }

    // ------------------------------------------------------------------ stats

    public JSONObject aggregate() {
        JSONObject o = new JSONObject();
        List<RunRecord> runs = runs();
        int pages = 0, rows = 0, req = 0, err = 0;
        long bytes = 0;
        for (RunRecord r : runs) {
            pages += r.pages;
            rows += r.rows;
            req += r.requests;
            err += r.errors;
            bytes += r.bytes;
        }
        try {
            o.put("runs", runs.size());
            o.put("pages", pages);
            o.put("rows", rows);
            o.put("requests", req);
            o.put("errors", err);
            o.put("bytes", bytes);
            o.put("graphs", all().size());
        } catch (Exception ignored) {
        }
        return o;
    }

    public List<String> recentDomains(int limit) {
        List<RunRecord> runs = runs();
        List<String> out = new ArrayList<>();
        for (RunRecord r : runs) {
            String d = com.example.cn.net.HttpFetcher.domain(r.startUrl);
            if (!d.isEmpty() && !out.contains(d)) {
                out.add(d);
            }
            if (out.size() >= limit) {
                break;
            }
        }
        return out;
    }

    // ------------------------------------------------------------------ io

    /** write through a temp file + rename so a crash cannot truncate a stored graph/run */
    private static void write(File f, String content) throws Exception {
        File parent = f.getParentFile();
        if (parent != null) {
            parent.mkdirs();
        }
        File tmp = new File(f.getAbsolutePath() + ".tmp");
        try (FileOutputStream fos = new FileOutputStream(tmp)) {
            fos.write(content.getBytes(StandardCharsets.UTF_8));
            fos.flush();
            fos.getFD().sync();
        }
        if (!tmp.renameTo(f)) {
            //noinspection ResultOfMethodCallIgnored
            tmp.delete();
            try (FileOutputStream fos = new FileOutputStream(f)) {
                fos.write(content.getBytes(StandardCharsets.UTF_8));
            }
        }
    }

    public static String read(File f) throws Exception {
        try (FileInputStream in = new FileInputStream(f)) {
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int n;
            while ((n = in.read(buf)) > 0) {
                bos.write(buf, 0, n);
            }
            return new String(bos.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    public List<String> graphNames() {
        List<String> out = new ArrayList<>();
        for (Graph g : all()) {
            out.add(g.name);
        }
        Collections.sort(out);
        return out;
    }
}
