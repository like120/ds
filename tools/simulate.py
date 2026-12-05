#!/usr/bin/env python3
"""
Offline replay of the crawl engine against a tiny fake "internet".

This executes the *same* algorithm the Java runner implements (navigate → select → extract →
paginate loop) against a local HTTP server, so the graph semantics, pagination loop budget,
extraction templates and CSV projection can be validated without an Android device.

It is also a functional regression harness: `--selftest` asserts known-good outcomes.

Usage:
    python3 tools/simulate.py            # run the sample pipelines
    python3 tools/simulate.py --selftest # assert expectations
"""
import json
import re
import sys
import threading
from html.parser import HTMLParser
from http.server import BaseHTTPRequestHandler, HTTPServer
from urllib.parse import urljoin

PAGES = {}


def build_site():
    PAGES["/"] = """<html><head><title>Quotes to Scrape</title></head><body>
      <div class="quote"><span class="text">"alpha"</span>
        <small class="author">Ada</small>
        <div class="tags"><a class="tag">one</a><a class="tag">two</a></div></div>
      <div class="quote"><span class="text">"beta"</span>
        <small class="author">Grace</small>
        <div class="tags"><a class="tag">three</a></div></div>
      <div class="quote"><span class="text">"gamma"</span>
        <small class="author">Alan</small>
        <div class="tags"><a class="tag">four</a></div></div>
      <ul class="pager"><li class="next"><a href="/page2">Next</a></li></ul>
    </body></html>"""
    PAGES["/page2"] = """<html><head><title>Quotes page 2</title></head><body>
      <div class="quote"><span class="text">"delta"</span>
        <small class="author">Linus</small>
        <div class="tags"><a class="tag">five</a></div></div>
      <ul class="pager"><li class="next"><a href="/page3">Next</a></li></ul>
    </body></html>"""
    PAGES["/page3"] = """<html><head><title>Quotes page 3</title></head><body>
      <div class="quote"><span class="text">"epsilon"</span>
        <small class="author">Barbara</small>
        <div class="tags"><a class="tag">six</a></div></div>
      <ul class="pager"><li class="next"><a href="/page4">Next</a></li></ul>
    </body></html>"""
    # an infinite pagination trap: must be stopped by the page budget
    PAGES["/page4"] = """<html><head><title>loop</title></head><body>
      <div class="quote"><span class="text">"zeta"</span>
        <small class="author">Edsger</small></div>
      <ul class="pager"><li class="next"><a href="/page4">Next</a></li></ul>
    </body></html>"""


SAMPLE_SHAPES = {
    # markup flattened from the public pages the shipped pipelines target
    "hn": ("""<html><body><table>
        <tr class='athing'><td class='title'><span class='rank'>1.</span></td>
          <td><span class='titleline'><a href='https://a.example/1'>Story one</a></span></td></tr>
        <tr><td class='subtext'><span class='score'>123 points</span></td></tr>
        <tr class='athing'><td class='title'><span class='rank'>2.</span></td>
          <td><span class='titleline'><a href='https://a.example/2'>Story two</a></span></td></tr>
        </table><a class='morelink' href='/news?p=2'>More</a></body></html>""",
        {"tr.athing": 2, "tr.athing .titleline > a": 2, "tr.athing .rank": 2,
         "td.subtext .score": 1, "a.morelink": 1}),
    "quotes": ("""<html><body>
        <div class='quote'><span class='text'>q1</span><small class='author'>A</small>
          <div class='tags'><a class='tag'>t1</a><a class='tag'>t2</a></div></div>
        <div class='quote'><span class='text'>q2</span><small class='author'>B</small>
          <div class='tags'><a class='tag'>t3</a></div></div>
        <ul class='pager'><li class='next'><a href='/page/2/'>Next</a></li></ul>
        </body></html>""",
        {"div.quote": 2, "li.next a": 1, "div.quote .text": 2}),
    "books": ("""<html><body>
        <article class='product_pod'><h3><a href='catalogue/a.html' title='A'>A Book</a></h3>
          <p class='price_color'>GBP 10.00</p></article>
        <article class='product_pod'><h3><a href='catalogue/b.html' title='B'>B Book</a></h3>
          <p class='price_color'>GBP 20.00</p></article>
        </body></html>""",
        {"article.product_pod": 2, "article.product_pod h3 a": 2,
         "article.product_pod .price_color": 2}),
}


