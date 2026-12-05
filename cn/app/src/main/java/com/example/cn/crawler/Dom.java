package com.example.cn.crawler;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * A compact but surprisingly capable HTML5-ish parser and CSS selector engine.
 *
 * <p>Why not Jsoup? The studio must build with the bare Android SDK (the initial project
 * ships no third-party dependencies and the build host may be offline). This parser handles
 * what an on-device crawler actually needs: tolerant tokenisation, implied end tags,
 * implied {@code <tbody>}, raw-text elements, entity decoding, and the CSS subset used by the
 * visual picker: tag / .class / #id / [attr] / [attr=v] / [attr*=v] combinators + a few
 * structural pseudo classes.</p>
 */
public final class Dom {

    // ------------------------------------------------------------------ model

    public static final class Element {
        public final String tag;
        public final Map<String, String> attrs = new LinkedHashMap<>();
        public final List<Element> children = new ArrayList<>();
        public Element parent;
        private String textBuffer;

        Element(String tag, Element parent) {
            this.tag = tag;
            this.parent = parent;
        }

        public String attr(String name) {
            String v = attrs.get(name);
            return v == null ? "" : v;
        }

        public String id() {
            return attr("id");
        }

        public String cls() {
            return attr("class");
        }

        public void appendText(String t) {
            if (t == null || t.isEmpty()) {
                return;
            }
            textBuffer = textBuffer == null ? t : textBuffer + t;
        }

        public String ownText() {
            return textBuffer == null ? "" : textBuffer;
        }

        /** all descendant text, whitespace-collapsed */
        public String text() {
            StringBuilder b = new StringBuilder();
            collect(this, b);
            return collapse(b.toString());
        }

        private static void collect(Element e, StringBuilder b) {
            if (e.textBuffer != null) {
                b.append(e.textBuffer).append(' ');
            }
            for (Element c : e.children) {
                if ("script".equals(c.tag) || "style".equals(c.tag) || "noscript".equals(c.tag)) {
                    continue;
                }
                collect(c, b);
            }
        }

        /** raw inner html (approximation: re-serialised children) */
        public String innerHtml() {
            StringBuilder b = new StringBuilder();
            for (Element c : children) {
                b.append(c.outerHtml());
            }
            return b.toString();
        }

        public String outerHtml() {
            StringBuilder b = new StringBuilder();
            b.append('<').append(tag);
            for (Map.Entry<String, String> e : attrs.entrySet()) {
                b.append(' ').append(e.getKey());
                if (e.getValue() != null && !e.getValue().isEmpty()) {
                    b.append("=\"").append(e.getValue().replace("\"", "&quot;")).append('"');
                }
            }
            b.append('>');
            if (textBuffer != null) {
                b.append(textBuffer);
            }
            for (Element c : children) {
                b.append(c.outerHtml());
            }
            b.append("</").append(tag).append('>');
            return b.toString();
        }

        public List<Element> findAll(String selector) {
            List<Element> out = new ArrayList<>();
            Selector sel = Selector.parse(selector);
            if (sel != null) {
                sel.selectInto(this, out);
            }
            return out;
        }

        public Element findFirst(String selector) {
            List<Element> all = findAll(selector);
            return all.isEmpty() ? null : all.get(0);
        }

        public Element child(String tag) {
            String lower = tag.toLowerCase(Locale.US);
            for (Element c : children) {
                if (c.tag.equals(lower)) {
                    return c;
                }
            }
            return null;
        }

        /** element index among same-tag siblings, 0-based */
        public int childIndexOf(Element child) {
            int i = 0;
            for (Element c : children) {
                if (c == child) {
                    return i;
                }
                i++;
            }
            return -1;
        }

        public List<Element> siblings() {
            return parent == null ? new ArrayList<>() : new ArrayList<>(parent.children);
        }

        public int depth() {
            int d = 0;
            Element p = parent;
            while (p != null) {
                d++;
                p = p.parent;
            }
            return d;
        }

        @Override
        public String toString() {
            return "<" + tag + (id().isEmpty() ? "" : "#" + id())
                    + (cls().isEmpty() ? "" : "." + cls().replace(' ', '.')) + ">";
        }
    }

    // ------------------------------------------------------------------ parser

    private static final Set<String> VOID = new HashSet<>(Arrays.asList(
            "area", "base", "br", "col", "embed", "hr", "img", "input", "link", "meta",
            "param", "source", "track", "wbr"));

