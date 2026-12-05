# SIGNAL/DECK — visual crawl studio

A production-shaped Android console for building and executing web crawls **visually**:
you sample real elements on a real page, wire them into a pipeline graph, press execute and
watch the engine drive the page while metrics stream in.

The UI language (dark command deck, neon signal palette, live topology maps, monospace
telemetry, terminal event stream) follows the reference footage: a multi-monitor "hacker
ops" dashboard. The initial `cn` Android project (bottom-nav template) is reused as the
shell: same Gradle setup, same signing config, same package id.

---

## 1. Layering

```
com.example.cn
├── core/            process services, logging, settings, backend switch
│   ├── App               Application: settings, GraphStore bootstrap, sample seeding
│   ├── RunLog            bounded ring-buffer log bus + crawl log export
│   ├── RunService        single owner of the in-flight run (headless or webview)
│   ├── Backend           HEADLESS | WEBVIEW execution mode
│   ├── Settings          persisted flags/limits
│   └── Fmt               number/byte/time formatting helpers
│
├── crawler/         engine — no android UI dependencies except the manifest-free core
│   ├── Dom               html parser + CSS selector engine (no third party libs)
│   ├── Extractor         {{token}} field extraction
│   ├── Graph / GraphNode the pipeline model + node type catalogue
│   ├── RunContext        datasets, counters, loop vars, dedupe sets
│   ├── PageSession       interface: headless | webview
│   ├── HeadlessSession   HTTP + local DOM backend
│   ├── GraphRunner       the interpreter (nodes, jumps, budgets, timings)
│   ├── SampleLibrary     four runnable starter pipelines
│   └── CrawlPage         captured page value object
│
├── webview/         rendered backend + visual sampler
│   ├── CrawlWebView      instrumented WebView, resource/console telemetry, agent injection
│   ├── PageBridge        window.SignalDeck javascript interface (single safe method)
│   ├── PageAgent         loads assets/web/agent.js
│   └── WebViewSession    PageSession implementation for the rendered backend
│
├── data/            persistence
│   ├── GraphStore        files/graphs, files/runs, files/exports (CSV/JSON)
│   └── RunRecord         run report + CSV projection
│
├── ui/
│   ├── home/HomeFragment        OPS DECK (topology, metrics, feeds, stream)
│   ├── live/LiveScopeFragment   LIVE SCOPE (browser + element picker + extract)
│   ├── gallery/GalleryFragment  pipeline library with live mini canvas
│   ├── jobs/                    run archive + full run report + CSV/JSON share
│   ├── scripts/ScriptsFragment  pipeline JSON import/export + node reference
│   ├── slideshow/               aggregate telemetry
│   ├── settings/                backend, limits, instrumentation, storage
│   ├── views/                   NodeGraphView, TopologyView, SelectorOverlay,
│   │                            LogStreamView, PanelView, MeterView, Sparkline…
│   └── web/BrowserActivity      rendered runner + instrumented browser
│
└── studio/EditorActivity   GRAPH STUDIO — visual pipeline editor
```

Absolute rule: `crawler` never imports `ui`; `ui` never parses HTML itself.

---

## 2. The visual crawling loop

1. **LIVE SCOPE** loads a url in `CrawlWebView` with `assets/web/agent.js` injected after
   every navigation.
2. Tap `PICK` → the agent puts the document into crosshair mode, tracks the element under
   the finger, draws a highlight + tag label, and on tap derives a **stable selector**
   (unique id → stable class → nth-of-type chain), counts sibling matches, and reports the
   element's attributes/text/bounding box through `window.SignalDeck`.
3. The native side paints every match (`SelectorOverlay`), shows the match count and lets
   you **PREVIEW / EXTRACT NOW / → GRAPH** (append as an `extract` node).
4. **GRAPH STUDIO** stacks nodes into a pipeline. Nodes are executed top-to-bottom; a
   `paginate` node jumps back to the first `navigate` node, which is how list crawling loops.
5. **EXECUTE** runs `GraphRunner` on the selected backend and streams everything —
   network lines, selector counts, extracted sample values, timings — into the console.

### Node catalogue

| node | purpose | key config |
|---|---|---|
| `navigate` | open a url | `url`, `waitMs` |
| `wait` | settle / wait for selector | `waitMs`, `ready` |
| `select` | collect a list of matches | `selector`, `maxItems`, `field` |
| `extract` | template extraction | `selector`, `template`, `field`, `mode` |
| `attr` | attribute extraction | `selector`, `attr`, `field` |
| `paginate` | follow next page (bounded) | `next`, `maxPages`, `urlTemplate` |
| `detail` | drill into each row url | `column`, `selector`, `template` |
| `scroll` | lazy-load trigger | `passes` |
| `click` | tabs / load-more / modals | `selector`, `index` |
| `input` | type + submit | `selector`, `text`, `submit` |
| `script` | page JS, structured probes | `script`, `field` |
| `cond` | gate the pipeline | `expr`, `onFalse` |

