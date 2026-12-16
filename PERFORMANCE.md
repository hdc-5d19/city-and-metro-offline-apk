# v3.2.4 性能优化记录与基准测试

本版参考了用户提供的《城市与地铁 离线版 v3.2.3 性能缺陷与优化交接报告》，先处理了报告中优先级最高、风险较低且可验证的几项。**不改变玩法、地图数据、经济数值与存档格式。**

## 改动清单

| 报告项 | 处理 |
| --- | --- |
| A1：旧 WebView 没有 `TypedArray.prototype.at` | `js/compat.js` 为全部 TypedArray 补齐 `at`；`js/metro.js` 拆分区间直接取 `g.cum[g.cum.length - 1]` |
| B2：月结 `pending` 期间每 120ms 整幅重绘 | `js/main.js`：`pending` 期间改用跳月的 1500ms 重绘间隔；`js/render.js` 在 `pending` 期间跳过标注 |
| B3：主循环 dt 上限导致低帧率时时钟被拖慢 | `js/main.js`：`dt` 上限 0.1s → 0.25s |
| B4：月结后的自动保存 | `js/ui.js`：自动保存从 0.7s 延后到 3s，避开月结瞬间（尚未改为 worker/分片序列化） |
| B1/B6：月结尾部和 OD 降级循环不让出 | `js/game.js`：月结尾部关键步骤增加 `yield`；`js/sim.js`：`odOrigin` 降级循环每 4 个区让出一次（尚未把 `alignSkims`/`copy`/`iterate`/`buildGraphsGen` 全部生成器化） |
| B9：`zoneName` 无缓存 | `js/game.js`：按 `city.version` 缓存片区名 |
| B11：触屏时 tile worker 恒为 1 | `js/render.js`：按内存/核心数决定，4 核以上、内存 >2GB 时至少 2 个 worker |
| B14：站名逐张 sprite 绘制 | `js/render.js`：镜头静止且标注透明度稳定时，把整层标注合成一次离屏层，之后每帧只 blit 一张；移动/淡入淡出仍走原逐项绘制 |
| C1：HUD 的 `backdrop-filter` | `css/compat.css`：`pointer: coarse` 时全部去掉 `backdrop-filter`，`.glass`/`.sat-dock`/`.pausechip` 换实色 |
| C2：隐藏页里的 CSS 动画 | `css/compat.css`：`.hidden` 及后代暂停动画 |

## 测试环境（请以相对变化为准）

- 运行环境：Android 10 手机上的 Ubuntu 24.04 proot（7 核，约 7.7GB 内存）。
- 浏览器：Google Chrome for Testing **160.0.8195.19**，无头；SwiftShader 软件渲染。
- 视口：844×390，`deviceScaleFactor 2.75`，`isMobile + hasTouch`；渲染器把 canvas dpr 限制到 2（实际 **1688×780**）。
- 使用参考存档：`城市与地铁_经营挑战 · 深圳 2000_2009年10月.cmsave.json`（2009-10-15，约 1100 万人口，载入后约 60 个标注）。
- 所有绝对帧率都受软件光栅限制，**不代表真机 GPU 下的绝对帧率**；同一机器上的前后对比才有意义。真实 Android WebView 83 本版未自动测试。

## 1. 稳态（参考存档，载入后关闭简报，速度 1×）

同一脚本、同一参考存档；5 秒左右的 rAF 采样：

| 指标 | 优化前 v3.2.3（干净基线） | 优化后 v3.2.4 |
| --- | --- | --- |
| rAF 帧间隔中位 | 200.0 ms | 133.3 ms |
| `R.render` 中位（JS 调用内） | 117.1 ms | 11.9 ms |
| `R.drawLabels` 中位 | 101.4 ms | 0.1 ms |

> 上表采用同一脚本、同一参考存档的两轮回测。另两次运行里基线帧间隔约 216.7 ms、优化版约 133–183 ms，说明该无头环境有波动；但 `R.render` / `drawLabels` 的大幅下降在多次运行中都一致。