    private static final Set<String> RAW_TEXT = new HashSet<>(Arrays.asList(
            "script", "style", "textarea", "title", "noscript", "template", "xmp", "svg"));

    private static final Set<String> AUTO_CLOSE_P = new HashSet<>(Arrays.asList(
            "p", "div", "section", "article", "table", "ul", "ol", "dl", "blockquote",
            "header", "footer", "nav", "form", "h1", "h2", "h3", "h4", "h5", "h6", "pre"));

    private static final Set<String> TABLE_SECTIONS = new HashSet<>(Arrays.asList(
            "thead", "tbody", "tfoot"));

    private Dom() {
    }

    public static Element parse(String html) {
        Element doc = new Element("#document", null);
        Element current = doc;
        if (html == null) {
            return doc;
        }
        int n = html.length();
        int i = 0;
        StringBuilder text = new StringBuilder();
        while (i < n) {
            char c = html.charAt(i);
            if (c == '<') {
                if (html.startsWith("<!--", i)) {
                    int end = html.indexOf("-->", i + 3);
                    i = end < 0 ? n : end + 3;
                    continue;
                }
                if (html.regionMatches(true, i, "<!doctype", 0, 9) || html.startsWith("<![CDATA[", i)) {
                    int end = html.indexOf('>', i);
                    i = end < 0 ? n : end + 1;
                    continue;
                }
                if (i + 1 < n && html.charAt(i + 1) == '/') {
                    int end = html.indexOf('>', i);
                    if (end < 0) {
                        i = n;
                        break;
                    }
                    String name = html.substring(i + 2, end).trim().split("\\s+")[0]
                            .toLowerCase(Locale.US);
                    if (text.length() > 0) {
                        current.appendText(decode(text.toString()));
                        text.setLength(0);
                    }
                    Element t = current;
                    while (t != null && !t.tag.equals(name)) {
                        t = t.parent;
                    }
                    if (t != null && t.parent != null) {
                        current = t.parent;
                    }
                    i = end + 1;
                    continue;
                }
                if (i + 1 < n && Character.isLetter(html.charAt(i + 1))) {
                    // parse start tag
                    int j = i + 1;
                    StringBuilder name = new StringBuilder();
                    while (j < n && !isSpace(html.charAt(j)) && html.charAt(j) != '>' && html.charAt(j) != '/') {
                        name.append(html.charAt(j));
                        j++;
                    }
                    String tag = name.toString().toLowerCase(Locale.US);
                    Map<String, String> attrs = new LinkedHashMap<>();
                    boolean selfClose = false;
                    // attributes
                    while (j < n) {
                        while (j < n && isSpace(html.charAt(j))) {
                            j++;
                        }
                        if (j >= n) {
                            break;
                        }
                        char ch = html.charAt(j);
                        if (ch == '>') {
                            j++;
                            break;
                        }
                        if (ch == '/' && j + 1 < n && html.charAt(j + 1) == '>') {
                            selfClose = true;
                            j += 2;
                            break;
                        }
                        StringBuilder an = new StringBuilder();
                        while (j < n && !isSpace(html.charAt(j)) && html.charAt(j) != '='
                                && html.charAt(j) != '>' && html.charAt(j) != '/') {
                            an.append(html.charAt(j));
                            j++;
                        }
                        if (an.length() == 0) {
                            j++;
                            continue;
                        }
                        while (j < n && isSpace(html.charAt(j))) {
                            j++;
                        }
                        String av = "";
                        if (j < n && html.charAt(j) == '=') {
                            j++;
                            while (j < n && isSpace(html.charAt(j))) {
                                j++;
                            }
                            if (j < n && (html.charAt(j) == '"' || html.charAt(j) == '\'')) {
                                char q = html.charAt(j);
                                j++;
                                StringBuilder vb = new StringBuilder();
                                while (j < n && html.charAt(j) != q) {
                                    vb.append(html.charAt(j));
                                    j++;
                                }
                                j++;
                                av = vb.toString();
                            } else {
                                StringBuilder vb = new StringBuilder();
                                while (j < n && !isSpace(html.charAt(j)) && html.charAt(j) != '>') {
                                    vb.append(html.charAt(j));
                                    j++;
                                }
                                av = vb.toString();
                            }
                        }
                        attrs.put(an.toString().toLowerCase(Locale.US), decode(av));
                    }
                    if (text.length() > 0) {
                        current.appendText(decode(text.toString()));
                        text.setLength(0);
                    }
                    current = openElement(doc, current, tag, attrs, selfClose);
                    if (RAW_TEXT.contains(tag) && !selfClose) {
                        int close = indexOfIgnoreCase(html, "</" + tag, j);
                        if (close < 0) {
                            close = n;
                        }
                        String raw = html.substring(j, close);
                        if (!"script".equals(tag) && !"style".equals(tag)) {
                            current.appendText(decode(raw));
                        } else {
                            current.appendText(raw);
                        }
                        int end = html.indexOf('>', close);
                        i = end < 0 ? n : end + 1;
                        current = current.parent == null ? current : current.parent;
                        continue;
                    }
                    i = j;
                    continue;
                }
                // stray '<'
                text.append(c);
                i++;
                continue;
            }
            text.append(c);
            i++;
        }
        if (text.length() > 0) {
            current.appendText(decode(text.toString()));
        }
        normalize(doc);
        return doc;
    }

