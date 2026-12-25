/* OC 面板 —— 核心：配置、API、SSH 桥、路由 */
(function () {
  'use strict';

  const LS_KEY = 'oc_cfg_v1';

  /* ---------- 配置 ---------- */
  function loadCfg() {
    try {
      const raw = localStorage.getItem(LS_KEY);
      if (!raw) return null;
      const c = JSON.parse(raw);
      if (!c || !c.host) return null;
      return c;
    } catch (e) { return null; }
  }
  function saveCfg(c) {
    localStorage.setItem(LS_KEY, JSON.stringify(c));
    cfg = c;
  }

  let cfg = loadCfg();
  let view = cfg ? 'proxy' : 'settings';
  // 调试/深链：支持 index.html?view=proxy 指定初始页面
  try {
    const forced = new URLSearchParams(location.search).get('view');
    if (forced && ['proxy', 'sub', 'net', 'history', 'settings'].indexOf(forced) !== -1) view = forced;
  } catch (e) { /* ignore */ }
  let netTab = 'connections';
  let currentPage = null;

  /* ---------- 工具 ---------- */
  const $ = (sel) => document.querySelector(sel);

  function esc(s) {
    return String(s === undefined || s === null ? '' : s).replace(/[&<>"']/g, (c) => (
      { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c]
    ));
  }

  let toastTimer = null;
  function toast(msg, ms) {
    const el = $('#toast');
    if (!el) return;
    el.textContent = msg;
    el.classList.add('show');
    clearTimeout(toastTimer);
    toastTimer = setTimeout(() => el.classList.remove('show'), ms || 1800);
  }

  function fmtBytes(n) {
    n = Number(n) || 0;
    if (n < 1024) return n + ' B';
    const u = ['KB', 'MB', 'GB', 'TB', 'PB'];
    let i = -1;
    do { n /= 1024; i++; } while (n >= 1024 && i < u.length - 1);
    return n.toFixed(n >= 100 ? 0 : n >= 10 ? 1 : 2) + ' ' + u[i];
  }

  function fmtSpeed(n) {
    return fmtBytes(n) + '/s';
  }

  function fmtDuration(ms) {
    let s = Math.floor((Number(ms) || 0) / 1000);
    const h = Math.floor(s / 3600); s -= h * 3600;
    const m = Math.floor(s / 60); s -= m * 60;
    if (h > 0) return h + 'h' + m + 'm';
    if (m > 0) return m + 'm' + s + 's';
    return s + 's';
  }

  /* ---------- 9090 API ---------- */
  async function api(path, options) {
    options = options || {};
    if (!cfg) throw new Error('未配置路由器');
    const url = 'http://' + cfg.host + ':' + cfg.port + path;
    const headers = { 'Authorization': 'Bearer ' + (cfg.secret || '') };
    if (options.body) headers['Content-Type'] = 'application/json';
    let res;
    try {
      res = await fetch(url, {
        method: options.method || 'GET',
        headers: headers,
        body: options.body ? JSON.stringify(options.body) : undefined,
      });
    } catch (e) {
      throw new Error('连不上 ' + cfg.host + ':' + cfg.port + '（检查地址、密钥、是否在局域网）');
    }
    if (!res.ok) {
      const t = await res.text().catch(() => '');
      throw new Error('HTTP ' + res.status + (t ? ' ' + t.slice(0, 120) : ''));
    }
    if (res.status === 204) return null;
    return res.json().catch(() => null);
  }

  /* ---------- WebSocket ---------- */
  function ws(path) {
    if (!cfg) throw new Error('未配置路由器');
    const sep = path.indexOf('?') === -1 ? '?' : '&';
    const url = 'ws://' + cfg.host + ':' + cfg.port + path + sep + 'token=' + encodeURIComponent(cfg.secret || '');
    return new WebSocket(url);
  }

  /* ---------- SSH 桥 ---------- */
  let msgId = 0;
  const pending = new Map();

  /* ---------- 原生统一桥接（多路由器 / 收藏） ---------- */
  let bridgeSeq = 0;
  const bridgePending = new Map();

  window.__ocBridgeReply = function (data) {
    if (!data || !data.id) return;
    const cb = bridgePending.get(data.id);
    if (cb) { bridgePending.delete(data.id); cb(data); }
  };

  function bridgeCall(cmd, payload) {
    return new Promise((resolve, reject) => {
      if (!window.OCBridge || typeof window.OCBridge.call !== 'function') {
        reject(new Error('原生桥不可用'));
        return;
      }
      const id = 'b' + (++bridgeSeq);
      bridgePending.set(id, (data) => {
        if (data.ok === false) reject(new Error(data.error || '调用失败'));
        else resolve(data);
      });
      window.OCBridge.call(JSON.stringify(Object.assign({ id: id, cmd: cmd }, payload || {})));
    });
  }

  // 当前激活的路由器（启动时拉一次，之后由设置页更新）
  let routers = [];
  let activeRouterId = '';

  async function refreshRouters() {
    try {
      const r = await bridgeCall('listProfiles');
      routers = r.profiles || [];
      activeRouterId = r.activeId || '';
    } catch (e) {
      routers = []; activeRouterId = '';
    }
    return { routers: routers, activeId: activeRouterId };
  }

  function activeRouter() {
    return routers.find(function (r) { return r.id === activeRouterId; }) || null;
  }

  // 原生通过 evaluateJavascript 回调这个函数
  window.__ocSshReply = function (data) {
    if (!data || !data.id) return;
    const cb = pending.get(data.id);
    if (cb) { pending.delete(data.id); cb(data); }
  };

  function ssh(command, timeoutMs) {
    return new Promise((resolve, reject) => {
      if (!window.OCBridge || typeof window.OCBridge.ssh !== 'function') {
        reject(new Error('原生桥不可用（请在 App 内打开，浏览器里无法执行 SSH）'));
        return;
      }
      if (!cfg || !cfg.sshPassword) {
        reject(new Error('未配置 SSH 密码'));
        return;
      }
      const id = 'm' + (++msgId);
      const timer = setTimeout(() => {
        pending.delete(id);
        reject(new Error('SSH 超时'));
      }, (timeoutMs || 30000) + 5000);
      pending.set(id, (data) => {
        clearTimeout(timer);
        if (data.ok) resolve({ code: data.code, out: data.out || '', err: data.err || '' });
        else reject(new Error(data.error || 'SSH 执行失败'));
      });
      window.OCBridge.ssh(JSON.stringify({
        id: id,
        cmd: 'ssh',
        host: cfg.host,
        port: parseInt(cfg.sshPort || '22', 10),
        user: cfg.sshUser || 'root',
        password: cfg.sshPassword || '',
        command: command,
        timeout: timeoutMs || 30000,
      }));
    });
  }

  /* ---------- 下拉刷新 ---------- */
  // 状态单独放一层：render() 重建 DOM 后仍能按当前状态复原指示器
  const pull = {
    dist: 0,        // 当前下拉距离（CSS px，已阻尼）
    active: false,  // 手势进行中
    refreshing: false,
    done: false,
    hideTimer: null,
    raf: 0,
  };
  const PULL_MAX = 80;        // 最大下拉距离
  const PULL_TRIGGER = 60;    // 超过即触发刷新
  const PULL_DAMPING = 0.5;   // 阻尼系数
  const PULL_DONE_MS = 900;   // 「✓ 已刷新」停留时间

  function pullEl() { return document.getElementById('pull-indicator'); }

  // 把状态写到 DOM：只改 class / transform / textContent，不做重排
  function applyPullUi() {
    const el = pullEl();
    if (!el) return;
    const arrow = el.querySelector('.pull-arrow');
    const label = el.querySelector('.pull-label');
    el.classList.toggle('active', pull.active || pull.refreshing || pull.done);
    el.classList.toggle('ready', !pull.refreshing && !pull.done && pull.dist >= PULL_TRIGGER);
    el.classList.toggle('refreshing', pull.refreshing);
    el.classList.toggle('done', pull.done);
    if (arrow) {
      if (pull.refreshing || pull.done) arrow.style.transform = '';
      else {
        // 比例跟随，但最多 180°（与 ready 的翻转角度一致，避免视觉跳变）
        const deg = Math.min(180, Math.round((pull.dist / PULL_TRIGGER) * 180));
        arrow.style.transform = 'rotate(' + deg + 'deg)';
      }
    }
    if (label) {
      label.textContent = pull.refreshing ? '刷新中…'
        : pull.done ? '✓ 已刷新'
        : pull.dist >= PULL_TRIGGER ? '松手刷新'
        : '下拉刷新';
    }
  }

  function schedulePullUi() {
    if (pull.raf) return;
    pull.raf = requestAnimationFrame(() => { pull.raf = 0; applyPullUi(); });
  }

  function pullReset(ms) {
    clearTimeout(pull.hideTimer);
    pull.active = false;
    pull.refreshing = false;
    pull.dist = 0;
    pull.done = false;
    applyPullUi();
    if (ms) {
      pull.hideTimer = setTimeout(() => { pull.done = false; applyPullUi(); }, ms);
    }
  }

  // 页面自己的刷新方法优先；都没有就整页重渲染兜底
  function triggerRefresh() {
    const p = currentPage;
    if (!p) return Promise.resolve();
    // 只认页面自己导出的 refresh，跳过 render() 里挂的兜底版本
    if (typeof p.refresh === 'function' && !p.refresh.__ocFallback) {
      try { return Promise.resolve(p.refresh()); } catch (e) { return Promise.resolve(); }
    }
    // 兜底：页面没有导出的刷新方法。先 destroy（proxy 页会清掉 proxies/openGroup 缓存，
    // sub 页会重置 autoLoadDone），再 render，让 bind() 里的自动拉取条件重新成立。
    try {
      if (typeof p.destroy === 'function') p.destroy();
    } catch (e) { /* ignore */ }
    currentPage = null;
    render();
    return Promise.resolve();
  }

  function doPullRefresh() {
    if (pull.refreshing) return;
    pull.active = false;
    pull.refreshing = true;
    pull.done = false;
    pull.dist = PULL_MAX;
    clearTimeout(pull.hideTimer);
    applyPullUi();
    Promise.resolve(triggerRefresh()).then(() => {
      pull.refreshing = false;
      pull.done = true;
      pull.dist = 0;
      applyPullUi();
      clearTimeout(pull.hideTimer);
      pull.hideTimer = setTimeout(() => { pull.done = false; applyPullUi(); }, PULL_DONE_MS);
    });
  }

  // 手势状态
  const g = { active: false, dealt: false, startY: 0, startX: 0, lastY: 0 };

  function isAtTop() {
    const de = document.documentElement;
    const y = (typeof window.scrollY === 'number') ? window.scrollY
      : (window.pageYOffset || (de && de.scrollTop) || 0);
    return y <= 0;
  }

  function onPullStart(e) {
    if (pull.refreshing || g.active) return;
    const t = e.touches && e.touches[0];
    if (!t) return;
    g.active = true;
    g.dealt = false;
    g.startY = t.clientY;
    g.startX = t.clientX;
    g.lastY = t.clientY;
    pull.active = false;
    pull.done = false;
    pull.dist = 0;
  }

  function onPullMove(e) {
    if (!g.active || pull.refreshing) return;
    const t = e.touches && e.touches[0];
    if (!t) return;
    const dy = t.clientY - g.startY;
    const dx = t.clientX - g.startX;
    g.lastY = t.clientY;

    if (!g.dealt) {
      if (Math.abs(dy) < 6) return;              // 阈值内当作点击/滚动
      if (Math.abs(dx) > Math.abs(dy)) { g.active = false; return; } // 横向手势让给页面
      if (dy < 0) { g.active = false; return; }   // 向上滑，不关我们的事
      if (!isAtTop()) { g.active = false; return; } // 不在顶部，正常滚动
      g.dealt = true;
    }

    if (dy <= 0) {                                // 拉回起点以下，交还给滚动
      pull.dist = 0;
      pull.active = false;
      g.active = false;
      g.dealt = false;
      schedulePullUi();
      return;
    }

    if (e.cancelable) e.preventDefault();         // 只在确实下拉刷新时拦截
    pull.active = true;
    pull.dist = Math.min(PULL_MAX, dy * PULL_DAMPING);
    schedulePullUi();
  }

  function onPullEnd() {
    if (!g.active) return;
    const shouldRefresh = g.dealt && pull.dist >= PULL_TRIGGER;
    g.active = false;
    g.dealt = false;
    if (shouldRefresh) doPullRefresh();
    else if (pull.active || pull.dist > 0) pullReset(0); // 回弹
  }

  function onPullCancel() {
    g.active = false;
    g.dealt = false;
    if (!pull.refreshing) pullReset(0);
  }

  function bindPull() {
    if (bindPull.done) return;

    bindPull.done = true;
    // 绑在 document 上：render() 重建 <main> 不会丢监听器
    document.addEventListener('touchstart', onPullStart, { passive: true });
    document.addEventListener('touchmove', onPullMove, { passive: false });
    document.addEventListener('touchend', onPullEnd, { passive: true });
    document.addEventListener('touchcancel', onPullCancel, { passive: true });
  }

  /* ---------- 页面注册 ---------- */
  const PAGES = {
    proxy: () => window.PageProxy,
    sub: () => window.PageSub,
    net: () => window.PageNet,
    history: () => window.PageHistory,
    settings: () => window.PageSettings,
  };

  function setView(v) {
    if (currentPage && typeof currentPage.destroy === 'function') {
      try { currentPage.destroy(); } catch (e) {}
    }
    currentPage = null;
    view = v;
    render();
  }

  function render() {
    const app = $('#app');
    if (!app) return;

    const factory = PAGES[view];
    currentPage = factory ? factory() : null;

    let body = '';
    if (!currentPage) {
      body = '<div class="empty">页面模块未加载</div>';
    } else {
      try {
        body = view === 'net' ? currentPage.render(netTab) : currentPage.render();
      } catch (e) {
        body = '<div class="empty">渲染失败: ' + esc(e.message) + '</div>';
      }
    }

    app.innerHTML = `
      <header>
        <h1>OC 面板</h1>
        <div class="status">
          <span class="dot ${cfg ? 'on' : 'off'}"></span>${cfg ? esc(cfg.host) : '未配置'}
        </div>
      </header>
      <div id="pull-indicator">
        <div class="pull-arrow">↓</div>
        <div class="pull-label">下拉刷新</div>
      </div>
      <main>${body}</main>
      <nav>
        ${navBtn('proxy', '⚡', '代理')}
        ${navBtn('net', '📊', '状态')}
        ${navBtn('history', '🕘', '历史')}
        ${navBtn('sub', '📦', '订阅')}
        ${navBtn('settings', '⚙', '设置')}
      </nav>
    `;

    // 页面没导出 refresh() 时挂一个兜底：重跑 bind()，有自动拉取的页面会重新拉数据
    if (currentPage && typeof currentPage.refresh !== 'function') {
      currentPage.refresh = function () {
        if (typeof currentPage.bind === 'function') {
          try {
            if (view === 'net') currentPage.bind(netTab);
            else currentPage.bind();
          } catch (e) { /* ignore */ }
        }
        return Promise.resolve();
      };
      currentPage.refresh.__ocFallback = true;
    }

    applyPullUi();

    if (currentPage && typeof currentPage.bind === 'function') {
      try {
        if (view === 'net') currentPage.bind(netTab);
        else currentPage.bind();
      } catch (e) {
        toast('绑定失败: ' + e.message, 3000);
      }
    }
    // bind() 里可能又调用了 reload()，DOM 会被重建，这里再同步一次指示器状态
    applyPullUi();


  }

  function navBtn(key, icon, label) {
    return `<button class="${view === key ? 'on' : ''}" data-nav="${key}" onclick="window.__ocNav('${key}')"><span class="ic">${icon}</span>${label}</button>`;
  }

  // 内联 onclick 用：部分 ROM 的 WebView 上 addEventListener 绑的 click 不触发
  window.__ocNav = function (key) {
    console.log('[OC] __ocNav ' + key + ' view=' + view);
    if (key === view) return;
    setView(key);
  };

  function setNetTab(t) {
    netTab = t;
    render();
  }

  /* ---------- 对外接口 ---------- */
  window.OCApp = {
    get cfg() { return cfg; },
    get view() { return view; },
    api: api,
    ws: ws,
    ssh: ssh,
    toast: toast,
    esc: esc,
    fmtBytes: fmtBytes,
    fmtSpeed: fmtSpeed,
    fmtDuration: fmtDuration,
    saveCfg: saveCfg,
    setView: setView,
    setNetTab: setNetTab,
    reload: render,
    bridgeCall: bridgeCall,
    refreshRouters: refreshRouters,
    routers: function () { return routers; },
    activeRouterId: function () { return activeRouterId; },
    activeRouter: activeRouter,
    refresh: function () { return triggerRefresh(); },
  };

  /* ---------- 启动 ---------- */
  bindPull();
  refreshRouters().then(render);
  if (view === 'proxy' && currentPage && typeof currentPage.bind === 'function') {
    // PageProxy 在 bind 里自己拉数据
  }
})();
