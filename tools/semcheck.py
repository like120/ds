#!/usr/bin/env python3
"""
Name-resolution / type-shape checker for this project (no JDK on the build host).

`typecheck.py` answers "does this member exist on a project type?". It cannot see *scope*,
so the three things javac rejected most recently all passed it:

  * a method defined twice in one class          (GraphStore.clearRuns)
  * an identifier that is not declared anywhere  (WallActivity.rows)
  * a lambda whose arity does not match the      (WebViewSession "value -> ..." where the
    functional interface it is passed to          parameter is a ValueCallback<String>)

plus a few members that exist on Activity/Service but not on View (getLooper).

Everything here works on javalang's real AST. It is a heuristic, but each rule is chosen so
that a false positive is loud and cheap to fix while a missed error costs a full build cycle.

Usage: python3 tools/semcheck.py [-v]
"""
import glob
import os
import sys
from collections import defaultdict

import javalang

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MAIN = os.path.join(ROOT, "cn", "app", "src", "main", "java")
TEST = os.path.join(ROOT, "cn", "app", "src", "test", "java")

# functional interfaces whose SAM arity we know (name -> parameter count)
KNOWN_SAM = {
    "Runnable": 0,
    "Comparator": 2,
    "ValueCallback": 1,      # android.webkit.ValueCallback
    "ResultCallback": 2,     # our own two-argument callback
    "JsResult": 1,           # our own one-argument js sink
    "Observer": 1,
    "Listener": 1,
    "Callback": 1,
    "Host": 1,
    "PickerHost": 1,
    "FieldSink": 1,
    "ToggleSink": 1,
    "NavObserver": 3,
    "Sink": 5,
    "Backend": 3,
    "DialogInterface.OnClickListener": 2,
}

# members that exist on Activity/Service but not on View subclasses
VIEW_FORBIDDEN = {"getLooper"}

TYPES_NOT_VARS = {
    "String", "Integer", "Long", "Double", "Float", "Boolean", "Object", "Math", "System",
    "List", "Map", "Set", "JSONObject", "JSONArray", "Arrays", "Collections", "Locale",
    "Log", "Build", "View", "TextView", "Context", "Bundle", "Intent", "Uri", "File",
    "Handler", "Looper", "Thread", "Exception", "RuntimeException", "StringBuilder",
    "Color", "Paint", "Canvas", "Typeface", "LayoutInflater", "Gravity", "MotionEvent",
    "WebSettings", "CookieManager", "PendingIntent", "NotificationManager",
    "NotificationCompat", "NotificationChannel", "Pattern", "Matcher", "Charset",
    "StandardCharsets", "URLEncoder", "URLDecoder", "TimeUnit", "AtomicBoolean",
    "Choreographer", "ValueAnimator", "ObjectAnimator", "Interpolator",
}

# calls on an unknown receiver that take a callback slot; only used to *skip* work
IGNORE = {"setOnClickListener", "setOnLongClickListener", "post", "postDelayed",
          "runOnUiThread", "setOnItemClickListener", "setOnCheckedChangeListener"}


def java_files():
    files = sorted(glob.glob(os.path.join(MAIN, "**", "*.java"), recursive=True))
    if os.path.isdir(TEST):
        files += sorted(glob.glob(os.path.join(TEST, "**", "*.java"), recursive=True))
    return files


def parse_all(verbose=False):
    trees = {}
    for f in java_files():
        try:
            trees[f] = javalang.parse.parse(open(f, encoding="utf-8").read())
        except Exception as exc:  # noqa: BLE001
            print("  PARSE %s: %s" % (os.path.relpath(f, ROOT), exc))
            if verbose:
                raise
    return trees


def rel(f):
    return os.path.relpath(f, ROOT)


def project_types(trees):
    """class/interface name -> arity map, fields, supertypes, kind"""
    out = {}
    for f, tree in trees.items():
        for _, node in tree:
            if not isinstance(node, (javalang.tree.ClassDeclaration,
                                     javalang.tree.InterfaceDeclaration)):
                continue
            arity = defaultdict(set)
            for m in node.methods:
                arity[m.name].add(len(m.parameters))
            fields = set()
            for fld in (getattr(node, "fields", None) or []):
                for d in fld.declarators:
                    fields.add(d.name)
            # interface constants (`String A = "x";`) are FieldDeclarations with initialisers
            if isinstance(node, javalang.tree.InterfaceDeclaration):
                for fld in (node.fields or []):
                    for d in fld.declarators:
                        fields.add(d.name)
            supes = []
            if getattr(node, "extends", None) is not None:
                supes.append(node.extends.name)
            for im in (getattr(node, "implements", None) or []):
                supes.append(im.name)
            out[node.name] = {
                "file": f,
                "kind": type(node).__name__,
                "arity": arity,
                "fields": fields,
                "supers": supes,
            }
    return out


