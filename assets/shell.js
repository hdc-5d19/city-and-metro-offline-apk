(function () {
  'use strict';

  // 注入前由 MainActivity 把 token 占位符替换成本次启动的随机串（只替换一处，见 var TOKEN）。
  var TOKEN = '__CM_TOKEN__';
  var NATIVE = window.CityMetroNative;

  // 重复注入（onPageCommitVisible + onPageFinished）只做幂等处理。
  if (window.__CM_OFFLINE_SHELL__) {
    try { if (window.__cmNotifyTheme) window.__cmNotifyTheme(); } catch (e) { }
    return;
  }
  window.__CM_OFFLINE_SHELL__ = true;

  function bridgeOpen(url) {
    try { NATIVE.openLink(String(url)); } catch (e) { }
  }
  function bridgeToast(msg) {
    try { NATIVE.toast(String(msg)); } catch (e) { }
  }

  // 游戏原来的“退出”会尝试 window.close()，安卓 WebView 里无效；接到原生 finish。
  // 同时让 window.closed 在调用后变成 true，避免游戏在退出的 120ms 后误弹“浏览器不允许关闭”的提示。
  try {
    var cmClosing = false;
    try {
      Object.defineProperty(window, 'closed', {
        configurable: true,
        get: function () { return cmClosing; }
      });
    } catch (e) { }
    window.close = function () {
      cmClosing = true;
      try { NATIVE.finishApp(); } catch (e) { }
    };
  } catch (e) { }

  // 若游戏用 window.open 打开链接，也交给系统浏览器。
  try {
    window.open = function (url) {
      if (url) {
        try {
          bridgeOpen(new URL(String(url), location.href).href);
        } catch (e) { }
      }
      return null;
    };
  } catch (e) { }

  // ---------------------------------------------------------------------------------------
  // Blob 下载（存档备份、海报等）→ POST 到本机 /__save，由原生写入“下载/城市与地铁”。
  // 注意：游戏的 Save.download 会在 1 秒后 revokeObjectURL，所以必须在 click 捕获阶段
  // 同步发起 fetch(blobUrl)。
  // ---------------------------------------------------------------------------------------
  function saveBlob(blobUrl, filename, mime) {
    var name = filename || '下载文件';
    var fallbackMime = mime || 'application/octet-stream';
    return fetch(blobUrl).then(function (r) {
      if (!r.ok) throw new Error('读取失败');
      return r.blob();
    }).then(function (blob) {
      return fetch(location.origin + '/__save', {
        method: 'POST',
        headers: {
          'X-CM-Token': TOKEN,
          'X-CM-Filename': encodeURIComponent(name),
          'X-CM-Mime': encodeURIComponent(blob.type || fallbackMime)
        },
        body: blob
      });
    }).then(function (r) {
      if (!r.ok) throw new Error('HTTP ' + r.status);
      return r.json();
    }).then(function (j) {
      if (!j || !j.ok) throw new Error((j && j.error) || '保存失败');
      // 成功后的 Toast（含真实保存路径）由原生端显示。
    }).catch(function (e) {
      bridgeToast('保存失败：' + ((e && e.message) || '未知错误'));
    });
  }
  window.__cmSaveBlob = saveBlob;

  // 仅用于测试/调试。
  window.__cmShell = {
    token: TOKEN,
    saveBlob: saveBlob,
    bridgeOpen: bridgeOpen,
    bridgeToast: bridgeToast
  };

  // ---------------------------------------------------------------------------------------
  // 链接拦截：游戏里的“外链”有的带 target=_blank，WebView 默认可能吞掉或把当前页面
  // 导航走。这里统一拦下来：
  //   - blob + download 的 <a>：走原生保存；
  //   - 普通 <a>：交给原生（外链走系统浏览器；LICENSE.txt 等本地文本用原生对话框）。
  // ---------------------------------------------------------------------------------------
  function closestAnchor(node) {
    var t = node;
    while (t && t !== document) {
      if (t.tagName && String(t.tagName).toUpperCase() === 'A') return t;
      t = t.parentNode;
    }
    return null;
  }

  document.addEventListener('click', function (e) {
    var a = closestAnchor(e.target);
    if (!a) return;
    var hrefAttr = a.getAttribute('href');
    if (!hrefAttr) return;

    // 下载锚点（blob）：Save.download / U.downloadBlob 都走这里。
    if (a.hasAttribute('download')) {
      var href = a.href || '';
      if (href.indexOf('blob:') === 0) {
        e.preventDefault();
        e.stopImmediatePropagation();
        saveBlob(href, a.getAttribute('download') || '下载文件', a.getAttribute('data-mime') || '');
      }
      return;
    }

    if (hrefAttr.charAt(0) === '#' || /^javascript:/i.test(hrefAttr)) return;

    var abs;
    try {
      abs = new URL(hrefAttr, location.href).href;
    } catch (err) {
      abs = hrefAttr;
    }
    e.preventDefault();
    e.stopImmediatePropagation();
    bridgeOpen(abs);
  }, true);

  // ---------------------------------------------------------------------------------------
  // 主题：游戏切换 data-theme 时，让安卓状态栏/导航栏跟随（浅色/深色）。
  // ---------------------------------------------------------------------------------------
  var lastTheme = null;
  function notifyTheme() {
    try {
      var t = document.documentElement.getAttribute('data-theme');
      if (t !== 'light' && t !== 'dark') t = 'light';
      if (t === lastTheme) return;
      lastTheme = t;
      NATIVE.setTheme(t);
    } catch (e) { }
  }
  window.__cmNotifyTheme = notifyTheme;
  notifyTheme();
  (function attachThemeObserver() {
    function attach() {
      try {
        var root = document.documentElement;
        if (root && window.MutationObserver && !window.__cmThemeObserved) {
          window.__cmThemeObserved = true;
          new MutationObserver(notifyTheme).observe(root, {
            attributes: true,
            attributeFilter: ['data-theme']
          });
          var meta = document.querySelector('meta[name="theme-color"]');
          if (meta) {
            new MutationObserver(notifyTheme).observe(meta, {
              attributes: true,
              attributeFilter: ['content']
            });
          }
        }
        notifyTheme();
      } catch (e) { }
    }
    if (document.readyState === 'loading') {
      document.addEventListener('DOMContentLoaded', attach, { once: true });
    } else {
      attach();
    }
  })();

  // ---------------------------------------------------------------------------------------
  // 返回键：先让游戏按 Escape 的层级关闭弹层/工具/面板；没有可关的就返回 false，
  // 交给原生做“再按一次退出”（同时自动保存）。不要用 web.canGoBack()，这个 SPA 没有
  // 正常的浏览历史，回退可能回到空白页。
  // ---------------------------------------------------------------------------------------
  function dispatchEscape() {
    try {
      var el = document.activeElement || document.body || document.documentElement;
      var ev = new KeyboardEvent('keydown', {
        key: 'Escape',
        code: 'Escape',
        keyCode: 27,
        which: 27,
        bubbles: true,
        cancelable: true
      });
      el.dispatchEvent(ev);
      return true;
    } catch (e) {
      return false;
    }
  }

  window.__cmNativeBack = function () {
    try {
      var ui = window.CM && CM.ui;
      if (!ui) return false;
      var g = window.CM && CM.game;

      // 载入城市、跳月结算时不要退出（此时可能是 screenEsc=null 的进度界面）。
      if (window.CM && CM.isLoading && CM.isLoading()) return true;
      if (g && (g.jumping || g.pending)) return true;

      // 文本框聚焦：先让 Escape 取消编辑/收起键盘焦点。
      var ae = document.activeElement;
      if (ae && (ae.tagName === 'INPUT' || ae.tagName === 'TEXTAREA'
          || ae.tagName === 'SELECT' || ae.isContentEditable)) {
        dispatchEscape();
        return true;
      }

      // 游戏内的全屏界面（开始界面、地图选择、设置、任务面板等）。
      if (!ui.screen.classList.contains('hidden')) {
        if (ui.screenEsc) {
          dispatchEscape();
          return true;
        }
        // 开始界面自身：没有可关的内层，交给原生双击退出。
        return false;
      }

      if (!g) return false;

      // 统计、地铁芯、地铁圈、网络图、App 等模态层。
      if (ui.blocking && ui.blocking()) {
        dispatchEscape();
        return true;
      }

      // 其它内层：右键/快捷气泡、下拉、线路选择、搜索、图层面板、多选、右侧面板、
      // 跟随、分析图层、未完成的工具操作等。与游戏 Tools.escape 的关闭顺序保持一致。
      // 顶栏“更多指标”下拉不是通用 dropdown，Escape 不会关它；单独收起。
      if (ui.mMore && !ui.mMore.classList.contains('off')) {
        if (ui.toggleMetricsMore) ui.toggleMetricsMore(false);
        return true;
      }

      var open = false;
      if (CM.Quick && CM.Quick.busy && CM.Quick.busy()) open = true;
      if (ui.dropdown || ui.linePicker) open = true;
      if (ui.timeOptions) {
        for (var k in ui.timeOptions) {
          if (Object.prototype.hasOwnProperty.call(ui.timeOptions, k)) {
            var opt = ui.timeOptions[k];
            if (opt && opt.menu && !opt.menu.classList.contains('off')) open = true;
          }
        }
      }
      if (ui.layerPanelOpen && ui.layerPanelOpen()) open = true;
      if (ui.searchEl) open = true;
      if (ui.multi) open = true;
      if (ui.selection) open = true;
      // 教程高亮（R.hl.tutorial）不是可关闭的弹层，不能因此拦住返回键。
      if (ui.R && ui.R.hl && !ui.R.hl.tutorial) open = true;
      if (ui.stack && ui.stack.length && ui.right && !ui.right.classList.contains('closed')) open = true;
      if (CM.Follow && CM.Follow.active && CM.Follow.active()) open = true;
      if (ui.layer && ui.layer !== 'none') open = true;
      if (g.draft && g.draft.liveSnap) open = true; // 只拦截拖动中的草案；已确认草案在后台保留，可继续

      var tools = CM.tools;
      if (tools) {
        if (tools.drag || tools.platDrag || tools.boxSel
            || (tools.ptr && tools.ptr.plat)) open = true;
        if (tools.tool === 'station' && tools.stationMode === 'link' && tools.linkFrom) open = true;
        if (tools.tool === 'line' && (tools.chain || (tools.bends && tools.bends.length))) open = true;
        if (tools.tool === 'demolish' && ui.multi) open = true;
        if (tools.tool === 'measure' && tools.meas && tools.meas.pts && tools.meas.pts.length) open = true;
        if (tools.tool && tools.tool !== 'select') open = true;
      }

      if (!open) return false;
      dispatchEscape();
      return true;
    } catch (e) {
      return false;
    }
  };

  // 某些 WebView 在页面刚加载、监听器尚未就绪时会丢失首次点击；此处的 ready 仅用于调试。
  window.__cmShellReady = true;
})();
