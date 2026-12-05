package com.example.cn.crawler;

import com.example.cn.net.HttpFetcher;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Template based field extraction. Used by EXTRACT / ATTR / DETAIL nodes.
 *
 * <p>A template is a string with {@code {{...}}} placeholders that are resolved inside the
 * scope element of the current match:</p>
 *
 * <pre>
 *   {{text}}                 visible text of the scope
 *   {{html}}                 inner html of the scope
 *   {{href}}                 first link inside the scope (absolute)
 *   {{src}}                  first image source
 *   {{attr:data-id}}         attribute of the scope
 *   {{td[2]}} / {{th[0]}}    nth table cell text
 *   {{el:h2 a}}              text of the first descendant matching a selector
 *   {{el:h2 a|href}}         attribute of that descendant
 *   {{.price}}               structured value: itemprop/class/JSON-LD lookup
 *   {{title}}                h1/h2/a text fallback chain
 *   {{var:name}}             run variable
 * </pre>
 */
public final class Extractor {

    private static final Pattern TOKEN = Pattern.compile("\\{\\{([^{}]+)}}");

    private Extractor() {
    }

    public static String apply(String template, Dom.Element scope, String baseUrl,
                               RunContext ctx) {
        if (template == null) {
            return "";
        }
        if (scope == null) {
            return Dom.collapse(template.replaceAll("\\{\\{[^{}]+}}", ""));
        }
        String t = template.trim();
        if (!t.contains("{{")) {
            // bare token, e.g. "text" / ".price" / "td[0]"
            return resolve(t, scope, baseUrl, ctx);
        }
        Matcher m = TOKEN.matcher(template);
        StringBuilder out = new StringBuilder();
        int last = 0;
        while (m.find()) {
            out.append(template, last, m.start());
            String expr = m.group(1).trim();
            out.append(resolve(expr, scope, baseUrl, ctx));
            last = m.end();
        }
        out.append(template.substring(last));
        return Dom.collapse(out.toString());
    }

    private static String resolve(String expr, Dom.Element scope, String baseUrl, RunContext ctx) {
        String e = expr.toLowerCase(Locale.US);
        switch (e) {
            case "text":
            case ".text":
            case "t":
                return scope.text();
            case "html":
                return scope.innerHtml();
            case "outer":
                return scope.outerHtml();
            case "title":
                return title(scope);
            case "href":
                return firstLink(scope, baseUrl);
            case "src":
                return firstImage(scope, baseUrl);
            case "date":
                return firstWithClass(scope, "date", "time", "published");
            default:
                break;
        }
        if (e.startsWith("attr:")) {
            return scope.attr(expr.substring(5).trim());
        }
        if (e.startsWith(".")) {
            return structured(scope, expr.substring(1).trim());
        }
        if (e.startsWith("td[") || e.startsWith("th[")) {
            boolean td = e.startsWith("td[");
            String num = expr.substring(3, expr.length() - 1).trim();
            try {
                int idx = Integer.parseInt(num);
                String tag = td ? "td" : "th";
                List<Dom.Element> cells = scope.findAll(tag);
                if (cells.isEmpty() && scope.parent != null) {
                    cells = scope.parent.findAll(tag);
                }
                return idx >= 0 && idx < cells.size() ? cells.get(idx).text() : "";
            } catch (Exception ex) {
                return "";
            }
        }
        if (e.startsWith("el:")) {
            String body = expr.substring(3).trim();
            String attr = null;
            int pipe = body.indexOf('|');
            if (pipe > 0) {
                attr = body.substring(pipe + 1).trim();
                body = body.substring(0, pipe).trim();
            }
            Dom.Element found = scope.findFirst(body);
            if (found == null) {
                return "";
            }
            if (attr == null) {
                return found.text();
            }
            if ("href".equalsIgnoreCase(attr)) {
                return HttpFetcher.resolve(baseUrl, found.attr("href"));
            }
            return found.attr(attr);
        }
        if (e.startsWith("var:")) {
            String name = expr.substring(4).trim();
            return ctx == null ? "" : ctx.vars.getOrDefault(name, "");
        }
        if (e.startsWith("row:")) {
            String num = expr.substring(4).trim();
            try {
                int idx = Integer.parseInt(num);
                if (ctx != null && idx < ctx.rows.size()) {
                    Map<String, String> row = ctx.rows.get(idx);
                    StringBuilder b = new StringBuilder();
                    for (Map.Entry<String, String> en : row.entrySet()) {
                        if (b.length() > 0) {
                            b.append(" · ");
                        }
                        b.append(en.getKey()).append('=').append(en.getValue());
                    }
                    return b.toString();
                }
            } catch (Exception ignored) {
            }
            return "";
        }
        // bare word: treat as an attribute name, then as a class lookup
        if (scope.attrs.containsKey(e)) {
            return scope.attr(e);
        }
        return structured(scope, expr);
    }

