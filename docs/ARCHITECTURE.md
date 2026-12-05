# 代码结构（给要改这个 App 的人看）

一句话：**在真实的网页上点一下，把“长得一样”的那些东西批量抓下来，存成表格。**

界面是深色“监控室”风格（发光边框、等宽字体、实时拓扑图），那是照着参考录像做的氛围，
不影响功能。它底下跑的是一个自己写的爬虫引擎：HTML 解析、CSS 选择器、模板抽取、
翻页循环、条件判断，全在手机本地完成，不联网上传任何东西。

原来的 `cn` 工程（底部导航的模板）被原样复用成外壳：同样的 Gradle 配置、签名、包名。

---

## 1. 代码分成哪几层

```
com.example.cn
├── core/            进程级的东西：服务、日志、设置、抓取方式开关
│   ├── App               启动入口：读设置、初始化存储、装示例流程
│   ├── RunLog            全局日志（有上限的环形缓冲）+ 抓取日志导出
│   ├── RunService        当前这次运行的唯一负责人（极速 / 浏览器）
│   ├── Backend           抓取方式：极速模式 / 浏览器模式
│   ├── Settings          存在手机上的开关和上限
│   ├── Status            把 ok/error/aborted 翻成中文
│   └── Fmt               数字、字节、时间的格式化
│
├── crawler/         引擎 —— 除了一个不依赖界面的核心，不碰任何 Android UI
│   ├── Dom               HTML 解析 + CSS 选择器（没有第三方库）
│   ├── Extractor         {{text}} 这类写法
│   ├── Graph / GraphNode 流程模型 + 步骤目录（中文名和说明都在这里）
│   ├── RunContext        数据表、计数器、循环变量、去重
│   ├── PageSession       接口：极速 / 浏览器两种实现
│   ├── HeadlessSession   极速模式：直接 http 下载 + 本地解析
│   ├── GraphRunner       解释器（执行步骤、跳转、预算、计时）
│   ├── SampleLibrary     4 个装好的示例流程
│   └── CrawlPage         抓到的一页数据
│
├── webview/         浏览器模式 + 网页取点
│   ├── CrawlWebView      改造过的 WebView：统计资源、注入网页助手
│   ├── PageBridge        window.SignalDeck 这个 JS 接口（只有一个安全方法）
│   ├── PageAgent         加载 assets/web/agent.js
│   └── WebViewSession    浏览器模式下的 PageSession 实现
│
├── data/            存储
│   ├── GraphStore        files/graphs、files/runs、files/exports
│   └── RunRecord         运行记录 + 导出 CSV 用的投影
│
├── ui/
│   ├── home/HomeFragment        操作台（拓扑、指标、现成流程、日志流）
│   ├── live/LiveScopeFragment   取点浏览器（真浏览器 + 点选 + 即时抽取）
│   ├── gallery/GalleryFragment  流程库（带迷你预览）
│   ├── jobs/                    运行记录 + 运行报告 + CSV/JSON 分享
│   ├── scripts/ScriptsFragment  导入导出流程 JSON + 步骤说明 + 数据写法
│   ├── slideshow/               统计（所有运行合起来看）
│   ├── settings/                抓取方式、上限、调试开关、存储
│   ├── views/                   NodeGraphView、TopologyView、SelectorOverlay、
│   │                            LogStreamView、PanelView、MeterView、Sparkline…
│   └── web/BrowserActivity      浏览器里跑流程的窗口
│
└── studio/EditorActivity   流程编辑器（拖步骤、改参数、运行）
```

**一条硬规矩**：`crawler` 永远不 import `ui`；`ui` 永远不自己解析 HTML。

---

## 2. 一次“点一下 → 抓到表”是怎么走完的

1. **取点浏览器**用 `CrawlWebView` 打开网址，每次页面跳转后重新注入
   `assets/web/agent.js`（网页助手）。
2. 点 **点选** → 网页助手让整个页面进入十字光标模式，跟着手指高亮元素，
   点下之后**推出一个稳定的选择器**（有 id 用 id → 稳定的 class → nth-of-type 链），
   数一下这页有多少个一样的，把属性、文字、位置通过 `window.SignalDeck` 报给 App。
3. App 那边把**所有命中**的地方画上框（`SelectorOverlay`），显示命中数，
   让你 **先抓几条看看 / 立刻抓一次 / 加进流程**（加进去就是一个“抓数据”步骤）。
4. **流程编辑器**把步骤叠成一条流程，从上往下执行；
   “翻页”这一步会跳回第一个“打开网页”，列表抓取就是这么循环起来的。
5. 点 **开始运行**，`GraphRunner` 在选定的抓取方式上跑，
   把所有事情实时打进日志：网络请求、命中几个、抓到的样例、每步耗时。

### 步骤目录

| 步骤（代号） | 干什么 | 关键参数 |
|---|---|---|
| 打开网页 `navigate` | 打开一个网址 | `url`、`waitMs` |
| 等一等 `wait` | 等页面稳定 / 等某个元素出现 | `waitMs`、`ready` |
| 找列表 `select` | 圈出一批匹配的元素 | `selector`、`maxItems`、`field` |
| 抓数据 `extract` | 按模板抽取 | `selector`、`template`、`field`、`mode` |
| 取链接 `attr` | 只取某个属性 | `selector`、`attr`、`field` |
| 翻页 `paginate` | 跟“下一页”（有上限） | `next`、`maxPages`、`urlTemplate` |
| 进详情页 `detail` | 按某列链接逐条进去抓 | `column`、`selector`、`template` |
| 往下滚 `scroll` | 触发懒加载 | `passes` |
| 点一下 `click` | 标签页 / 加载更多 / 关弹窗 | `selector`、`index` |
| 输入文字 `input` | 打字并提交 | `selector`、`text`、`submit` |
| 跑脚本 `script` | 在网页里跑 JS | `script`、`field` |
| 条件判断 `cond` | 决定要不要继续 | `expr`、`onFalse` |

