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

  /* ---------- 主题 / 按钮风格 ---------- */
  // 首帧应用**不在这里**：index.html <head> 里有一段内联脚本，在 CSS 之前就把
  // data-theme / data-btn-style 写到了 <html> 上。app.js 在 <body> 末尾，那时 CSS
  // 早已应用，在这里第一次设置会先按默认主题画一帧再变（闪烁）。
  // 这里只做三件事：读一次做兜底、对外提供 getter / setter、把选择持久化。
  const LS_THEME = 'oc_theme';
  const LS_BTN = 'oc_btn_style';
  const THEMES = ['dark', 'amoled', 'soft'];
  const BTN_STYLES = ['filled', 'outlined', 'soft', 'ghost'];

  // 白名单校验：localStorage 是可写的，脏值不能直接进 attribute（会让 CSS 全落空）
  function readPref(key, allowed, fallback) {
    try {
      const v = localStorage.getItem(key);
      if (allowed.indexOf(v) !== -1) return v;
    } catch (e) { /* 隐私模式 / DOM storage 被关：用兜底值 */ }
    return fallback;
  }

  // 当前值以 DOM 为准（内联脚本已经写过），localStorage 只是来源
  function currentTheme() {
    const v = document.documentElement.getAttribute('data-theme');
    return THEMES.indexOf(v) !== -1 ? v : 'dark';
  }
  function currentBtnStyle() {
    const v = document.documentElement.getAttribute('data-btn-style');
    return BTN_STYLES.indexOf(v) !== -1 ? v : 'filled';
  }

  // 换主题**不重绘**：颜色全是 CSS 变量，改 attribute 就够。重绘反而会清掉用户
  // 正在填的表单（和 reload() 的既有行为一样），而且页面上还有几十处 JS 内联
  // 硬编码颜色，重绘也救不回来 —— 那是另一件事（见 docs/THEME.md 的「已知边界」）。
  function applyTheme(t) {
    const v = THEMES.indexOf(t) !== -1 ? t : 'dark';
    document.documentElement.setAttribute('data-theme', v);
    try { localStorage.setItem(LS_THEME, v); } catch (e) { /* 写失败不影响本次生效 */ }
    return v;
  }
  function applyBtnStyle(b) {
    const v = BTN_STYLES.indexOf(b) !== -1 ? b : 'filled';
    document.documentElement.setAttribute('data-btn-style', v);
    try { localStorage.setItem(LS_BTN, v); } catch (e) { /* 同上 */ }
    return v;
  }

  // 启动兜底：正常路径下内联脚本已经设好，这里保证「属性一定存在」
  // （内联脚本被 CSP 拦掉、或用户清了 localStorage 时，CSS 也不会落到未定义状态）
  applyTheme(readPref(LS_THEME, THEMES, currentTheme()));
  applyBtnStyle(readPref(LS_BTN, BTN_STYLES, currentBtnStyle()));

  let cfg = loadCfg();
  let view = cfg ? 'proxy' : 'settings';
  // v1.4.0 减法（docs/DESIGN.md §E.1）：历史页下线，底部导航只剩 4 个 tab。
  // 两个入口仍然认 history 这个值，但都不会把用户丢进空白页：
  //   · 深链 ?view=history（MainActivity 首次启动拼的）→ 重定向到状态页，那里有实时流量和累计值
  //   · 运行时 window.__ocNav('history')（Activity 复用时的调试入口）→ 原地不动
  // 以后要恢复：把 history 加回 VIEWS、删掉 LEGACY_VIEW、补回 nav 按钮和
  // index.html 的 <script src="page-history.js">，PAGES 里的注册一直留着。
  const LEGACY_VIEW = { history: 'net' };
  const VIEWS = ['proxy', 'sub', 'net', 'settings'];
  // 调试/深链：支持 index.html?view=proxy 指定初始页面
  try {
    const forced = new URLSearchParams(location.search).get('view');
    if (forced && VIEWS.indexOf(forced) !== -1) view = forced;
    else if (forced && LEGACY_VIEW[forced]) view = LEGACY_VIEW[forced];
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

  // 缺 key 时的兜底文案。
  //
  // 为什么需要它：本轮无障碍改造新增的 aria-label 里有几条 i18n.js 还没有对应
  // key（common.close / proxy.nodeBar 等）。按本轮约定「不改 i18n.js，缺 key 报给
  // 上游」，先用 tf() 兜住中文 —— key 补上之后这里自动变成翻译，不用再改代码
  // （和 page-settings.js 里的 tf() 是同一个思路）。
  function tf(key, fallback) {
    const args = Array.prototype.slice.call(arguments, 2);
    const v = window.OCI18n ? window.OCI18n.t.apply(null, [key].concat(args)) : key;
    if (v !== key) return v;
    return String(fallback).replace(/\{(\d+)\}/g, function (m, i) {
      return args[i] !== undefined ? String(args[i]) : m;
    });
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

  /* ---------- 无障碍：播报通道 ----------
   *
   * TalkBack 不会自己读 toast：toast 只是 opacity 淡入，不是 live region，
   * 屏幕阅读器当它是一段静止文字，不会主动开口。
   *
   * 所以这里挂两个常驻 live region，所有「用户操作之后的状态变化」都往里写：
   *   polite    —— 切换成功、收藏这类「不着急，读完手头这句再说」
   *   assertive —— 切换失败这类「必须马上打断」的错误
   *
   * 为什么不在 index.html 里写死：本轮允许改的文件里没有 index.html，
   * 所以由 app.js 在启动时创建（和节点面板挂 body 下是同一个做法）。
   * 元素挂在 body 末尾、visual 上不可见（.sr-only），只负责被读出来。
   */
  let srPolite = null;
  let srAssertive = null;
  let srFlip = false;

  function ensureLiveRegions() {
    if (srPolite && srAssertive && document.body.contains(srPolite)) return;
    if (!document.body) return;
    const mk = function (id, live, role) {
      const el = document.createElement('div');
      el.id = id;
      el.className = 'sr-only';
      el.setAttribute('aria-live', live);
      el.setAttribute('aria-atomic', 'true');
      el.setAttribute('role', role);
      document.body.appendChild(el);
      return el;
    };
    srPolite = mk('sr-status', 'polite', 'status');
    srAssertive = mk('sr-alert', 'assertive', 'alert');
  }

  // 连续两次写同样的文字，TalkBack 不会重复读（DOM 没变）。
  // 末尾交替加一个零宽空格，让它每次都「变了」，连点两个节点也能各读一次。
  function announce(msg, assertive) {
    if (!msg) return;
    ensureLiveRegions();
    const el = assertive ? srAssertive : srPolite;
    if (!el) return;
    srFlip = !srFlip;
    el.textContent = msg + (srFlip ? '\u200B' : '');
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

  /* ---------- 策略组 / 节点：全 App 共享的一份数据 ----------
   *
   * 为什么在 app.js 而不在 page-proxy.js：
   *   1. 顶栏节点条要在四个 tab 下都显示，不能依赖代理页的生命周期
   *      （代理页 destroy() 会把 proxies 清空 —— 那时候节点条不能跟着没）。
   *   2. 代理页和节点面板共用同一份 delays，否则同一个节点在两个地方
   *      显示两个延迟值，用户会以为其中一个坏了（docs/DESIGN.md B.1 警告过）。
   *   3. switchNode 搬上来之后，面板 / 代理页 / 以后的磁贴（F4）都调同一个入口。
   *
   * 数据分两层，故意不合并：
   *   · 节点条这一层：proxies + proxiesAt，30 秒 TTL，跨页面切换存活。
   *   · 代理页这一层：proxies 的同一个数组，但页面 destroy 时会要求清空，
   *     避免下次进页面看到上一台路由器的组（见 resetSession）。
   */
  const TEST_URL = 'http://www.gstatic.com/generate_204';
  const DELAY_TIMEOUT = 5000;   // mihomo 侧超时（API 参数）
  const FETCH_TIMEOUT = 8000;   // 前端兜底超时
  const CONCURRENCY = 5;        // 并发上限，别把 mihomo 打爆
  const GROUPS_TTL = 30000;     // /proxies 缓存 30 秒（照 NodeNotification.groupsCached）
  const DELAY_TTL = 30000;      // 延迟值可信期：30 秒内不重测

  const OCData = {
    proxies: [],        // [{name, type, now, all: []}]，过滤掉无 now / 无节点的组
    proxiesAt: 0,       // 上次成功拉 /proxies 的时间
    proxiesSig: '',     // 这份数据是哪台路由器（host|port）的
    delays: {},         // 节点名 -> { ms, at } | { fail: true, msg, at }
    testing: {},        // 节点名 -> true
    testingGroups: {},  // 组名   -> true
    testingAll: false,
    epoch: 0,           // 会话重置后丢弃还在飞的回调
  };

  // 当前配置的身份。只取 host|port：密钥换了不影响缓存有效性，地址换了就必须重拉。
  // 没配置时返回空串 —— 和「还没试过」的初始值一致。
  function cfgSig() {
    const c = cfg;
    if (!c || !c.host) return '';
    const port = (c.port === undefined || c.port === null) ? '' : c.port;
    return String(c.host) + '|' + String(port);
  }

  // 并发队列：同时最多 limit 个任务在跑
  function pool(tasks, limit) {
    let idx = 0;
    let active = 0;
    return new Promise((resolve) => {
      if (!tasks.length) { resolve(); return; }
      const pump = () => {
        while (active < limit && idx < tasks.length) {
          const task = tasks[idx++];
          active++;
          Promise.resolve()
            .then(task)
            .catch(() => {})          // 单个失败不影响整批
            .then(() => {
              active--;
              if (idx >= tasks.length && active === 0) resolve();
              else pump();
            });
        }
      };
      pump();
    });
  }

  // 给任意 promise 套一个前端超时
  function withTimeout(promise, ms) {
    return new Promise((resolve, reject) => {
      let settled = false;
      const timer = setTimeout(() => {
        if (settled) return;
        settled = true;
        reject(new Error(t('proxy.errTimeout')));
      }, ms);
      Promise.resolve(promise).then(
        (v) => { if (settled) return; settled = true; clearTimeout(timer); resolve(v); },
        (e) => { if (settled) return; settled = true; clearTimeout(timer); reject(e); }
      );
    });
  }

  // 延迟值 + 可信度。fresh=false 表示这份数据超过 DELAY_TTL，UI 上不该当实时值显示
  function delayView(name) {
    if (OCData.testing[name]) return { text: '···', color: 'var(--muted)', fresh: false, state: 'testing' };
    const d = OCData.delays[name];
    if (!d) return { text: '—', color: '', fresh: false, state: 'none' };
    if (d.fail || typeof d.ms !== 'number') {
      return { text: t('proxy.timeout'), color: 'var(--muted)', fresh: true, state: 'fail' };
    }
    const ms = d.ms;
    const color = ms < 100 ? 'var(--green)' : (ms < 300 ? 'var(--amber)' : 'var(--red)');
    const fresh = (Date.now() - (d.at || 0)) < DELAY_TTL;
    return { text: ms + 'ms', color: color, fresh: fresh, state: 'ok' };
  }

  async function fetchDelay(name) {
    const path = '/proxies/' + encodeURIComponent(name) + '/delay'
      + '?url=' + encodeURIComponent(TEST_URL)
      + '&timeout=' + DELAY_TIMEOUT;
    const data = await withTimeout(api(path), FETCH_TIMEOUT);
    // 成功 {"delay":123}；失败 {"message":"..."}（HTTP 可能仍是 200）
    if (data && typeof data.delay === 'number' && isFinite(data.delay)) {
      return { ms: data.delay, at: Date.now() };
    }
    return { fail: true, msg: (data && data.message) || t('proxy.errNoDelay'), at: Date.now() };
  }

  // 面板的延迟重绘做节流：自动测速一次会回来几十个结果，每个都整面板重绘
  // 会让列表抖动、还可能抢掉搜索框的焦点（见 schedulePanelRender）。
  let panelRenderTimer = null;
  function schedulePanelRender() {
    if (!panel.open || panelRenderTimer) return;
    panelRenderTimer = setTimeout(function () {
      panelRenderTimer = null;
      if (panel.open) renderPanel();
    }, 160);
  }

  // 只更新某个节点的延迟显示（代理页的行 + 节点条），避免整页重渲染
  function paintDelay(name) {
    const v = delayView(name);
    const nodes = document.querySelectorAll('.delay');
    for (let i = 0; i < nodes.length; i++) {
      const el = nodes[i];
      if (el.getAttribute('data-delay-for') !== name) continue;
      el.textContent = v.text;
      el.style.color = v.color || '';
    }
    renderNodeBar();
    schedulePanelRender();
  }

  async function testNode(name) {
    if (!name) return;
    const ep = OCData.epoch;
    OCData.testing[name] = true;
    paintDelay(name);
    let res;
    try {
      res = await fetchDelay(name);
    } catch (e) {
      res = { fail: true, msg: (e && e.message) || t('proxy.errRequestFailed'), at: Date.now() };
    }
    if (ep !== OCData.epoch) return;   // 会话已重置，丢弃结果
    OCData.testing[name] = false;
    OCData.delays[name] = res;
    paintDelay(name);
  }

  function testNodes(names) {
    const seen = {};
    const list = [];
    (names || []).forEach(function (n) {
      if (!n || seen[n] || OCData.testing[n]) return;
      seen[n] = true;
      list.push(n);
    });
    if (!list.length) return Promise.resolve();
    list.forEach(function (n) { OCData.testing[n] = true; paintDelay(n); });
    return pool(list.map(function (n) { return function () { return testNode(n); }; }), CONCURRENCY)
      .then(function () { renderNodeBar(); });
  }

  // 整组测速（代理页的 ⚡ 和面板的「测」按钮都走这里）
  // force=true 表示无视 30 秒新鲜度，全部重测
  async function testGroupNodes(group, force) {
    const g = findGroup(group);
    if (!g) return;
    if (OCData.testingGroups[group]) return;
    let names = g.all.slice();
    if (!force) {
      const now = Date.now();
      names = names.filter(function (n) {
        const d = OCData.delays[n];
        return !d || (now - (d.at || 0)) >= DELAY_TTL;
      });
    }
    if (!names.length) return;
    OCData.testingGroups[group] = true;
    paintGroupBtn(group);
    try {
      await testNodes(names);
    } finally {
      OCData.testingGroups[group] = false;
      paintGroupBtn(group);
    }
  }

  // 代理页「全部测速」
  async function testAllNodes() {
    if (OCData.testingAll) return;
    OCData.testingAll = true;
    paintAllBtn();
    const names = [];
    OCData.proxies.forEach(function (g) { g.all.forEach(function (n) { names.push(n); }); });
    try {
      await testNodes(names);
    } finally {
      OCData.testingAll = false;
      paintAllBtn();
    }
  }

  // 整组重测后刷新代理页的按钮态（页面上没有对应元素时是空操作）
  function paintGroupBtn(group) {
    const busy = !!OCData.testingGroups[group];
    document.querySelectorAll('.group-test').forEach(function (el) {
      if (el.getAttribute('data-group-test') !== group) return;
      el.textContent = busy ? '···' : '⚡';
      el.style.opacity = busy ? '.5' : '.8';
    });
  }

  function paintAllBtn() {
    const btn = document.querySelector('[data-act="test-all"]');
    if (!btn) return;
    btn.textContent = OCData.testingAll ? t('proxy.testingAll') : t('proxy.testAll');
    btn.disabled = OCData.testingAll;
  }

  function findGroup(name) {
    for (let i = 0; i < OCData.proxies.length; i++) {
      if (OCData.proxies[i].name === name) return OCData.proxies[i];
    }
    return null;
  }

  // 主策略组：面板只显示这一个组（和 tile / 通知 / 小组件保持一致）
  // 优先选「当前节点所在且节点数最多」的组 —— 订阅里第一个组常常是
  // 「📺 流媒体」这类引用组，节点数少且不是用户想切的那个。
  function primaryGroup() {
    let best = null;
    OCData.proxies.forEach(function (g) {
      if (!g.all || !g.all.length) return;
      if (g.now && g.all.indexOf(g.now) !== -1) {
        if (!best || g.all.length > best.all.length) best = g;
      }
    });
    if (best) return best;
    return OCData.proxies.length ? OCData.proxies[0] : null;
  }

  // 当前节点（节点条显示的就是它）
  function currentGroup() { return primaryGroup(); }
  function currentNode() {
    const g = currentGroup();
    return g ? (g.now || '') : '';
  }

  // 拉 /proxies。force=true 无视 30 秒缓存（面板打开、代理页刷新、切完节点）。
  // 失败时把错误抛给调用方 —— 代理页要弹 toast，节点条只要静默留着旧值。
  async function loadProxies(force) {
    const sig = cfgSig();
    if (!sig) { OCData.proxies = []; OCData.proxiesAt = 0; return []; }
    if (sig !== OCData.proxiesSig) {
      // 换了路由器：上一台的组、节点、延迟全部作废，否则会显示另一台机器的节点名
      OCData.delays = {};
      OCData.testing = {};
      OCData.testingGroups = {};
      OCData.testingAll = false;
      OCData.epoch++;
      OCData.proxies = [];
      OCData.proxiesAt = 0;
      OCData.proxiesSig = sig;
    }
    if (!force && OCData.proxies.length && (Date.now() - OCData.proxiesAt) < GROUPS_TTL) {
      return OCData.proxies;
    }
    const data = await api('/proxies');
    const all = (data && data.proxies) || {};
    OCData.proxies = Object.keys(all)
      .map(function (name) {
        return { name: name, type: all[name].type, now: all[name].now, all: all[name].all || [] };
      })
      .filter(function (g) { return g.now !== undefined && g.all.length > 0; });
    OCData.proxiesAt = Date.now();
    return OCData.proxies;
  }

  // 会话重置：代理页 destroy / 下拉刷新时调。
  // 只清「这一页的会话状态」，不清节点条的 30 秒缓存 —— 否则切一次 tab
  // 节点条就空了（那是 P4 的另一个版本：状态条不如原来可靠）。
  function resetSession() {
    OCData.delays = {};
    OCData.testing = {};
    OCData.testingGroups = {};
    OCData.testingAll = false;
    OCData.epoch++;
  }

  /* ---------- 切节点（唯一入口） ---------- */
  // 从 page-proxy.js 提到这里，让面板 / 代理页 / 以后的磁贴（F4）共用。
  // opts.onSwitch(group, node, state, msg) 让调用方做自己的行内反馈 ——
  // 代理页要播「切换中 → 已生效 ✓」的动画（paintSwitch / fadeSwitch），
  // 面板只需要关掉自己，所以反馈交给调用方，这里只负责「切」和「切完通知谁」。
  let switchTimer = null;
  function clearSwitchTimer() {
    if (switchTimer) { clearTimeout(switchTimer); switchTimer = null; }
  }

  function switchNode(group, node, opts) {
    opts = opts || {};
    if (!group || !node) return Promise.resolve(false);   // 静默跳过
    const ep = OCData.epoch;
    if (opts.onSwitch) {
      try { opts.onSwitch(group, node, 'switching'); } catch (e) { /* 反馈失败不该阻断切换 */ }
    }
    // 「切换中」用 polite：它是个进行态，不该打断读屏正在读的节点名
    announce(tf('proxy.switchingTo', '正在切换到 {0}', node), false);
    return api('/proxies/' + encodeURIComponent(group), {
      method: 'PUT',
      body: { name: node },
    }).then(function () {
      if (ep !== OCData.epoch) return false;   // 期间换了路由器 / 页面已销毁
      const g = findGroup(group);
      if (g) g.now = node;
      // 旧节点的延迟值仍然有效（同一台机器上测的），不清
      renderNodeBar();
      if (panel.open) renderPanel();
      announce(tf('proxy.switchedTo', '已切换到 {0}', node), false);
      if (opts.onSwitch) {
        try { opts.onSwitch(group, node, 'switched', t('proxy.switched')); } catch (e) { /* ignore */ }
      }
      if (opts.onSuccess) {
        try { opts.onSuccess(group, node); } catch (e) { /* ignore */ }
      }
      if (opts.reloadMs) {
        clearSwitchTimer();
        switchTimer = setTimeout(function () {
          switchTimer = null;
          // 强制重拉：代理页的 reload 会走 load()，force 之后 /proxies 的 now 一定是最新的
          render();
        }, opts.reloadMs);
      }
      return true;
    }, function (e) {
      if (ep !== OCData.epoch) return false;
      // 失败用 assertive：这是「你刚才的操作没成」，必须马上打断
      announce(t('common.switchFailed', (e && e.message) || t('common.unknownError')), true);
      if (opts.onSwitch) {
        try { opts.onSwitch(group, node, 'failed', t('proxy.switchFailedBadge')); } catch (err) { /* ignore */ }
      }
      toast(t('common.switchFailed', (e && e.message) || t('common.unknownError')), 3000);
      if (opts.onFail) {
        try { opts.onFail(group, node, e); } catch (err) { /* ignore */ }
      }
      if (opts.reloadMs) {
        clearSwitchTimer();
        switchTimer = setTimeout(function () {
          switchTimer = null;
          // 失败也要重渲染一次，把「当前节点」拉回服务端的真实状态
          render();
        }, opts.reloadMs);
      }
      return false;
    });
  }

  /* ---------- 顶栏节点条 ---------- */
  // 结构：整条是一个 <button>（44dp 点击区，键盘 / 无障碍都能用），
  // 里面左侧是当前节点名（带 emoji，超长省略号），右侧是延迟 + 下拉箭头。
  // 点它拉起节点面板 —— 这是「2 步切节点」的第 2 步。
  function renderNodeBar() {
    const el = document.getElementById('node-bar');
    if (!el) return;
    // aria-controls 说清它控制的是哪个元素；aria-expanded 说清现在开着没有。
    // 只有 aria-haspopup="dialog" 不够 —— 它只回答「点了会弹出对话框吗」，
    // 不回答「现在这个对话框开着吗」（面板打开时节点条仍然可见可点）。
    el.setAttribute('aria-controls', 'node-panel');
    el.setAttribute('aria-expanded', panel.open ? 'true' : 'false');
    const g = currentGroup();
    const name = currentNode();
    if (!g || !name) {
      // 没配置 / 没拿到策略组：说清是哪种，不装绿点（P4：绿点只表示「配过地址」）
      el.classList.remove('ready');
      el.innerHTML = '<span class="nb-name">' + esc(t('common.noRouter')) + '</span>'
        + '<span class="nb-chev" aria-hidden="true">▾</span>';
      el.setAttribute('aria-label', tf('proxy.nodeBarEmpty', '还没配置路由器。打开节点选择面板'));
      return;
    }
    const v = delayView(name);
    // 节点条只显示新鲜值：30 秒外的延迟是「可能已经不准的」，
    // 显示成「—」比显示一个过期数字诚实（DESIGN B.2 的「数据要给口径」）。
    const delayText = (v.state === 'ok' && v.fresh) ? v.text : (v.state === 'testing' ? v.text : '—');
    const color = (v.state === 'ok' && v.fresh) ? v.color : '';
    el.classList.add('ready');
    el.innerHTML =
      '<span class="nb-name">' + esc(name) + '</span>'
      + '<span class="nb-delay" style="color:' + (color || '') + '">' + delayText + '</span>'
      + '<span class="nb-chev" aria-hidden="true">▾</span>';
    // 不能只靠按钮里的文字当名称：那样 TalkBack 会读成「香港 01 12ms 下箭头」。
    // 拼成一句完整的动作描述，▾ 已经 aria-hidden 掉了。
    el.setAttribute('aria-label', tf('proxy.nodeBarLabel',
      '当前节点 {0}，延迟 {1}。打开节点选择面板', name, delayText));
  }

  // 节点条背后的数据：30 秒缓存，失败静默（顶栏不该弹 toast）
  function refreshNodeBar() {
    if (!cfg) { renderNodeBar(); return Promise.resolve(); }
    return loadProxies(false).then(renderNodeBar, function () { renderNodeBar(); });
  }

  /* ---------- 节点选择面板 ---------- */
  // 挂在 #app 外面（body 下）：render() 只重建 #app，面板不会被冲掉
  // （和 onboarding.js 同一个做法）。语言 / 主题切换时自己监听，自己重绘。
  const panel = {
    el: null,       // 遮罩（固定定位，铺满屏幕）
    sheet: null,    // 底部升起的面板本体
    open: false,
    q: '',          // 搜索词
    lastFocus: null,
  };

  // TODO(i18n)：以下四条文案在 i18n.js 里没有对应 key（缺 proxy.selectNode /
  // proxy.searchNode / proxy.favorites / proxy.testGroupNodes）。按约定不自己加
  // i18n.js（另一个 agent 正在改），先硬编码中文，等 key 补齐后替换。
  // i18n：面板文案走语言包（key 已补进 i18n.js）
  const T_SELECT_NODE = function () { return t('proxy.selectNode'); };
  const T_SEARCH_NODE = function () { return t('proxy.searchNode'); };
  const T_FAVORITES = function () { return t('proxy.favorites'); };
  const T_TEST_GROUP_NODES = function () { return t('proxy.testGroupNodes'); };

  function panelMount() {
    if (panel.el) return;
    const wrap = document.createElement('div');
    wrap.id = 'node-panel';
    wrap.setAttribute('role', 'dialog');
    wrap.setAttribute('aria-modal', 'true');
    // 对话框得有个名字。指到面板标题上（renderPanel 里给 .np-title 加 id），
    // 否则 TalkBack 只会读「对话框」，用户不知道这是干什么的。
    wrap.setAttribute('aria-labelledby', 'np-title');
    document.body.appendChild(wrap);
    panel.el = wrap;
    // 点遮罩关闭（点面板本体不关：事件在 sheet 上 stopPropagation）
    wrap.addEventListener('click', function () { closePanel(); });
  }

  function openPanel() {
    panelMount();
    panel.open = true;
    panel.q = '';
    // 记住「打开前焦点在哪」，关掉时还回去。
    // 兜底到节点条：用 openNodePanel() 编程式打开时 activeElement 是 body，
    // 把焦点还给 body 等于没还（读屏用户会掉到页首）。
    panel.lastFocus = (document.activeElement && document.activeElement !== document.body)
      ? document.activeElement
      : document.getElementById('node-bar');
    renderPanel();
    lockScroll();
    syncNodeBarExpanded();
    const input = document.getElementById('np-search');
    if (input) { try { input.focus(); } catch (e) { /* ignore */ } }
    // 打开本身也算一次状态变化：告诉读屏「节点选择面板打开了」，
    // 否则只把焦点挪进搜索框，用户不知道多了一个模态层。
    announce(tf('proxy.panelOpened', '节点选择面板已打开'), false);
    // 数据 + 自动测速都在 promise 里跑，不阻塞打开动画
    loadProxies(true).then(function () {
      renderPanel();
      // 面板打开时自动测当前组：并发 5、超时 5 秒，30 秒内测过的跳过
      return testGroupNodes(primaryGroup() && primaryGroup().name, false);
    }).catch(function () { renderPanel(); });
  }

  function closePanel() {
    if (!panel.open) return;
    panel.open = false;
    // 取消还在排队的延迟重绘，否则面板关掉之后它还会再渲染一次（白跑一趟）
    if (panelRenderTimer) { clearTimeout(panelRenderTimer); panelRenderTimer = null; }
    unlockScroll();
    if (panel.el && panel.el.parentNode) panel.el.parentNode.removeChild(panel.el);
    panel.el = null;
    panel.sheet = null;
    // 焦点回退：正常情况回到打开前聚焦的元素（就是节点条）。
    // 但节点条可能被 render() 重建过（例如切节点后的延迟 reload），那时
    // lastFocus 已经不在文档里了 —— 兜底回 #node-bar，别让焦点掉到 body。
    let back = panel.lastFocus;
    if (!back || back === document.body || !document.contains(back)) {
      back = document.getElementById('node-bar');
    }
    panel.lastFocus = null;
    if (back && back.focus) { try { back.focus(); } catch (e) { /* ignore */ } }
    syncNodeBarExpanded();
    announce(tf('proxy.panelClosed', '节点选择面板已关闭'), false);
  }

  // 节点条上的 aria-expanded 跟面板状态对齐。节点条可能被 render() 重建，
  // 所以每次都现取元素，不缓存。
  function syncNodeBarExpanded() {
    const bar = document.getElementById('node-bar');
    if (bar) bar.setAttribute('aria-expanded', panel.open ? 'true' : 'false');
  }

  // 面板自己锁滚动：不共用 onboarding 的 LOCK_ATTR —— 引导层和面板同时开时
  // 解锁会把对方的锁一起解掉。这里只记自己锁没锁。
  function lockScroll() {
    if (panel.scrollLocked) return;
    panel.scrollLocked = true;
    // 记住原值再还原：直接清成 '' 会把别人（onboarding 的引导层）设的
    // overflow 一起抹掉。这里和 onboarding.js 的 lockScroll 是同一套思路。
    panel.prevOverflow = [];
    [document.documentElement, document.body].forEach(function (el) {
      if (!el) return;
      panel.prevOverflow.push([el, el.style.overflow]);
      el.style.overflow = 'hidden';
    });
  }
  function unlockScroll() {
    if (!panel.scrollLocked) return;
    panel.scrollLocked = false;
    (panel.prevOverflow || []).forEach(function (pair) {
      pair[0].style.overflow = pair[1];
    });
    panel.prevOverflow = null;
  }

  function npNodeRow(name, group) {
    const v = delayView(name);
    const sel = group.now === name;
    const fav = isFav(name);
    // 星标的可读名称必须带上节点名：否则一屏几十个「收藏」按钮，
    // TalkBack 用户根本不知道自己在给哪个节点加星。
    const favLabel = (fav ? t('proxy.unfavorite') : t('proxy.favorite')) + ' ' + name;
    // 整行是 div、里面还有收藏按钮，所以**不能**把整行做成 <button>：
    // 按钮里再套按钮是非法结构，而且 role="button" 会把所有子元素变成
    // presentational —— 收藏按钮会直接从无障碍树里消失。
    // 于是「点名字 = 切节点」单独做成按钮，行本身只当容器。
    return '<div class="np-node' + (sel ? ' sel' : '') + '" data-np-node="' + esc(name) + '">'
      + '<button type="button" class="np-nm" data-np-pick="' + esc(name) + '"'
      + (sel ? ' aria-current="true"' : '') + '>' + esc(name)
      // aria-current 在部分 WebView / 读屏组合里不会被念出来，再补一句可见文本
      // 里的隐藏说明，保证「哪个是当前节点」一定读得到。
      + (sel ? '<span class="sr-only">' + esc(tf('proxy.currentNode', '（当前节点）')) + '</span>' : '')
      + '</button>'
      + '<span class="np-delay" style="color:' + (v.color || '') + '">' + v.text + '</span>'
      + '<button type="button" class="np-fav' + (fav ? ' on' : '') + '" data-np-fav="' + esc(name) + '"'
      + ' data-np-group="' + esc(group.name) + '"'
      + ' aria-label="' + esc(favLabel) + '" aria-pressed="' + (fav ? 'true' : 'false') + '">'
      + (fav ? '★' : '☆') + '</button>'
      + (sel ? '<span class="np-tick" aria-hidden="true">✓</span>' : '')
      + '</div>';
  }

  function npSection(title, rows) {
    if (!rows.length) return '';
    return '<div class="np-sec"><div class="np-sec-t">' + esc(title) + '</div>' + rows.join('') + '</div>';
  }

  // 列表 HTML：收藏置顶（仅无搜索词时）+ 其余节点，搜索词过滤节点名。
  // renderPanel 和搜索框的 input 事件共用这一份 —— 两份逻辑一定会走偏。
  function npListHtml() {
    const g = currentGroup();
    if (!g) {
      return '<div class="np-empty">' + esc(cfg ? t('proxy.noGroups') : t('common.noRouter')) + '</div>';
    }
    const q = panel.q.trim().toLowerCase();
    const names = q ? g.all.filter(function (n) { return n.toLowerCase().indexOf(q) !== -1; }) : g.all;
    const favs = q ? [] : favorites().filter(function (n) { return names.indexOf(n) !== -1; });
    const rest = names.filter(function (n) { return favs.indexOf(n) === -1; });
    let html = '';
    if (favs.length) html += npSection(T_FAVORITES(), favs.map(function (n) { return npNodeRow(n, g); }));
    html += npSection(T_SELECT_NODE() + ' (' + names.length + ')',
      rest.map(function (n) { return npNodeRow(n, g); }));
    return names.length ? html : '<div class="np-empty">' + esc(t('common.empty')) + '</div>';
  }

  function renderPanel() {
    if (!panel.el) return;
    // 重绘前记住搜索框的焦点和光标：自动测速回来时面板会重绘好几次，
    // 不记住就会「打一半字，输入框失焦」（这是这类底部面板最常见的坑）。
    const active = document.activeElement;
    const wasSearch = !!(active && active.id === 'np-search');
    const caret = wasSearch ? active.selectionStart : null;
    const g = currentGroup();
    const busy = !!(g && OCData.testingGroups[g.name]);
    const body = npListHtml();

    panel.el.innerHTML =
      '<div class="np-sheet" role="document">'
      + '<div class="np-head"><div class="np-title" id="np-title">' + esc(T_SELECT_NODE()) + '</div>'
      // ✕ 只有字形没有文字，可读名称全靠 aria-label。原来写死英文 "close"，
      // 中文界面下 TalkBack 会读英文 —— 改成走语言包（缺 key 时 tf 兜中文）。
      + '<button type="button" class="np-x" data-np-close aria-label="'
      + esc(tf('common.close', '关闭')) + '">✕</button></div>'
      + '<div class="np-searchbar"><span class="np-ic" aria-hidden="true">🔍</span>'
      // placeholder 不是 label：一输入内容 placeholder 就没了，读屏也就失去了
      // 这个输入框的用途说明。aria-label 常驻，两种状态都有名字。
      + '<input id="np-search" type="search" aria-label="' + esc(T_SEARCH_NODE()) + '"'
      + ' placeholder="' + esc(T_SEARCH_NODE()) + '" value="' + esc(panel.q) + '"></div>'
      + '<div class="np-list">' + body + '</div>'
      + '<div class="np-foot">'
      + '<button class="btn ghost np-test" data-np-test' + (busy ? ' disabled' : '') + '>'
      + (busy ? t('proxy.testingAll') : esc(T_TEST_GROUP_NODES())) + '</button>'
      + '</div>'
      + '</div>';

    panel.sheet = panel.el.querySelector('.np-sheet');
    bindPanel();

    if (wasSearch) {
      const input = panel.el.querySelector('#np-search');
      if (input) {
        try {
          input.focus();
          if (caret !== null && caret <= input.value.length) input.setSelectionRange(caret, caret);
        } catch (e) { /* 老 WebView 上 setSelectionRange 可能抛，忽略 */ }
      }
    }
  }

  function bindPanel() {
    if (!panel.sheet) return;
    // 面板本体上的点击不要冒到遮罩上（否则点列表空白处就关了）
    panel.sheet.addEventListener('click', function (ev) { ev.stopPropagation(); });

    const x = panel.sheet.querySelector('[data-np-close]');
    if (x) x.addEventListener('click', function () { closePanel(); });

    const test = panel.sheet.querySelector('[data-np-test]');
    if (test) {
      test.addEventListener('click', function () {
        const g = currentGroup();
        if (g) testGroupNodes(g.name, true).then(function () { if (panel.open) renderPanel(); });
      });
    }

    const input = panel.sheet.querySelector('#np-search');
    if (input) {
      input.addEventListener('input', function () {
        panel.q = input.value;
        // 只重渲染列表，不重建输入框（否则每敲一个字就失焦）
        const list = panel.sheet.querySelector('.np-list');
        if (list) list.innerHTML = npListHtml();
        // 「测」按钮的可用态跟着当前组走（搜索不改变组，但列表重建后要重新读一次）
        const btn = panel.sheet.querySelector('[data-np-test]');
        const g = currentGroup();
        if (btn && g) btn.disabled = !!OCData.testingGroups[g.name];
        bindPanelRows();
      });
    }

    bindPanelRows();
    bindPanelKeys();
  }

  // Esc 关闭 + Tab 焦点陷阱。
  // 移动端少有人按 Esc，但 TalkBack 用户会外接键盘，而且「返回键」在
  // WebView 里也常走 keydown。焦点陷阱是模态框的硬要求：不困住的话，
  // Tab 会跑到面板后面的页面上，而那一层被遮罩挡住了、用户看不见也点不到。
  function bindPanelKeys() {
    if (panel.keyBound) return;
    panel.keyBound = true;
    document.addEventListener('keydown', function (ev) {
      if (!panel.open) return;
      if (ev.key === 'Escape' || ev.key === 'Esc') {
        ev.preventDefault();
        closePanel();
        return;
      }
      if (ev.key !== 'Tab' || !panel.sheet) return;
      const focusables = panel.sheet.querySelectorAll(
        'button:not([disabled]), input:not([disabled]), [tabindex]:not([tabindex="-1"])');
      if (!focusables.length) return;
      const first = focusables[0];
      const last = focusables[focusables.length - 1];
      if (ev.shiftKey && document.activeElement === first) {
        ev.preventDefault();
        last.focus();
      } else if (!ev.shiftKey && document.activeElement === last) {
        ev.preventDefault();
        first.focus();
      }
    }, true);
  }

  // 节点行 / 收藏星：每次重渲染列表后都要重新绑（不用事件委托，和 page-proxy 一致）
  function bindPanelRows() {
    if (!panel.sheet) return;
    // 绑在节点名按钮上（不是整行）：行里还有收藏按钮，整行绑会把收藏的点击
    // 也当成切节点（现在靠 stopPropagation 挡着，但绑在按钮上更不容易出错）。
    panel.sheet.querySelectorAll('[data-np-pick]').forEach(function (el) {
      el.addEventListener('click', function () {
        const node = el.getAttribute('data-np-pick');
        const g = currentGroup();
        if (!g || !node) return;
        closePanel();
        switchNode(g.name, node, {
          // 面板已经关了，行内动画没人看；交给代理页自己的 paint 就行
          onSuccess: function () { renderNodeBar(); },
        });
      });
    });
    panel.sheet.querySelectorAll('[data-np-fav]').forEach(function (el) {
      el.addEventListener('click', function (ev) {
        ev.stopPropagation();
        toggleFav(el.getAttribute('data-np-fav')).then(function () { if (panel.open) renderPanel(); });
      });
    });
  }

  // 收藏：存在当前路由器的 profile.favorites 里，Tile 和小组件也读这个。
  // 代理页原来有一份私有实现，搬到 app.js 让面板也能用（同一份数据）。
  function favorites() {
    const r = activeRouter();
    return (r && r.favorites) || [];
  }

  function isFav(name) {
    return favorites().indexOf(name) !== -1;
  }

  function paintFav(name) {
    // 两处星标都要跟着变：代理页的 .fav[data-fav] 和节点面板的 .np-fav[data-np-fav]
    document.querySelectorAll('.fav[data-fav], .np-fav[data-np-fav]').forEach(function (el) {
      const key = el.getAttribute('data-fav') || el.getAttribute('data-np-fav');
      if (key !== name) return;
      const on = isFav(name);
      el.textContent = on ? '★' : '☆';
      el.style.color = on ? 'var(--amber)' : 'var(--muted)';
      el.title = on ? t('proxy.unfavorite') : t('proxy.favorite');
    });
  }

  function toggleFav(name) {
    const r = activeRouter();
    if (!r) { toast(t('proxy.needRouter')); return Promise.resolve(); }
    return bridgeCall('toggleFavorite', { profileId: r.id, node: name }).then(function () {
      return refreshRouters();
    }).then(function () {
      paintFav(name);
      toast(isFav(name) ? t('proxy.favorited') : t('proxy.unfavorited'));
    }, function (e) {
      toast(t('proxy.favFailed', (e && e.message) || t('common.unknownError')));
    });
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
    if (!data) return;
    // 信封 id 是保留字段 __ocId（原生 reply() 只写这个，避免 payload 的业务 id
    // 覆盖关联 id —— 那是 v1.2.0 删除路由器静默挂起的根因）。
    // 老前端和 ssh 通道读的是 id，两处都认。
    const id = data.__ocId || data.id;
    if (!id) {
      console.warn('[OC] 桥接回包缺 id，丢弃:', data);
      return;
    }
    // 原生把业务数据放在 payload 里；现有调用方读的是顶层字段
    // （r.profiles / r.activeId 等），这里摊平以兼容，不动 14 处调用点。
    let flat = data;
    if (data.payload && typeof data.payload === 'object') {
      flat = Object.assign({}, data.payload, { __ocId: id, id: id, ok: data.ok });
      if (data.error) flat.error = data.error;
    }
    const cb = bridgePending.get(id);
    if (cb) { bridgePending.delete(id); cb(flat); }
    else console.warn('[OC] 桥接回包无对应请求:', id);
  };

  function bridgeCall(cmd, payload, timeoutMs) {
    return new Promise((resolve, reject) => {
      if (!window.OCBridge || typeof window.OCBridge.call !== 'function') {
        reject(new Error('原生桥不可用'));
        return;
      }
      const id = 'b' + (++bridgeSeq);
      // 超时兜底：回包漏 id / 原生没回到前端时，Promise 不能永久挂着（页面表现为
      // 「点了没反应」「按钮一直转」）。30 秒与 ssh() 的 30 秒对齐（ssh 是
      // (timeoutMs||30000)+5000）。这是最后一道网 —— 它不能让漏 id 不发生，
      // 但能保证发生了也不会无限转圈，且错误信息带 cmd 便于排障。
      const timer = setTimeout(() => {
        bridgePending.delete(id);              // 必须删，否则内存泄漏
        console.warn('[OC] 桥接超时: ' + cmd + '（' + (timeoutMs || 30000) + 'ms）');
        reject(new Error('桥接超时: ' + cmd));
      }, timeoutMs || 30000);
      bridgePending.set(id, (data) => {
        clearTimeout(timer);
        if (data.ok === false) reject(new Error(data.error || '调用失败'));
        else resolve(data);
      });
      // 信封用保留字段 __ocId，不能用 id —— payload 里常有业务 id（providerCloseOne 的
      // 连接 id、setActive/deleteProfile 的路由器 id），用 id 会被 payload 覆盖，
      // 原生回包找不到回调，Promise 永久挂起（页面表现为「点了没反应」）。
      const body = Object.assign({}, payload || {});
      delete body.__ocId;
      try {
        window.OCBridge.call(JSON.stringify(Object.assign(body, { __ocId: id, cmd: cmd })));
      } catch (e) {
        // 同步抛错（桥被拆掉 / JSON 序列化失败）也要 settle，别留下挂起的 Promise
        clearTimeout(timer);
        bridgePending.delete(id);
        reject(new Error('桥接调用失败: ' + cmd + '（' + (e && e.message || e) + '）'));
      }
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
    // 历史页已下线（§E.1）：脚本不再随 index.html 加载，这里留着注册，
    // 配合 LEGACY_VIEW 做重定向；恢复时补回 script 标签和 nav 按钮即可。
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
    // 切 tab 后把焦点移到新页面主体：导航按钮在 render() 里被整个重建，
    // 原来的焦点元素已经不在文档里，浏览器会把焦点丢回 body ——
    // 读屏用户得从页首重新摸一遍才知道换了页。
    // tabindex="-1"：能被 JS 聚焦，但不进 Tab 序列。
    const main = document.querySelector('main');
    if (main) { try { main.focus(); } catch (e) { /* ignore */ } }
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
        <button id="node-bar" type="button" aria-haspopup="dialog">
          <span class="nb-name">${esc(t('common.loading'))}</span><span class="nb-chev" aria-hidden="true">▾</span>
        </button>
      </header>
      <div id="pull-indicator">
        <div class="pull-arrow">↓</div>
        <div class="pull-label">${esc(t('pull.idle'))}</div>
      </div>
      <main tabindex="-1">${body}</main>
      <nav>
        ${navBtn('proxy', '⚡', t('nav.proxy'))}
        ${navBtn('net', '📊', t('nav.net'))}
        ${navBtn('sub', '📦', t('nav.sub'))}
        ${navBtn('settings', '⚙', t('nav.settings'))}
      </nav>
    `;

    // 节点条：点整条拉起节点面板。内联 onclick 在部分 ROM 的 WebView 上更可靠
    // （和 navBtn 同一个理由），所以这里不用 addEventListener。
    const bar = $('#node-bar');
    if (bar) {
      bar.onclick = function () {
        if (panel.open) closePanel();
        else openPanel();
      };
    }
    renderNodeBar();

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
    // aria-current="page" 让读屏说出「当前页」，光靠 .on 的颜色/下划线
    // 对 TalkBack 是不可见的（WCAG 1.4.1 也不允许只靠颜色传达状态）。
    // 图标 aria-hidden：emoji 没有稳定的读音，读出来只是噪音。
    return `<button class="${view === key ? 'on' : ''}" data-nav="${key}"${view === key ? ' aria-current="page"' : ''} onclick="window.__ocNav('${key}')"><span class="ic" aria-hidden="true">${icon}</span>${esc(label)}</button>`;
  }

  // 内联 onclick 用：部分 ROM 的 WebView 上 addEventListener 绑的 click 不触发
  window.__ocNav = function (key) {
    console.log('[OC] __ocNav ' + key + ' view=' + view);
    // 已下线的页面（history）在运行时导航里没有入口：原地不动，既不切页也不渲染空页。
    // 只有深链 ?view=history 会落到替代页（见上面 LEGACY_VIEW 的注释）。
    if (!PAGES[key] || LEGACY_VIEW[key]) {
      if (LEGACY_VIEW[key]) console.warn('[OC] 页面已下线：' + key + '（流量看「状态」页）');
      return;
    }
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
  //
  // 刻意不在这里 location.reload()，三个理由：
  //  1. reload 会把 WebView 退回空白再加载，白屏一闪，用户正在填的表单、
  //     正在展开的策略组、正在测的延迟全没了；
  //  2. 密钥只存在内存里（不落 localStorage），reload 之后内存清空，页面上
  //     必然先出现一帧「未配置」—— 也就是这个 bug 本身；
  //  3. reload 会再触发一次 onPageFinished，而注入就挂在那儿，形成
  //     「注入 -> reload -> 注入」的耦合，只要有哪天条件变了就是死循环。
  // 原地改 cfg + 重绘没有这些副作用，代价是各页面必须能自己从
  // 「首帧没配置」的状态里恢复 —— page-proxy / page-sub 已按这个前提改过。
  const CFG_FIELDS = ['host', 'port', 'secret', 'sshUser', 'sshPort', 'sshPassword'];

  // 注入的配置和内存里这份是不是完全一样。
  // 比「记住上次注入的 host|port」更准：onCreate 和 onPageFinished 会各注入一次、
  // 页面每次 reload 也会再注入一次，这些重复注入都不该变成一次重绘；
  // 而只要有一个字段真的变了（比如换了密钥），就必须生效。
  function sameCfg(a, b) {
    if (!a || !b) return false;
    return CFG_FIELDS.every(function (k) {
      const x = (a[k] === undefined || a[k] === null) ? '' : String(a[k]);
      const y = (b[k] === undefined || b[k] === null) ? '' : String(b[k]);
      return x === y;
    });
  }

  window.__ocInitConfig = function (full) {
    if (!full || !full.host) return;
    // 一模一样就什么都不做（重复注入很常见，见 sameCfg 的注释）
    if (sameCfg(cfg, full)) return;
    cfg = Object.assign({}, cfg || {}, full);
    persistCfg(full);

    // 关键：首帧是按 cfg=null 渲染的（代理页「还没配置路由器」、顶栏红点「未配置」），
    // 配置到了必须重绘，否则页面永久停在那个状态。
    render();

    // 顺带重拉一次路由器列表。首次启动时 app.js 末尾的 refreshRouters() 可能跑在
    // 原生 migrateLegacy()（旧版单配置 -> profile）前面，那时拿到的是空列表，
    // 之后没有任何东西会再拉 —— 设置页就「明明有配置、列表却是空的」。
    // 只在列表真的变了时再绘一次：net 页每次 render 都会重新拉一遍数据。
    const idsBefore = routers.map(function (r) { return r && r.id; }).join(',');
    refreshRouters().then(function () {
      const idsAfter = routers.map(function (r) { return r && r.id; }).join(',');
      if (idsAfter !== idsBefore) render();
    });
  };

  /* ---------- 对外接口 ---------- */
  window.OCApp = {
    get cfg() { return cfg; },
    get view() { return view; },
    // i18n：页面统一从这里取词 / 切语言（i18n.js 未加载时退回 key 本身）
    t: function () { return window.OCI18n ? window.OCI18n.t.apply(null, arguments) : arguments[0]; },
    // 缺 key 时用中文兜底（新增的 aria-label 文案先靠它，等 i18n.js 补 key）
    tf: tf,
    // 往 live region 里写一句（页面里的状态变化也走这里，统一 polite/assertive）
    announce: announce,
    setLang: function (l) { if (window.OCI18n) window.OCI18n.setLang(l); },
    currentLang: function () { return window.OCI18n ? window.OCI18n.currentLang() : 'zh-CN'; },
    // 主题 / 按钮风格：设置页的外观卡片用它们读写（见 page-settings.js）
    theme: currentTheme,
    btnStyle: currentBtnStyle,
    setTheme: applyTheme,
    setBtnStyle: applyBtnStyle,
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
    /* ---- F2 节点条 / 节点面板 / 共享的节点数据 ---- */
    // 切节点唯一入口。opts: { onSwitch, onSuccess, onFail, reloadMs }
    switchNode: switchNode,
    // 代理页 destroy / 下拉刷新时调：别让切节点后那个延迟 reload 打到下一个页面
    cancelSwitchReload: clearSwitchTimer,
    // 节点数据（代理页和面板共用同一份，不要各自再存一份）
    nodeData: OCData,
    loadProxies: loadProxies,
    resetSession: resetSession,
    findGroup: findGroup,
    primaryGroup: primaryGroup,
    currentGroup: currentGroup,
    currentNode: currentNode,
    delayView: delayView,
    testNode: testNode,
    testNodes: testNodes,
    testGroupNodes: testGroupNodes,
    testAllNodes: testAllNodes,
    favorites: favorites,
    isFav: isFav,
    toggleFav: toggleFav,
    openNodePanel: openPanel,
    closeNodePanel: closePanel,
    refreshNodeBar: refreshNodeBar,
  };

  /* ---------- 语言切换 ---------- */
  // i18n.js 的 setLang() 会派发 oc:langchange。这里整页重绘让文案跟着变：
  // 导航栏、顶栏、下拉指示器都在 render() 里，页面内容由各页面的 render() 生成。
  // 注意：重绘会丢掉当前页表单里没保存的输入（和 reload() 的既有行为一致）。
  window.addEventListener('oc:langchange', function () {
    render();
    // 面板挂在 #app 外，整页重绘碰不到它，得自己重绘（否则切了语言面板还是中文）
    if (panel.open) renderPanel();
  });

  /* ---------- 主题切换 ---------- */
  // 主题颜色全是 CSS 变量，面板的颜色不用重算（样式自动跟着变）。
  // 但延迟数字的颜色是内联写在 style 属性里的（renderNodeBar / npNodeRow），
  // 主题换了要重新读一次变量 —— 只重绘这两处，不动用户正在填的表单。
  const THEME_ATTR = 'data-theme';
  let themeObserver = null;
  function watchTheme() {
    if (themeObserver || !window.MutationObserver) return;
    themeObserver = new MutationObserver(function (muts) {
      for (let i = 0; i < muts.length; i++) {
        if (muts[i].attributeName !== THEME_ATTR) continue;
        renderNodeBar();
        if (panel.open) renderPanel();
        return;
      }
    });
    themeObserver.observe(document.documentElement, { attributes: true, attributeFilter: [THEME_ATTR] });
  }

  /* ---------- 启动 ---------- */
  bindPull();
  watchTheme();
  // 无障碍：常驻 live region + 让 toast 可被读屏主动朗读。
  // 放在启动处，保证首帧之后任何 toast / announce 都有地方可写。
  ensureLiveRegions();
  (function () {
    const toastEl = document.getElementById('toast');
    if (!toastEl) return;
    // toast 是「操作结果反馈」，用 polite；失败类错误另走 assertive 通道，
    // 否则一条「断开全部连接」的成功提示会把正在读的节点名打断。
    toastEl.setAttribute('role', 'status');
    toastEl.setAttribute('aria-live', 'polite');
    toastEl.setAttribute('aria-atomic', 'true');
  })();
  // 先渲染（顶栏先出现，别让首屏空着），再异步补节点条数据：
  // 节点条自己会在数据到达后重绘，不阻塞首帧。
  refreshRouters().then(render);
  refreshNodeBar();
  // 截图/联调用：?_p=1 自动打开节点面板，?_s=关键词 顺便填搜索框。
  // 只读 URL，不写任何状态，线上带不带这个参数都一样（没有参数就是空操作）。
  try {
    const qs = new URLSearchParams(location.search);
    if (qs.get('_p')) setTimeout(function () {
      openPanel();
      const kw = qs.get('_s');
      if (kw) {
        const input = document.getElementById('np-search');
        if (input) {
          input.value = kw;
          panel.q = kw;
          input.dispatchEvent(new Event('input'));
        }
      }
    }, 900);
  } catch (e) { /* 老 WebView 没有 URLSearchParams 就跳过 */ }
  if (view === 'proxy' && currentPage && typeof currentPage.bind === 'function') {
    // PageProxy 在 bind 里自己拉数据
  }
})();
