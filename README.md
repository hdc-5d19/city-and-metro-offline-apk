# 城市与地铁 · 非官方离线安卓版（社区协作版）

> **非官方，不是原作者 VinsonFung 或官方发布。**
> 仅供个人学习、研究、测试、私人娱乐等**非商业用途**；**严禁商业使用**。
> 原游戏《城市与地铁》v3.2 的版权与许可归原作者所有；详见 [LICENSE.txt](LICENSE.txt) 与 [THIRD_PARTY_NOTICES.txt](THIRD_PARTY_NOTICES.txt)。

这是一个社区维护的《城市与地铁》v3.2 离线安卓封装：强制横屏、兼容旧 Android WebView，并把手机横屏下的工具栏、满意度页、界面大小等做了适配。仓库中保留了**可编辑的游戏运行文件**，方便维护者和朋友一起修改界面或交互。

## 下载

- 安装包与电脑离线包请看 **[Releases](https://github.com/hdc-5d19/city-and-metro-offline-apk/releases/latest)**。
- 最新版本：**v3.3.0**（`versionCode 41`；游戏内容仍为 v3.2）。
- 仓库不提交 APK / 离线 ZIP；这些文件放 Releases，仓库只放可修改的工程和说明。
- 校验值见每个 Release 的 `SHA256SUMS.txt`。

## 最新版本概览（v3.2.5 → v3.3.0）

- **v3.3.0**：方式选择 `odOrigin` 改用 Rust 编译的 WebAssembly 内核（`assets/web/js/od-kernel.js`，失败自动回退 JS），数值与 JS 版逐位一致，单次 iterate 预热后约快 14–17%，主线程与 OdPool 工作线程均已接入。
- **v3.2.8**：`fexp` 查表指数、直线距离复用、目的 p 循环展开、临时数组复用与局部标量累加；月度指标与 v3.2.7 偏差约 0.00023%（< 0.01%）。
- **v3.2.7**：荣耀 Play 5T（NZA-AL00）720p 触屏机专项预设，起始 0.85 倍像素密度并限制回升档位。
- **v3.2.6**：动态分辨率，帧间隔偏高时逐级降低主画布内部像素密度。
- **v3.2.5**：算法层优化：Logit 两次 exp 合并、选站权重查表、top-240 候选、月度汽车行程表复用、交通快照只存非零对、2 核线程预算还给道路线程。
- 更细的版本说明见各 Release 与 [CHANGELOG.md](CHANGELOG.md)。

## v3.2.4 改动回顾

- **强制横屏**（`sensorLandscape`），适配 720p 级别横屏手机。
- **旧 WebView 兼容**：针对 Android 10 等旧系统常见的 Chromium 83 WebView，补齐缺失 API、降级语法和部分 CSS（`translate` / `inset` / `dvh` 等）；这是最初“能进去但开不了局”的主要原因。
- **横屏 UI**：
  - 主工具栏移到屏幕右侧，竖向侧栏（选择/建站、绘线/修改、拆除/取消）；
  - 底部“建设 / 车站 / 换乘通道…”选项条放在左下圆按钮和右侧侧栏之间，三者不互相遮挡；
  - 满意度 / 地铁芯窗口全屏、侧栏文字、关闭按钮；点满意度入口直接进居民满意度；
  - 新增 **设置 → 画面 → 界面大小 → 极小**（0.72），让地图露出更多；右侧工具栏按钮在极小档下仍保持约 42×34 的实际点按尺寸。
- 旧内核缺 flex gap 时，开始菜单、顶栏、底部按钮、满意度侧栏和工具栏的关键间距已补。
- 原生启动加载页、缩短首次说明、保持屏幕常亮、自动保存/返回键行为等离线外壳功能。
- **性能优化（v3.2.4）**：
  - 修复旧 WebView 缺少全部 `TypedArray.prototype.at` 导致拆/改区间报“操作未能完成”的问题；
  - 月结期间停止 120ms 反复整幅重绘并跳过标注；自动保存延后到 3s；月度结算尾部与 OD 降级循环增加让出点；
  - 触屏设备去掉 `backdrop-filter`、改用实色；隐藏页里的动画暂停；镜头静止时整层标注一次缓存，每帧只贴一张；tile worker 不再因触屏固定为 1；
  - 对比测试和未完成项见 [PERFORMANCE.md](PERFORMANCE.md)。

更细的版本记录见 [CHANGELOG.md](CHANGELOG.md)。

## 和朋友一起修改

这个仓库按“可协作修改”组织：

- 游戏本体和修改后的运行文件都在 **`assets/web/`**。改 UI/交互通常从这里开始：
  - `assets/web/css/style.css`：游戏样式；
  - `assets/web/js/*.js`：游戏逻辑与界面；
  - `assets/web/js/compat-ui.js`、`assets/web/css/compat.css`：这个离线版特有的手机横屏/旧内核适配；
  - `assets/shell.js`：注入到页面里的外壳逻辑（下载、外链、返回键等）；
  - `src/`、`res/`、`AndroidManifest.xml`：安卓外壳。
- 改完在本地构建 APK、装到手机测试即可；`build.sh` 直接打包仓库里的 `assets/web/` 和 `assets/shell.js`，不会覆盖你改过的游戏文件。
- 只想预览网页改动：在 `assets/web/` 里运行 `python3 -m http.server 8080`，电脑浏览器打开 `http://127.0.0.1:8080/`（手机端兼容补丁/安卓外壳仍在 APK 里时才完整生效）。
- 协作方式：维护者把朋友加为仓库 Collaborator 后可直接 push；其他朋友可以 Fork 后提 Pull Request。
- 规则见 [CONTRIBUTING.md](CONTRIBUTING.md)。请不要把签名密钥、密码、个人设备信息或 APK 二进制提交进仓库。
- **签名说明**：仓库不含签名密钥。朋友本地构建的 APK 只能用于测试；正式更新包由维护者用私有密钥签名后发布，否则无法覆盖安装现有版本。

## 仓库结构

```
AndroidManifest.xml
assets/
  shell.js                 注入到游戏页面的外壳脚本
  web/                     可直接运行、可直接修改的游戏文件（含本项目的兼容/UI 修改）
build.sh                   从仓库内 assets/web 构建 APK（不含签名密钥）
res/                       安卓图标与主题资源
src/                       安卓外壳 Java 源码（WebView、AssetServer、下载导出等）
LICENSE.txt                原项目非商业使用许可证
THIRD_PARTY_NOTICES.txt    第三方声明
licenses/                  第三方许可原文（ODbL、Rust、Simple Icons 等）
NOTICE.md                  非官方说明、修改范围与署名
PERFORMANCE.md             v3.2.4 性能优化记录与基准测试
CHANGELOG.md               版本记录
CONTRIBUTING.md            协作与提交流程
```

关于和上游 v3.2（提交 `ffeb5cb`）的逐项差异，见 [NOTICE.md](NOTICE.md) 和 `assets/web/COMPAT-INFO.txt`。

## 构建 APK

需要：

- JDK（`javac` / `keytool` / `java`，已用 JDK 21 验证；`-source 8 -target 8`）；
- Android SDK：`platforms/android-34/android.jar` 和 `build-tools/34.0.0`（`aapt2`、`zipalign`、`lib/d8.jar`、`lib/apksigner.jar`）；
- 常规命令：`zip`、`unzip`、`sha256sum`；
- 无需 Gradle，也无需联网。

```bash
export ANDROID_SDK_ROOT="$HOME/Android/Sdk"   # 改成你的 Android SDK 路径

# 首次需要准备一个签名密钥（密钥和密码不要提交）
keytool -genkeypair -keystore keystore/release.jks -alias citymetro \
  -keyalg RSA -keysize 2048 -validity 10000
KS_PASS='你的密钥密码' bash build.sh
```

- 产物在 `dist/`，文件名按 `AndroidManifest.xml` 的 `versionName` 生成。
- 如果 `keystore/release.jks` 不存在，脚本会用 `KS_PASS` 自动生成一个新密钥；也可以自行用 `KS_PATH` / `KS_ALIAS` / `KS_PASS` 指定。
- 本仓库发布的 Release APK 使用维护者的私有密钥签名；你自己的密钥签出的 APK 不能直接覆盖安装它（签名不同，需要先卸载）。**请保持官方 Release 的签名密钥私密且备份好**。
- 非标准 SDK 布局时，可用 `AAPT2=/path/to/aapt2 ZIPALIGN=/path/to/zipalign` 指定工具。

## 已知限制

- 旧 Android WebView（Chromium 83）不支持部分现代 CSS（`color-mix()`、`:has()`、完整 flex gap 等），界面会比现代浏览器更紧凑；已对主要区域做补丁和近似验证，实际观感以真机为准。
- 右侧主工具栏为了在 336/288px 高的横屏内容区放得下，采用两列三行；如果你要改回单列，需要同时调整右侧面板和底部选项的避让。
- 极小界面档会让顶栏、左侧图标、底部选项等一起缩小；如果某处按钮在极小档下觉得难按，可先用“小”或“标准”，或用 issue / PR 补最小触控尺寸。
- 应用没有账号/云同步；存档在应用内，卸载、清除数据或换机前请用游戏内导出备份。
- **性能（v3.2.4）**：已针对报告中的主要渲染和月结问题做优化；大存档首次载入/月结仍以交通求解为主，耗时仍长；主题切换、内存占用与部分载入优化尚未完成。真实旧 WebView 上的表现仍需实机确认。
- 不隐藏系统栏，避免刘海/挖孔遮挡游戏 HUD。

## 许可与署名

- 原游戏及其修改：**VinsonFung – 城市与地铁 / City and Metro 非商业使用许可证 1.0**（[LICENSE.txt](LICENSE.txt)），**严禁商业使用**；保留全部版权、第三方声明与署名，修改已明确标注。
- 本仓库新增的离线外壳、兼容补丁、构建脚本和文档：仅用于本项目的非商业使用、修改与分享，**未另行授予商业使用权**。
- 第三方材料继续适用其自身许可（OpenStreetMap ODbL 1.0、OpenCC、pinyin-pro、Rust MIT/Apache、Simple Icons CC0 等），原文见 [licenses/](licenses/) 和 [THIRD_PARTY_NOTICES.txt](THIRD_PARTY_NOTICES.txt)。
- 本项目与原作者及官方页面没有隶属、审核或背书关系。若原作者认为此离线打包或分发方式不妥，应以原作者的要求为准。
- 官方渠道：<https://github.com/VinsonFung/city-and-metro> ／ <https://city-and-metro.pages.dev> ／ <https://www.bilibili.com/toy/city-and-metro/>