    private static boolean isSpace(char c) {
        return c == ' ' || c == '\n' || c == '\t' || c == '\r' || c == '\f';
    }

    private static int indexOfIgnoreCase(String s, String needle, int from) {
        for (int i = from; i + needle.length() <= s.length(); i++) {
            if (s.regionMatches(true, i, needle, 0, needle.length())) {
                return i;
            }
        }
        return -1;
    }

    private static Element openElement(Element doc, Element current, String tag,
                                       Map<String, String> attrs, boolean selfClose) {
        Element parent = current;
        // ---- implied end tags (a pragmatic subset)
        if (AUTO_CLOSE_P.contains(tag) || tag.equals("li") || tag.equals("tr")
                || tag.equals("td") || tag.equals("th") || tag.equals("option")) {
            while (parent != null && parent != doc) {
                String pt = parent.tag;
                boolean close = false;
                if (tag.equals("li") && pt.equals("li")) {
                    close = true;
                } else if (tag.equals("td") && (pt.equals("td") || pt.equals("th"))) {
                    close = true;
                } else if (tag.equals("th") && (pt.equals("td") || pt.equals("th"))) {
                    close = true;
                } else if (tag.equals("tr") && (pt.equals("tr") || pt.equals("td") || pt.equals("th"))) {
                    close = true;
                } else if (tag.equals("option") && pt.equals("option")) {
                    close = true;
                } else if (AUTO_CLOSE_P.contains(tag) && pt.equals("p")) {
                    close = true;
                }
                if (!close) {
                    break;
                }
                parent = parent.parent;
            }
        }
        // implied tbody for table cells
        if ((tag.equals("tr") || tag.equals("td") || tag.equals("th"))
                && parent != null && parent.tag.equals("table")) {
            Element tbody = new Element("tbody", parent);
            parent.children.add(tbody);
            parent = tbody;
        }
        if ((tag.equals("tr") || tag.equals("td") || tag.equals("th"))
                && parent != null && TABLE_SECTIONS.contains(parent.tag)
                && !parent.children.isEmpty()) {
            // keep rows inside the same section
        }
        Element el = new Element(tag, parent);
        el.attrs.putAll(attrs);
        parent.children.add(el);
        if (selfClose || VOID.contains(tag)) {
            return parent;
        }
        return el;
    }

    private static void normalize(Element doc) {
        // nothing structural needed: selectors work on the raw tree
    }

    private static final String[][] ENTITIES = {
            {"&nbsp;", " "}, {"&amp;", "&"}, {"&lt;", "<"}, {"&gt;", ">"}, {"&quot;", "\""},
            {"&#39;", "'"}, {"&apos;", "'"}, {"&mdash;", "—"}, {"&ndash;", "–"},
            {"&hellip;", "…"}, {"&rsquo;", "’"}, {"&lsquo;", "‘"}, {"&ldquo;", "“"},
            {"&rdquo;", "”"}, {"&middot;", "·"}, {"&copy;", "©"}, {"&reg;", "®"},
            {"&trade;", "™"}, {"&bull;", "•"}, {"&euro;", "€"}, {"&pound;", "£"},
            {"&times;", "×"}, {"&deg;", "°"}, {"&laquo;", "«"}, {"&raquo;", "»"},
    };

