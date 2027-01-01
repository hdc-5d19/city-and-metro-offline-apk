# 城市与地铁 · 非官方离线安卓版（v3.8.0）

> **非官方，不是原作者 VinsonFung 或官方发布。**
> 仅供个人学习、研究、测试、私人娱乐等**非商业用途**；**严禁商业使用**。
> 原游戏《城市与地铁》v3.8.0 的版权与许可归原作者所有；详见 [LICENSE.txt](LICENSE.txt) 与 [THIRD_PARTY_NOTICES.txt](THIRD_PARTY_NOTICES.txt)。

这是社区维护的《城市与地铁》**v3.8.0** 离线安卓封装（上游提交 `60e1f4eb`，2026-12-31）：强制横屏、兼容旧 Android WebView（Chromium 83 级别），并针对低内存 720p 触屏手机做了性能优化。仓库中保留了**可编辑的游戏运行文件**，方便维护者和朋友一起修改。

## 下载

- 安装包与电脑离线包请看 **[Releases](https://github.com/hdc-5d19/city-and-metro-offline-apk/releases/latest)**。
- 最新版本：**v3.8.0**（`versionCode 42`，游戏内容同步上游 v3.8.0）。
- 仓库不提交 APK / 离线 ZIP；这些文件放 Releases，仓库只放可修改的工程和说明。
- 校验值见每个 Release 的 `SHA256SUMS.txt`。
- 与旧离线版（v3.2.x / v3.3.0）使用同一签名，可直接覆盖安装并保留应用数据与存档；**历史 APK 与旧 Release 不会被覆盖**。

## 本版（v3.8.0）概览

- **升级游戏内容**：从 v3.2 升级到上游 v3.8.0（约 267 文件、57 万行新增，含新交通模型、WebGL2 三维渲染、地铁圈、经营任务等）。旧存档首次载入会由游戏自动升级并保留“升级前备份”。
- **旧 WebView 兼容（目标 Chromium 83 / Android 10）**：
  - Babel 降级 27 个 JS 文件的 75 处 `??=` / `||=` / `&&=` 逻辑赋值；
  - PostCSS 改写 10 个样式表：展开 `:is()/:where()`、`color-mix()` 生成浅/深主题静态回退色、`inset` 补 `top/right/bottom/left`、`dvh/svh/lvh`→`vh`、独立 `translate/scale/rotate` 补 `transform`；
  - `js/compat.js` 补齐 `Object.hasOwn`、`at`、`findLast/findLastIndex`、`replaceAll`、`replaceChildren`、`roundRect`、`structuredClone`、`toSorted/with`、`groupBy`、`inert` 等 API；
  - `css/compat.css`：短横屏开始界面压缩/滚动、缺 flex gap 时关键间距补偿、触屏关闭 `backdrop-filter` 改实色、隐藏元素暂停动画。
- **性能优化**：
  - 2 核设备 `workerPlan` 不再浪费 1 个线程名额（方式选择 OdPool 与道路 worker 并行）；
  - 方式选择/选站排序的 `odMath.exp` 改为 `[-40,40]` 65536 段查表插值（最大相对误差约 2e-7）；
  - 低内存触屏机（含荣耀 Play5T）自动分辨率三维缓冲从 0.85× 物理像素起步（720p 屏约 1360×612），并加快细节/像素比降档；
  - 上游 v3.8 自带的 Rust/Wasm 道路内核、工作线程池、帧预算全部保留。
- **数值验证**：同输入月结各指标最大相对偏差 0.00084%（其余 ≤0.000005%），满足 <0.01% 要求；月结耗时配对实测降低约 23%–42%（2 vCPU 软件渲染容器，详见 [PERFORMANCE.md](PERFORMANCE.md)）。
- **重新评估旧优化**：v3.3.0 的 Rust/Wasm `odOrigin` 内核（`od-kernel.js`）对应 v3.2 旧 ABI，v3.8 已重写 `odOrigin`，不兼容，本版未移植并移除该文件。
- **UI**：v3.8 手机横屏使用游戏自带的 `map-shell` 紧凑界面，旧版手工右侧工具栏/极小档等补丁已移除。

更细的版本记录见 [CHANGELOG.md](CHANGELOG.md)，修改范围见 [NOTICE.md](NOTICE.md)，游戏内说明见 `assets/web/离线版说明.txt`、`assets/web/COMPAT-INFO.txt`。

## 和朋友一起修改

- 游戏本体和修改后的运行文件都在 **`assets/web/`**；`assets/shell.js` 是注入页面的外壳逻辑（下载、外链、返回键、主题）；`src/`、`res/`、`AndroidManifest.xml` 是安卓外壳。
- 改完在本地构建 APK、装到手机测试即可；`build.sh` 直接打包仓库里的 `assets/web/` 和 `assets/shell.js`，不会覆盖你改过的游戏文件。
- 只想预览网页改动：在 `assets/web/` 里运行 `python3 -m http.server 8080`，电脑浏览器打开 `http://127.0.0.1:8080/`。
- 协作方式：维护者把朋友加为仓库 Collaborator 后可直接 push；其他朋友可以 Fork 后提 Pull Request。
- 规则见 [CONTRIBUTING.md](CONTRIBUTING.md)。请不要把签名密钥、密码、个人设备信息或 APK 二进制提交进仓库。
- **签名说明**：仓库不含签名密钥。朋友本地构建的 APK 只能用于测试；正式更新包由维护者用私有密钥签名后发布，否则无法覆盖安装现有版本。

## 仓库结构

```
AndroidManifest.xml
assets/
  shell.js                 注入到游戏页面的外壳脚本
  web/                     可直接运行、可直接修改的游戏文件（含本项目的兼容/优化修改）
build.sh                   从仓库内 assets/web 构建 APK（不含签名密钥）
res/                       安卓图标与主题资源
src/                       安卓外壳 Java 源码（WebView、AssetServer、下载导出等）
LICENSE.txt                原项目非商业使用许可证
THIRD_PARTY_NOTICES.txt    第三方声明
licenses/                  第三方许可原文（ODbL、Rust、Simple Icons 等）
NOTICE.md                  非官方说明、修改范围与署名
PERFORMANCE.md             v3.8.0 性能优化记录与基准测试
CHANGELOG.md               版本记录
CONTRIBUTING.md            协作与提交流程
```

关于和上游 v3.8.0（提交 `60e1f4eb`）的逐项差异，见 [NOTICE.md](NOTICE.md) 和 `assets/web/COMPAT-INFO.txt`。

## 构建 APK

需要：JDK（`javac` / `keytool` / `java`，`-source 8 -target 8`）；Android SDK `platforms/android-34/android.jar` 与 `build-tools/34.0.0`（`aapt2`、`zipalign`、`lib/d8.jar`、`lib/apksigner.jar`）；常规命令 `zip`、`unzip`、`sha256sum`；无需 Gradle，无需联网。

```bash
export ANDROID_SDK_ROOT="$HOME/Android/Sdk"   # 改成你的 Android SDK 路径

# 首次需要准备一个签名密钥（密钥和密码不要提交）
keytool -genkeypair -keystore keystore/release.jks -alias citymetro \
  -keyalg RSA -keysize 2048 -validity 10000
KS_PASS='你的密钥密码' bash build.sh
```

- 产物在 `dist/`，文件名按 `AndroidManifest.xml` 的 `versionName` 生成。
- 如果 `keystore/release.jks` 不存在，脚本会用 `KS_PASS` 自动生成一个新密钥；也可以自行用 `KS_PATH` / `KS_ALIAS` / `KS_PASS` 指定。
- 本仓库发布的 Release APK 使用维护者的私有密钥签名；你自己的密钥签出的 APK 不能直接覆盖安装它（签名不同，需要先卸载）。

## 已知限制

- 旧 Android WebView（Chromium 83）不支持 `flex gap`、`:has()`、完整容器查询等现代 CSS；已补关键间距与 `@supports` 回退，少量动态颜色装饰在旧内核被忽略，实际观感以真机为准。
- **性能数据来自 2 vCPU 无 GPU 容器的无头 Chromium + SwiftShader**，不代表真机绝对帧率；目标真机荣耀 Play5T 尚未做真机 FPS 实测。
- 大存档首次载入与月结仍以交通模型求解为主，耗时较长；存档仅保存在应用内，卸载/清数据/换机前请用游戏内导出备份。
- 不隐藏系统栏；无账号/云同步。

## 许可与署名

- 原游戏及其修改：**VinsonFung – 城市与地铁 / City and Metro 非商业使用许可证 1.0**（[LICENSE.txt](LICENSE.txt)），**严禁商业使用**；保留全部版权、第三方声明与署名，修改已明确标注。
- 本仓库新增的离线外壳、兼容补丁、构建脚本和文档：仅用于本项目的非商业使用、修改与分享，**未另行授予商业使用权**。
- 第三方材料继续适用其自身许可（OpenStreetMap ODbL 1.0、OpenCC、pinyin-pro、Rust MIT/Apache、Simple Icons CC0 等），原文见 [licenses/](licenses/) 和 [THIRD_PARTY_NOTICES.txt](THIRD_PARTY_NOTICES.txt)。
- 本项目与原作者及官方页面没有隶属、审核或背书关系。若原作者认为此离线打包或分发方式不妥，应以原作者的要求为准。
- 官方渠道：<https://github.com/VinsonFung/city-and-metro> ／ <https://city-and-metro.pages.dev> ／ <https://www.bilibili.com/toy/city-and-metro/>