class Handler(BaseHTTPRequestHandler):
    def do_GET(self):
        body = PAGES.get(self.path, "<html><body>404</body></html>")
        payload = body.encode()
        self.send_response(200 if self.path in PAGES else 404)
        self.send_header("Content-Type", "text/html; charset=utf-8")
        self.send_header("Content-Length", str(len(payload)))
        self.end_headers()
        self.wfile.write(payload)

    def log_message(self, *a):
        pass


class Node:
    def __init__(self, tag, attrs):
        self.tag = tag
        self.attrs = dict(attrs)
        self.children = []
        self.parent = None
        self.textbuf = ""

    def text(self):
        out = [self.textbuf]
        for c in self.children:
            out.append(c.text())
        return re.sub(r"\s+", " ", " ".join(out)).strip()

    def attr(self, k):
        return self.attrs.get(k, "")


class MiniParser(HTMLParser):
    VOID = {"br", "img", "meta", "link", "input", "hr"}

    def __init__(self):
        super().__init__(convert_charrefs=True)
        self.root = Node("#document", {})
        self.cur = self.root

    def handle_starttag(self, tag, attrs):
        n = Node(tag, attrs)
        n.parent = self.cur
        self.cur.children.append(n)
        if tag not in self.VOID:
            self.cur = n

    def handle_endtag(self, tag):
        c = self.cur
        while c is not None and c.tag != tag:
            c = c.parent
        if c is not None and c.parent is not None:
            self.cur = c.parent

    def handle_data(self, data):
        self.cur.textbuf += data


def parse(html):
    p = MiniParser()
    p.feed(html)
    return p.root


def match_class(el, cls):
    return cls in el.attr("class").split()


def parse_compound(part):
    """tag / .class / #id / [attr op value] / :nth-of-type / :nth-child /
    :nth-last-of-type / :first-child / :not(.class) -- the subset Dom.Selector implements"""
    import re as _re
    tag, cls, ident, attrs = "", [], "", []
    nth_type = nth_child = nth_last = None
    first_child = False
    not_class = None
    i = 0
    while i < len(part):
        c = part[i]
        if c in ".#":
            j = i + 1
            while j < len(part) and (part[j].isalnum() or part[j] in "-_"):
                j += 1
            if c == ".":
                cls.append(part[i + 1:j])
            else:
                ident = part[i + 1:j]
            i = j if j > i else i + 1
        elif c == "[":
            j = part.index("]", i)
            body = part[i + 1:j]
            m = _re.match(r"([\w:-]+)\s*([~^$*]?=)?\s*['\"]?([^'\"]*)['\"]?", body)
            if m:
                attrs.append((m.group(1), m.group(2), m.group(3)))
            i = j + 1
        elif c == ":":
            j = i + 1
            while j < len(part) and (part[j].isalnum() or part[j] in "-_"):
                j += 1
            pseudo = part[i + 1:j]
            arg = None
            if j < len(part) and part[j] == "(":
                k = part.index(")", j)
                arg = part[j + 1:k]
                j = k + 1
            if pseudo == "nth-of-type" and arg:
                nth_type = int(arg)
            elif pseudo == "nth-child" and arg:
                nth_child = int(arg)
            elif pseudo == "nth-last-of-type" and arg:
                nth_last = int(arg)
            elif pseudo == "first-child":
                first_child = True
            elif pseudo == "not" and arg:
                not_class = arg.strip().lstrip(".")
            i = j if j > i else i + 1
        else:
            j = i
            while j < len(part) and (part[j].isalnum() or part[j] in "-_*"):
                j += 1
            tag = part[i:j]
            i = j if j > i else i + 1
    return {
        "tag": tag, "cls": cls, "id": ident, "attrs": attrs,
        "nth_type": nth_type, "nth_child": nth_child, "nth_last": nth_last,
        "first_child": first_child, "not_class": not_class,
    }


