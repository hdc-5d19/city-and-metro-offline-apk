# 非官方说明、修改范围与署名

## 来源

- **原作与版权：** VinsonFung
- **原作名称：** 城市与地铁 / City and Metro
- **上游版本：** v3.8.0，源码提交 `60e1f4eb1f068c4476ef7eafe1307b3084861e44`（2026-12-31）
- **上游仓库：** <https://github.com/VinsonFung/city-and-metro>
- **官方在线版：** <https://city-and-metro.pages.dev>

本仓库是**非官方社区离线打包与旧 WebView 适配**，与原作者及官方页面**没有隶属、审核或背书关系**。原作者不参与、也未认可本仓库的修改。

## 修改范围（相对上游 v3.8.0）

`assets/web/` 是可直接运行的游戏文件。相对上游，本版做了以下改动（其余运行文件逐字节一致）：

| 文件/类别 | 修改 |
| --- | --- |
| `index.html` | 模板中先加载 `js/compat.js`、后加载 `js/compat-ui.js`；新增 `css/compat.css`；写入离线版 meta；加载页内联样式的 `inset` / `mask-image` 增加旧内核写法 |
| 27 个含逻辑赋值的 JS 文件 | `??=` / `||=` / `&&=`（共 75 处）用 Babel 降级为 Chromium 83 可解析的等价表达式 |
| 10 个 CSS 文件 | PostCSS 改写：展开 `:is()` / `:where()`；为 `color-mix()` 生成按主题解析的静态回退色；`inset` 补 top/right/bottom/left；`dvh/svh/lvh` → `vh`；独立 `translate/scale/rotate` 补等价 `transform`（含关键帧） |
| `js/sim.js` | v3.8.0 优化：2 核设备 `workerPlan` 不再扣掉 1 个线程（使 2 核可同时拥有方式选择线程与道路线程）；`odMath.exp` 改为 `fexp` 查表线性插值（[-40,40]，65536 段，最大相对误差约 2e-7），主线程与 OdPool 工作线程同步注入；逻辑赋值语法降级 |
| `js/render.js` | 低内存触屏设备自动分辨率三维缓冲起步 0.85 倍物理像素；细节档降档阈值 0.35s→0.22s、恢复 1.1s→1.8s |
| `js/view3d.js` | 低内存设备三维像素比降档等待 1100ms→700ms、恢复 3600ms→5200ms |
| 其余含 `??=`/`||=`/`&&=` 的 JS 文件 | 仅做语法等价降级（由 Babel 输出） |

新增文件：

- `js/compat.js`：Chromium 83 缺失的 JS/DOM/Canvas/语法能力 polyfill（含全部 TypedArray.prototype.at、structuredClone、toSorted/with、groupBy、inert 降级、flex gap 检测）。
- `js/compat-ui.js`：离线版界面诊断标记（v3.8 手机紧凑界面为游戏自带，旧版手工重排已移除）。
- `css/compat.css`：短横屏开始界面压缩、旧内核 flex gap 关键间距、触屏关闭 backdrop-filter 与隐藏动画暂停。
- `OFFLINE-NOTICE.txt`、`离线版说明.txt`、`COMPAT-INFO.txt`、`BUILD-INFO.txt`：离线说明与构建信息。

关于旧版 v3.3.0 的 Rust/Wasm `odOrigin` 内核（`js/od-kernel.js`）：v3.8 的 `odOrigin` 已重写并改变 ABI/语义，
该内核未移植、本版不再包含；v3.8 上游自带 Rust/Wasm 道路内核 `js/road-kernel.js` 保持原样。

未包含的上游内容：`scripts/`、`src-sim/` 等上游开发/模拟脚本，以及 `.git`。需要完整上游源码请直接查看上游仓库。
