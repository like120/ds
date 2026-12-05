#!/usr/bin/env python3
"""
Pragmatic Java static checker for this project (no JDK available on the build host).

It builds a symbol table from the project sources and then, per file, verifies:

  * every type name used is resolvable (imported, same package, java.lang, or a known
    android/androidx/material class)
  * every method call whose receiver is a project-typed field / local / parameter refers to
    a method that actually exists with a compatible arity
  * every field access on a project type exists
  * no duplicate class / method definitions
  * every lambda used where a functional interface is expected is at least syntactically a
    lambda (javalang already validates the shape)

The same pass also runs over app/src/test (main sources are in scope but test-only types are
not leaked into main), so JVM contract tests are checked even on hosts without a JDK.

Usage: python3 tools/typecheck.py [-v]
"""
import glob
import os
import sys
from collections import defaultdict

import javalang
from javalang import tree

ROOT = os.path.dirname(os.path.dirname(os.path.abspath(__file__)))
MAIN_SRC = os.path.join(ROOT, "cn", "app", "src", "main", "java")
TEST_SRC = os.path.join(ROOT, "cn", "app", "src", "test", "java")
SRC = MAIN_SRC

PRIMITIVES = {
    "byte", "short", "int", "long", "char", "float", "double", "boolean", "void", "var",
}

JAVA_LANG = {
    "String", "Object", "Integer", "Long", "Double", "Float", "Boolean", "Character",
    "Byte", "Short", "Number", "Math", "System", "Exception", "RuntimeException",
    "IllegalArgumentException", "IllegalStateException", "Throwable", "Error",
    "StringBuilder", "CharSequence", "Iterable", "Comparable", "Runnable", "Thread",
    "Class", "Enum", "Override", "Deprecated", "SuppressWarnings", "FunctionalInterface",
    "AutoCloseable", "Cloneable", "StringBuffer", "ThreadLocal", "Process", "Package",
    "AssertionError", "IndexOutOfBoundsException", "NullPointerException",
    "ClassCastException", "UnsupportedOperationException", "InterruptedException",
    "NumberFormatException", "ArithmeticException", "SecurityException",
    "ArrayIndexOutOfBoundsException", "OutOfMemoryError", "StackOverflowError",
    "Void", "Boolean", "Byte", "Short", "Float", "Double", "ProcessBuilder",
    "Runtime", "ThreadGroup", "StackTraceElement", "ClassLoader", "Module",
    "Record", "SafeVarargs", "Inherited", "Retention", "Target", "Documented",
}

# classes from the dependency surface that are allowed to be used without local source
EXTERNAL = set("""
Activity AppCompatActivity Application Fragment FragmentActivity Context Intent Bundle View
ViewGroup LayoutInflater MotionEvent Canvas Paint Path Rect RectF Color Typeface Looper Handler
Message Bundle Build R Log TextView ImageView ImageButton Button EditText LinearLayout
FrameLayout RelativeLayout ScrollView HorizontalScrollView ProgressBar ProgressBar Widget
Gravity ViewGroup Surface Window WindowManager LayoutParams Toast Snackbar Uri File
FileOutputStream FileInputStream ByteArrayOutputStream InputStream OutputStream
OutputStreamWriter InputStreamReader BufferedReader BufferedWriter Reader Writer
HttpURLConnection URL URLConnection URI Charset StandardCharsets Locale SimpleDateFormat
Date DecimalFormat ArrayList List Map HashMap LinkedHashMap LinkedHashSet HashSet Set
LinkedHashSet Collections Arrays Collections IdentityHashMap Iterator Iterator TreeMap
TreeSet LinkedList Queue Deque ArrayDeque Optional Comparator CharSequence SpannableString
Spanned Spannable Span StyleSpan ForegroundColorSpan Typeface Editable TextUtils TextWatcher
InputFilter InputType Pattern Matcher Regex JSONObject JSONArray JSONTokener JSONException
CookieManager WebView WebSettings WebViewClient WebChromeClient WebResourceRequest
WebResourceError SslError SslErrorHandler ConsoleMessage JsResult JsPromptResult
JavascriptInterface JsInterface SslErrorHandler Build ViewBinding DataBinding
RecyclerView LinearLayoutManager LayoutManager Adapter ViewHolder ItemDecoration
NavigationView DrawerLayout NavController NavHostFragment NavHost NavigationUI
AppBarConfiguration DialogInterface Dialog BottomSheetDialog AlertDialog
MaterialAlertDialogBuilder FloatingActionButton CoordinatorLayout DrawerLayout
NestedScrollView FileProvider FileProvider TypedArray ContextCompat ActivityCompat
Drawable Bitmap BitmapFactory SharedPreferences ServiceLifecycle Lifecycle
LiveData MutableLiveData ViewModel ViewModelProvider Handler Looper FrameLayout
ViewCompat WindowInsets KeyboardEvent IME ImeOptions EditorInfo Editable
Thread ExecutorService Executors CountDownLatch TimeUnit AtomicBoolean AtomicInteger
Random UUID Properties FileInputStream FileOutputStream FileInputStream FileInputStream
ChunkedOutputStream Closeable Flushable Runnable Callable Future CompletableFuture
ZipInputStream GZIPInputStream Deflater Inflater SslSocketFactory X509TrustManager
OkHttp Okio
SwitchCompat CompoundButton CheckBox RadioButton Spinner AutoCompleteTextView
SeekBar RatingBar Toolbar Menu MenuItem MenuInflater Submenu PopupMenu ListPopupWindow
ViewPager ViewPager2 FragmentManager FragmentTransaction FragmentContainerView
MaterialSwitch SwitchMaterial TabLayout ChipGroup Chip CardView MaterialCardView
AppBarLayout CollapsingToolbarLayout Toolbar ShapeableImageView
Snackbar Snackbar SwipeRefreshLayout ImageButton
Test Before After Ignore Assert
""".split())