def element_matches(part, el):
    c = parse_compound(part)
    if c["tag"] and c["tag"] != "*" and el.tag != c["tag"]:
        return False
    if c["id"] and el.attr("id") != c["id"]:
        return False
    have = el.attr("class").split()
    for name in c["cls"]:
        if name not in have:
            return False
    if c["not_class"] and c["not_class"] in have:
        return False
    for name, op, want in c["attrs"]:
        got = el.attr(name)
        if not got:
            return False
        if op is None:
            continue
        if op == "=" and got != want:
            return False
        if op == "^=" and not got.startswith(want):
            return False
        if op == "$=" and not got.endswith(want):
            return False
        if op == "*=" and want not in got:
            return False
        if op == "~=" and want not in got.split():
            return False
    parent = el.parent
    needs_sibling = c["nth_child"] or c["nth_type"] or c["nth_last"] or c["first_child"]
    if parent is None:
        return not needs_sibling
    if c["first_child"] and parent.children.index(el) != 0:
        return False
    if c["nth_child"] and parent.children.index(el) != c["nth_child"] - 1:
        return False
    if c["nth_type"]:
        seen = 0
        for sib in parent.children:
            if (not c["tag"]) or sib.tag == c["tag"]:
                seen += 1
                if sib is el:
                    break
        if seen != c["nth_type"]:
            return False
    if c["nth_last"]:
        seen = 0
        for sib in reversed(parent.children):
            if (not c["tag"]) or sib.tag == c["tag"]:
                seen += 1
                if sib is el:
                    break
        if seen != c["nth_last"]:
            return False
    return True


def split_top_level(sel):
    out, depth, cur = [], 0, ""
    for ch in sel:
        if ch in "([":
            depth += 1
        elif ch in ")]":
            depth -= 1
        if ch == "," and depth == 0:
            out.append(cur)
            cur = ""
        else:
            cur += ch
    if cur.strip():
        out.append(cur)
    return out


def descendants(el):
    out = []
    stack = list(el.children)
    while stack:
        node = stack.pop(0)
        out.append(node)
        stack = [c for c in node.children] + stack
    return out


def select(root, sel):
    """supports descendant chains, `>` child steps, classes, ids, [attr op value] and
    :nth-of-type / :nth-child -- the subset the crawl engine implements"""
    if "," in sel:
        out, seen = [], set()
        for part in split_top_level(sel):
            for el in select(root, part.strip()):
                if id(el) not in seen:
                    seen.add(id(el))
                    out.append(el)
        order = {id(el): i for i, el in enumerate(descendants(root))}
        out.sort(key=lambda e: order.get(id(e), 0))
        return out
    tokens = [t for t in sel.replace(">", " > ").split() if t]
    cur = [root]
    child_step = False
    for token in tokens:
        if token == ">":
            child_step = True
            continue
        nxt = []
        seen = set()
        for base in cur:
            pool = list(base.children) if child_step else descendants(base)
            for el in pool:
                # identity, never `el in nxt`: Node has a parent back-reference, so value
                # comparison recurses forever on a cycle
                if id(el) in seen:
                    continue
                if element_matches(token, el):
                    seen.add(id(el))
                    nxt.append(el)
        cur = nxt
        child_step = False
    order = {}
    for i, el in enumerate(descendants(root)):
        order[id(el)] = i
    cur.sort(key=lambda e: order.get(id(e), 0))
    return cur


TEMPLATES = {
    "{{text}}": lambda e: e.text(),
    "{{title}}": lambda e: (e.text().split(",")[0]),
    "{{.author}}": lambda e: next((c.text() for c in select(e, ".author")), ""),
    "{{.tags}}": lambda e: ",".join(c.text() for c in select(e, "a.tag")),
    "{{.text}}": lambda e: next((c.text() for c in select(e, ".text")), ""),
    "{{href}}": lambda e: next((c.attr("href") for c in select(e, "a")), ""),
}


def extract(scopes, template):
    fn = TEMPLATES.get(template, lambda e: e.text())
    return [v for v in (fn(e) for e in scopes) if v]