### Pagination

`paginate` performs up to `maxPages - 1` hops: the page it runs on is the first of the
`maxPages` documents. Hops stop early on a missing/duplicate next link, when the run page
budget is reached, or when the user aborts. Every node between the pager and the top of the
graph is replayed per hop, which is why extract columns append.

### Selector syntax (both backends)

`tag`, `.class`, `#id`, `[attr]`, `[attr=value]`, `^=` / `$=` / `*=` / `~=`, descendant and
`>` child combinators, comma lists, `:nth-child(n)`, `:nth-of-type(n)` (what the picker
emits), `:nth-last-of-type(n)`, `:first-child` and `:not(.class)`. `tools/template_check.py`
fails the build if the native engine and the page agent drift apart on any of these.

### Column semantics

`extract` and `attr` **append** by default, so a pipeline that loops over pages accumulates
one row per match across every page (`mode: replace` overrides this for re-reading a page).
`select` replaces its column: it is a snapshot of the current page used by the inspector and
the row counter, not a dataset.

### Extraction templates

```
{{text}}  {{html}}  {{outer}}  {{title}}  {{href}}  {{src}}
{{attr:data-id}}   {{.price}}   {{td[2]}}   {{el:h2 a}}   {{el:h2 a|href}}
{{var:name}}       {{row:0}}
```

JavaScript probes (`script` node) understand `__meta`, `__links`, `__jsonld` in both
backends; arbitrary JS only runs on the rendered backend.

---

## 3. Two backends, one engine

| | HEADLESS | WEBVIEW |
|---|---|---|
| fetch | `HttpURLConnection` + gzip | Chromium |
| DOM | `crawler.Dom` parser | live DOM via agent.js |
| javascript | no | yes |
| speed | fast, thread friendly | slower, visually verifiable |
| best for | static lists, tables, feeds | SPA / infinite scroll / login |

`Backend.mode()` is a global switch, surfaced in the deck pill, the launch sheet and
settings. `GraphRunner` only sees `PageSession`, so both paths share extraction semantics.

---

## 4. Execution guarantees

* **Budgets**: node executions, fetched pages, paginate hops (defaults 900 / 60 / 60, the page
  budget comes from `SETTINGS → max pages`), plus a per-column row cap
  (`SETTINGS → max rows`, default 2000) that truncates instead of growing without bound.
* **Timeouts**: every page op awaited with a timeout; navigation 30 s.
* **Dedupe**: a next-page url already visited stops the loop.
* **Abort**: cooperative flag checked between nodes; the page session is closed so a blocked
  navigation/probe unwinds immediately; partial dataset is kept and the run is recorded as
  `aborted`.
* **Optional nodes**: a failing node marked optional logs a warning and continues.
* **Reported**: per-node timings/matches, rows, pages, requests, selector matches, script
  runs, errors, status, full log — persisted, browsable, exportable as CSV/JSON.

---

## 5. Wall mode

`WallActivity` is the console from the reference footage: forced landscape, immersive, four
live modules (event stream, topology radar, node graph, pipeline source) fed by the same
`RunService` observer stream. It is the presentation surface; the fragments stay the workspace.

## 6. Storage

```
files/graphs/<id>.json      pipeline definitions
files/runs/<id>.json        run reports (counters, timings, preview, log)
files/exports/*.csv|json    share-sheet artifacts
shared_prefs/signal_settings
```

---

## 7. Verification (no Android SDK on the build host)

```
python3 tools/verify.py                 # parsing, imports, databinding, resources, layout
                                         # hygiene, manifest classes, agent.js syntax
python3 tools/typecheck.py              # project symbol table + method/arity resolution
python3 tools/template_check.py --selftest
                                         # java/JS extractor parity, with mutation selftest
python3 tools/node_spec_check.py         # palette/inspector fields ↔ runner config keys
python3 tools/simulate.py --selftest     # replays engine semantics against a fake site
./gradlew :app:testDebugUnitTest # JVM contract tests for the android-free engine core
```

Both `typecheck.py` and `template_check.py` ship a self-test that mutates the sources in
memory and asserts the checker notices — a green run means the checker actually looked.

`simulate.py` reproduces the navigate → select → extract → paginate loop (including the
infinite-pagination trap) so pagination budgets, template extraction and CSV projection are
covered without a device. `tools/check_all.sh` runs the whole set in one shot and is the
command to run before handing the project over.