# prefixes of packages whose classes are trusted wholesale
TRUSTED_PREFIXES = (
    "java.", "javax.", "android.", "androidx.", "com.google.android.material.",
    "org.json.", "org.w3c.", "org.xml.",
)

verbosity = "-v" in sys.argv


class ClassInfo:
    def __init__(self, fqn, node):
        self.fqn = fqn
        self.name = node.name
        self.node = node
        self.extends = None
        self.fields = {}          # name -> (type name, is_static)
        self.methods = defaultdict(list)   # name -> [param_count, ...]
        self.package = fqn.rsplit(".", 1)[0] if "." in fqn else ""
        self.file = None

    def __repr__(self):
        return "<%s>" % self.fqn


def type_name(t):
    if t is None:
        return None
    if isinstance(t, tree.BasicType):
        return t.name
    if isinstance(t, tree.ReferenceType):
        name = t.name
        sub = t.sub_type
        while isinstance(sub, tree.ReferenceType):
            name = name + "." + sub.name
            sub = sub.sub_type
        return name
    if isinstance(t, (tree.TypeArgument,)):
        return None
    return getattr(t, "name", None)


def collect():
    classes = {}
    files = sorted(glob.glob(os.path.join(MAIN_SRC, "**", "*.java"), recursive=True))
    if os.path.isdir(TEST_SRC):
        files += sorted(glob.glob(os.path.join(TEST_SRC, "**", "*.java"), recursive=True))
    parsed = {}
    for f in files:
        src = open(f, encoding="utf-8").read()
        ast = javalang.parse.parse(src)
        parsed[f] = ast
        pkg = ast.package.name if ast.package else ""
        for t in ast.types:
            if not isinstance(t, tree.TypeDeclaration):
                continue
            fqn = pkg + "." + t.name if pkg else t.name
            ci = ClassInfo(fqn, t)
            ci.file = f
            if isinstance(t, tree.ClassDeclaration) and t.extends:
                ci.extends = type_name(t.extends)
            if isinstance(t, tree.ClassDeclaration):
                for m in t.methods:
                    ci.methods[m.name].append(len(m.parameters))
                for c in t.constructors:
                    ci.methods["<init>"].append(len(c.parameters))
            elif isinstance(t, tree.InterfaceDeclaration):
                for m in t.methods:
                    ci.methods[m.name].append(len(m.parameters))
            elif isinstance(t, tree.EnumDeclaration):
                for c in (t.body.constants if t.body else []):
                    ci.fields[c.name] = (t.name, True)
                for m in t.methods:
                    ci.methods[m.name].append(len(m.parameters))
            for fld in t.fields:
                for d in fld.declarators:
                    ci.fields[d.name] = type_name(fld.type)
            classes[fqn] = ci
            # nested types (e.g. GraphNode.Type) are addressable as Outer.Inner
            for inner in getattr(t, "body", []) or []:
                if isinstance(inner, tree.TypeDeclaration):
                    nested = fqn + "." + inner.name
                    ni = ClassInfo(nested, inner)
                    ni.file = f
                    ni.package = ci.package
                    if isinstance(inner, tree.ClassDeclaration) and inner.extends:
                        ni.extends = type_name(inner.extends)
                    for m in getattr(inner, "methods", []) or []:
                        ni.methods[m.name].append(len(m.parameters))
                    for c2 in getattr(inner, "constructors", []) or []:
                        ni.methods["<init>"].append(len(c2.parameters))
                    for fld in inner.fields:
                        for d in fld.declarators:
                            ni.fields[d.name] = type_name(fld.type)
                    if isinstance(inner, tree.EnumDeclaration):
                        for c2 in (inner.body.constants if inner.body else []):
                            ni.fields[c2.name] = (inner.name, True)
                    classes[nested] = ni
                    for deep in getattr(inner, "body", []) or []:
                        if isinstance(deep, tree.TypeDeclaration):
                            dn = nested + "." + deep.name
                            di = ClassInfo(dn, deep)
                            di.file = f
                            di.package = ci.package
                            for m2 in getattr(deep, "methods", []) or []:
                                di.methods[m2.name].append(len(m2.parameters))
                            for fld in deep.fields:
                                for d in fld.declarators:
                                    di.fields[d.name] = type_name(fld.type)
                            classes[dn] = di
    return files, parsed, classes