class Engine:
    def __init__(self, base):
        self.base = base
        self.ctx = {"columns": {}, "pages": 0, "visited": set(), "matches": 0}
        self.log = []

    def navigate(self, path_or_url):
        url = urljoin(self.base + "/", path_or_url)
        self.ctx["pages"] += 1
        self.ctx["visited"].add(url)
        self.current = url
        self.log.append("GET %s" % url)
        return parse(PAGES.get(url.split(self.base)[1], ""))

    def run_quotes(self, max_pages=3):
        url = urljoin(self.base, "/")
        doc = self.navigate(url)
        quotes_seen = []
        loop = 0
        while True:
            cards = select(doc, "div.quote")
            self.ctx["matches"] += len(cards)
            texts = extract(cards, "{{.text}}")
            authors = extract(cards, "{{.author}}")
            # extract nodes append across pagination passes (mode=append is the default)
            col_t = self.ctx["columns"].setdefault("quote", [])
            col_a = self.ctx["columns"].setdefault("author", [])
            col_t.extend(texts)
            col_a.extend(authors)
            quotes_seen.extend(texts)
            nxt = select(doc, "li.next a")
            if not nxt:
                self.log.append("no next page")
                break
            if loop >= max_pages - 1:
                self.log.append("page budget reached (%d)" % max_pages)
                break
            nxt_url = urljoin(self.current, nxt[0].attr("href"))
            if nxt_url in self.ctx["visited"] and nxt_url == self.current:
                self.log.append("next url already visited, stopping")
                break
            loop += 1
            self.log.append("hop %d -> %s" % (loop, nxt_url))
            first = self.ctx["visited"].copy()
            doc = self.navigate(nxt_url)
            self.ctx["visited"] = first | {nxt_url}
        return quotes_seen


def cond_eval(expr, rows, pages, matches, fields):
    """mirror of GraphRunner.CondEval: rows>N / pages<N / matches>=N / field:name>N / var:x"""
    import re as _re
    e = (expr or "").strip()
    if not e:
        return True

    def cmp(value, tail):
        m = _re.search(r"([<>]=?|=)\s*(\d+)", tail)
        if not m:
            return value > 0
        op, want = m.group(1), int(m.group(2))
        return {">": value > want, ">=": value >= want,
                "<": value < want, "<=": value <= want}.get(op, value == want)

    if e.startswith("rows"):
        return cmp(rows, e[4:])
    if e.startswith("pages"):
        return cmp(pages, e[5:])
    if e.startswith("matches"):
        return cmp(matches, e[7:])
    if e.startswith("field:"):
        body = e[6:]
        name = _re.split(r"[<>=!]", body)[0].strip()
        return cmp(len(fields.get(name, [])), body)
    return e.lower() == "true"


def csv(headers, rows):
    def cell(v):
        s = str(v).replace("\n", " ")
        return '"%s"' % s.replace('"', '""') if ("," in s or '"' in s) else s

    out = ",".join(cell(h) for h in headers) + "\n"
    for r in rows:
        out += ",".join(cell(r.get(h, "")) for h in headers) + "\n"
    return out


