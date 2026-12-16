/* 城市与地铁离线版 · 手机横屏 UI 增强
 * 只作用于 APK 内的页面：不修改游戏源文件。
 * 1) 当前工具不是「选择」时，在工具栏右侧增加一个显眼的「取消」按钮；
 * 2) 点击满意度入口时，直接显示「居民满意度」，而不是先落到「首页」；
 * 3) 给「地铁圈」窗口加一个可见的「关闭」按钮（旧手机上侧栏的“回到城市”会滚出屏幕）。
 */
(function () {
  'use strict';
  if (window.__CM_UI_COMPAT__) return;
  window.__CM_UI_COMPAT__ = true;

  var cancelBtn = null;
  var satBound = false;
  var closeBound = false;

  function safe(fn) { try { fn(); } catch (e) { } }

  function makeCancel() {
    var toolbar = document.getElementById('toolbar');
    if (!toolbar) return null;
    var b = document.createElement('button');
    b.type = 'button';
    b.id = 'cm-cancel-tool';
    b.className = 'tbtn cm-cancel-tool';
    b.setAttribute('data-tip', '退出当前工具，回到「选择」');
    b.setAttribute('aria-label', '退出当前工具');
    b.innerHTML = '<svg class="ico" viewBox="0 0 24 24" aria-hidden="true" fill="none" stroke="currentColor" stroke-width="1.8" stroke-linecap="round" stroke-linejoin="round"><path d="M6 6l12 12M18 6L6 18"/></svg><span class="lb">取消</span>';
    b.addEventListener('click', function (e) {
      if (e && e.preventDefault) e.preventDefault();
      if (e && e.stopPropagation) e.stopPropagation();
      safe(function () { if (window.CM && CM.tools) CM.tools.setTool('select'); });
      b.style.display = 'none';
    });
    toolbar.appendChild(b);
    return b;
  }

  function addClose(app) {
    if (app.querySelector('.cm-app-close')) return;
    var b = document.createElement('button');
    b.type = 'button';
    b.className = 'cm-app-close';
    b.setAttribute('aria-label', '关闭地铁圈');
    b.innerHTML = '<span class="cm-x" aria-hidden="true">×</span><span>关闭</span>';
    b.addEventListener('click', function (e) {
      if (e && e.preventDefault) e.preventDefault();
      if (e && e.stopPropagation) e.stopPropagation();
      safe(function () {
        // 立即关闭，避免旧内核动画不触发 onfinish 时弹窗残留。
        if (window.CM && CM.ui && CM.ui.voApp) CM.ui.voApp.close(null, true);
        else {
          var exit = app.querySelector('.vx-exit');
          if (exit) exit.click();
        }
      });
    });
    app.appendChild(b);
  }

  function ensure() {
    if (!window.CM || !CM.ui || !CM.tools || !CM.ui.toolbar) return;
    if (!cancelBtn) cancelBtn = makeCancel();
    if (cancelBtn) {
      var on = CM.tools.tool && CM.tools.tool !== 'select';
      var want = on ? '' : 'none';
      if (cancelBtn.style.display !== want) cancelBtn.style.display = want;
    }
    // 满意度按钮的原始监听先执行（打开首页），这里在它之后把视图切到满意度。
    // 原监听用 addEventListener 注册；本监听在初始化时才添加，因此顺序靠后。
    if (!satBound) {
      var sat = document.querySelector('.br-dock .sat-dock.smile');
      if (sat) {
        satBound = true;
        sat.addEventListener('click', function () {
          safe(function () {
            if (window.CM && CM.ui && CM.ui.voApp) CM.ui.voApp.show('sat');
          });
        });
      }
    }
    var app = document.querySelector('.vx-app');
    if (app) addClose(app);
  }

  function init() {
    ensure();
    setInterval(ensure, 250);
  }
  if (document.readyState === 'loading') document.addEventListener('DOMContentLoaded', init);
  else init();
})();
