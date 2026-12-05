# Building SIGNAL/DECK

The project is the **original `cn` Android project**, kept bit-for-bit compatible with its
build setup. Everything added by this work is plain Java + resources + one JavaScript asset;
there are no new Gradle plugins and no new third-party dependencies.

---

## 1. Requirements

| tool | version |
|---|---|
| JDK | 17 (Gradle toolchain) |
| Gradle | 8.7+ (or the bundled wrapper) |
| Android SDK platform | 36 (`compileSdk = 36`) |
| Build tools | 36.x |
| minSdk / targetSdk | 26 / 36 |
| device | Android 8.0+ with a WebView/Chromium ≥ 100 (anything current) |

`androidx.webkit` is already a dependency, so a modern system WebView is a hard requirement:
the live scope injects `assets/web/agent.js` and talks to it through
`WebViewCompat`/`evaluateJavascript`.

---

## 2. Assemble

```bash
cd cn

# debug apk
./gradlew :app:assembleDebug

# release apk (signed with the bundled release.keystore via release.properties)
./gradlew :app:assembleRelease

# install on a connected device
./gradlew :app:installDebug
adb shell am start -n com.example.cn/.MainActivity
```

Artifacts land in `cn/app/build/outputs/apk/{debug,release}/`.

If the Gradle wrapper cannot reach the network on the build host, open the `cn` folder in
AndroidIDE (or any IDE with a local Gradle distribution and a pre-populated Maven cache) and
use its build action — the module layout, `settings.gradle.kts` and dependency list are
unchanged from the starter project.

### Release signing

`app/build.gradle.kts` already reads `release.properties` (`storeFile`, `storePassword`,
`keyAlias`, `keyPassword`) and creates the `release` signing config only when all four keys
are present. `cn/release.keystore` ships with the project. To use your own key:

```bash
keytool -genkeypair -v -keystore release.keystore -alias signal \
        -keyalg RSA -keysize 2048 -validity 10000
# then edit release.properties accordingly
```

> Treat `release.keystore` / `release.properties` as development credentials. Replace them
> before publishing anywhere.

---

## 3. What changed vs. the starter project

* `app/src/main/java/com/example/cn/**` — the whole feature set (crawler engine, webview
  instrumentation, UI).
* `app/src/main/res/**` — the dark "command deck" design system, 20 layouts, palette,
  drawables, styles, navigation graph.
* `app/src/main/assets/web/agent.js` — the injected page agent (picker + extraction mirror).
* `AndroidManifest.xml` — `android:name=".core.App"`, four activities, `usesCleartextTraffic`
  for http targets, INTERNET/ACCESS_NETWORK_STATE/VIBRATE/POST_NOTIFICATIONS.
* `res/xml/file_paths.xml` — `FileProvider` paths for CSV/JSON share.

Nothing was removed from the Gradle setup, so the starter project's release pipeline still
works.

---

## 4. Runtime notes

### WebView

* JavaScript, DOM storage and mixed content are enabled because crawling arbitrary public
  sites requires it; file/content access, geolocation and form saving are disabled.
* `addJavascriptInterface` exposes exactly **one** class (`PageBridge`) with **one** method
  (`post(String json)`). It parses JSON and never executes page-supplied code on the Java
  side. The bridge is only registered on `CrawlWebView`, which is used for crawling and for
  the picker.
* The agent is re-injected after every navigation and re-announces itself
  (`agent-ready`), so single-page apps that replace the DOM keep working.
* On API < 26 WebView is not supported by `minSdk = 26`; no legacy fallback is shipped.

### Cleartext

`android:usesCleartextTraffic="true"` is set so http targets and local dev servers can be
crawled. Browsers/WebView still refuse some mixed-content frames; use https targets when
possible.

### Storage

All data lives in the app's private files dir:

```
files/graphs/*.json     pipeline definitions
files/runs/*.json       run reports
files/exports/*.csv|json
```

`SETTINGS → WIPE RUN ARCHIVE` clears runs **and** export artifacts; `RESET EVERYTHING`
restores preference defaults only.

---

## 5. Verifying a change without an Android device

The repository ships three checkers; all of them run on a plain Python 3 install (javalang is
the only extra dependency, and it is optional for `verify.py`).

```bash
python3 tools/verify.py      # java parse, imports, unused imports, manifest classes,
                             # databinding ids, R.* / @resource references, agent.js syntax
python3 tools/typecheck.py   # project-wide symbol table: unknown types, unknown methods,
                             # arity mismatches (works on plain .java sources)
python3 tools/template_check.py --selftest
                             # java vs page-agent extractor parity (+ mutation selftest)
python3 tools/node_spec_check.py
                             # palette/inspector fields vs the keys the runner reads
python3 tools/simulate.py --selftest
                             # replays navigate → select → extract → paginate against a
                             # local fake site, including an infinite-pagination trap
node --check cn/app/src/main/assets/web/agent.js
```

Or run everything at once:

```bash
bash tools/check_all.sh      # verify + typecheck + template parity + engine self-test + js
```

`typecheck.py` is deliberately stricter than a normal build: it resolves receivers by local
declaration, class field, then package scope, and reports calls to methods that do not exist
on the resolved type. It is the safety net for edits made without a compiler.

---

## 6. Static checks (no SDK required)

```bash
./tools/check_all.sh          # verify + typecheck + semcheck + template + node spec + simulator
```

`semcheck.py` resolves names and lambda arities with javalang. It catches the error shapes that
javac reports but a regex cannot: duplicate methods, undeclared variables, lambda/interface
arity mismatches and members that only exist on Activity/Service.

## 7. JVM contract tests

`cn/app/src/test/java/com/example/cn/crawler/EngineContractTest.java` covers the parts of the
engine that have no Android dependency: html parsing (entities, unclosed tags, implicit
`tbody`), selector semantics, every documented template token, row projection, condition
grammar and graph JSON round-tripping.

```bash
./gradlew :app:testDebugUnitTest          # with a normal SDK/JDK setup
```

Only `junit:junit:4.13.2` was added (`testImplementation`), so the production APK is unchanged.

---

## 8. Manual smoke test (device)

1. Launch → the deck shows the four seeded pipelines.
2. `LIVE SCOPE` → `https://quotes.toscrape.com/` loads; the ticket under the address bar
   reports the page title and the request/resource counters increment.
3. `PICK ON PAGE` → tap a quote → selector, match count and attributes appear; the page
   highlights **every** match.
4. `EXTRACT NOW` → values stream into the inspector and the event console.
5. `→ GRAPH` → jump to the studio with an `extract` node appended.
6. `EXECUTE` (headless) → nodes turn green/red as they run; the wall/console stream, then the
   run report opens with a data table.
7. `CSV` → share sheet shows a real file with quoted cells.
8. Top bar `WALL` → landscape four-panel operations wall; `RUN` replays the pipeline there.
9. `SETTINGS` → backend flips to `WEBVIEW`; `EXECUTE` now opens a visible browser that
   performs the same crawl on the rendered DOM.
10. Rotate / background the app mid-run → the run survives (it is owned by `RunService`, not
    by an activity) and the deck ticker keeps reporting.

---

## 9. Known limits

* The headless backend has no JavaScript engine: SPA targets must use the `WEBVIEW` backend
  (or a `WAIT` + API `navigate`).
* `{{script}}` probes that need `fetch`/timers only work on the rendered backend.
* No proxy/anti-bot handling, no distributed queue, no scheduler — this is a single-device
  studio, by design.
* Reports show 12 sample rows per column; exports contain the full dataset up to 120k cells
  (above that budget the sampled rows are exported and the export dialog says so).