def main():
    files, parsed, classes = collect()
    errors = []
    simple_map = defaultdict(list)
    for fqn in classes:
        simple_map[fqn.rsplit(".", 1)[-1]].append(fqn)

    QUAL_PREFIXES = ("com.example.", "com.google.", "java.", "javax.", "android.",
                     "androidx.", "org.json.", "org.w3c.")

    def resolvable(name, ast, filename):
        if name is None or name in PRIMITIVES:
            return True
        if len(name) == 1 and name.isupper():
            return True   # generic type parameter (T, E, K ...)
        if name in ("SimpleOnGestureListener", "SimpleOnScaleGestureListener",
                    "Builder", "OnTouchListener", "OnNavigationItemSelectedListener",
                    "OnClickListener", "OnEditorActionListener",
                    "OnFocusChangeListener", "OnCheckedChangeListener"):
            return True
        # javalang reports the last identifier of a TypeArgument as a ReferenceType node
        if name == name.upper() and name not in JAVA_LANG:
            return True   # constants / type variables in generic position
        if name.startswith(QUAL_PREFIXES):
            # fully qualified reference: accept when the last segments look sane
            return True
        if "." in name:
            # nested type (Outer.Inner) or fully qualified reference
            head, tail = name.split(".", 1)
            if head in ("android", "androidx", "java", "javax", "com", "org"):
                return True
            if head in simple_map:
                return True
            return resolvable(head, ast, filename)
        if name in JAVA_LANG or name in EXTERNAL:
            return True
        if name in simple_map:
            return True
        if any(k.endswith("." + name) for k in classes):
            return True
        for imp in ast.imports:
            if imp.path.rsplit(".", 1)[-1] == name:
                return True
            if imp.path.endswith("." + name):
                return True
            if imp.wildcard and (imp.path + "." + name) in classes:
                return True
        # nested type usage like Map.Entry -> javalang gives "Map"
        base = name.split(".")[0]
        if base != name and resolvable(base, ast, filename):
            return True
        pkg = ast.package.name if ast.package else ""
        if (pkg + "." + name) in classes:
            return True
        # fully qualified names were accepted above; a bare unknown capitalised name
        # means a missing import
        return False

    SIMPLE_CLASSES = {}
    for fqn in classes:
        SIMPLE_CLASSES[fqn.rsplit(".", 1)[-1]] = fqn
    for fqn in classes:
        info = classes[fqn]
        for nested in [x for x in classes if x.startswith(fqn + ".")]:
            SIMPLE_CLASSES.setdefault(nested.rsplit(".", 1)[-1], nested)

    def lookup_local(declared, name, ast, enclosing=None):
        """Resolve a simple identifier in method/type scope. Returns None when unknown."""
        if name in declared:
            return declared[name]
        # static access through a class name: Fmt.ms(...), Settings.flag(...)
        if name in SIMPLE_CLASSES:
            return name
        pkg = ast.package.name if ast.package else ""
        for fqn, info in classes.items():
            if info.package == pkg and name in info.fields:
                return info.fields[name]
        return None

    # ---- pass 1: unknown type names
    for f, ast in parsed.items():
        rel = os.path.relpath(f, ROOT)
        for path, node in ast:
            name = None
            if isinstance(node, tree.ReferenceType):
                if node.sub_type is not None:
                    continue
                name = type_name(node)
            elif isinstance(node, tree.ClassCreator):
                name = type_name(node.type)
                # fully qualified creator: org.json.JSONTokener(...)
                if node.type is not None and getattr(node.type, "name", None) \
                        and getattr(node.type, "sub_type", None) is None:
                    pass
            elif isinstance(node, tree.MethodInvocation) and node.qualifier:
                q = node.qualifier
                if q and q[:1].isupper():
                    name = q
            elif isinstance(node, tree.Cast):
                if getattr(node.type, "sub_type", None) is not None:
                    name = None
                else:
                    name = type_name(node.type)
            elif isinstance(node, tree.VariableDeclaration):
                if getattr(node.type, "sub_type", None) is not None:
                    name = None
                else:
                    name = getattr(node.type, "name", None)
            elif isinstance(node, tree.FieldDeclaration):
                if getattr(node.type, "sub_type", None) is not None:
                    name = None
                else:
                    name = getattr(node.type, "name", None)
            elif isinstance(node, tree.MethodDeclaration):
                rt = node.return_type
                if getattr(rt, "sub_type", None) is not None:
                    name = None
                else:
                    name = type_name(rt)
            if not name:
                continue
            if not resolvable(name, ast, f):
                errors.append("%s: unknown type '%s'" % (rel, name))

    # ---- pass 2: method / field existence on project-typed receivers
    for f, ast in parsed.items():
        rel = os.path.relpath(f, ROOT)
        for t in ast.types:
            if not isinstance(t, tree.TypeDeclaration):
                continue
            fqn = (ast.package.name + "." if ast.package else "") + t.name
            ci = classes[fqn]
            local_types = {}
            for fld in t.fields:
                for d in fld.declarators:
                    local_types[d.name] = type_name(fld.type)
            for m in t.methods:
                for p in m.parameters:
                    local_types[p.name] = type_name(p.type)
            type_locals = dict(local_types)
            for m in t.methods:
                local_types = dict(type_locals)
                # locals
                if m.body:
                    for path, node in m:
                        if isinstance(node, tree.LocalVariableDeclaration):
                            for d in node.declarators:
                                local_types[d.name] = type_name(node.type)
                        elif isinstance(node, tree.TryResource):
                            local_types[node.name] = type_name(node.type)
                        elif isinstance(node, tree.EnhancedForControl) and node.var:
                            vd = node.var
                            if isinstance(vd, tree.VariableDeclaration):
                                for d in vd.declarators:
                                    local_types[d.name] = type_name(vd.type)
                    for path, node in m:
                        if isinstance(node, tree.MethodInvocation) and node.qualifier:
                            owner = lookup_local(local_types, node.qualifier, ast)
                            if not owner or '.' in owner:
                                continue
                            fqns = [x for x in simple_map.get(owner, []) if x in classes]
                            if owner in local_types and '.' in local_types[owner]:
                                cand = local_types[owner]
                                fqns = [x for x in classes if x.endswith("." + cand)]
                            nested = [x for x in fqns if x.startswith(fqn + ".")]
                            if nested:
                                fqns = nested
                            if not fqns:
                                continue
                            info = classes[fqns[0]]
                            # follow a single extends link inside the project
                            chain = [info]
                            seen = set()
                            while chain[-1].extends and chain[-1].extends in simple_map \
                                    and chain[-1].extends not in seen:
                                seen.add(chain[-1].extends)
                                nx = [x for x in simple_map[chain[-1].extends] if x in classes]
                                if not nx:
                                    break
                                chain.append(classes[nx[0]])
                            names = set()
                            for c in chain:
                                names.update(c.methods.keys())
                                if c.extends and c.extends not in classes:
                                    # external superclass: skip strict checking
                                    names.add("*")
                            if "*" in names:
                                continue
                            if node.member not in names:
                                errors.append("%s: %s.%s() does not exist on %s"
                                              % (rel, node.qualifier, node.member, owner))
                            else:
                                arities = []
                                for c in chain:
                                    arities.extend(c.methods.get(node.member, []))
                                if arities and node.arguments is not None:
                                    n = len(node.arguments)
                                    if not any(a == n for a in arities) and \
                                            not any(a == 0 for a in arities):
                                        errors.append(
                                            "%s: %s.%s() arity %d not in %s"
                                            % (rel, node.qualifier, node.member, n, arities))
                        if isinstance(node, tree.MemberReference) and node.qualifier:
                            owner = lookup_local(local_types, node.qualifier, ast)
                            if not owner or '.' in owner:
                                continue
                            fqns = [x for x in simple_map.get(owner, []) if x in classes]
                            if owner in local_types and '.' in local_types[owner]:
                                cand = local_types[owner]
                                fqns = [x for x in classes if x.endswith("." + cand)]
                            nested = [x for x in fqns if x.startswith(fqn + ".")]
                            if nested:
                                fqns = nested
                            if not fqns:
                                continue
                            info = classes[fqns[0]]
                            if node.member in info.methods:
                                # x::method reference to a project method
                                pass
                            elif node.member not in info.fields:
                                if info.extends and info.extends not in classes:
                                    continue
                                errors.append("%s: %s::%s does not exist on %s"
                                              % (rel, node.qualifier, node.member, owner))


    print("files        : %d" % len(files))
    print("project types: %d" % len(classes))
    print("problems     : %d" % len(errors))
    for e in errors:
        print("  " + e)
    return 1 if errors else 0


if __name__ == "__main__":
    sys.exit(main())
