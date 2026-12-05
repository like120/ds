#!/usr/bin/env python3
"""
Consistency check between the node catalogue and the engine.

`GraphNode.CATALOG` is what the studio palette and the inspector show the user;
`GraphRunner` is what actually reads configuration. If the catalogue advertises a field the
runner never reads (or the runner reads an undocumented key) the UI lies to the user.

Checks:
  1. every field listed in the catalogue is consumed by GraphRunner (or is a model field)
  2. every config key read by GraphRunner is advertised by at least one node type
  3. all node types in the catalogue are dispatched by GraphRunner.exec
  4. every T_* constant is registered in the catalogue

Usage:
    python3 tools/node_spec_check.py
"""
import os
import re
import sys

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
NODE = os.path.join(ROOT, "cn/app/src/main/java/com/example/cn/crawler/GraphNode.java")
RUNNER = os.path.join(ROOT, "cn/app/src/main/java/com/example/cn/crawler/GraphRunner.java")

# fields with a dedicated member on GraphNode instead of the extra map
MODEL_FIELDS = {"selector", "template", "url", "join", "waitMs", "maxItems",
                "optional", "label", "type", "id", "x", "y"}


def main():
    node_src = open(NODE, encoding="utf-8").read()
    runner_src = open(RUNNER, encoding="utf-8").read()

    # catalogue entries: new Type(T_XXX, "TITLE", "glyph", color, "blurb", "f1", "f2", ...)
    entries = re.findall(
        r'new Type\((T_[A-Z_]+),\s*"([^"]*)",\s*"[^"]*",\s*0x[0-9A-Fa-f]+,\s*"([^"]*)"((?:\s*,\s*"[^"]*")*)\)',
        node_src)
    if not entries:
        print("cannot parse the node catalogue")
        return 1

    problems = []
    catalog_types = set()
    advertised = set()
    for const, title, blurb, field_blob in entries:
        catalog_types.add(const)
        for f in re.findall(r'"([^"]+)"', field_blob):
            advertised.add(f)

    # constants declared on GraphNode
    declared = set(re.findall(r'public static final String (T_[A-Z_]+) = "([a-z]+)";', node_src))
    declared_map = {k: v for k, v in declared}

    dispatch = set(re.findall(r'case (GraphNode\.T_[A-Z_]+|\bT_[A-Z_]+):', runner_src))
    for const in sorted(catalog_types):
        if const not in dispatch and ("GraphNode." + const) not in dispatch:
            problems.append("%s is in the catalogue but GraphRunner never dispatches it" % const)
    for const, _ in declared:
        if const not in catalog_types:
            problems.append("%s is declared but missing from the catalogue" % const)

    consumed = set(re.findall(r'\bget\("([A-Za-z_]+)"', runner_src))
    consumed |= set(re.findall(r'extra\.get\("([A-Za-z_]+)"', runner_src))

    # boolean switches are read with n.flag("..."), not n.get("...")
    flags = set(re.findall(r'flag\("([A-Za-z_]+)"\)', runner_src))
    consumed |= flags

    for f in sorted(advertised):
        if f in MODEL_FIELDS:
            continue
        if f not in consumed:
            problems.append("catalogue advertises %r but the runner never reads it" % f)
    for k in sorted(consumed):
        if k.startswith("__"):
            continue
        if k not in advertised:
            problems.append("runner reads %r but no node type advertises it" % k)

    print("node types    : %d" % len(catalog_types))
    print("config fields : %d advertised, %d consumed" % (len(advertised), len(consumed)))
    for p in problems:
        print("  PROBLEM", p)
    print("problems      : %d" % len(problems))
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
