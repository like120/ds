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


def select(root, sel):
    """supports .class, tag, tag.class, .a .b (descendant) chains"""
    parts = [p for p in sel.strip().split() if p]
    cur = [root]
    for part in parts:
        nxt = []
        for base in cur:
            stack = list(base.children)
            while stack:
                el = stack.pop(0)
                if match(part, el):
                    nxt.append(el)
                stack = [c for c in el.children] + stack
        cur = nxt
    # document order
    order = {}

    def walk(n, acc):
        for c in n.children:
            order[id(c)] = len(order)
            walk(c, acc)

    walk(root, [])
    cur.sort(key=lambda e: order.get(id(e), 0))
    return cur


def match(part, el):
    if "." in part:
        tag, cls = part.split(".", 1)
        return (not tag or el.tag == tag) and match_class(el, cls)
    return el.tag == part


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
