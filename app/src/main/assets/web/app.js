/* OC 面板 —— 核心：配置、API、SSH 桥、路由 */
(function () {
  'use strict';

  const LS_KEY = 'oc_cfg_v1';

  /* ---------- 配置 ---------- */
  // localStorage 是明文，只放非敏感字段。Dashboard Secret / SSH 密码一律不落盘：
  // 落盘那份由原生 SecureStore 用 Keystore 加密保管，启动时经 __ocInitConfig
  // 注入到内存。这样即使有人拿到 WebView 数据目录，也读不到密钥。
  const LS_FIELDS = ['host', 'port', 'sshUser', 'sshPort'];

  function loadCfg() {
    try {
      const raw = localStorage.getItem(LS_KEY);
      if (!raw) return null;
      const c = JSON.parse(raw);
      if (!c || !c.host) return null;
      return c;
    } catch (e) { return null; }
  }

  // 只把非敏感字段写进 localStorage（密钥在这里被剔掉）
  function persistCfg(c) {
    const safe = {};
    LS_FIELDS.forEach(function (k) {
      if (c && c[k] !== undefined && c[k] !== null) safe[k] = c[k];
    });
    try { localStorage.setItem(LS_KEY, JSON.stringify(safe)); } catch (e) { /* 隐私模式下可能写失败 */ }
  }

  function saveCfg(c) {
    // 内存里保留完整配置（含密钥）：本次会话的 SSH / WebSocket / fetch 降级都要用
    cfg = c;
    persistCfg(c);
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

  // i18n 取词。i18n.js 没加载时退回 key 本身（参数原样返回），页面不至于白屏。
  // 页面里取翻译一律走这里（或 window.OCApp.t），不要直接调 window.OCI18n。
  function t() {
    return window.OCI18n ? window.OCI18n.t.apply(null, arguments) : arguments[0];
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
  // 原生桥是否可用：可用时优先走桥（密钥不出原生层），否则降级到 fetch 直连
  function bridgeAvailable() {
    return !!(window.OCBridge && typeof window.OCBridge.call === 'function');
  }

  function preferBridge() {
    return bridgeAvailable();
  }

  // 组名/节点名里可能有 % 之类字符，解码失败就按原文用
  function dec(s) {
    try { return decodeURIComponent(s); } catch (e) { return s; }
  }

  // 把 RESTful 路径 + options 映射成原生桥命令。
  // 返回 null 表示本表未覆盖（如 DELETE /connections/:id），调用方走 fetch 降级。
  function mapToBridge(path, options) {
    options = options || {};
    const method = String(options.method || 'GET').toUpperCase();
    let p = String(path || '').split('#')[0];
    let qs = '';
    const qi = p.indexOf('?');
    if (qi !== -1) { qs = p.slice(qi + 1); p = p.slice(0, qi); }
    if (p.length > 1 && p.charAt(p.length - 1) === '/') p = p.slice(0, -1);
    const seg = p.split('/').slice(1).map(dec);
    const q = {};
    qs.split('&').forEach(function (kv) {
      if (!kv) return;
      const i = kv.indexOf('=');
      const k = i === -1 ? kv : kv.slice(0, i);
      q[dec(k)] = i === -1 ? '' : dec(kv.slice(i + 1));
    });

    if (p === '/version' && method === 'GET') {
      return { cmd: 'providerVersion', payload: {} };
    }
    if (p === '/proxies' && method === 'GET') {
      return { cmd: 'providerGroups', payload: {} };
    }
    if (seg[0] === 'proxies' && seg.length === 2 && method === 'PUT') {
      const body = options.body || {};
      return { cmd: 'providerSwitch', payload: { group: seg[1], node: body.name } };
    }
    if (seg[0] === 'proxies' && seg.length === 3 && seg[2] === 'delay' && method === 'GET') {
      // 延迟单位与 Clash 的 timeout 一致，都是毫秒
      return {
        cmd: 'providerDelay',
        payload: {
          node: seg[1],
          url: q.url || undefined,
          timeoutMs: parseInt(q.timeout, 10) || 5000,
        },
      };
    }
    if (p === '/connections' && method === 'GET') {
      return { cmd: 'providerConnections', payload: {} };
    }
    if (p === '/connections' && method === 'DELETE') {
      return { cmd: 'providerCloseAll', payload: {} };
    }
    // 单条断开：原生 providerCloseOne 已实现（mihomo v1.18+ DELETE /connections/{id}）
    if (seg[0] === 'connections' && seg.length === 2 && method === 'DELETE') {
      return { cmd: 'providerCloseOne', payload: { id: seg[1] } };
    }
    if (p === '/rules' && method === 'GET') {
      return { cmd: 'providerRules', payload: {} };
    }
    if (p === '/providers/capabilities' && method === 'GET') {
      return { cmd: 'providerCapabilities', payload: {} };
    }
    return null;
  }

  // 桥接结果 -> 原来 res.json() 的形状，调用方完全无感
  function bridgeResult(cmd, res) {
    // 兼容两种原生回复：扁平 {ok:true, version:...} 或包裹 {ok:true, data:{...}}
    const r = (res && res.data && typeof res.data === 'object') ? Object.assign({}, res, res.data) : (res || {});
    if (cmd === 'providerVersion') return { version: r.version || '' };
    // page-proxy 要的是 Clash 原生的 {name: {...}} 字典；原生若回数组就转成字典
    if (cmd === 'providerGroups') {
      const g = r.groups;
      if (Array.isArray(g)) {
        const m = {};
        g.forEach(function (x) { if (x && x.name) m[x.name] = x; });
        return { proxies: m };
      }
      return { proxies: g || {} };
    }
    if (cmd === 'providerDelay') {
      // 原生失败时回 null 或哨兵值 -1（不是抛错），0/负数都不是合法延迟
      const raw = r.delay;
      const delay = (raw === null || raw === undefined || raw === '') ? NaN : Number(raw);
      if (isFinite(delay) && delay > 0) return { delay: delay };
      // 补一个 message，让页面显示「超时/请求失败」而不是「无延迟数据」
      return { message: r.message || r.error || t('common.timeoutOrFailed') };
    }
    if (cmd === 'providerConnections') {
      return {
        connections: r.connections || [],
        downloadTotal: r.downloadTotal || 0,
        uploadTotal: r.uploadTotal || 0,
      };
    }
    if (cmd === 'providerRules') return { rules: r.rules || [] };
    if (cmd === 'providerCapabilities') {
      return { available: !!r.available, backend: r.backend || '', capabilities: r.capabilities || {} };
    }
    // switched / closed / success 都是「操作是否成功」，页面当前不读，原样带回
    if (cmd === 'providerSwitch' || cmd === 'providerCloseAll' || cmd === 'providerCloseOne') {
      return { ok: r.switched !== undefined ? !!r.switched : (r.closed !== undefined ? !!r.closed : !!r.success) };
    }
    return {};
  }

  async function apiViaBridge(mapped) {
    const res = await bridgeCall(mapped.cmd, mapped.payload);
    return bridgeResult(mapped.cmd, res);
  }

  // 直连路由器 9090。
  // 已知限制：App 里 9090 的请求基本都被 mapToBridge 接走了，这条路径只在
  // 「桥不可用」或「桥没覆盖这个 REST 路径」时才会走到。密钥取自内存里的 cfg
  // （启动时由原生从 Keystore 注入），不会从 localStorage 读 —— 但浏览器里
  // 直接打开页面调试时没有原生注入，这里会带着空密钥去请求。
  async function apiDirect(path, options) {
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

  async function api(path, options) {
    options = options || {};
    // 优先走原生桥（密钥只在原生层）；桥不可用则降级 fetch 直连
    const mapped = bridgeAvailable() ? mapToBridge(path, options) : null;
    if (mapped) return apiViaBridge(mapped);
    // 桥不可用、或本表未覆盖的路径（例如 DELETE /connections/:id）：降级 fetch 直连，保证功能不丢
    if (bridgeAvailable()) {
      console.warn('[OC] 桥接未覆盖 ' + (options.method || 'GET') + ' ' + path + '，降级 fetch 直连');
    }
    return apiDirect(path, options);
  }

  /* ---------- WebSocket ---------- */
  // 已知限制（本期接受）：mihomo 的 /logs 和 /traffic 是 WebSocket，token 只能
  // 拼在 URL 上 —— mihomo 不支持在 WS 握手请求头里带 Authorization。所以密钥
  // 还是会以明文出现在这个 URL 里。它来自内存中的 cfg（原生从 Keystore 注入），
  // 不落 localStorage，但「URL 里带 token」这件事本身没变。
  // 要彻底消掉这一处，得加原生 wsConnect 命令做 WebSocket 转发，本期没做。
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
      // 信封用保留字段 __ocId，不能用 id —— payload 里常有业务 id（providerCloseOne 的
      // 连接 id、setActive/deleteProfile 的路由器 id），用 id 会被 payload 覆盖，
      // 原生回包找不到回调，Promise 永久挂起（页面表现为「点了没反应」）。
      const body = Object.assign({}, payload || {});
      delete body.__ocId;
      window.OCBridge.call(JSON.stringify(Object.assign(body, { __ocId: id, cmd: cmd })));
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
      label.textContent = pull.refreshing ? t('pull.refreshing')
        : pull.done ? t('pull.done')
        : pull.dist >= PULL_TRIGGER ? t('pull.release')
        : t('pull.idle');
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
      body = '<div class="empty">' + esc(t('app.pageNotLoaded')) + '</div>';
    } else {
      try {
        body = view === 'net' ? currentPage.render(netTab) : currentPage.render();
      } catch (e) {
        body = '<div class="empty">' + esc(t('app.renderFailed', e.message)) + '</div>';
      }
    }

    document.title = t('app.title');

    app.innerHTML = `
      <header>
        <h1>${esc(t('app.title'))}</h1>
        <div class="status">
          <span class="dot ${cfg ? 'on' : 'off'}"></span>${cfg ? esc(cfg.host) : esc(t('status.notConfigured'))}
        </div>
      </header>
      <div id="pull-indicator">
        <div class="pull-arrow">↓</div>
        <div class="pull-label">${esc(t('pull.idle'))}</div>
      </div>
      <main>${body}</main>
      <nav>
        ${navBtn('proxy', '⚡', t('nav.proxy'))}
        ${navBtn('net', '📊', t('nav.net'))}
        ${navBtn('history', '🕘', t('nav.history'))}
        ${navBtn('sub', '📦', t('nav.sub'))}
        ${navBtn('settings', '⚙', t('nav.settings'))}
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
        toast(t('app.bindFailed', e.message), 3000);
      }
    }
    // bind() 里可能又调用了 reload()，DOM 会被重建，这里再同步一次指示器状态
    applyPullUi();


  }

  function navBtn(key, icon, label) {
    // label 统一 esc：语言包约定是纯文本（i18n.js 顶部有写），
    // 万一以后有人塞了 HTML，转义掉也比把导航栏撑坏强。
    return `<button class="${view === key ? 'on' : ''}" data-nav="${key}" onclick="window.__ocNav('${key}')"><span class="ic">${icon}</span>${esc(label)}</button>`;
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

  /* ---------- 原生注入的配置（Keystore 解出来的那份） ---------- */
  // MainActivity.loadSecureConfig() 在启动时把 Keystore 里的配置用
  // evaluateJavascript 送进来。这里做两件事：
  //  1. 内存里换成完整配置（含密钥）—— 本次会话的 SSH / WebSocket / fetch 降级都靠它
  //  2. localStorage 只落非敏感字段（persistCfg），密钥不落盘
  // 刻意不在这里 location.reload()：原生只在 onCreate 里注入一次，reload 之后
  // 内存里的密钥就没了，而且不会再注入第二次。改成原地改 cfg + 重渲染。
  let initSig = '';
  window.__ocInitConfig = function (full) {
    if (!full || !full.host) return;
    // 同一台路由器重复注入时直接跳过，避免把用户正在操作的页面重渲染一遍
    const sig = String(full.host) + '|' + String(full.port);
    if (sig === initSig) return;
    initSig = sig;
    cfg = Object.assign({}, cfg || {}, full);
    persistCfg(full);
    // 页面可能已经按「没有密钥」渲染过一轮（比如代理页拉数据失败），重渲染让它重试
    render();
  };

  /* ---------- 对外接口 ---------- */
  window.OCApp = {
    get cfg() { return cfg; },
    get view() { return view; },
    // i18n：页面统一从这里取词 / 切语言（i18n.js 未加载时退回 key 本身）
    t: function () { return window.OCI18n ? window.OCI18n.t.apply(null, arguments) : arguments[0]; },
    setLang: function (l) { if (window.OCI18n) window.OCI18n.setLang(l); },
    currentLang: function () { return window.OCI18n ? window.OCI18n.currentLang() : 'zh-CN'; },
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
    preferBridge: preferBridge,
    refreshRouters: refreshRouters,
    routers: function () { return routers; },
    activeRouterId: function () { return activeRouterId; },
    activeRouter: activeRouter,
    refresh: function () { return triggerRefresh(); },
  };

  /* ---------- 语言切换 ---------- */
  // i18n.js 的 setLang() 会派发 oc:langchange。这里整页重绘让文案跟着变：
  // 导航栏、顶栏、下拉指示器都在 render() 里，页面内容由各页面的 render() 生成。
  // 注意：重绘会丢掉当前页表单里没保存的输入（和 reload() 的既有行为一致）。
  window.addEventListener('oc:langchange', function () {
    render();
  });

  /* ---------- 启动 ---------- */
  bindPull();
  refreshRouters().then(render);
  if (view === 'proxy' && currentPage && typeof currentPage.bind === 'function') {
    // PageProxy 在 bind 里自己拉数据
  }
})();