> 界面上显示的是中文名（“抓数据”），存进 json 的还是 `extract` —— 这样老文件还能读，
> 导出给别人也认得。中文名和一句人话说明都写在 `crawler/GraphNode.java` 的目录里。

### 翻页是怎么算的

`paginate` 最多跳 `maxPages - 1` 次：它执行时所在的那页，算是 `maxPages` 页里的第一页。
以下几种情况会提前停：找不到下一页、下一页地址已经抓过、到了总页数上限、用户点了停。
每跳一次，从“打开网页”到“翻页”之间的步骤都会重跑一遍 —— 这也是为什么抓数据的列是**往后追加**的。

### 选择器支持到哪

`tag`、`.class`、`#id`、`[attr]`、`[attr=value]`、`^=` / `$=` / `*=` / `~=`、
后代和 `>` 子元素、逗号并列、`:nth-child(n)`、`:nth-of-type(n)`（取点器用的就是这个）、
`:nth-last-of-type(n)`、`:first-child`、`:not(.class)`。
如果原生引擎和网页助手对某个写法的理解不一样，`tools/template_check.py` 会直接报错。

### 列是什么意思

`extract` 和 `attr` 默认**追加**，所以翻页循环会一页一页攒成一张长表
（`mode: replace` 可以改成覆盖）。
`select` 是**当前页快照**，用来给检查器看和数行数，不是最终数据。

### 抽取写法

```
{{text}}  {{html}}  {{outer}}  {{title}}  {{href}}  {{src}}
{{attr:data-id}}   {{.price}}   {{td[2]}}   {{el:h2 a}}   {{el:h2 a|href}}
{{var:name}}       {{row:0}}
```

“跑脚本”这一步认 `__meta`、`__links`、`__jsonld` 这三个现成的；
随便写 JS 只有浏览器模式能跑。

---

## 3. 两种抓取方式，同一个引擎

| | 极速模式 | 浏览器模式 |
|---|---|---|
| 怎么取网页 | `HttpURLConnection` + gzip | Chromium 真实渲染 |
| DOM 从哪来 | 自己写的 `crawler.Dom` 解析 | 网页助手读实时 DOM |
| JavaScript | 不执行 | 执行 |
| 速度 | 快，适合后台线程 | 慢，但看得见 |
| 适合 | 静态列表、表格、订阅源 | 单页应用 / 无限滚动 / 要登录 |

抓取方式是全局开关，顶部胶囊、启动面板、设置里都能切。
`GraphRunner` 只认 `PageSession` 这一个接口，所以两种方式的抽取规则完全一样。

---

## 4. 跑起来有这些保障

* **有上限**：步骤执行次数、下载页数、翻页次数（默认 900 / 60 / 60，页数上限来自
  “设置 → 一次最多翻几页”），还有每列行数上限（默认 2000）—— 到顶就截断并记日志，不会无限涨。
* **有超时**：每个页面操作都带超时，打开网页 30 秒。
* **会去重**：下一页地址抓过就直接停。
* **能中断**：节点之间检查停止标记；同时关掉页面会话，
  所以卡在导航或探测上的步骤会立刻返回；已经抓到的数据保留，运行记为“已停止”。
* **允许某步失败**：勾了“这步失败也接着往下跑”的节点，出错只记一条警告。
* **有记录**：每步耗时和命中数、行数、页数、请求数、脚本执行次数、错误数、状态、完整日志
  —— 都存下来，能翻、能导出 CSV/JSON。

---

## 5. 大屏模式

`WallActivity` 就是参考录像里那个画面：强制横屏、全屏、四格同时显示
（日志流、拓扑雷达、流程图形、流程原文），数据来自同一个 `RunService`。
它只是“看板”，干活的还是各个页面。

## 6. 数据存在哪

```
files/graphs/<id>.json      流程定义
files/runs/<id>.json        运行记录（计数器、耗时、预览、日志）
files/exports/*.csv|json    分享出去的文件
shared_prefs/signal_settings  设置
```

---

## 7. 没有 Android SDK 怎么检查

```
python3 tools/verify.py                 # 语法、导入、绑定、资源、布局、清单、agent.js
python3 tools/typecheck.py              # 项目符号表 + 方法/参数个数
python3 tools/semcheck.py               # 变量声明、方法重复、lambda 参数个数、Framework 成员
python3 tools/template_check.py --selftest   # Java/JS 抽取一致性（带自检测试）
python3 tools/node_spec_check.py        # 步骤面板字段 ↔ 引擎真正读的键
python3 tools/simulate.py --selftest    # 用假站点回放引擎语义
cd cn && ./gradlew :app:testDebugUnitTest    # 引擎核心的 JVM 单元测试
```

`typecheck.py` 和 `template_check.py` 自带“自检测试”：会在内存里故意把代码改坏，
确认检查器真的报错 —— 绿灯才说明它真的看了。
`simulate.py` 会重放“打开 → 找列表 → 抓 → 翻页”整条链路（包括翻页死循环那个坑），
所以翻页上限、模板抽取、CSV 投影这些不用设备也能验证。
`tools/check_all.sh` 一次跑完，交活之前跑这个。

> 提醒：这些检查全绿 **不等于能编译**。真正算数的是真机上的 `assembleDebug`。