def resolve_arity(name, types, seen=None):
    """all parameter counts declared for `name`, following project supertypes"""
    seen = seen or set()
    if name in seen:
        return set()
    seen.add(name)
    if name in types:
        found = set()
        for counts in types[name]["arity"].values():
            found |= counts
        for sup in types[name]["supers"]:
            found |= resolve_arity(sup, types, seen)
        return found
    return set()


def sam_arity(iface, types, depth=0):
    """parameter count of a functional interface's single abstract method"""
    if iface in KNOWN_SAM:
        return KNOWN_SAM[iface]
    if depth > 4 or iface not in types:
        return None
    info = types[iface]
    all_arities = [sorted(c) for c in info["arity"].values()]
    if len(all_arity_items(info)) == 1:
        return all_arities[0][0]
    for sup in info["supers"]:
        got = sam_arity(sup, types, depth + 1)
        if got is not None:
            return got
    return None


def all_arity_items(info):
    return [c for counts in info["arity"].values() for c in counts]


# --------------------------------------------------------------------- rules

def _type_name(t):
    """best-effort textual type of a javalang type node"""
    if t is None:
        return "?"
    if isinstance(t, javalang.tree.BasicType):
        return t.name
    if isinstance(t, javalang.tree.ReferenceType):
        return t.name + ("[]" if t.dimensions else "")
    return type(t).__name__


def check_duplicates(trees):
    problems = []
    for f, tree in trees.items():
        for _, node in tree:
            if not isinstance(node, (javalang.tree.ClassDeclaration,
                                     javalang.tree.InterfaceDeclaration)):
                continue
            seen = {}
            for m in node.methods:
                # overloads are legal; a duplicate is same name + arity + parameter types
                key = (m.name, tuple(_type_name(p.type) for p in m.parameters))
                if key in seen:
                    problems.append(
                        "%s:%d: %s(%s) defined twice"
                        % (rel(f), m.position.line, m.name,
                           ", ".join(_type_name(p.type) for p in m.parameters)))
                seen[key] = m
    return problems


def _is_method_name(name, path, types):
    """is this identifier a method declared on the enclosing class (or a supertype)?"""
    for anc in path:
        if isinstance(anc, (javalang.tree.ClassDeclaration,
                            javalang.tree.InterfaceDeclaration)):
            info = types.get(anc.name)
            if info and name in info["arity"]:
                return True
            if info:
                for sup in info["supers"]:
                    sinfo = types.get(sup)
                    if sinfo and name in sinfo["arity"]:
                        return True
    return False


def _class_fields(node):
    """every field declared directly on a class body (javaparser AST node)"""
    out = set()
    for fld in (getattr(node, "fields", None) or []):
        for d in fld.declarators:
            out.add(d.name)
    return out


def _declared_in(node):
    """locals, params, catch vars AND lambda params (javalang models those as MemberReference)"""
    names = set()
    for _, sub in node:
        if isinstance(sub, javalang.tree.VariableDeclarator):
            names.add(sub.name)
        elif isinstance(sub, javalang.tree.FormalParameter):
            names.add(sub.name)
        elif isinstance(sub, javalang.tree.CatchClauseParameter):
            if isinstance(sub.name, list):
                names.update(sub.name)
            else:
                names.add(sub.name)
        elif isinstance(sub, javalang.tree.LambdaExpression):
            for p in (sub.parameters or []):
                # javalang uses InferredFormalParameter for `x -> ...` and
                # MemberReference for `(a, b) -> ...`; both carry .name / .member
                nm = getattr(p, "name", None) or getattr(p, "member", None)
                if nm:
                    names.add(nm)
    return names


