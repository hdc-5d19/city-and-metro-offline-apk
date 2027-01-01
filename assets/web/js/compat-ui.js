/* 城市与地铁 离线版 · 界面兼容增强（v3.8）
 * v3.8 已内置完整的手机紧凑界面（map-shell / map-compact）与「地铁圈」关闭入口，
 * 这里只保留诊断标记与旧内核下的一处保护：禁止旧 WebView 因缺少 flex gap 造成主操作条重叠。
 */
(function () {
  'use strict';
  if (window.__CM_UI_COMPAT__) return;
  window.__CM_UI_COMPAT__ = true;
  try {
    if (document.documentElement && document.documentElement.classList.contains('cm-noflexgap')) {
      document.documentElement.classList.add('cm-ui38');
    }
  } catch (e) { }
})();
