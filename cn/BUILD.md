# 编译与打包

这个 `cn/` 就是**原来那份 `cn.7z` 里的 Android 工程**，构建配置保持原样，一个都没动。
这次加的东西全是普通 Java 代码 + 资源文件 + 一个 JavaScript 文件，没有引入任何新的
Gradle 插件或第三方库（只多加了一个测试用的 junit）。

---

## 1. 需要装什么

| 工具 | 版本 |
|---|---|
| JDK | 17（Gradle 用的就是 17） |
| Gradle | 8.7 以上，或者直接用工程里带的 wrapper |
| Android SDK 平台 | 36（`compileSdk = 36`） |
| 构建工具 | 36.x |
| 最低/目标系统 | Android 8.0 到 16（minSdk 26 / targetSdk 36） |
| 手机 | Android 8.0 以上，系统 WebView 是新的（Chromium 100 以上，近几年的手机都满足） |

为什么要求新 WebView：取点浏览器要把 `assets/web/agent.js` 塞进网页里，
再通过 `WebViewCompat` 和它对话，太老的 WebView 做不到。

---

## 2. 打包

```bash
cd cn

# 调试包
./gradlew :app:assembleDebug

# 正式包（用工程自带的 release.keystore 签名，配置在 release.properties）
./gradlew :app:assembleRelease

# 直接装到连着的手机上
./gradlew :app:installDebug
adb shell am start -n com.example.cn/.MainActivity
```

产物在 `cn/app/build/outputs/apk/debug/` 和 `release/`。

在手机上用 **Code On the Go** 或 AndroidIDE：直接把 `cn` 这个文件夹打开，
点构建就行，模块结构、依赖列表跟原工程完全一样。

### 正式签名

`app/build.gradle.kts` 会读 `release.properties` 里的四个值（`storeFile`、`storePassword`、
`keyAlias`、`keyPassword`），四个都在才会启用正式签名。`cn/release.keystore` 是工程自带的。
想换自己的证书：

```bash
keytool -genkeypair -v -keystore release.keystore -alias signal \
        -keyalg RSA -keysize 2048 -validity 10000
# 然后照着改 release.properties
```

> `release.keystore` 和 `release.properties` 只当开发测试用，真要发布到应用商店请换掉。

---

## 3. 相比原始工程改了什么

* `app/src/main/java/com/example/cn/**` —— 全部功能：爬虫引擎、网页取点、界面。
* `app/src/main/res/**` —— 深色“操作台”风格的界面：24 个布局、配色、图标、样式、导航。
  界面文字全部改成中文，集中放在 `res/values/strings.xml`（216 条），方便以后统一改。
* `app/src/main/assets/web/agent.js` —— 注入到网页里的“网页助手”：负责点选和读取页面。
* `AndroidManifest.xml` —— 四个 Activity，允许 http 明文访问（为了方便抓 http 站点），
  申请了网络、网络状态、震动、通知权限。
* `res/xml/file_paths.xml` —— 导出 CSV/JSON 后分享用的 `FileProvider` 路径。

原来的 Gradle 配置一点没删，原来的发布流程照样能用。

---

## 4. 运行时的几件事

### WebView

* 打开了 JavaScript、DOM 存储、混合内容 —— 因为要抓的网页什么样都有，不打开就抓不全。
  文件访问、定位、自动填充表单是关掉的。
* 网页和 App 之间只开了一个口子：一个类（`PageBridge`）、一个方法（`post(String json)`），
  只解析 JSON，**绝不会执行网页传来的代码**。这个口子只在抓取用的 `CrawlWebView` 上注册。
* 每次跳页面都会重新注入一次网页助手，并主动上报“我好了”（`agent-ready`），
  所以那种“整页重画”的单页应用也不会失灵。
* 没有为 Android 8.0 以下做兼容 —— 最低就是 8.0。

### http 明文

`android:usesCleartextTraffic="true"`，是为了能抓 http 的站点和本地开发服务器。
浏览器本身还是会拦一部分混合内容，能选 https 就选 https。

