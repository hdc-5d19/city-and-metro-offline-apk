# 非官方说明、修改范围与署名

## 来源

- **原作与版权：** VinsonFung
- **原作名称：** 城市与地铁 / City and Metro
- **上游版本：** v3.2，源码提交 `ffeb5cb3c55a13062e30a23c9e22ec3035195e27`
- **上游仓库：** <https://github.com/VinsonFung/city-and-metro>
- **官方在线版：** <https://city-and-metro.pages.dev>

本仓库是**非官方社区离线打包与界面适配**，与原作者及官方页面**没有隶属、审核或背书关系**。原作者不参与、也未认可本仓库的修改。

## 修改范围

本仓库的 `assets/web/` 是可在浏览器里直接运行的游戏文件，其中以下文件相对上游 v3.2 有改动（其余运行文件逐字节一致）：

| 文件 | 修改 |
| --- | --- |
| `index.html` | 在游戏脚本前加载 `js/compat.js`、`js/compat-ui.js`；在游戏样式后加载 `css/compat.css`；写入离线版 meta；让“极小”档的首屏缩放不被抬回 0.85 |
| `css/style.css` | 41 条 `inset` 声明改写为等价 `top/right/bottom/left`；32 条声明中的 `dvh` 改为 `vh`；9 处独立 `translate` 折算进 `transform` |
| `js/fleet.js` | 3 处 `sys ??= ...` 改为等价 `if (sys == null) sys = ...` |
| `js/sim.js` | 1 处 `this.list ||= []` 改为等价 `if (!this.list) this.list = []`；`odOrigin` 主线程降级循环改为每 4 个区让出一次（v3.2.4） |
| `js/tile-worker.js` | 在 `importScripts` 游戏文件前加载 `compat.js` |
| `js/metro.js` | 拆分区间取累计长度最后一项改用下标（不再依赖 `TypedArray.prototype.at`，v3.2.4） |
| `js/settings.js` | 紧凑模式的缩放逻辑新增对“极小”值 `0.72` 的特判（不再被原 0.85 下限抬回去） |
| `js/ui.js` | 设置页“界面大小”新增 `[0.72, '极小']` 选项；自动保存从 0.7s 延后到 3s（v3.2.4） |
| `js/game.js` | 月结尾部关键步骤增加 `yield`；`zoneName` 按 `city.version` 缓存（v3.2.4） |
| `js/main.js` | `pending` 时地图改按跳月频率重绘；主循环 `dt` 上限 0.1 → 0.25（v3.2.4） |
| `js/render.js` | tile worker 不再因触屏固定为 1；镜头静止时整层标注缓存；`pending` 时跳过标注（v3.2.4） |

新增文件：

- `css/compat.css`：手机横屏侧栏、开始界面、满意度页、极小档最小尺寸、旧内核 flex gap 间距等适配样式。
- `js/compat.js`：Chromium 83 缺失的 JS/DOM/Canvas 能力 polyfill（含全部 TypedArray.prototype.at）、flex gap 检测。
- `js/compat-ui.js`：工具栏「取消」按钮、满意度入口直达、满意度页关闭按钮。
- `OFFLINE-NOTICE.txt`、`离线版说明.txt`、`COMPAT-INFO.txt`、`BUILD-INFO.txt`：离线说明与构建信息。

本仓库根目录的 `assets/shell.js`、`src/`、`res/`、`AndroidManifest.xml`、`build.sh` 以及本文件、README、构建/验证说明等，是新增的离线收纳与构建代码，不属于上游游戏文件。

未在本仓库中提交的上游内容：`scripts/`、`src-sim/` 等上游开发/模拟脚本，以及 `.git`。需要完整上游源码请直接查看上游仓库。

## 修改目的

- 在旧版 Android WebView（Chromium 83，2020 年内核）上运行 v3.2，并强制横屏；
- 修复旧内核上独立 `translate` 导致的满意度/地铁芯弹窗偏移、底部选项条遮挡工具栏、按钮找不到等问题；
- 新增手机横屏工具栏与“极小”界面大小；
- 增加原生加载页、可用手势与返回键行为；
- 性能（v3.2.4）：标注静态层缓存、月结低频重绘、补齐 TypedArray.at、触屏去掉背景模糊、隐藏动画暂停、月结/OD 让出点、自动保存延后等；
- 不改动游戏地图数据、经济数值、存档格式或玩法逻辑；`js/ui.js` 的“极小”选项是唯一影响游戏设置界面的功能改动，属于界面大小偏好，不改变游戏规则。

本离线外壳不联网运行游戏；外部链接只在你主动点击时交给系统浏览器。

## 许可与署名

- 原游戏及其修改：**城市与地铁 / City and Metro 非商业使用许可证 1.0**，Copyright © 2026 VinsonFung，保留所有权利。完整条款见 [LICENSE.txt](LICENSE.txt)。
- 本仓库新增的离线外壳、兼容补丁、构建脚本与文档：仅用于本项目的非商业使用、修改与分享；**未另行授予商业使用权**。
- 第三方材料（OpenStreetMap ODbL 1.0、OpenCC、pinyin-pro、Rust MIT/Apache、Simple Icons CC0 等）继续适用其自身许可；全文见 [THIRD_PARTY_NOTICES.txt](THIRD_PARTY_NOTICES.txt) 与 [licenses/](licenses/)。
- 本许可证与仓库内所有声明均不授予商业使用权；不得收费游玩、出售、投放广告、接受商业赞助或付费托管。
- 修改者：本仓库维护者与协作者。修改日期：2026-12-16。
- 若原作者认为本离线打包或分发方式不妥，应以原作者的要求为准；维护者应配合修改、署名更正或下架。