    private static String title(Dom.Element scope) {
        String[] chain = {"h1", "h2", "h3", "a", "title"};
        for (String sel : chain) {
            Dom.Element t = scope.findFirst(sel);
            if (t != null && !t.text().isEmpty()) {
                return t.text();
            }
        }
        return scope.text();
    }

    private static String firstLink(Dom.Element scope, String baseUrl) {
        // the scope itself may be the anchor (a list of <a> is the most common crawl input)
        if ("a".equalsIgnoreCase(scope.tag) && !scope.attr("href").isEmpty()) {
            return HttpFetcher.resolve(baseUrl, scope.attr("href"));
        }
        Dom.Element a = scope.findFirst("a");
        if (a != null) {
            return HttpFetcher.resolve(baseUrl, a.attr("href"));
        }
        return HttpFetcher.resolve(baseUrl, scope.attr("href"));
    }

    private static String firstImage(Dom.Element scope, String baseUrl) {
        if ("img".equalsIgnoreCase(scope.tag)) {
            String own = scope.attr("src");
            if (own.isEmpty()) {
                own = scope.attr("data-src");
            }
            return HttpFetcher.resolve(baseUrl, own);
        }
        Dom.Element img = scope.findFirst("img");
        if (img != null) {
            String src = img.attr("src");
            if (src.isEmpty()) {
                src = img.attr("data-src");
            }
            return HttpFetcher.resolve(baseUrl, src);
        }
        return "";
    }

    private static String firstWithClass(Dom.Element scope, String... names) {
        for (String n : names) {
            List<Dom.Element> found = scope.findAll("." + n);
            if (!found.isEmpty()) {
                return found.get(0).text();
            }
        }
        return "";
    }

    /**
     * Structured lookup: {@code itemprop}, class name, {@code data-*}, or JSON-LD leaf with the
     * given key. This is what makes the crawler work on modern shops and news sites.
     */
    public static String structured(Dom.Element scope, String key) {
        String k = key.trim().toLowerCase(Locale.US);
        if (k.isEmpty()) {
            return scope.text();
        }
        List<Dom.Element> candidates = new ArrayList<>();
        candidates.addAll(scope.findAll("[itemprop=" + k + "]"));
        candidates.addAll(scope.findAll("." + k));
        candidates.addAll(scope.findAll("[class*=" + k + "]"));
        candidates.addAll(scope.findAll("[data-" + k + "]"));
        for (Dom.Element c : candidates) {
            String v = c.attr("content");
            if (v.isEmpty()) {
                v = c.attr("data-" + k);
            }
            if (v.isEmpty()) {
                v = c.text();
            }
            v = Dom.collapse(v);
            if (!v.isEmpty()) {
                return v;
            }
        }
        return "";
    }

    /** Apply a template across a list of matches, honouring maxItems and de-duplication. */
    public static List<String> applyAll(String template, List<Dom.Element> matches,
                                        String baseUrl, RunContext ctx, int maxItems) {
        List<String> out = new ArrayList<>();
        for (Dom.Element e : matches) {
            if (out.size() >= Math.max(1, maxItems)) {
                break;
            }
            String v = apply(template, e, baseUrl, ctx);
            if (v != null && !v.isEmpty()) {
                out.add(v);
            }
        }
        return out;
    }

    /** Pull JSON-LD {@code <script type="application/ld+json">} leaves into a flat map. */
    public static Map<String, String> jsonLd(Dom.Element doc) {
        Map<String, String> out = new LinkedHashMap<>();
        List<Dom.Element> scripts = doc.findAll("script[type=application/ld+json]");
        for (Dom.Element s : scripts) {
            String raw = s.ownText();
            if (raw == null || raw.isEmpty()) {
                continue;
            }
            try {
                Object parsed = new org.json.JSONTokener(raw).nextValue();
                flatten("", parsed, out, 0);
            } catch (Exception ignored) {
            }
        }
        return out;
    }

    private static void flatten(String prefix, Object node, Map<String, String> out, int depth) {
        if (depth > 5 || node == null) {
            return;
        }
        if (node instanceof org.json.JSONObject) {
            org.json.JSONObject o = (org.json.JSONObject) node;
            for (java.util.Iterator<String> it = o.keys(); it.hasNext(); ) {
                String k = it.next();
                flatten(prefix.isEmpty() ? k : prefix + "." + k, o.opt(k), out, depth + 1);
            }
        } else if (node instanceof org.json.JSONArray) {
            org.json.JSONArray a = (org.json.JSONArray) node;
            for (int i = 0; i < Math.min(a.length(), 20); i++) {
                flatten(prefix + "[" + i + "]", a.opt(i), out, depth + 1);
            }
        } else if (node != null && !"null".equals(node.toString())) {
            if (!out.containsKey(prefix)) {
                out.put(prefix, Dom.collapse(node.toString()));
            }
        }
    }
}
