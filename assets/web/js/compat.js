/* 城市与地铁离线版 · 旧 WebView 兼容补丁（ES5，可在主线程与 Worker 中加载）
 *
 * 目标：Android 10 上常见的老系统 WebView（Chromium 83）缺少一些 ES2021/ES2022 与
 * Canvas 新 API。游戏本体大量使用这些 API，会导致“能进主界面但开局报错”。
 * 这里只做性能/行为等价的 polyfill，不修改游戏逻辑。
 */
(function () {
  'use strict';

  var G = (typeof globalThis !== 'undefined') ? globalThis
    : (typeof window !== 'undefined') ? window
    : (typeof self !== 'undefined') ? self : this;
  var applied = [];
  function note(name) { applied.push(name); }
  function define(obj, name, fn) {
    try {
      Object.defineProperty(obj, name, {
        configurable: true, writable: true, enumerable: false, value: fn
      });
      note(name);
    } catch (e) { /* 忽略：不支持时让原游戏自行报错 */ }
  }

  // ---------- Object.hasOwn (Chrome 93) ----------
  if (typeof Object.hasOwn !== 'function') {
    define(Object, 'hasOwn', function hasOwn(obj, key) {
      if (obj === null || obj === undefined) {
        throw new TypeError('Cannot convert undefined or null to object');
      }
      return Object.prototype.hasOwnProperty.call(Object(obj), key);
    });
  }

  // ---------- Array.prototype.at / String.prototype.at / TypedArray.prototype.at (Chrome 92) ----------
  function atImpl(index) {
    var O = Object(this);
    var len = O.length >>> 0;
    var n = Number(index);
    if (isNaN(n)) n = 0;
    n = n < 0 ? Math.ceil(n) : Math.floor(n);
    if (n < 0) n += len;
    if (n < 0 || n >= len) return undefined;
    return O[n];
  }
  if (typeof Array.prototype.at !== 'function') define(Array.prototype, 'at', atImpl);
  if (typeof String.prototype.at !== 'function') {
    define(String.prototype, 'at', function at(index) {
      var s = String(this);
      var len = s.length;
      var n = Number(index);
      if (isNaN(n)) n = 0;
      n = n < 0 ? Math.ceil(n) : Math.floor(n);
      if (n < 0) n += len;
      if (n < 0 || n >= len) return undefined;
      return s.charAt(n);
    });
  }
  // Chromium 83 没有 %TypedArray%.prototype.at；metro.js 的 g.cum 是 Float64Array，不补会直接抛错。
  var typedAt = [Int8Array, Uint8Array, Uint8ClampedArray, Int16Array, Uint16Array, Int32Array, Uint32Array, Float32Array, Float64Array];
  for (var ta = 0; ta < typedAt.length; ta++) {
    var TA = typedAt[ta];
    if (typeof TA !== 'undefined' && TA.prototype && typeof TA.prototype.at !== 'function') define(TA.prototype, 'at', atImpl);
  }

  // ---------- Array.prototype.findLastIndex / findLast (Chrome 97) ----------
  if (typeof Array.prototype.findLastIndex !== 'function') {
    define(Array.prototype, 'findLastIndex', function findLastIndex(predicate, thisArg) {
      if (this == null) throw new TypeError('Array.prototype.findLastIndex called on null or undefined');
      if (typeof predicate !== 'function') throw new TypeError('predicate must be a function');
      var O = Object(this), len = O.length >>> 0;
      for (var i = len - 1; i >= 0; i--) {
        if (predicate.call(thisArg, O[i], i, O)) return i;
      }
      return -1;
    });
  }
  if (typeof Array.prototype.findLast !== 'function') {
    define(Array.prototype, 'findLast', function findLast(predicate, thisArg) {
      if (this == null) throw new TypeError('Array.prototype.findLast called on null or undefined');
      if (typeof predicate !== 'function') throw new TypeError('predicate must be a function');
      var O = Object(this), len = O.length >>> 0;
      for (var i = len - 1; i >= 0; i--) {
        if (predicate.call(thisArg, O[i], i, O)) return O[i];
      }
      return undefined;
    });
  }

  // ---------- String.prototype.replaceAll (Chrome 85) ----------
  if (typeof String.prototype.replaceAll !== 'function') {
    define(String.prototype, 'replaceAll', function replaceAll(search, replacement) {
      var str = String(this);
      if (search instanceof RegExp) {
        if (!search.global) throw new TypeError('replaceAll must be called with a global RegExp');
        return str.replace(search, replacement);
      }
      var needle = String(search);
      if (needle === '') {
        // 近似规范：在每个字符之间插入替换值
        var out = '';
        var rep = typeof replacement === 'function' ? String(replacement('', 0)) : String(replacement);
        for (var i = 0; i < str.length; i++) out += rep + str.charAt(i);
        return out + rep;
      }
      if (typeof replacement === 'function') {
        var parts = str.split(needle), joined = '';
        for (var pi = 0; pi < parts.length; pi++) {
          joined += parts[pi];
          if (pi < parts.length - 1) joined += String(replacement(needle, parts.slice(0, pi + 1).join(needle).length));
        }
        return joined;
      }
      return str.split(needle).join(String(replacement));
    });
  }

  // ---------- Element/DocumentFragment.replaceChildren (Chrome 86) ----------
  function replaceChildrenImpl() {
    while (this.firstChild) this.removeChild(this.firstChild);
    for (var i = 0; i < arguments.length; i++) {
      var node = arguments[i];
      if (typeof node === 'string') {
        var doc = this.ownerDocument || (this.nodeType === 9 ? this : null);
        if (doc) node = doc.createTextNode(node);
      }
      if (node != null) this.appendChild(node);
    }
  }
  if (typeof Element !== 'undefined' && !Element.prototype.replaceChildren) {
    define(Element.prototype, 'replaceChildren', replaceChildrenImpl);
  }
  if (typeof DocumentFragment !== 'undefined' && !DocumentFragment.prototype.replaceChildren) {
    define(DocumentFragment.prototype, 'replaceChildren', replaceChildrenImpl);
  }
  if (typeof Document !== 'undefined' && Document.prototype && !Document.prototype.replaceChildren) {
    define(Document.prototype, 'replaceChildren', replaceChildrenImpl);
  }

  // ---------- CanvasRenderingContext2D.roundRect (Chrome 99) ----------
  function roundRectImpl(x, y, w, h, radii) {
    var r = radii;
    var tl = 0, tr = 0, br = 0, bl = 0;
    if (typeof r === 'number') {
      tl = tr = br = bl = r;
    } else if (r && typeof r.length === 'number') {
      if (r.length === 1) { tl = tr = br = bl = r[0]; }
      else if (r.length === 2) { tl = br = r[0]; tr = bl = r[1]; }
      else if (r.length === 3) { tl = r[0]; tr = r[1]; br = r[2]; bl = r[1]; }
      else if (r.length >= 4) { tl = r[0]; tr = r[1]; br = r[2]; bl = r[3]; }
    }
    tl = Math.max(0, Number(tl) || 0); tr = Math.max(0, Number(tr) || 0);
    br = Math.max(0, Number(br) || 0); bl = Math.max(0, Number(bl) || 0);
    // 按规范：单边圆角总和超过宽/高时等比缩放
    var scale = Math.min(
      1,
      w ? w / (tl + tr) : 1,
      w ? w / (bl + br) : 1,
      h ? h / (tl + bl) : 1,
      h ? h / (tr + br) : 1
    );
    if (scale < 1) { tl *= scale; tr *= scale; br *= scale; bl *= scale; }
    this.moveTo(x + tl, y);
    this.lineTo(x + w - tr, y);
    if (tr) this.arcTo(x + w, y, x + w, y + h, tr); else this.lineTo(x + w, y);
    this.lineTo(x + w, y + h - br);
    if (br) this.arcTo(x + w, y + h, x, y + h, br); else this.lineTo(x + w, y + h);
    this.lineTo(x + bl, y + h);
    if (bl) this.arcTo(x, y + h, x, y, bl); else this.lineTo(x, y + h);
    this.lineTo(x, y + tl);
    if (tl) this.arcTo(x, y, x + w, y, tl); else this.lineTo(x, y);
    this.closePath();
  }
  function ensureRoundRect(proto, label) {
    if (!proto || typeof proto.roundRect === 'function') return;
    define(proto, 'roundRect', roundRectImpl);
  }
  if (typeof CanvasRenderingContext2D !== 'undefined') {
    ensureRoundRect(CanvasRenderingContext2D.prototype);
  }
  if (typeof OffscreenCanvasRenderingContext2D !== 'undefined') {
    ensureRoundRect(OffscreenCanvasRenderingContext2D.prototype);
  }
  if (typeof Path2D !== 'undefined') {
    ensureRoundRect(Path2D.prototype);
  }

  // ---------- 旧 WebView 的 flex gap 检测 ----------
  // Chromium 83 不支持 flex 容器的 gap（只支持 grid gap）。检测失败时给 html 加类，
  // 由 compat.css 给开始菜单补 margin，避免四个主按钮挤在一起。
  try {
    if (typeof document !== 'undefined' && document.documentElement && !document.documentElement.classList.contains('cm-noflexgap')) {
      var flex = document.createElement('div');
      flex.style.display = 'flex';
      flex.style.flexDirection = 'column';
      flex.style.rowGap = '1px';
      flex.style.position = 'absolute';
      flex.style.visibility = 'hidden';
      flex.style.pointerEvents = 'none';
      var kids = [];
      for (var fi = 0; fi < 2; fi++) {
        var kid = document.createElement('div');
        kid.style.height = '10px';
        kid.style.width = '1px';
        flex.appendChild(kid);
        kids.push(kid);
      }
      if (document.body) {
        document.body.appendChild(flex);
        // 若支持 gap：两个 10px 子元素 + 1px 间距 = 21px；不支持则为 20px。
        if (flex.scrollHeight < 21) document.documentElement.classList.add('cm-noflexgap');
        document.body.removeChild(flex);
      }
    }
  } catch (e) { }


  // ---------- v3.8 追加：structuredClone / toSorted / with / Object.groupBy / Promise.withResolvers ----------
  if (typeof G.structuredClone !== 'function') {
    (function () {
      function clone(v, seen) {
        if (v === null || typeof v !== 'object') return v;
        if (seen.has(v)) return seen.get(v);
        var tag = Object.prototype.toString.call(v);
        if (tag === '[object Date]') return new Date(v.getTime());
        if (tag === '[object RegExp]') return new RegExp(v.source, v.flags || '');
        if (typeof ArrayBuffer !== 'undefined' && v instanceof ArrayBuffer) return v.slice(0);
        if (typeof ArrayBuffer !== 'undefined' && ArrayBuffer.isView && ArrayBuffer.isView(v)) {
          if (v instanceof DataView) return new DataView(v.buffer.slice(v.byteOffset, v.byteOffset + v.byteLength));
          var C = v.constructor, out = new C(v.length);
          out.set(v); return out;
        }
        if (tag === '[object Map]') { var m = new Map(); seen.set(v, m); v.forEach(function (val, k) { m.set(clone(k, seen), clone(val, seen)); }); return m; }
        if (tag === '[object Set]') { var st = new Set(); seen.set(v, st); v.forEach(function (val) { st.add(clone(val, seen)); }); return st; }
        if (Array.isArray(v)) { var a = []; seen.set(v, a); for (var i = 0; i < v.length; i++) a[i] = clone(v[i], seen); return a; }
        var o = {}; seen.set(v, o);
        Object.keys(v).forEach(function (k) { o[k] = clone(v[k], seen); });
        return o;
      }
      define(G, 'structuredClone', function structuredClone(v) { return clone(v, new Map()); });
    })();
  }
  if (typeof Array.prototype.toSorted !== 'function') {
    define(Array.prototype, 'toSorted', function toSorted(cmp) { var a = Array.prototype.slice.call(this); return a.sort(cmp); });
    define(Array.prototype, 'toReversed', function toReversed() { return Array.prototype.slice.call(this).reverse(); });
    define(Array.prototype, 'toSpliced', function toSpliced() { var a = Array.prototype.slice.call(this); a.splice.apply(a, arguments); return a; });
    define(Array.prototype, 'with', function (idx, val) { var a = Array.prototype.slice.call(this); var i = Number(idx); if (i < 0) i += a.length; if (i < 0 || i >= a.length) throw new RangeError('Invalid index'); a[i] = val; return a; });
  }
  if (typeof Object.groupBy !== 'function') {
    define(Object, 'groupBy', function groupBy(items, cb) {
      var out = Object.create(null), i = 0;
      for (var it of items) { var k = cb(it, i++); (out[k] || (out[k] = [])).push(it); }
      return out;
    });
  }
  if (typeof Map.groupBy !== 'function') {
    define(Map, 'groupBy', function groupBy(items, cb) {
      var out = new Map(), i = 0;
      for (var it of items) { var k = cb(it, i++); if (!out.has(k)) out.set(k, []); out.get(k).push(it); }
      return out;
    });
  }
  // HTML inert 属性（Chrome 102）在旧内核里没有交互屏蔽效果：退化为 pointer-events 控制
  try {
    if (typeof HTMLElement !== 'undefined' && !('inert' in HTMLElement.prototype)) {
      Object.defineProperty(HTMLElement.prototype, 'inert', {
        configurable: true,
        get: function () { return this.hasAttribute('inert'); },
        set: function (v) {
          if (v) { this.setAttribute('inert', ''); if (!this.__cmInertPE) { this.__cmInertPE = this.style.pointerEvents; this.style.pointerEvents = 'none'; } }
          else { this.removeAttribute('inert'); if (this.__cmInertPE !== undefined) { this.style.pointerEvents = this.__cmInertPE; this.__cmInertPE = undefined; } }
        }
      });
      note('inert');
    }
  } catch (e) { }

  // 调试/诊断：可用于确认补丁是否生效（不影响游戏）。
  var info = { applied: applied.slice() };
  try { G.__CM_COMPAT_APPLIED__ = applied.slice(); } catch (e) { }
  try {
    if (typeof window !== 'undefined' && window.__CM_COMPAT__ === undefined) window.__CM_COMPAT__ = info;
  } catch (e) { }
})();
