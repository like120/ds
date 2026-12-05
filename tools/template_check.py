#!/usr/bin/env python3
"""
Template-consistency check between the two extractor implementations.

The crawl engine resolves field templates twice:
  * in Java, against the parsed DOM   (cn/.../crawler/Extractor.java)
  * in JavaScript, inside the page    (cn/.../assets/web/agent.js -> SD.extract)

If the two drift apart a pipeline behaves differently depending on the backend, which is the
worst bug class for this app. This script asserts that every documented token has handling
on both sides, and that page-only tokens are explicitly neutralised in the browser.

Usage:
    python3 tools/template_check.py
"""
import os
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
JAVA = os.path.join(ROOT, "cn/app/src/main/java/com/example/cn/crawler/Extractor.java")
JS = os.path.join(ROOT, "cn/app/src/main/assets/web/agent.js")
JAVA_SEL = os.path.join(ROOT, "cn/app/src/main/java/com/example/cn/crawler/Dom.java")

# (token, marker that must appear in each implementation)
# markers are deliberately structural, not cosmetic: they are the code that implements
# the token, so renaming/removing the branch fails the check.
SHARED = [
    ("text",       ('case "text":',              "low === 'text'")),
    ("html",       ('case "html":',              "low === 'html'")),
    ("outer",      ('case "outer":',             "low === 'outer'")),
    ("title",      ('case "title":',             "low === 'title'")),
    ("href",       ('case "href":',              "low === 'href'")),
    ("src",        ('case "src":',               "low === 'src'")),
    ("attr:NAME",  ('startsWith("attr:")',       "low.indexOf('attr:')")),
    (".KEY",       ('startsWith(".")',           "e.charAt(0) === '.'")),
    ("td[N]/th[N]", ('if (e.startsWith("td[")',    "mTd")),
    ("el:SEL",     ('startsWith("el:")',         "low.indexOf('el:')")),
    ("el:SEL|ATTR", ("indexOf('|')",             "body.indexOf('|')")),
]

# resolved by the native engine only: the page must return '' instead of guessing
NATIVE_ONLY = [
    ("var:NAME", ('startsWith("var:")',  "low.indexOf('var:') === 0")),
    ("row:N",    ('startsWith("row:")',  "low.indexOf('row:') === 0")),
]


def check(pairs, java_src, js_src, label):
    bad = []
    for token, (jm, sm) in pairs:
        if jm not in java_src:
            bad.append("%s: java extractor lost %s (expected %r)" % (label, token, jm))
        if sm not in js_src:
            bad.append("%s: page agent lost %s (expected %r)" % (label, token, sm))
    return bad


def selftest(java_src, js_src):
    """mutate each marker in memory and require that the check catches it"""
    misses = []
    cases = [
        ("java td token", "if (e.startsWith(\"td[\")", "if (e.startsWith(\"cell[\")"),
        ("java href token", 'case "href":', 'case "url":'),
        ("java var token", 'startsWith("var:")', 'startsWith("variable:")'),
        ("js attr token", "low.indexOf('attr:')", "low.indexOf('attribute:')"),
        ("js text token", "low === 'text'", "low === 'innerText'"),
        ("js var guard", "low.indexOf('var:') === 0", "false"),
    ]
    for label, old, new in cases:
        if old in java_src:
            mutated = java_src.replace(old, new)
            if not check(SHARED + NATIVE_ONLY, mutated, js_src, "self"):
                misses.append("java/%s mutation not detected" % label)
        elif old in js_src:
            mutated = js_src.replace(old, new)
            if not check(SHARED + NATIVE_ONLY, java_src, mutated, "self"):
                misses.append("js/%s mutation not detected" % label)
        else:
            misses.append("selftest anchor missing: %s" % label)
    return misses


# selectors are evaluated by the browser natively (querySelectorAll) and by Dom.Selector in
# java; both must handle the syntax the picker emits
SELECTOR_FEATURES = [
    # markers are java source fragments; the page engine delegates to querySelectorAll, so for
    # it we only assert the picker-side helpers exist where they are named
    # the java marker is the parser assignment (not just the field name), so deleting the
    # :pseudo() handling actually fails the check
    (":nth-of-type", ('step.nthOfType = Integer.parseInt',), (("nthOfType", "nthOfType"),)),
    (":nth-last-of-type", ('step.nthLast = Integer.parseInt',), (("nthLast", None),)),
    ("attribute operators", ('"^="', '"$="', '"*="'), ()),
    ("comma lists", ("splitTopLevel(css, ',')",), (("splitTopLevel", "splitList"),)),
]


def check_selector_parity(problems):
    java = open(JAVA_SEL, encoding="utf-8").read()
    js = open(JS, encoding="utf-8").read()
    for name, markers, symbols in SELECTOR_FEATURES:
        # markers are java-side syntax (the page engine is querySelectorAll, so it has no
        # parser of its own); symbols must exist on both sides where they are named
        for m in (markers or ()):
            if m not in java:
                problems.append("java selector engine is missing %s (%r)" % (name, m))
        for pair in symbols:
            j_sym, s_sym = pair
            if j_sym and j_sym not in java:
                problems.append("java selector engine is missing %s (%r)" % (name, j_sym))
            if s_sym and s_sym not in js:
                problems.append("page agent is missing %s (%r)" % (name, s_sym))


def main():
    java_src = open(JAVA, encoding="utf-8").read()
    js_src = open(JS, encoding="utf-8").read()

    problems = []
    problems += check(SHARED, java_src, js_src, "shared")
    problems += check(NATIVE_ONLY, java_src, js_src, "native")
    check_selector_parity(problems)
    if "--selftest" in sys.argv:
        problems += selftest(java_src, js_src)

    # the template scanner itself must stay identical in shape
    if "([^{}]+)" not in java_src:
        problems.append("java template scanner changed")
    if "/\\{\\{([^{}]+)\\}\\}/g" not in js_src:
        problems.append("js template scanner changed")

    print("shared tokens : %d" % len(SHARED))
    print("selector feat : %d" % len(SELECTOR_FEATURES))
    print("native tokens : %d" % len(NATIVE_ONLY))
    for p in problems:
        print("  PROBLEM", p)
    print("problems      : %d" % len(problems))
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
