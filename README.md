# SIGNAL/DECK

**可视化爬虫工作台** — 一个可以直接跑在手机上的可视化网页抓取平台。

在真实浏览器里点选元素 → 自动生成 CSS 选择器 → 拼成可视化节点图 → 一键执行，
抓取过程实时可见（网络、选择器命中数、抽取样本、耗时、拓扑图、事件流），
结果可预览、可导出 CSV / JSON、可分享。

界面语言参考了那类"指挥中心"录像：深色金属面板、霓虹信号色、单色等宽字体、
实时拓扑雷达、终端事件流、红/绿/琥珀状态灯。

---

## 快速开始

1. 打开 APP，进入 **DECK**（操作台）
2. 点 **LIVE SCOPE**，地址栏默认 `https://quotes.toscrape.com/`
3. 页面加载完后点 **PICK ON PAGE**，此时页面进入取点模式
4. 点击任意元素（例如某条名言），下方立即显示：
   - 生成的选择器（例如 `div.quote:nth-of-type(2) span.text`）
   - 匹配数量（绿色 = 多个，说明适合当列表节点）
   - 元素属性 / 文本摘要
   - 页面上所有命中元素的边框高亮
5. 点 **EXTRACT NOW** 立刻抓一次；或点 **→ GRAPH** 把它塞进当前管线
6. 打开 **STUDIO**（GRAPH STUDIO）拖拽节点、改参数，点 **EXECUTE**
7. 抓完自动跳 **RUN 报告**：指标、数据表格、节点耗时、完整日志，右上角 **CSV / JSON / SHARE**

预置了 4 条可直接跑的样例管线（DECK → FEEDS，或 PIPELINE LIBRARY）：

| 样例 | 目标站点 | 演示的能力 |
|---|---|---|
| hn · top stories | news.ycombinator.com | 列表 + 属性抽取 + 翻页 |
| quotes · paginated | quotes.toscrape.com | 文本/作者/标签 + 翻页合并 |
| books · detail drill | books.toscrape.com | 列表 → 逐条进详情页补字段 |
| wiki · table scrape | en.wikipedia.org | 表格 `{{td[n]}}` 抽取 + 懒加载滚动 |

> 请只抓取允许抓取的公开站点，遵守目标站点的 robots 与条款。默认带 250ms 礼貌延迟。

---

## 功能地图

| 界面 | 作用 |
|---|---|
| **DECK** | 拓扑雷达、健康度、管道指标、当前管线控制、FEEDS、最近运行、事件流 |
| **LIVE SCOPE** | 真实浏览器 + 取点器 + 选择器预览 + 即时抽取 + 页面信息 |
| **STUDIO** | 可视化管线编辑器：12 种节点、拖拽、缩放、检查器、执行态高亮 |
| **PIPELINE LIBRARY** | 管线列表 + 迷你画布预览、复制/删除/RUN |
| **RUN ARCHIVE / 报告** | 历史运行、数据表、节点耗时、CSV/JSON 导出与分享 |
| **SCRIPT LIBRARY** | 管线 JSON 导入导出、节点字段参考、模板 token 手册 |
| **WALL** | 横屏四联屏作战墙：事件流 / 拓扑图 / 管线图 / 管线源码，可当场执行 |
| **TELEMETRY** | 全量聚合：节点类型分布、域名活动、吞吐曲线 |
| **SETTINGS** | 后端切换（HEADLESS / WEBVIEW）、上限、控件开关、存储清理 |

---

## 两种执行后端（同一个引擎）

| | HEADLESS | WEBVIEW |
|---|---|---|
| 抓取 | `HttpURLConnection` + gzip | Chromium 渲染 |
| DOM | 内置解析器 + 选择器引擎 | 页面实时 DOM |
| JavaScript | 不支持 | 支持（SPA / 懒加载 / 登录） |
| 速度 | 快 | 慢但可视化 |

点击顶部 `HEADLESS/WEBVIEW` 胶囊即可切换；WEBVIEW 模式下执行会打开真实网页，
能看着引擎一步步操作页面，节点命中时画布与页面同步高亮。

---

## 节点类型

`NAVIGATE` `WAIT` `SELECT` `EXTRACT` `ATTR` `PAGINATE` `DETAIL` `SCROLL` `CLICK`
`INPUT` `JS EVAL` `BRANCH`

`EXTRACT` / `ATTR` 节点默认**追加**列（翻页时逐页累积），`mode=replace` 可改成覆盖；
`SELECT` 的列是「当前页快照」，用于检查器与行数统计。

抽取模板 token：

```
{{text}} {{html}} {{outer}} {{title}} {{href}} {{src}}
{{attr:data-id}} {{.price}} {{td[2]}} {{el:h2 a}} {{el:h2 a|href}} {{var:name}} {{row:0}}
```

JS 探针（WEBVIEW）：`__meta` `__links` `__jsonld`，任意 JS 亦可。

---

## 工程说明

* **零第三方依赖**：只用 Android SDK + androidx appcompat/recyclerview/webkit/material/core，
  保证在离线 AndroidIDE 环境也能构建。
* **自研 HTML 解析器 + CSS 选择器引擎**（`crawler/Dom.java`）：容错分词、隐式闭合、
  隐式 `tbody`、实体解码、属性选择器、`:nth-child` 等。
* **安全边界**：`addJavascriptInterface` 只暴露一个字符串回调方法；WebView 关闭文件访问、
  阻断外跳 scheme；页面异常不崩溃引擎。
* **可观测**：所有层统一走 `RunLog`，UI 控制台与运行报告看到的是同一份有序事件流。
* **执行保护**：节点/页面/翻页硬预算、按列行数上限（超出截断并记录 skipped）、导航超时、
  去重、可中断、可选节点失败不致命、后台运行由前台服务保活。
* **持久化**：`files/graphs`、`files/runs`、`files/exports`，写文件走「临时文件 + rename」防截断，
  CSV 带 BOM（Excel 直接打开中文不乱码），通过 `FileProvider` 分享。
* **可中断**：`ABORT` 会关闭当前页面会话，正在等待的节点立刻返回（不会卡 30s 超时）。

详见 [docs/ARCHITECTURE.md](docs/ARCHITECTURE.md)。

---

## 验证（构建机无 Android SDK）

```bash
bash tools/check_all.sh                 # 一键全检（下面 5 项的合集）

python3 tools/verify.py                 # 解析 / 导入 / databinding / 资源 / 布局 / 清单类
python3 tools/typecheck.py              # 项目符号表，方法存在性与参数数量
python3 tools/template_check.py --selftest  # Java 与页面 agent 的抽取模板一致性
python3 tools/node_spec_check.py        # 节点目录 ↔ 引擎实际读取的配置键
python3 tools/simulate.py --selftest    # 用假站点回放引擎语义（含翻页死循环、条件分支）
node --check cn/app/src/main/assets/web/agent.js
```

`typecheck.py` / `template_check.py` 都自带变异自检：先在内存里改坏源码，确认检查器
真的报错，才相信它们的绿灯。

引擎核心（HTML 解析 / CSS 选择器 / 模板抽取 / 行投影 / 条件表达式 / 图 JSON）不含 Android
依赖，另有 JVM 契约测试：`./gradlew :app:testDebugUnitTest`。

构建：详见 [cn/BUILD.md](cn/BUILD.md)（gradle 命令、签名、WebView/明文流量说明、设备冒烟清单）。