def _scoped_names(node):
    """declarations directly inside one statement list (not inside nested lambdas/blocks)"""
    names = set()
    for sub in node if isinstance(node, list) else [node]:
        if sub is None:
            continue
        if isinstance(sub, javalang.tree.LocalVariableDeclaration):
            for d in sub.declarators:
                names.add(d.name)
        elif isinstance(sub, javalang.tree.BlockStatement):
            names |= _scoped_names(sub.statements)
        elif isinstance(sub, javalang.tree.IfStatement):
            names |= _scoped_names(sub.then_statement)
            names |= _scoped_names(sub.else_statement)
        elif isinstance(sub, javalang.tree.ForStatement):
            for c in (sub.control or []):
                if isinstance(c, javalang.tree.VariableDeclaration):
                    for d in c.declarators:
                        names.add(d.name)
            names |= _scoped_names(sub.body)
        elif isinstance(sub, javalang.tree.ForControl) and sub.init:
            for c in sub.init:
                if isinstance(c, javalang.tree.VariableDeclaration):
                    for d in c.declarators:
                        names.add(d.name)
        elif isinstance(sub, javalang.tree.TryStatement):
            for res in (sub.resources or []):
                if isinstance(res, javalang.tree.VariableDeclaration):
                    for d in res.declarators:
                        names.add(d.name)
            names |= _scoped_names(sub.block)
        elif isinstance(sub, javalang.tree.CatchClause):
            for p in (sub.parameter.types if sub.parameter else []):
                pass
            if sub.parameter is not None:
                nm = sub.parameter.name
                names.update(nm if isinstance(nm, list) else [nm])
            names |= _scoped_names(sub.block)
    return names


def check_undeclared(trees, types):
    problems = []
    for f, tree in trees.items():
        for path, node in tree:
            if not isinstance(node, (javalang.tree.MethodDeclaration,
                                     javalang.tree.ConstructorDeclaration)):
                continue
            owner = None
            for anc in reversed(path):
                if isinstance(anc, (javalang.tree.ClassDeclaration,
                                    javalang.tree.InterfaceDeclaration)):
                    owner = anc.name
                    break
            allowed = _declared_in(node) | {p.name for p in node.parameters}
            anon_fields, anon_methods = set(), set()
            for _, sub in node:
                if isinstance(sub, javalang.tree.ClassCreator) and sub.body:
                    for fld in sub.body:
                        if isinstance(fld, javalang.tree.FieldDeclaration):
                            for d in fld.declarators:
                                anon_fields.add(d.name)
                        elif isinstance(fld, javalang.tree.MethodDeclaration):
                            anon_methods.add(fld.name)
            allowed |= anon_fields
            for anc in path:
                if isinstance(anc, (javalang.tree.ClassDeclaration,
                                    javalang.tree.InterfaceDeclaration)):
                    allowed |= _class_fields(anc)
                # captures: locals of the enclosing method, lambda params and anonymous
                # class fields are all in scope inside an anonymous class body
                if isinstance(anc, (javalang.tree.MethodDeclaration,
                                    javalang.tree.ConstructorDeclaration)):
                    allowed |= _declared_in(anc)
                    allowed |= {pp.name for pp in anc.parameters}
                if isinstance(anc, javalang.tree.LambdaExpression):
                    for pp in (anc.parameters or []):
                        nm = getattr(pp, "name", None) or getattr(pp, "member", None)
                        if nm:
                            allowed.add(nm)
                    body = anc.body if isinstance(anc.body, list) else [anc.body]
                    allowed |= _scoped_names(body)
                    for _, sub2 in anc:
                        if isinstance(sub2, javalang.tree.LocalVariableDeclaration):
                            for d in sub2.declarators:
                                allowed.add(d.name)
                if isinstance(anc, javalang.tree.ClassCreator) and anc.body:
                    for fld in anc.body:
                        if isinstance(fld, javalang.tree.FieldDeclaration):
                            for d in fld.declarators:
                                allowed.add(d.name)
            if owner:
                # fields assigned with `name = value;` inside a constructor belong to the
                # enclosing class, whatever nesting depth the class has
                allowed |= _class_fields(node) if False else set()
                allowed |= types.get(owner, {}).get("fields", set())
            # field declarations write `Foo bar;` — the type name is a MemberReference too
            decl_names = set()
            for fld in (getattr(node, "fields", None) or []):
                for d in fld.declarators:
                    decl_names.add(d.name)
            lambda_params = set()
            lambda_names = set()
            for _, sub in node:
                if isinstance(sub, javalang.tree.LambdaExpression):
                    for p in (sub.parameters or []):
                        nm = getattr(p, "name", None) or getattr(p, "member", None)
                        if nm:
                            lambda_params.add(nm)
                    body = sub.body if isinstance(sub.body, list) else [sub.body]
                    lambda_names |= _scoped_names(body)
            allowed |= lambda_names
            # declarations inside anonymous classes / nested blocks of this method
            for _, sub in node:
                if isinstance(sub, javalang.tree.LocalVariableDeclaration):
                    for d in sub.declarators:
                        allowed.add(d.name)
            method_ref_names = set()
            for _, sub in node:
                if isinstance(sub, javalang.tree.MethodReference):
                    # javalang puts the referenced NAME in .member (not .method)
                    mr_name = getattr(sub, "method", None)
                    if not isinstance(mr_name, str):
                        mr_name = getattr(mr_name, "member", None)
                    if mr_name:
                        method_ref_names.add(mr_name)
                    expr = sub.expression
                    if isinstance(expr, javalang.tree.MemberReference):
                        method_ref_names.add(expr.member)
            reported = set()
            for _, sub in node:
                if isinstance(sub, javalang.tree.StatementExpression) and \
                        isinstance(getattr(sub, "expression", None),
                                   javalang.tree.MethodInvocation):
                    pass
                ref = None
                if isinstance(sub, javalang.tree.Assignment):
                    ref = sub.expressionl
                if ref is not None and isinstance(ref, javalang.tree.MemberReference) \
                        and ref.qualifier == "" and not ref.selectors:
                    name = ref.member
                    if name not in allowed and name not in reported and not name.isupper():
                        reported.add(name)
                        problems.append("%s: assignment to undeclared variable '%s'"
                                        % (rel(f), name))
            # reads: a bare identifier used as a value (method-reference names are excluded
            # above, and a MemberReference whose .member is a method name is skipped below)
            for _, sub in node:
                if isinstance(sub, javalang.tree.MemberReference) and sub.qualifier == "" \
                        and not sub.selectors and sub.member not in method_ref_names:
                    name = sub.member
                    if name in ("this", "super") or name.isupper():
                        continue
                    if name in TYPES_NOT_VARS:
                        continue
                    if name not in allowed and name not in reported:
                        if _is_method_name(name, path, types):
                            continue
                        if name in anon_methods:
                            continue
                        reported.add(name)
                        problems.append("%s: undeclared variable '%s'" % (rel(f), name))
    return problems