- `R.render` / `drawLabels` 是包在 JS 方法外的计时；帧间隔仍包含浏览器的页面合成和软件光栅。
- 关闭标注后再测，优化版帧间隔没有进一步明显下降（约 150ms，和开启时在噪声范围内）。说明标注层缓存已经把标注绘制成本基本消掉；剩下的时间主要不在标注 JS 调用里，而在底图/页面合成/软件光栅。
- 优化过程中帧间隔随设备负载有波动（不同运行约 133–183ms）；`R.render` 和 `drawLabels` 的下降在各次运行中稳定出现。

## 2. 跨月结算（参考存档，2009-10-31 23:59 → 11-01）

脚本把时钟设到 10 月最后一分钟，等待 `month` 事件完成，并统计 `pending` 期间的 `R.render` 调用次数、总耗时与标注调用：

| 指标 | 优化前 v3.2.3（干净基线） | 优化后 v3.2.4 |
| --- | --- | --- |
| 跨月结算墙钟耗时 | **167.3 秒** | **97.8 秒**（约少 41%） |
| `pending` 期间 `R.render` 次数 | 423 次 | **63 次** |
| `pending` 期间 `R.render` 累计 | 127.1 秒 | **1.66 秒** |
| `pending` 期间标注调用 / 累计 | 423 次 / 102.0 秒 | 63 次 / 约 3ms（`pending` 实际跳过，空转） |
| 结算后时钟 | 2009-11-01 | 2009-11-01 |
| 游戏错误 | 无 | 无 |

- 旧版每次 `pending` 重绘都会重画整幅地图并调用标注层；新版每 1.5 秒才重绘一次并跳过标注。上表基线是在没有同时运行构建/其他浏览器测试的干净状态下测得的。
- 月结总耗时仍主要花在交通模型重算与 worker 等待上；本次没有改存档格式、没有加入可复用的交通结果，因此**总耗时仍长**。

## 3. 正确性验证

- **旧 WebView 的 TypedArray.at**：在页面脚本加载前删除 `%TypedArray%.prototype.at`，验证 `new Float64Array([10,20,30]).at(-1)` 返回 `30`；`Array.at`/`String.at` 也仍可用；无页面错误。这修复了拆分区间在 Chromium 83 上抛 TypeError、显示“操作未能完成”的问题。
- **参考存档综合测试**：能载入、能跑完一次跨月结算、时钟进入 11 月、无页面错误；截图检查标注/工具栏显示正常。
- **UI 回归**：最终 APK 解包资源 + 旧内核近似 CSS（无 flex gap）下，776×336 的右侧工具栏、底部选项条、圆按钮布局无重叠；"极小"档位选择持久化与工具切换通过。
- 上述是 Chromium 160 的旧特性移除近似与无头软件渲染，不是真实的旧 WebView 83 设备。

## 4. 尚未完成 / 下一步

以下报告项本版**未处理**，仍可能在旧手机或大存档上造成卡顿：

- A2：`color-mix()` / `:has()` / `aspect-ratio` 的视觉兼容兜底。
- B5：`alignSkims` / `copy` / `iterate` / `buildGraphsGen` 的完全生成器化。
- B7：`desTot` / `desMetro` / `predict` 的矩阵复用与内存峰值。
- B8：撤销栈快照的内存/序列化。
- B10：`UI.measureLayout` 的读写批处理。
- B12：载入存档的 46–51 秒（交通缓存/warm start/worker 化）。
- B13：`blitMetroLayer` 的全屏层与缩放重画。
- B15：`flushCanvas` 的同步读回、`roadGaps` 缓存。
- 主题切换的缓存重建、`warm` 帧预算与全局过渡（报告 §4、C4）。
- C5：stroke 合批；B4 的保存序列化移到 worker；B3 的“时钟与物理分离”精确实现。

如果继续优化，建议先做跨月/载入的交通求解与 worker 调度（B12、B5），再处理主题切换（§4）和内存（B7）。
