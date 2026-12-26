/* 首次引导 —— 三步：欢迎 / 填地址与密钥 / 测连通
 *
 * 几点约定：
 * 1. 本文件在 index.html 里排在 app.js 之前加载，所以这里不能直接碰 window.OCApp
 *    （那时它还没被定义）。所有需要 OCApp 的动作都走 waitForApp() 等它出现。
 * 2. 引导层挂在 body 下、#app 之外：app.js 的 render() 只会重建 #app 的
 *    innerHTML，不会把引导层冲掉。
 * 3. 触发条件：localStorage['oc_onboarded'] !== '1' 且本机还没有任何已配置的路由器。
 * 4. 每一步都能跳过，跳过即写 oc_onboarded='1'，之后不再打扰。
 */
(function () {
  'use strict';

  // i18n 取词。本文件在 index.html 里排在 app.js 之前加载，取词时 OCApp 可能还没出现，
  // 所以每次调用都现取；OCApp 没起来就退回 key 本身，界面不至于白屏。
  const t = (k, ...a) => (window.OCApp && window.OCApp.t) ? window.OCApp.t(k, ...a) : k;
  // 缺 key 时用中文兜底（本轮新加的 aria-label）
  const tf = (k, fb, ...a) => (window.OCApp && window.OCApp.tf) ? window.OCApp.tf(k, fb, ...a) : fb;

  var LS_ONBOARDED = 'oc_onboarded';
  var LS_CFG = 'oc_cfg_v1';
  var HOST_INPUT = '#f-host';
  var SECRET_INPUT = '#f-secret';

  var step = 0;
  var overlay = null;
  var state = null;      // 'idle' | 'testing' | 'ok' | 'fail'
  var testSeq = 0;       // 丢弃过期的连通性测试结果
  var timers = [];       // 本模块自己开的定时器，结束时统一清掉
  var observer = null;
  var highlighted = [];  // 正在高亮的输入框，结束时统一摘掉
  var lastFocus = null;  // 打开引导层之前焦点在哪，关掉之后还回去

  /* ---------- 小工具 ---------- */

  function esc(s) {
    return String(s === undefined || s === null ? '' : s).replace(/[&<>"']/g, function (c) {
      return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c];
    });
  }

  function later(fn, ms) {
    var t = setTimeout(function () {
      timers = timers.filter(function (x) { return x !== t; });
      fn();
    }, ms);
    timers.push(t);
    return t;
  }

  function clearTimers() {
    timers.forEach(function (t) { clearTimeout(t); });
    timers = [];
  }

  function toast(msg, ms) {
    if (window.OCApp && typeof window.OCApp.toast === 'function') {
      window.OCApp.toast(msg, ms);
    } else {
      console.log('[OC 引导] ' + msg);
    }
  }

  // 部分国产 WebView 的 Element.scrollIntoView 只认布尔参数，带 {behavior:'smooth'}
  // 会静默失效甚至抛错，这里逐级降级。
  function scrollToEl(el) {
    if (!el || typeof el.scrollIntoView !== 'function') return;
    try {
      el.scrollIntoView({ block: 'center', behavior: 'smooth' });
      return;
    } catch (e) { /* 老 WebView：不支持对象参数 */ }
    try {
      el.scrollIntoView(false);
      return;
    } catch (e2) { /* 再降级到手动算位置 */ }
    try {
      var r = el.getBoundingClientRect();
      var top = (window.pageYOffset || 0) + r.top - (window.innerHeight || 600) / 2;
      if (top > 0) window.scrollTo(0, top);
    } catch (e3) { /* 滚不动就不管了，输入框仍然高亮着 */ }
  }

  /* ---------- 状态判断 ---------- */

  function onboarded() {
    try { return localStorage.getItem(LS_ONBOARDED) === '1'; } catch (e) { return false; }
  }

  function markOnboarded() {
    try { localStorage.setItem(LS_ONBOARDED, '1'); } catch (e) { /* 隐私模式下可能写失败 */ }
  }

  // 本机有没有配过路由器：oc_cfg_v1 里有 host，或者原生那边已有 profile
  function hasConfig() {
    try {
      var raw = localStorage.getItem(LS_CFG);
      if (raw) {
        var c = JSON.parse(raw);
        if (c && c.host) return true;
      }
    } catch (e) { /* 配置坏了按没配处理 */ }
    try {
      if (window.OCApp && typeof window.OCApp.routers === 'function') {
        var rs = window.OCApp.routers() || [];
        for (var i = 0; i < rs.length; i++) { if (rs[i] && rs[i].host) return true; }
      }
    } catch (e2) { /* ignore */ }
    return false;
  }

  /* ---------- 遮罩层 ---------- */

  // 用 setAttribute/getAttribute 而不是 dataset：部分老 WebView 的 documentElement
  // 上 dataset 不可靠，这里只是存一个原值，没必要冒这个险
  var LOCK_ATTR = 'data-oc-scroll-locked';

  function lockScroll() {
    // 引导期间禁止底层滚动；记住原值，结束后还原
    if (!document.body) return;
    // WebView 的滚动容器可能是 html 也可能是 body，两个都锁，否则能透过遮罩滚
    [document.documentElement, document.body].forEach(function (el) {
      if (!el || el.getAttribute(LOCK_ATTR) !== null) return;
      el.setAttribute(LOCK_ATTR, el.style.overflow || '');
      el.style.overflow = 'hidden';
    });
  }

  function unlockScroll() {
    [document.documentElement, document.body].forEach(function (el) {
      if (!el || el.getAttribute(LOCK_ATTR) === null) return;
      el.style.overflow = el.getAttribute(LOCK_ATTR);
      el.removeAttribute(LOCK_ATTR);
    });
  }

  function highlightInputs() {
    clearHighlight();
    [HOST_INPUT, SECRET_INPUT].forEach(function (sel) {
      var el = document.querySelector(sel);
      if (!el) return;
      el.classList.add('oc-hl');
      highlighted.push(el);
    });
  }

  function clearHighlight() {
    highlighted.forEach(function (el) {
      try { el.classList.remove('oc-hl'); } catch (e) { /* 元素已被重建 */ }
    });
    highlighted = [];
  }

  function stepsHtml() {
    var dots = '';
    for (var i = 1; i <= 3; i++) dots += '<i class="' + (i === step ? 'on' : '') + '"></i>';
    // 圆点是纯装饰：进度已经由「第 N 步，共 3 步」的文字说了，
    // 再把三个点读成「项目符号」只是噪音。
    return '<div class="oc-step">' + t('onboarding.stepN', step, 3) + '</div><div class="oc-dots" aria-hidden="true">' + dots + '</div>';
  }

  function cardHtml() {
    var body = '';
    if (step === 1) {
      // t() 的返回值直接进 innerHTML：参数里的 <b> 是页面代码的一部分，
      // 语言包里只有 {0}，标签必须原样传，不能转义（否则会显示成字面量）。
      body = ''
        + '<div class="oc-title">' + t('app.title') + '</div>'
        + '<div class="oc-body">'
        +   '<p>' + t('onboarding.hero', '<b>OpenClash</b>') + '</p>'
        +   '<p>' + t('onboarding.hero3') + '</p>'
        +   '<p>' + t('onboarding.hero4') + '</p>'
        + '</div>'
        + stepsHtml()
        + '<div class="oc-actions"><button class="btn" data-oc="next">' + t('onboarding.start') + '</button></div>';
    } else if (step === 2) {
      body = ''
        + '<div class="oc-title">' + t('onboarding.step2Title') + '</div>'
        + '<div class="oc-body">'
        +   '<p>' + t('onboarding.addrHint', '<b>9090</b>') + '</p>'
        +   '<p>' + t('onboarding.secretHint', '<b>' + t('common.secretPath') + '</b>') + '</p>'
        +   '<p>' + t('onboarding.step2Hint') + '</p>'
        + '</div>'
        + stepsHtml()
        + '<div class="oc-actions">'
        +   '<button class="btn ghost" data-oc="to-settings">' + t('onboarding.toSettings') + '</button>'
        +   '<button class="btn" data-oc="next">' + t('onboarding.next') + '</button>'
        + '</div>';
    } else {
      body = '<div class="oc-title">' + t('onboarding.step3Title') + '</div>';
      if (state === 'testing') {
        body += '<div class="oc-busy" role="status" aria-live="polite"><span class="sw-spin" aria-hidden="true"></span>' + t('common.connecting') + '</div>';
      } else if (state === 'ok') {
        body += '<div class="oc-ok" role="status" aria-live="polite">✅ ' + esc(stateMsg) + '</div>'
          + '<div class="oc-body"><p>' + t('onboarding.doneHint') + '</p></div>';
      } else if (state === 'fail') {
        // 失败用 role="alert"（assertive）：这是「连接没通」，必须马上说出来
        body += '<div class="oc-err" role="alert">' + t('onboarding.connFailed') + '</div>'
          + '<div class="oc-err-sub">' + esc(stateMsg) + '</div>';
      } else {
        body += '<div class="oc-body"><p>' + t('onboarding.testHint') + '</p></div>';
      }
      var actions;
      if (state === 'ok') {
        actions = '<div class="oc-actions"><button class="btn" data-oc="done">' + t('onboarding.gotoProxy') + '</button></div>';
      } else if (state === 'testing') {
        actions = '<div class="oc-actions"><button class="btn ghost" data-oc="skip">' + t('onboarding.skip') + '</button></div>';
      } else {
        actions = '<div class="oc-actions">'
          + '<button class="btn ghost" data-oc="retry">' + t('common.retry') + '</button>'
          + '<button class="btn" data-oc="done">' + t('onboarding.gotoProxy') + '</button>'
          + '</div>'
          + '<div class="oc-actions"><button class="btn ghost" data-oc="skip">' + t('onboarding.skipAll') + '</button></div>';
      }
      body += stepsHtml() + actions;
    }
    return body;
  }

  // 第 3 步的提示文案单独放，避免每次重渲染都拼一遍
  var stateMsg = '';

  function render() {
    if (!overlay) return;
    // ✕ 只有字形，可读名称靠 aria-label（title 在触屏 / 读屏下不一定被念出来）
    var closeBtn = step === 1 ? '<button type="button" class="oc-x" data-oc="close"'
      + ' aria-label="' + esc(t('onboarding.skipAll')) + '" title="' + t('onboarding.skipAll') + '">✕</button>' : '';
    overlay.innerHTML = '<div class="oc-card">'
      + '<div class="oc-top">' + closeBtn + '</div>'
      + cardHtml()
      + '</div>';

    if (step === 2) {
      // 让一帧，等设置页（可能刚切过来）把输入框渲染出来再高亮
      later(function () {
        if (step !== 2) return;
        highlightInputs();
        var host = document.querySelector(HOST_INPUT);
        if (host) scrollToEl(host);
      }, 60);
    }
  }

  function show() {
    if (!overlay) {
      overlay = document.createElement('div');
      overlay.id = 'oc-onboard';
      document.body.appendChild(overlay);
      overlay.addEventListener('click', onOverlayClick);
      // 引导层挡住整页，语义上是模态对话框：role + aria-modal 让读屏
      // 知道「底下的内容现在碰不到」，焦点也困在卡片里（onKeydown）。
      overlay.setAttribute('role', 'dialog');
      overlay.setAttribute('aria-modal', 'true');
      overlay.setAttribute('aria-label', tf('onboarding.dialog', '首次使用引导'));
      overlay.addEventListener('keydown', onKeydown);
    }
    lockScroll();
    lastFocus = document.activeElement;
    render();
    // 打开后把焦点挪进卡片：否则焦点还在底下的页面上，读屏用户不知道弹了东西
    var first = overlay.querySelector('button');
    if (first) { try { first.focus(); } catch (e) { /* ignore */ } }
  }

  // Esc 关闭 + Tab 焦点陷阱（和节点面板同一套）
  function onKeydown(ev) {
    if (ev.key === 'Escape' || ev.key === 'Esc') {
      ev.preventDefault();
      finish();
      return;
    }
    if (ev.key !== 'Tab' || !overlay) return;
    var f = overlay.querySelectorAll('button:not([disabled]), [href], input, [tabindex]:not([tabindex="-1"])');
    if (!f.length) return;
    var first = f[0];
    var last = f[f.length - 1];
    if (ev.shiftKey && document.activeElement === first) {
      ev.preventDefault();
      last.focus();
    } else if (!ev.shiftKey && document.activeElement === last) {
      ev.preventDefault();
      first.focus();
    }
  }

  function hide() {
    clearTimers();
    clearHighlight();
    unlockScroll();
    if (overlay) {
      if (overlay.parentNode) overlay.parentNode.removeChild(overlay);
      overlay = null;
    }
    // 焦点还给打开引导层之前的元素（通常是设置页的「重放引导」按钮）
    var back = lastFocus;
    lastFocus = null;
    if (back && document.contains(back) && back.focus) {
      try { back.focus(); } catch (e) { /* ignore */ }
    }
    step = 0;
    state = 'idle';
    stateMsg = '';
  }

  /* ---------- 步骤动作 ---------- */

  function goStep(n) {
    step = n;
    if (n !== 2) clearHighlight();
    if (n === 3) { startTest(); return; }
    if (n === 1) state = 'idle';
    render();
  }

  function finish() {
    markOnboarded();
    hide();
  }

  // 把设置页里已经填好的地址/端口/密钥落盘，第 3 步才有东西可测。
  // 只覆盖用户这次填的 host/port/secret，其余字段（SSH、收藏、名称）原样保留。
  function persistFromInputs() {
    var hostEl = document.querySelector(HOST_INPUT);
    var secretEl = document.querySelector(SECRET_INPUT);
    var portEl = document.querySelector('#f-port');
    var host = hostEl ? hostEl.value.trim() : '';
    var secret = secretEl ? secretEl.value.trim() : '';
    var port = (portEl && portEl.value.trim()) || '9090';
    if (!host) return Promise.resolve(false);
    var cur = {};
    try { cur = JSON.parse(localStorage.getItem(LS_CFG) || '{}') || {}; } catch (e) { cur = {}; }
    cur.host = host;
    cur.port = port;
    cur.secret = secret;
    try { localStorage.setItem(LS_CFG, JSON.stringify(cur)); } catch (e) { /* ignore */ }

    // 顺手同步到原生侧的当前路由器，否则第 3 步的 providerVersion 读的还是旧配置。
    // 失败就只打日志 —— 引导不能被这一步卡住，第 3 步自然会报「连不上」。
    var api = window.OCApp;
    if (api && typeof api.bridgeCall === 'function') {
      var active = (typeof api.activeRouter === 'function') ? api.activeRouter() : null;
      var profile = Object.assign({}, active || {}, {
        name: (active && active.name) || t('common.default'),
        backend: (active && active.backend) || 'mihomo',
        host: host,
        port: port,
        apiSecret: secret,
      });
      // 等保存 + 激活 + 刷新完成再让第 3 步去测，否则会读到旧配置
      return Promise.resolve()
        .then(function () { return api.bridgeCall('saveProfile', { profile: profile }); })
        .then(function (res) {
          // 第一次配置时原生侧可能还没有激活的路由器，保存完顺手设为激活
          var saved = res && res.profile;
          if (saved && saved.id) {
            return api.bridgeCall('setActive', { id: saved.id })
              .catch(function () { /* 已经是激活的，失败就忽略 */ });
          }
          return null;
        })
        .then(function () {
          if (typeof api.refreshRouters === 'function') return api.refreshRouters();
        })
        .catch(function (e) { console.log('[OC 引导] 保存到原生失败: ' + (e && e.message)); })
        .then(function () { return true; });
    }
    return Promise.resolve(true);
  }

  function startTest() {
    step = 3;
    state = 'testing';
    stateMsg = '';
    render();

    var seq = ++testSeq;
    var api = window.OCApp;
    if (!api || typeof api.api !== 'function') {
      later(function () {
        if (seq !== testSeq) return;
        state = 'fail';
        stateMsg = t('onboarding.appNotReady');
        render();
      }, 400);
      return;
    }

    // 桥接调用可能一直不返回，这里兜一个 8 秒超时
    var done = false;
    var timer = setTimeout(function () {
      if (done) return;
      done = true;
      if (seq !== testSeq) return;
      state = 'fail';
      stateMsg = t('onboarding.connTimeout');
      render();
    }, 8000);

    Promise.resolve()
      .then(function () { return api.api('/version'); })
      .then(function (v) {
        if (done) return;
        done = true;
        clearTimeout(timer);
        if (seq !== testSeq) return;
        var raw = String((v && v.version) || '').trim();
        if (!raw) {
          state = 'fail';
          stateMsg = t('onboarding.emptyVersion');
          render();
          return;
        }
        var ver = /^[vV]/.test(raw) ? raw : 'v' + raw;
        state = 'ok';
        stateMsg = t('onboarding.connectedAs', ver);
        render();
      })
      .catch(function (e) {
        if (done) return;
        done = true;
        clearTimeout(timer);
        if (seq !== testSeq) return;
        state = 'fail';
        stateMsg = (e && e.message) || t('common.unknownError');
        render();
      });
  }

  /* ---------- 事件 ---------- */

  function onOverlayClick(ev) {
    var btn = ev.target;
    while (btn && btn !== overlay && !(btn.getAttribute && btn.getAttribute('data-oc'))) {
      btn = btn.parentNode;
    }
    if (!btn || btn === overlay || !btn.getAttribute) return;
    var act = btn.getAttribute('data-oc');
    if (!act) return;

    if (act === 'next') {
      if (step === 1) { goStep(2); return; }
      if (step === 2) {
        if (!document.querySelector(HOST_INPUT) || !document.querySelector(HOST_INPUT).value.trim()) {
          toast(t('onboarding.fillAddressFirst'), 2200);
          var host = document.querySelector(HOST_INPUT);
          if (host) { scrollToEl(host); try { host.focus(); } catch (e) {} }
          return;
        }
        // 先落盘再进第 3 步，测的才是刚填的配置
        persistFromInputs().then(function () { goStep(3); });
        return;
      }
    }
    if (act === 'retry') { startTest(); return; }
    if (act === 'to-settings') {
      // 跳到设置页，但引导层不关 —— 第 2 步的高亮要落在设置页上
      if (window.OCApp && typeof window.OCApp.setView === 'function') {
        window.OCApp.setView('settings');
      }
      later(function () { if (step === 2) render(); }, 60);
      return;
    }
    if (act === 'done') { finish(); goProxy(); return; }
    if (act === 'skip' || act === 'close') { finish(); return; }
  }

  function goProxy() {
    var api = window.OCApp;
    if (api && typeof api.setView === 'function') {
      api.setView('proxy');
    } else {
      location.hash = '';
    }
  }

  /* ---------- 与 app.js 的共存 ---------- */

  function waitForApp(fn) {
    var tries = 0;
    (function poll() {
      if (window.OCApp) { fn(); return; }
      tries++;
      if (tries > 100) { fn(); return; }   // 5 秒还没起来就放弃等待，别卡死
      setTimeout(poll, 50);
    })();
  }

  // 入口放在设置页（OCOnboarding.start()），不再往底部导航塞第 6 个 tab ——
  // 手机宽度下 6 个 tab 会把中文标签挤到贴边。
  function bindNav() {
    // 兼容旧调用：什么都不做
  }

  // 不再观察 nav（入口移到了设置页）
  function watchNav() {
  }

  function start(force) {
    if (!force && (onboarded() || hasConfig())) return;
    step = 1;
    state = 'idle';
    stateMsg = '';
    show();
  }

  /* ---------- 对外接口 ---------- */
  window.OCOnboarding = {
    start: function () { start(true); },
    isDone: onboarded,
    dismiss: finish,
    currentStep: function () { return step; },
  };

  /* ---------- 启动 ---------- */

  // 必须等 app.js 渲染出首屏再显示：早了会被 render() 的 innerHTML 冲掉
  waitForApp(function () {
    // 首屏渲染是 refreshRouters().then(render)，再让一拍确保 <nav> 已经存在
    setTimeout(function () {
      bindNav();
      watchNav();
      if (!overlay) start(false);
    }, 0);
  });
})();