    public static String decode(String s) {
        if (s == null || s.indexOf('&') < 0) {
            return s == null ? "" : s;
        }
        String out = s;
        for (String[] e : ENTITIES) {
            if (out.contains(e[0])) {
                out = out.replace(e[0], e[1]);
            }
        }
        // numeric entities
        int idx;
        while ((idx = out.indexOf("&#")) >= 0) {
            int semi = out.indexOf(';', idx);
            if (semi < 0) {
                break;
            }
            String num = out.substring(idx + 2, semi);
            try {
                int cp;
                if (num.startsWith("x") || num.startsWith("X")) {
                    cp = Integer.parseInt(num.substring(1), 16);
                } else {
                    cp = Integer.parseInt(num);
                }
                out = out.substring(0, idx) + new String(Character.toChars(cp)) + out.substring(semi + 1);
            } catch (Exception ex) {
                break;
            }
        }
        return out;
    }

    public static String collapse(String s) {
        if (s == null) {
            return "";
        }
        StringBuilder b = new StringBuilder(s.length());
        boolean space = true;
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c == ' ' || c == '\n' || c == '\t' || c == '\r' || c == '\u00A0') {
                if (!space) {
                    b.append(' ');
                    space = true;
                }
            } else {
                b.append(c);
                space = false;
            }
        }
        String out = b.toString().trim();
        return out;
    }

    // ------------------------------------------------------------------ selectors

    /** Parsed CSS selector: a comma-list of descendant-combinator chains. */
    public static final class Selector {
        private final List<List<Step>> chains = new ArrayList<>();

        private static final class Step {
            String tag;
            String id;
            final List<String> classes = new ArrayList<>();
            final List<String[]> attrs = new ArrayList<>(); // {name, op, value}
            int nthChild = -1;      // 1-based, -1 = no constraint
            int nthOfType = -1;     // 1-based, index among same-tag siblings
            int nthLast = -1;
            boolean nthLastOfType;  // true for :nth-last-of-type (same-tag siblings)
            boolean firstChild;
            String notClass;
            boolean childCombinator; // true => must be direct child of previous step
        }

        public static Selector parse(String css) {
            if (css == null || css.trim().isEmpty()) {
                return null;
            }
            Selector sel = new Selector();
            for (String part : splitTopLevel(css, ',')) {
                List<Step> chain = parseChain(part.trim());
                if (!chain.isEmpty()) {
                    sel.chains.add(chain);
                }
            }
            return sel.chains.isEmpty() ? null : sel;
        }

        private static List<String> splitTopLevel(String s, char sep) {
            List<String> out = new ArrayList<>();
            int depth = 0;
            StringBuilder cur = new StringBuilder();
            for (int i = 0; i < s.length(); i++) {
                char c = s.charAt(i);
                if (c == '(' || c == '[') {
                    depth++;
                } else if (c == ')' || c == ']') {
                    depth--;
                }
                if (c == sep && depth == 0) {
                    out.add(cur.toString());
                    cur.setLength(0);
                } else {
                    cur.append(c);
                }
            }
            if (cur.length() > 0) {
                out.add(cur.toString());
            }
            return out;
        }

        private static List<Step> parseChain(String s) {
            List<Step> steps = new ArrayList<>();
            int i = 0;
            boolean child = false;
            while (i < s.length()) {
                char c = s.charAt(i);
                if (isSpace(c)) {
                    i++;
                    continue;
                }
                if (c == '>') {
                    child = true;
                    i++;
                    continue;
                }
                if (c == '+' || c == '~') {
                    // sibling combinators degrade to descendant for tolerance
                    i++;
                    continue;
                }
                Step step = new Step();
                step.childCombinator = child && !steps.isEmpty();
                child = false;
                int start = i;
                // tag
                StringBuilder tag = new StringBuilder();
                while (i < s.length() && (Character.isLetterOrDigit(s.charAt(i)) || s.charAt(i) == '-'
                        || s.charAt(i) == '*' || s.charAt(i) == '_')) {
                    tag.append(s.charAt(i));
                    i++;
                }
                String t = tag.toString();
                if (!t.isEmpty() && !"*".equals(t)) {
                    step.tag = t.toLowerCase(Locale.US);
                }
                // class / id / attr / pseudo
                while (i < s.length()) {
                    char ch = s.charAt(i);
                    if (ch == '.') {
                        i++;
                        StringBuilder cls = new StringBuilder();
                        while (i < s.length() && (Character.isLetterOrDigit(s.charAt(i))
                                || s.charAt(i) == '-' || s.charAt(i) == '_')) {
                            cls.append(s.charAt(i));
                            i++;
                        }
                        if (cls.length() > 0) {
                            step.classes.add(cls.toString());
                        }
                    } else if (ch == '#') {
                        i++;
                        StringBuilder id = new StringBuilder();
                        while (i < s.length() && (Character.isLetterOrDigit(s.charAt(i))
                                || s.charAt(i) == '-' || s.charAt(i) == '_')) {
                            id.append(s.charAt(i));
                            i++;
                        }
                        step.id = id.toString();
                    } else if (ch == '[') {
                        int close = s.indexOf(']', i);
                        if (close < 0) {
                            break;
                        }
                        String body = s.substring(i + 1, close).trim();
                        i = close + 1;
                        String op = null;
                        String name;
                        String value = "";
                        int eq = body.indexOf('=');
                        if (eq > 0) {
                            int opStart = eq - 1;
                            if (opStart >= 0 && (body.charAt(opStart) == '~' || body.charAt(opStart) == '^'
                                    || body.charAt(opStart) == '$' || body.charAt(opStart) == '*'
                                    || body.charAt(opStart) == '|')) {
                                op = body.charAt(opStart) + "=";
                                name = body.substring(0, opStart).trim();
                            } else {
                                op = "=";
                                name = body.substring(0, eq).trim();
                            }
                            value = body.substring(eq + 1).trim();
                            value = value.replace("\"", "").replace("'", "");
                        } else {
                            name = body.trim();
                        }
                        step.attrs.add(new String[]{name.toLowerCase(Locale.US), op, value});
                    } else if (ch == ':') {
                        i++;
                        StringBuilder pseudo = new StringBuilder();
                        // hyphens are part of every pseudo name we accept (nth-of-type,
                        // nth-last-of-type, first-child); consuming only letters would leave
                        // the scanner parked on '-' and loop forever
                        while (i < s.length() && (Character.isLetterOrDigit(s.charAt(i))
                                || s.charAt(i) == '-' || s.charAt(i) == '_')) {
                            pseudo.append(s.charAt(i));
                            i++;
                        }
                        String p = pseudo.toString().toLowerCase(Locale.US);
                        if (i < s.length() && s.charAt(i) == '(') {
                            int close = s.indexOf(')', i);
                            String arg = close < 0 ? "" : s.substring(i + 1, close);
                            i = close < 0 ? s.length() : close + 1;
                            if ("nth-child".equals(p)) {
                                try {
                                    step.nthChild = Integer.parseInt(arg.trim());
                                } catch (Exception ignored) {
                                }
                            } else if ("nth-of-type".equals(p)) {
                                try {
                                    step.nthOfType = Integer.parseInt(arg.trim());
                                } catch (Exception ignored) {
                                }
                            } else if ("nth-last-of-type".equals(p)) {
                                try {
                                    step.nthLast = Integer.parseInt(arg.trim());
                                    step.nthLastOfType = true;
                                } catch (Exception ignored) {
                                }
                            } else if ("nth-last-child".equals(p)) {
                                try {
                                    step.nthLast = Integer.parseInt(arg.trim());
                                } catch (Exception ignored) {
                                }
                            } else if ("not".equals(p)) {
                                String inner = arg.trim();
                                if (inner.startsWith(".")) {
                                    step.notClass = inner.substring(1);
                                }
                            }
                        } else if ("first-child".equals(p)) {
                            step.firstChild = true;
                        }
                    } else {
                        break;
                    }
                }
                if (i == start) {
                    i++;
                }
                steps.add(step);
            }
            return steps;
        }

        private static boolean isSpace(char c) {
            return c == ' ' || c == '\n' || c == '\t' || c == '\r';
        }

        public void selectInto(Element root, List<Element> out) {
            for (List<Step> chain : chains) {
                List<Element> candidates = new ArrayList<>();
                collectAll(root, candidates);
                for (Element e : candidates) {
                    if (matchesChain(e, chain, chain.size() - 1)) {
                        if (!out.contains(e)) {
                            out.add(e);
                        }
                    }
                }
            }
            sortDocumentOrder(out);
        }

        private static void collectAll(Element e, List<Element> out) {
            for (Element c : e.children) {
                out.add(c);
                collectAll(c, out);
            }
        }

        private static void sortDocumentOrder(List<Element> list) {
            // document order == order of discovery; we rely on collectAll order and
            // chains processed in author order, so a stable index map is enough
            final Map<Element, Integer> idx = new java.util.IdentityHashMap<>();
            int i = 0;
            for (Element e : list) {
                idx.put(e, i++);
            }
            list.sort((a, b) -> Integer.compare(idx.get(a) == null ? 0 : idx.get(a),
                    idx.get(b) == null ? 0 : idx.get(b)));
        }

        private static boolean matchesChain(Element e, List<Step> chain, int stepIndex) {
            if (stepIndex < 0) {
                return true;
            }
            Step step = chain.get(stepIndex);
            if (!matches(e, step)) {
                return false;
            }
            if (stepIndex == 0) {
                return true;
            }
            Step prev = chain.get(stepIndex - 1);
            if (step.childCombinator) {
                Element p = e.parent;
                return p != null && p.tag != null && !"#document".equals(p.tag)
                        && matches(p, prev) && matchesChain(p, chain, stepIndex - 1);
            }
            Element p = e.parent;
            while (p != null && !"#document".equals(p.tag)) {
                if (matches(p, prev) && matchesChain(p, chain, stepIndex - 1)) {
                    return true;
                }
                p = p.parent;
            }
            return false;
        }

        private static boolean matches(Element e, Step s) {
            if (s.tag != null && !s.tag.equals(e.tag)) {
                return false;
            }
            if (s.id != null && !s.id.equals(e.id())) {
                return false;
            }
            if (!s.classes.isEmpty()) {
                String cls = e.cls();
                if (cls.isEmpty()) {
                    return false;
                }
                Set<String> have = new HashSet<>(Arrays.asList(cls.trim().split("\\s+")));
                for (String want : s.classes) {
                    if (!have.contains(want)) {
                        return false;
                    }
                }
            }
            for (String[] a : s.attrs) {
                String have = e.attr(a[0]);
                if (a[1] == null) {
                    if (!e.attrs.containsKey(a[0])) {
                        return false;
                    }
                    continue;
                }
                String want = a[2];
                switch (a[1]) {
                    case "=":
                        if (!have.equals(want)) {
                            return false;
                        }
                        break;
                    case "*=":
                        if (!have.contains(want)) {
                            return false;
                        }
                        break;
                    case "^=":
                        if (!have.startsWith(want)) {
                            return false;
                        }
                        break;
                    case "$=":
                        if (!have.endsWith(want)) {
                            return false;
                        }
                        break;
                    case "~=":
                        if (!Arrays.asList(have.split("\\s+")).contains(want)) {
                            return false;
                        }
                        break;
                    default:
                        break;
                }
            }
            if (s.firstChild) {
                Element p = e.parent;
                if (p == null || p.children.indexOf(e) != 0) {
                    return false;
                }
            }
            if (s.nthChild > 0) {
                Element p = e.parent;
                if (p == null || p.children.indexOf(e) != s.nthChild - 1) {
                    return false;
                }
            }
            if (s.nthOfType > 0) {
                Element p = e.parent;
                if (p == null) {
                    return false;
                }
                int seen = 0;
                boolean typed = s.tag != null && !s.tag.isEmpty();
                for (Element sibling : p.children) {
                    if (!typed || sibling.tag.equalsIgnoreCase(s.tag)) {
                        seen++;
                        if (sibling == e) {
                            break;
                        }
                    }
                }
                if (seen != s.nthOfType) {
                    return false;
                }
            }
            if (s.nthLast > 0) {
                Element p = e.parent;
                if (p == null) {
                    return false;
                }
                if (s.nthLastOfType && s.tag != null) {
                    // count trailing same-tag siblings, like the css pseudo-class does
                    int seen = 0;
                    for (int i = p.children.size() - 1; i >= 0; i--) {
                        Element sib = p.children.get(i);
                        if (sib.tag.equals(e.tag)) {
                            seen++;
                            if (sib == e) {
                                break;
                            }
                        }
                    }
                    if (seen != s.nthLast) {
                        return false;
                    }
                } else if (p.children.size() - p.children.indexOf(e) != s.nthLast) {
                    return false;
                }
            }
            if (s.notClass != null) {
                Set<String> have = new HashSet<>(Arrays.asList(e.cls().trim().split("\\s+")));
                if (have.contains(s.notClass)) {
                    return false;
                }
            }
            return true;
        }
    }

    /** Find the best container element for a tap coordinate using bounding-box data from JS. */
    public static String cssPath(Element e) {
        if (e == null || e.tag == null || "#document".equals(e.tag)) {
            return "body";
        }
        if (!e.id().isEmpty()) {
            return e.tag + "#" + e.id();
        }
        String cls = e.cls().trim();
        if (!cls.isEmpty()) {
            String first = cls.split("\\s+")[0];
            if (first.length() > 0 && !first.startsWith("hover") && !first.startsWith("active")) {
                return e.tag + "." + first;
            }
        }
        return e.tag;
    }
}