### 数据存哪

全部在 App 自己的私有目录里：

```
files/graphs/*.json     流程定义
files/runs/*.json       运行记录
files/exports/*.csv|json  导出的文件
```

**设置 → 清空运行记录** 会把运行记录和导出文件一起清掉；
**恢复默认设置** 只把开关和上限恢复默认，流程和数据都不动。

---

## 5. 没有 Android 设备时，怎么确认没改坏

工程里带了几套检查脚本，只需要 Python 3（`verify.py` 不装 javalang 也能跑，
`semcheck.py` / `typecheck.py` 需要 `pip install javalang`）。

```bash
python3 tools/verify.py      # Java 语法、导入、清单里的类、布局 id、R.* / @string 引用、
                             # agent.js 语法
python3 tools/typecheck.py   # 全项目符号表：类型在不在、方法在不在、参数个数对不对
python3 tools/semcheck.py    # 变量有没有声明、方法有没有重复定义、lambda 参数个数对不对、
                             # Framework 里根本没有的成员（比如 View.getLooper()）
python3 tools/template_check.py --selftest
                             # Java 与网页助手的抽取写法是否一致（会故意改坏来自证）
python3 tools/node_spec_check.py
                             # 步骤面板上的字段 ↔ 引擎真正去读的那些键
python3 tools/simulate.py --selftest
                             # 用假站点把“打开→选列表→抓→翻页”跑一遍，
                             # 连翻页死循环这种坑都覆盖
node --check cn/app/src/main/assets/web/agent.js
```

一次全跑：

```bash
bash tools/check_all.sh      # 上面这些的合集 + agent.js 语法
```

`typecheck.py` 比正常编译还严格一点：它按“局部变量 → 类字段 → 包内”的顺序推断接收者类型，
再检查调用的方法在不在。这是没有编译器时唯一的安全网。

> **重要**：这些检查全绿 **不代表一定能编译**。之前就有过 20 个编译错误全部漏检的情况
> （重复定义的方法、没声明的变量、lambda 参数个数不对、少 import）。
> 所以现在加了 `semcheck.py` 专门补这几类；但最后仍然以真机 `assembleDebug` 的结果为准。

---

## 6. 不改代码也能确认它在干活：跑一遍

1. 打开 App → 操作台能看到 4 个现成流程。
2. 点 **取点浏览器** → `https://quotes.toscrape.com/` 能打开；地址栏下面的小字会显示
   网页标题，请求数、资源数会往上走。
3. 点 **点选** → 在网页上点一条名言 → 下面出现选择器、命中数、属性；页面上所有命中的地方被框出来。
4. 点 **立刻抓一次** → 抓到的内容出现在下面的列表和日志里。
5. 点 **加进流程** → 跳到编辑器，流程尾部多了一个“抓数据”步骤。
6. 点 **开始运行**（极速模式）→ 步骤一个个变绿或变红，日志在滚，跑完自动打开报告。
7. 点 **导出 CSV** → 弹出分享，文件是真的（用引号包好的格子）。
8. 顶部 **大屏** → 横屏四格；点 **运行** 能在那里重跑一遍。
9. **设置** → 抓取方式切成浏览器模式 → 再点开始，会打开一个真浏览器把同样的活干一遍。
10. 跑到一半把 App 切后台或转屏 → 任务不会死（它由一个前台服务接管），回来后数据还在。

---

## 7. 已知的边界（不是 bug，是有意为之）

* **极速模式没有 JavaScript 引擎**：全靠脚本渲染的网站请用浏览器模式（或者用“等一等”+ 接口地址）。
* 需要 `fetch`、定时器的 `{{script}}` 探测，只有浏览器模式能跑。
* 不做代理、不做反爬对抗、不做分布式、不做定时任务 —— 这就是个“一个人在手机上用”的工具。
* 报告里每列只展示 12 行样例；导出最多 12 万个格子，超了就只导样例行，导出弹窗会写清楚。