def _param_types(method):
    return [_type_name(p.type) for p in method.parameters]


def check_lambda_arity(trees, types):
    """compare a lambda's parameter count with the SAM of the slot it is passed into.

    The slot type is only knowable when the callee is a project method (we can read its
    signature) or a known functional interface name (ResultCallback, Runnable, ...).
    """
    problems = []
    for f, tree in trees.items():
        # method signatures of every class in this file, by name
        sigs = {}
        for _, cls in tree:
            if isinstance(cls, (javalang.tree.ClassDeclaration,
                                javalang.tree.InterfaceDeclaration)):
                for m in cls.methods:
                    sigs.setdefault(m.name, []).append(m)
        for path, node in tree:
            if not isinstance(node, javalang.tree.MethodInvocation):
                continue
            lambdas = [(i, a) for i, a in enumerate(node.arguments or [])
                       if isinstance(a, javalang.tree.LambdaExpression)]
            if not lambdas:
                continue
            decls = sigs.get(node.member)
            if decls:
                for index, lam in lambdas:
                    arity = 1 if lam.parameters is None else len(lam.parameters)
                    ok = False
                    for d in decls:
                        ptypes = _param_types(d)
                        if len(ptypes) <= index:
                            continue
                        want = sam_arity(ptypes[index], types)
                        if want is None or want == arity:
                            ok = True
                            break
                    if not ok:
                        line = (lam.position or node.position)
                        problems.append(
                            "%s:%s: lambda takes %d parameter(s) but %s expects a "
                            "callback with a different signature"
                            % (rel(f), getattr(line, "line", "?"), arity, node.member))
                continue
            want = sam_arity(node.member, types)
            if want is None:
                continue
            for index, lam in lambdas:
                arity = 1 if lam.parameters is None else len(lam.parameters)
                if arity != want:
                    line = (lam.position or node.position)
                    problems.append(
                        "%s:%s: lambda takes %d parameter(s) but %s takes %d"
                        % (rel(f), getattr(line, "line", "?"), arity, node.member, want))
    return problems


def check_view_members(trees, types):
    problems = []
    for f, tree in trees.items():
        for _, node in tree:
            if not isinstance(node, javalang.tree.ClassDeclaration):
                continue
            base = node.extends.name if node.extends else ""
            if base not in ("View", "FrameLayout", "LinearLayout", "ViewGroup", "ScrollView"):
                continue
            for _, call in node.filter(javalang.tree.MethodInvocation):
                if call.member in VIEW_FORBIDDEN and not call.qualifier:
                    problems.append(
                        "%s: %s() exists on Activity/Service, not on %s"
                        % (rel(f), call.member, base))
    return problems


def main():
    verbose = "-v" in sys.argv
    trees = parse_all(verbose)
    types = project_types(trees)
    problems = []
    problems += check_duplicates(trees)
    problems += check_undeclared(trees, types)
    problems += check_lambda_arity(trees, types)
    problems += check_view_members(trees, types)
    for p in problems:
        print("  PROBLEM", p)
    print("files    : %d" % len(trees))
    print("problems : %d" % len(problems))
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main())