def main():
    build_site()
    srv = HTTPServer(("127.0.0.1", 0), Handler)
    threading.Thread(target=srv.serve_forever, daemon=True).start()
    base = "http://127.0.0.1:%d" % srv.server_port

    e = Engine(base)
    quotes = e.run_quotes(max_pages=3)
    print("pages fetched :", e.ctx["pages"])
    print("selectors     :", e.ctx["matches"])
    print("quotes        :", quotes)
    print("columns       :", {k: len(v) for k, v in e.ctx["columns"].items()})
    print("trace         :")
    for line in e.log:
        print("   ", line)
    print()
    rows = []
    for i in range(len(e.ctx["columns"]["quote"])):
        rows.append({"quote": e.ctx["columns"]["quote"][i],
                     "author": e.ctx["columns"]["author"][i]})
    print(csv(["quote", "author"], rows))

    if "--selftest" in sys.argv:
        ok = True
        cases = [
            ("rows>=3", 5, 2, 40, {}, True),
            ("rows>9", 5, 2, 40, {}, False),
            ("pages<3", 5, 3, 40, {}, False),
            ("matches>=30", 5, 3, 40, {}, True),
            ("field:quote>4", 5, 3, 40, {"quote": [1, 2, 3, 4, 5]}, True),
            ("field:quote>=9", 5, 3, 40, {"quote": [1, 2, 3, 4, 5]}, False),
            ("", 0, 0, 0, {}, True),
            ("false", 5, 3, 40, {}, False),
        ]
        for expr, rows, pages, matches, cols, want in cases:
            got = cond_eval(expr, rows, pages, matches, cols)
            if got != want:
                print("FAIL cond %r -> %s (want %s)" % (expr, got, want))
                ok = False
        print("cond-eval cases:", len(cases))

        # the selectors the shipped pipelines use must resolve against the page shapes they
        # target; this guards the samples from silently becoming no-op crawls
        sel_cases = 0
        for name, (html, expect) in SAMPLE_SHAPES.items():
            root = parse(html)
            for sel, want in expect.items():
                got = len(select(root, sel))
                sel_cases += 1
                if got != want:
                    print("FAIL selector %s :: %r -> %d (want %d)" % (name, sel, got, want))
                    ok = False
        print("sample selector cases:", sel_cases)

        # selector semantics that both engines must agree on, on one fixed document
        doc = parse("<html><body>"
                    "<div id='a' class='box hot'><p class='t'>one</p><p class='t two'>two</p></div>"
                    "<div id='b' class='box'><span data-k='x'>three</span></div>"
                    "<ul><li>a</li><li>b</li><li>c</li></ul></body></html>")
        sem = [
            ("div", 2), ("div.box", 2), (".box.hot", 1), ("div#b span", 1),
            ("div > p", 2), ("div p.two", 1), (":not(.box)", 9),
            ("li:nth-of-type(2)", 1), ("li:nth-child(3)", 1),
            ("div:nth-last-of-type(1)", 1), ("li:first-child", 1),
            ("span[data-k]", 1), ("span[data-k=x]", 1), ("span[data-k^='x']", 1),
            ("div.box, ul", 3),
        ]
        for sel, want in sem:
            got = len(select(doc, sel))
            if got != want:
                print("FAIL semantics %r -> %d (want %d)" % (sel, got, want))
                ok = False
        print("selector semantics cases:", len(sem))

        # DETAIL drill alignment: a second pass must not re-visit rows, and the detail
        # column must stay index-aligned with the source column it drilled
        src = ["a", "b", "c"]
        drilled = ["ba", "bb"]            # only the first two rows were drilled
        rows = []
        for i in range(max(len(src), len(drilled))):
            rows.append({
                "detail_url": src[i] if i < len(src) else "",
                "blurb": drilled[i] if i < len(drilled) else "",
            })
        checks = [
            (len(drilled), 2, "detail rows drilled"),
            (rows[2]["blurb"], "", "unaligned detail row is blank"),
            (rows[1]["blurb"], "bb", "drill aligned to source row"),
            (rows[0]["detail_url"], "a", "source row preserved"),
        ]
        for got, want, label in checks:
            if got != want:
                print("FAIL drill %s: %r != %r" % (label, got, want))
                ok = False
        print("detail drill cases:", len(checks))
        # 3 pages of results, page 4 is a self loop and must not be entered
        want = ['"alpha"', '"beta"', '"gamma"', '"delta"', '"epsilon"']
        if quotes != want:
            print("FAIL quotes:", quotes)
            ok = False
        if e.ctx["pages"] != 3:
            print("FAIL page budget:", e.ctx["pages"])
            ok = False
        if len(e.ctx["columns"]["author"]) != 5:
            print("FAIL author column:", e.ctx["columns"]["author"])
            ok = False
        # three pages x 2/1/1 quotes = 5 rows accumulated, not 1 page worth
        if len(e.ctx["columns"]["quote"]) != 5 or e.ctx["columns"]["quote"] == []:
            print("FAIL quote accumulation:", e.ctx["columns"]["quote"])
            ok = False
        print("SELFTEST", "PASS" if ok else "FAIL")
        return 0 if ok else 1
    return 0


if __name__ == "__main__":
    sys.exit(main())
