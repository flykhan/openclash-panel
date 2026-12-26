/* OC 面板 —— 连接 / 规则 / 日志 / 流量 四个页面
 *
 * 依赖主代理重构后提供的全局对象 window.OCApp：
 *   OCApp.cfg                      { host, port, secret }
 *   OCApp.api(path, options)       -> Promise<json|null>
 *   OCApp.ws(path)                 -> WebSocket（已拼好 host / token）
 *   OCApp.toast(msg, ms)
 *   OCApp.esc(s)
 *   OCApp.fmtBytes(n) / fmtSpeed(n) / fmtDuration(ms)
 *
 * 对外只暴露 window.PageNet = { render(tab), bind(tab), destroy() }。
 * 本文件不修改任何其他文件，也不引入任何库。
 */
(function () {
  'use strict';

  /** 取翻译：OCApp 里的 t() 带兜底（语言包没加载时退回 key 本身） */
  const t = (k, ...a) => (window.OCApp && window.OCApp.t) ? window.OCApp.t(k, ...a) : k;
  /** 缺 key 时用中文兜底（本轮新加的 aria-label / 描述文案） */
  const tf = (k, fb, ...a) => (window.OCApp && window.OCApp.tf) ? window.OCApp.tf(k, fb, ...a) : fb;

  /* 颜色一律走 style.css 的变量，本页不写死任何色值。
   * 内联样式可以直接写 var(--xxx)，但 canvas 的 fillStyle / strokeStyle 认不了
   * var()，得先解析成真实颜色，所以下面两个 helper 只给 canvas 用。 */

  /** 读 CSS 变量。[data-theme] 覆盖的是 <html> 上的变量，这里读的就是生效值 */
  function cssVar(name, fallback) {
    try {
      const v = getComputedStyle(document.documentElement).getPropertyValue(name).trim();
      if (v) return v;
    } catch (e) { /* 极少数老 WebView 没有 getComputedStyle 就退回默认值 */ }
    return fallback;
  }

  /** 把 #rrggbb / rgb() / rgba() 转成带指定透明度的 rgba()，认不出来就原样返回 */
  function withAlpha(color, a) {
    const c = String(color).trim();
    let m = /^#([0-9a-f]{6})$/i.exec(c);
    if (m) {
      const n = parseInt(m[1], 16);
      return 'rgba(' + ((n >> 16) & 255) + ',' + ((n >> 8) & 255) + ',' + (n & 255) + ',' + a + ')';
    }
    m = /^rgba?\(\s*([\d.]+)\s*,\s*([\d.]+)\s*,\s*([\d.]+)/i.exec(c);
    if (m) return 'rgba(' + m[1] + ',' + m[2] + ',' + m[3] + ',' + a + ')';
    return c;
  }

  /* ============================================================
   * 模块级状态
   * ============================================================ */

  let tab = null;              // 当前页签
  let gen = 0;                 // 渲染代号：destroy / 切页时自增，丢弃过期异步回调
  const cleanups = [];         // 本页注册的清理函数（定时器 / 事件监听 / ResizeObserver 等）
  const sockets = [];          // 本页创建的 WebSocket

  /* 规则页状态 */
  const ruleState = { all: [], q: '', limit: 100, loading: true, error: '', seq: 0 };

  /* 日志页状态 */
  const LOG_MAX = 500;
  // 只存 key，label 在渲染时取词 —— 本文件可能早于语言包加载
  const LOG_LEVELS = [
    { key: 'info', labelKey: 'net.levelInfo', color: 'var(--accent-base)' },
    { key: 'warning', labelKey: 'net.levelWarn', color: 'var(--amber)' },
    { key: 'error', labelKey: 'net.levelError', color: 'var(--red)' },
    { key: 'debug', labelKey: 'net.levelDebug', color: 'var(--muted)' },
  ];
  const logState = {
    entries: [],      // { id, level, text, ts }
    seq: 0,
    paused: false,
    level: 'info',
    sock: null,
    attempts: 0,
    retryTimer: null,
    rendering: false,
    renderedIds: new Set(),
  };

  /* 流量页状态 */
  const TRAFFIC_POINTS = 60;   // 最近 60 秒
  const trafficState = {
    up: new Array(TRAFFIC_POINTS).fill(0),
    down: new Array(TRAFFIC_POINTS).fill(0),
    peakUp: 0,
    peakDown: 0,
    curUp: 0,
    curDown: 0,
    sock: null,
    attempts: 0,
    retryTimer: null,
    canvas: null,
    ctx: null,
    dpr: 1,
  };

  /* 连接页状态 */
  const connState = { loading: true, error: '', busy: false, dlTotal: 0, upTotal: 0 };

  /* ============================================================
   * 小工具
   * ============================================================ */

  const esc = (s) => (window.OCApp && window.OCApp.esc ? window.OCApp.esc(s) : String(s == null ? '' : s));
  const fmtBytes = (n) => (window.OCApp && window.OCApp.fmtBytes ? window.OCApp.fmtBytes(n) : String(n) + ' B');
  const fmtSpeed = (n) => (window.OCApp && window.OCApp.fmtSpeed ? window.OCApp.fmtSpeed(n) : String(n) + ' B/s');
  const toast = (m, ms) => { if (window.OCApp && window.OCApp.toast) window.OCApp.toast(m, ms); };

  function num(v) {
    const n = Number(v);
    return isFinite(n) && n > 0 ? n : 0;
  }

  function fmtDur(ms) {
    if (window.OCApp && window.OCApp.fmtDuration) {
      try { return window.OCApp.fmtDuration(ms); } catch (e) { /* 回退到本地实现 */ }
    }
    const s = Math.max(0, Math.floor(ms / 1000));
    const h = Math.floor(s / 3600);
    const m = Math.floor((s % 3600) / 60);
    const ss = s % 60;
    const p = (v) => (v < 10 ? '0' + v : '' + v);
    return h > 0 ? h + ':' + p(m) + ':' + p(ss) : m + ':' + p(ss);
  }

  /** 当前渲染代号下，DOM 是否还有效 */
  function alive(myGen) { return myGen === gen; }

  function api(path, options) {
    if (!window.OCApp || typeof window.OCApp.api !== 'function') {
      return Promise.reject(new Error(t('error.appNotReady')));
    }
    return window.OCApp.api(path, options);
  }

  function openWS(path) {
    if (!window.OCApp || typeof window.OCApp.ws !== 'function') {
      throw new Error(t('error.wsUnavailable'));
    }
    const ws = window.OCApp.ws(path);
    if (ws) sockets.push(ws);
    return ws;
  }

  /** 关闭一个 WebSocket，并去掉它的回调，避免 close 事件再触发重连 */
  function closeSocket(ws) {
    if (!ws) return;
    ws.onopen = null;
    ws.onmessage = null;
    ws.onerror = null;
    ws.onclose = null;
    try {
      if (ws.readyState === 0 || ws.readyState === 1) ws.close();
    } catch (e) { /* 已经关了就算了 */ }
  }

  /* ============================================================
   * 连接页
   * ============================================================ */

  function connHost(m) {
    m = m || {};
    if (m.host) return m.host;
    if (m.destinationIP) {
      return m.destinationIP + (m.destinationPort ? ':' + m.destinationPort : '');
    }
    return m.destinationPort ? t('common.port') + ' ' + m.destinationPort : t('net.unknownDest');
  }

  function connCard(c) {
    const m = (c && c.metadata) || {};
    const up = num(c && c.upload);
    const down = num(c && c.download);
    const total = up + down;
    const chains = Array.isArray(c && c.chains) ? c.chains.filter(Boolean) : [];
    const startMs = m.start ? Date.parse(m.start) : NaN;
    const dur = isFinite(startMs) ? fmtDur(Date.now() - startMs) : '—';
    const rule = (c && c.rule) || m.rule || '—';
    const rulePayload = (c && c.rulePayload) || m.rulePayload || '';
    const type = (c && c.type) || m.type || '—';
    const network = m.network || (m.destinationPort === 443 ? 'tcp' : '');

    return `
      <div class="card" style="padding:12px">
        <div style="display:flex;align-items:flex-start;gap:8px">
          <div style="flex:1;min-width:0">
            <div style="font-weight:600;font-size:14px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap">${esc(connHost(m))}</div>
            <div style="font-size:11px;color:var(--muted);margin-top:3px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap">${esc(type)}${network ? ' · ' + esc(network) : ''}</div>
          </div>
          <button class="btn ghost" data-conn-id="${esc(c && c.id)}"
                  style="width:auto;margin:0;padding:6px 12px;font-size:12px;border-radius:8px;flex-shrink:0">${t('net.disconnect')}</button>
        </div>
        <div style="display:grid;grid-template-columns:1fr 1fr;gap:8px;margin-top:10px;font-size:12px">
          <div style="min-width:0"><div style="color:var(--muted)">${t('net.rules')}</div>
            <div style="overflow:hidden;text-overflow:ellipsis;white-space:nowrap">${esc(rule)}${rulePayload ? ' · ' + esc(rulePayload) : ''}</div></div>
          <div style="min-width:0"><div style="color:var(--muted)">${t('net.chain')}</div>
            <div style="overflow:hidden;text-overflow:ellipsis;white-space:nowrap" title="${esc(chains.join(' → '))}">${esc(chains.length ? chains.join(' → ') : '—')}</div></div>
          <div><div style="color:var(--muted)">${t('net.upload')}</div><div style="color:var(--green)">${fmtBytes(up)}</div></div>
          <div><div style="color:var(--muted)">${t('net.download')}</div><div style="color:var(--blue)">${fmtBytes(down)}</div></div>
          <div><div style="color:var(--muted)">${t('net.totalTraffic')}</div><div>${fmtBytes(total)}</div></div>
          <div><div style="color:var(--muted)">${t('net.duration')}</div><div>${esc(dur)}</div></div>
        </div>
      </div>`;
  }

  // 连接页汇总卡。
  // v1.4.0 减法（docs/DESIGN.md §E.5 + §C.1 第 5 条）：删掉自造的「列表内合计」——
  // 它是「当前列表里这些连接的瞬时合计」，和内核累计值口径不同，并排同字号显示会被
  // 读成同一件事；想知道谁在吃流量，看下面的列表就行。
  // 两个累计值同时降级成副标题（不再 18px 加粗），并标注「自内核启动」。
  // 另：不再用 `uploadTotal || up` 兜底。拿不到累计值时显示 0，也不拿列表合计冒充累计值。
  function connSummary(conns, downloadTotal, uploadTotal) {
    return `
      <div class="card">
        <div style="display:flex;align-items:baseline;justify-content:space-between">
          <div style="color:var(--muted);font-size:12px">${t('net.activeConns')}</div>
          <div style="font-size:18px;font-weight:600">${conns.length}</div>
        </div>
        <div style="display:grid;grid-template-columns:1fr 1fr;gap:10px;font-size:12px;margin-top:8px">
          <div><div style="color:var(--muted)">${t('net.totalUpload')}</div><div style="color:var(--green)">${fmtBytes(uploadTotal)}</div></div>
          <div><div style="color:var(--muted)">${t('net.totalDownload')}</div><div style="color:var(--blue)">${fmtBytes(downloadTotal)}</div></div>
        </div>
        <div class="hint" style="margin:8px 0 0">${t('net.sumHint')}</div>
        <div style="display:flex;gap:8px;margin-top:12px">
          <button class="btn ghost" id="btn-conn-refresh" style="margin:0;flex:1;padding:10px;font-size:13px">${t('common.refresh')}</button>
          <!-- 危险操作：aria-describedby 说明后果。按钮文字只有「断开全部」四个字，
               读屏用户无法判断它会不会影响正在下载的东西；描述里说清「立刻中断、
               不可撤销」。描述放在 sr-only 里，视觉上不占地方。 -->
          <span id="conn-killall-desc" class="sr-only">${esc(tf('net.killAllDesc', '立刻断开当前所有活动连接，正在进行的下载和长连接会中断，且不可撤销。'))}</span>
          <button class="btn" id="btn-conn-killall" aria-describedby="conn-killall-desc"
                  style="margin:0;flex:1;padding:10px;font-size:13px;background:var(--red)">${t('net.disconnectAll')}</button>
        </div>
      </div>`;
  }

  function renderConnections() {
    return `
      <div id="conn-summary"></div>
      <div class="card" style="padding:10px 12px;display:flex;align-items:center;justify-content:space-between;gap:8px;flex-wrap:wrap">
        <!-- 连接数每 3 秒变一次：polite 播报「当前 12 条连接」，用户不用反复去读 -->
        <div class="hint" style="margin:0;min-width:0" id="conn-status"
             role="status" aria-live="polite">${t('net.preparing')}</div>
        <div class="hint" style="margin:0;margin-left:auto;white-space:nowrap">${t('net.autoRefresh')}</div>
      </div>
      <div id="conn-list"><div class="spinner">${t('common.loading')}</div></div>`;
  }

  function bindConnections() {
    const myGen = gen;
    const listEl = document.getElementById('conn-list');
    const sumEl = document.getElementById('conn-summary');
    const statusEl = document.getElementById('conn-status');
    if (!listEl || !sumEl) return;

    let scrollTop = 0;
    let conns = [];

    function paint(status) {
      if (!alive(myGen)) return;
      const scrollHost = document.scrollingElement || document.documentElement;
      scrollTop = scrollHost ? scrollHost.scrollTop : 0;
      sumEl.innerHTML = connSummary(conns, connState.dlTotal, connState.upTotal);
      if (!conns.length) {
        listEl.innerHTML = '<div class="empty">' + t('net.noConns') + '</div>';
      } else {
        listEl.innerHTML = conns.map(connCard).join('');
      }
      if (statusEl) statusEl.textContent = status || t('net.connCount', conns.length);
      if (scrollHost) scrollHost.scrollTop = scrollTop;
      bindListEvents();
    }

    function bindListEvents() {
      const killAll = document.getElementById('btn-conn-killall');
      if (killAll) killAll.addEventListener('click', killAllHandler);
      const refresh = document.getElementById('btn-conn-refresh');
      if (refresh) refresh.addEventListener('click', () => load(true));

      const btns = listEl.querySelectorAll('[data-conn-id]');
      for (let i = 0; i < btns.length; i++) {
        btns[i].addEventListener('click', () => {
          const id = btns[i].getAttribute('data-conn-id');
          if (id) killOne(id, btns[i]);
        });
      }
    }

    function killAllHandler() {
      if (connState.busy) return;
      connState.busy = true;
      const btn = document.getElementById('btn-conn-killall');
      if (btn) { btn.disabled = true; btn.textContent = t('net.disconnecting'); }
      api('/connections', { method: 'DELETE' })
        .then(() => { if (alive(myGen)) toast(t('net.allDisconnected')); })
        .catch((e) => toast(t('net.disconnectFailed', e.message), 3000))
        .then(() => {
          connState.busy = false;
          if (!alive(myGen)) return;
          if (btn) { btn.disabled = false; btn.textContent = t('net.disconnectAll'); }
          load(true);
        });
    }

    function killOne(id, btn) {
      if (connState.busy) return;
      connState.busy = true;
      if (btn) { btn.disabled = true; btn.textContent = '…'; }
      api('/connections/' + encodeURIComponent(id), { method: 'DELETE' })
        .then(() => { if (alive(myGen)) toast(t('net.connDisconnected')); })
        .catch((e) => toast(t('net.disconnectFailed', e.message), 3000))
        .then(() => {
          connState.busy = false;
          if (!alive(myGen)) return;
          if (btn) { btn.disabled = false; btn.textContent = t('net.disconnect'); }
          load(true);
        });
    }

    let inflight = false;
    function load(manual) {
      if (inflight || !alive(myGen)) return;
      // 断开操作进行中不要自动刷新，否则会把按钮状态和列表一起刷掉
      if (!manual && connState.busy) return;
      inflight = true;
      connState.loading = true;
      if (statusEl) statusEl.textContent = t('pull.refreshing');
      api('/connections')
        .then((data) => {
          inflight = false;
          if (!alive(myGen)) return;
          connState.loading = false;
          connState.error = '';
          const arr = data && Array.isArray(data.connections) ? data.connections : [];
          connState.dlTotal = num(data && data.downloadTotal);
          connState.upTotal = num(data && data.uploadTotal);
          conns = arr
            .map((c) => c || {})
            .sort((a, b) => (num(b.upload) + num(b.download)) - (num(a.upload) + num(a.download)));
          const d = new Date();
          const p = (v) => (v < 10 ? '0' + v : '' + v);
          paint(t('net.updatedAt', conns.length,
            p(d.getHours()) + ':' + p(d.getMinutes()) + ':' + p(d.getSeconds())));
        })
        .catch((e) => {
          inflight = false;
          if (!alive(myGen)) return;
          connState.loading = false;
          connState.error = e.message || t('common.loadFailed');
          sumEl.innerHTML = connSummary([], 0, 0);
          listEl.innerHTML = '<div class="empty">' + t('common.loadFailed') + '<br><span style="font-size:12px">' +
            esc(connState.error) + '</span><br><br><button class="btn" id="btn-conn-retry">' +
            t('common.retry') + '</button></div>';
          const retry = document.getElementById('btn-conn-retry');
          if (retry) retry.addEventListener('click', () => load(true));
          if (statusEl) statusEl.textContent = t('common.loadFailed');
          if (manual) toast(t('common.loadFailedWith', connState.error), 3000);
        });
    }

    // 立即拉一次，然后每 3 秒刷新
    load(false);
    const timer = setInterval(() => load(false), 3000);
    cleanups.push(() => clearInterval(timer));
  }

  /* ============================================================
   * 规则页
   * ============================================================ */

  function renderRules() {
    return `
      <div class="card">
        <!-- placeholder 不是 label：一输入内容它就没了，读屏也就失去用途说明 -->
        <input id="rule-q" aria-label="${esc(t('net.ruleSearchPh'))}"
               placeholder="${esc(t('net.ruleSearchPh'))}" value="${esc(ruleState.q)}"
               autocapitalize="none" spellcheck="false" style="margin-bottom:0">
        <div class="hint" id="rule-status" role="status" aria-live="polite"
             style="margin-top:8px">${ruleState.loading ? t('common.loading') : ''}</div>
      </div>
      <div id="rule-list"><div class="spinner">${t('common.loading')}</div></div>
      <div id="rule-more"></div>`;
  }

  function ruleMatches(r, q) {
    if (!q) return true;
    const hay = [r.type, r.payload, r.target, r.proxy, r.size].join(' ').toLowerCase();
    return hay.indexOf(q) !== -1;
  }

  function bindRules() {
    const myGen = gen;
    const input = document.getElementById('rule-q');
    const listEl = document.getElementById('rule-list');
    const statusEl = document.getElementById('rule-status');
    const moreEl = document.getElementById('rule-more');
    if (!input || !listEl) return;

    function filtered() {
      const q = ruleState.q.trim().toLowerCase();
      return ruleState.all.filter((r) => ruleMatches(r, q));
    }

    function paint() {
      if (!alive(myGen)) return;
      const list = filtered();
      const show = list.slice(0, ruleState.limit);
      if (!ruleState.all.length && !ruleState.loading) {
        listEl.innerHTML = '<div class="empty">' + t('net.noRules') +
          (ruleState.error ? '<br><span style="font-size:12px">' + esc(ruleState.error) + '</span>' : '') +
          '<br><br><button class="btn" id="btn-rule-retry">' + t('common.retry') + '</button></div>';
        const retry = document.getElementById('btn-rule-retry');
        if (retry) retry.addEventListener('click', load);
        moreEl.innerHTML = '';
      } else if (!list.length) {
        listEl.innerHTML = '<div class="empty">' + t('net.noMatch', esc(ruleState.q)) + '</div>';
        moreEl.innerHTML = '';
      } else {
        listEl.innerHTML = show.map((r) => `
          <div class="card" style="padding:11px 12px;margin-bottom:8px">
            <div style="display:flex;gap:8px;align-items:baseline">
              <span style="font-size:11px;padding:2px 7px;border-radius:6px;background:var(--accent-soft);color:var(--accent-text);flex-shrink:0">${esc(r.type || '—')}</span>
              <span style="flex:1;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap;font-size:13px">${esc(r.payload || '—')}</span>
            </div>
            <div style="display:flex;gap:8px;align-items:baseline;margin-top:7px;font-size:12px">
              <span style="color:var(--muted);flex-shrink:0">${t('net.target')}</span>
              <span style="flex:1;min-width:0;overflow:hidden;text-overflow:ellipsis;white-space:nowrap">${esc(r.target || r.proxy || '—')}</span>
              ${r.size ? '<span style="color:var(--muted);flex-shrink:0">' + esc(r.size) + '</span>' : ''}
            </div>
          </div>`).join('');
        if (list.length > show.length) {
          moreEl.innerHTML = '<button class="btn ghost" id="btn-rule-more" style="margin-top:4px">' +
            t('net.loadMore', list.length - show.length) + '</button>';
          const more = document.getElementById('btn-rule-more');
          if (more) more.addEventListener('click', () => {
            ruleState.limit += 100;
            paint();
          });
        } else {
          moreEl.innerHTML = '<div class="hint" style="text-align:center">' + t('net.allShown', list.length) + '</div>';
        }
      }
      if (statusEl) {
        statusEl.textContent = ruleState.loading
          ? t('common.loading')
          : t('net.ruleMatch', ruleState.all.length, list.length);
      }
    }

    function load() {
      ruleState.loading = true;
      ruleState.error = '';
      if (statusEl) statusEl.textContent = t('common.loading');
      if (listEl) listEl.innerHTML = '<div class="spinner">' + t('common.loading') + '</div>';
      const mySeq = ++ruleState.seq;
      api('/rules')
        .then((data) => {
          if (!alive(myGen) || mySeq !== ruleState.seq) return;
          const arr = data && Array.isArray(data.rules) ? data.rules : [];
          ruleState.all = arr.map((r) => {
            const o = r || {};
            return { type: o.type, payload: o.payload, target: o.target, proxy: o.proxy, size: o.size };
          });
          ruleState.loading = false;
          paint();
        })
        .catch((e) => {
          if (!alive(myGen) || mySeq !== ruleState.seq) return;
          ruleState.loading = false;
          ruleState.error = e.message || t('common.loadFailed');
          paint();
          toast(t('net.ruleLoadFailed', ruleState.error), 3000);
        });
    }

    // 输入实时过滤（不回源，只在前端过滤）
    input.addEventListener('input', () => {
      ruleState.q = input.value;
      ruleState.limit = 100;
      paint();
    });

    load();
  }

  /* ============================================================
   * 日志页
   * ============================================================ */

  function renderLogs() {
    return `
      <div class="card">
        <!-- role="group" + aria-pressed：四个级别是「单选筛选」，不是导航。
             不用 radiogroup 是因为 radio 要求方向键漫游，而这里点一下
             整块工具条会重绘，方向键做了也接不住焦点（反而更糟）。 -->
        <div role="group" aria-label="${esc(tf('net.levelFilter', '日志级别筛选'))}"
             style="display:flex;gap:6px">${logLevelBarHtml()}</div>
        <div style="display:flex;gap:8px;margin-top:8px">
          <button class="btn ghost" id="btn-log-pause" aria-pressed="${logState.paused ? 'true' : 'false'}"
                  style="margin:0;flex:1;padding:10px;font-size:13px">${logState.paused ? t('net.resume') : t('net.pause')}</button>
          <button class="btn ghost" id="btn-log-clear" style="margin:0;flex:1;padding:10px;font-size:13px">${t('net.clear')}</button>
          <button class="btn ghost" id="btn-log-reconnect" style="margin:0;flex:1;padding:10px;font-size:13px">${t('net.reconnect')}</button>
        </div>
        <!-- 连接状态（已连接 / 重连中 / 已断开）要读出来：它是用户唯一能
             判断「日志是不是在实时更新」的依据。polite，不打断手头在读的日志。 -->
        <div class="hint" id="log-status" role="status" aria-live="polite"
             style="margin-top:8px">${t('common.connecting')}</div>
      </div>
      <!-- role="log" 但 aria-live="off"：语义上它确实是日志，可日志每秒刷好多行，
           开 live 会让读屏一路被打断。让用户自己进去读，状态变化走上面的 #log-status。 -->
      <div id="log-list" role="log" aria-live="off"
           aria-label="${esc(tf('net.logList', '实时日志'))}"
           style="background:var(--card);border:1px solid var(--border);border-radius:14px;padding:8px;
           height:58vh;min-height:240px;overflow-y:auto;font-family:ui-monospace,SFMono-Regular,Menlo,Consolas,monospace;
           font-size:12px;line-height:1.55;-webkit-overflow-scrolling:touch">
        <div class="spinner">${t('net.waitingLogs')}</div>
      </div>
      <div class="hint" style="margin-top:8px">${t('net.logBufferHint')}</div>`;
  }

  // 级别按钮。renderLogs 和「切换级别后只重绘工具条」共用这一份 ——
  // 两处各写一份的话，加 aria-pressed 时一定会漏一处。
  function logLevelBarHtml() {
    return LOG_LEVELS.map((l) => {
      const on = logState.level === l.key;
      return '<button type="button" class="btn ghost" data-log-level="' + l.key + '"'
        + ' aria-pressed="' + (on ? 'true' : 'false') + '"'
        + ' style="' + (on ? 'background:var(--accent-soft-2);color:var(--accent-text-2);border:1px solid var(--accent-base)' : '') + ';'
        + 'width:auto;margin:0;padding:7px 12px;font-size:12px;border-radius:8px;flex:1">'
        + t(l.labelKey) + '</button>';
    }).join('');
  }

  function logColor(level) {
    for (let i = 0; i < LOG_LEVELS.length; i++) {
      if (LOG_LEVELS[i].key === level) return LOG_LEVELS[i].color;
    }
    return 'var(--muted)';
  }

  function logLabel(level) {
    for (let i = 0; i < LOG_LEVELS.length; i++) {
      if (LOG_LEVELS[i].key === level) return t(LOG_LEVELS[i].labelKey);
    }
    return level || t('net.levelInfo');
  }

  function logLineHtml(e) {
    return '<div style="display:flex;gap:8px;padding:2px 0;border-bottom:1px solid var(--border)">' +
      '<span style="color:var(--muted);flex-shrink:0">' + esc(e.ts) + '</span>' +
      '<span style="flex-shrink:0;color:' + logColor(e.level) + '">[' + esc(logLabel(e.level)) + ']</span>' +
      '<span style="flex:1;min-width:0;word-break:break-all;white-space:pre-wrap">' + esc(e.text) + '</span>' +
      '</div>';
  }

  function setLogStatus(text, color) {
    const el = document.getElementById('log-status');
    if (!el) return;
    if (color) el.innerHTML = '<span style="color:' + color + '">' + esc(text) + '</span>';
    else el.textContent = text;
  }

  /** 增量渲染：只把还没上屏的新日志追加到列表底部 */
  function flushLogs() {
    const listEl = document.getElementById('log-list');
    if (!listEl || logState.rendering) return;
    logState.rendering = true;
    const finish = () => { logState.rendering = false; };

    try {
      const stick = listEl.scrollHeight - listEl.scrollTop - listEl.clientHeight < 60;
      let added = 0;
      for (let i = 0; i < logState.entries.length; i++) {
        const e = logState.entries[i];
        if (logState.renderedIds.has(e.id)) continue;
        const wrap = document.createElement('div');
        wrap.innerHTML = logLineHtml(e);
        const node = wrap.firstChild;
        if (node) {
          listEl.appendChild(node);
          added++;
        }
        logState.renderedIds.add(e.id);
      }
      if (added) {
        // 清掉占位提示
        const ph = listEl.querySelector('.spinner');
        if (ph && ph.parentNode) ph.parentNode.removeChild(ph);
        if (stick) listEl.scrollTop = listEl.scrollHeight;
      }
    } finally {
      finish();
    }
  }

  // 批量刷新（日志刷得很快，合并成一帧内的多次追加）
  function scheduleFlush() {
    if (logState.timer) return;
    logState.timer = setTimeout(() => {
      logState.timer = null;
      if (alive(gen)) flushLogs();
    }, 120);
  }

  function pushLog(level, text) {
    if (!text) return;
    logState.seq++;
    logState.entries.push({
      id: logState.seq,
      level: level || 'info',
      text: String(text),
      ts: new Date().toTimeString().slice(0, 8),
    });
    if (logState.entries.length > LOG_MAX) logState.entries.splice(0, logState.entries.length - LOG_MAX);
    scheduleFlush();
  }

  function connectLogs() {
    const myGen = gen;
    if (logState.sock) { closeSocket(logState.sock); logState.sock = null; }
    setLogStatus(t('common.connecting'), 'var(--muted)');

    let ws;
    try {
      ws = openWS('/logs?level=' + encodeURIComponent(logState.level));
    } catch (e) {
      setLogStatus(t('net.cannotConnect', e.message), 'var(--red)');
      return;
    }
    logState.sock = ws;

    ws.onopen = function () {
      if (!alive(myGen) || logState.sock !== ws) return;
      logState.attempts = 0;
      setLogStatus(t('net.logConnected'), 'var(--green)');
    };

    ws.onmessage = function (ev) {
      if (!alive(myGen) || logState.sock !== ws) return;
      let msg = null;
      try { msg = JSON.parse(ev.data); } catch (e) { return; }
      if (!msg) return;
      pushLog(msg.type || 'info', msg.payload);
    };

    ws.onerror = function () {
      if (!alive(myGen) || logState.sock !== ws) return;
      setLogStatus(t('net.reconnecting'), 'var(--red)');
    };

    ws.onclose = function () {
      if (!alive(myGen) || logState.sock !== ws) return;
      logState.sock = null;
      if (logState.attempts >= 3) {
        setLogStatus(t('net.logDisconnected'), 'var(--red)');
        toast(t('net.logConnFailed'), 3000);
        return;
      }
      logState.attempts++;
      setLogStatus(t('net.reconnectIn', logState.attempts), 'var(--amber)');
      if (logState.retryTimer) clearTimeout(logState.retryTimer);
      logState.retryTimer = setTimeout(() => {
        logState.retryTimer = null;
        if (!alive(myGen)) return;
        connectLogs();
      }, 2000);
    };
  }

  function bindLogs() {
    const myGen = gen;
    const listEl = document.getElementById('log-list');
    if (!listEl) return;

    logState.renderedIds = new Set();
    listEl.innerHTML = '<div class="spinner">' + t('net.waitingLogs') + '</div>';

    // 级别切换。
    // 写成一个函数、两处复用（首次绑定 + 工具条重绘后的重新绑定）：
    // 原来这里是两份几乎相同的 handler，第二份还不重绘工具条 ——
    // 结果第二次点级别时高亮不跟着走（顺手修掉，行为更一致）。
    function bindLevelButtons() {
      const nb = document.querySelectorAll('[data-log-level]');
      for (let j = 0; j < nb.length; j++) {
        nb[j].addEventListener('click', () => selectLevel(nb[j].getAttribute('data-log-level')));
      }
    }

    function selectLevel(lv) {
      if (!lv || lv === logState.level) return;
      logState.level = lv;
      // 只重建按钮区，不动日志列表（列表重绘会闪）
      const first = document.querySelector('[data-log-level]');
      const bar = first ? first.parentNode : null;
      if (bar) {
        bar.innerHTML = logLevelBarHtml();
        bindLevelButtons();
        // 原来的按钮已经被 innerHTML 换掉了，焦点会掉到 body：
        // 落到新的「已选中」按钮上，读屏用户才能接着按。
        const cur = bar.querySelector('[data-log-level][aria-pressed="true"]');
        if (cur) { try { cur.focus(); } catch (e) { /* ignore */ } }
      }
      pushLog('info', t('net.logLevelChanged', logLabel(lv)));
      logState.attempts = 0;
      if (logState.retryTimer) { clearTimeout(logState.retryTimer); logState.retryTimer = null; }
      connectLogs();
    }

    bindLevelButtons();

    // 暂停 / 继续
    const pauseBtn = document.getElementById('btn-log-pause');
    if (pauseBtn) {
      pauseBtn.addEventListener('click', () => {
        logState.paused = !logState.paused;
        pauseBtn.textContent = logState.paused ? t('net.resume') : t('net.pause');
        // aria-pressed 跟着文字一起翻：只改文字的话，读屏只会听到「继续」，
        // 不知道现在是「暂停中」还是「已暂停」。
        pauseBtn.setAttribute('aria-pressed', logState.paused ? 'true' : 'false');
        if (!logState.paused) flushLogs();
      });
    }

    // 清空
    const clearBtn = document.getElementById('btn-log-clear');
    if (clearBtn) {
      clearBtn.addEventListener('click', () => {
        logState.entries = [];
        logState.renderedIds = new Set();
        logState.seq++;
        listEl.innerHTML = '';
        pushLog('info', t('net.logsCleared'));
        flushLogs();
      });
    }

    // 手动重连
    const reBtn = document.getElementById('btn-log-reconnect');
    if (reBtn) {
      reBtn.addEventListener('click', () => {
        logState.attempts = 0;
        if (logState.retryTimer) { clearTimeout(logState.retryTimer); logState.retryTimer = null; }
        pushLog('info', t('net.manualReconnect'));
        connectLogs();
      });
    }

    // 用户手动上滚时不要强行拽回底部：flushLogs 内部用「是否在底部」判断

    connectLogs();
  }

  /* ============================================================
   * 流量页
   * ============================================================ */

  function renderTraffic() {
    return `
      <div class="card">
        <div style="display:grid;grid-template-columns:1fr 1fr;gap:10px;font-size:12px">
          <div><div style="color:var(--muted)">${t('net.curUp')}</div>
            <div id="tr-up" style="font-size:20px;font-weight:600;color:var(--green)">0 B/s</div></div>
          <div><div style="color:var(--muted)">${t('net.curDown')}</div>
            <div id="tr-down" style="font-size:20px;font-weight:600;color:var(--blue)">0 B/s</div></div>
          <div><div style="color:var(--muted)">${t('net.peakUp')}</div>
            <div id="tr-peak-up" style="font-size:14px;color:var(--green)">0 B/s</div></div>
          <div><div style="color:var(--muted)">${t('net.peakDown')}</div>
            <div id="tr-peak-down" style="font-size:14px;color:var(--blue)">0 B/s</div></div>
        </div>
        <div style="display:flex;gap:8px;margin-top:12px;align-items:center">
          <span id="tr-status" class="hint" style="margin:0;flex:1" role="status" aria-live="polite">${t('common.connecting')}</span>
          <button class="btn ghost" id="btn-tr-reset" style="width:auto;margin:0;padding:6px 12px;font-size:12px;border-radius:8px">${t('net.resetPeak')}</button>
        </div>
      </div>
      <div class="card" style="padding:10px">
        <!-- canvas 默认对读屏是「空白」：加 role="img" + 一句说明它画的是什么。
             具体数值在上方「当前上行 / 当前下行」，所以这里只描述图表本身，
             不把每秒变化的数字塞进 aria-label（会变成持续播报）。 -->
        <canvas id="tr-canvas" role="img"
                aria-label="${esc(tf('net.trafficChart', '实时流量折线图：横轴最近 60 秒，纵轴速率；具体数值见上方当前上行与当前下行'))}"
                style="width:100%;height:160px;display:block;border-radius:8px;background:var(--bg)"></canvas>
        <div class="hint" style="display:flex;justify-content:space-between;margin-top:8px">
          <span><span style="color:var(--green)" aria-hidden="true">■</span> ${t('net.up')}</span>
          <span><span style="color:var(--blue-strong)" aria-hidden="true">■</span> ${t('net.down')}</span>
          <span>${t('net.last60s')}</span>
        </div>
      </div>`;
  }

  function trafficResize() {
    const cv = trafficState.canvas;
    if (!cv || !cv.isConnected) return;
    const rect = cv.getBoundingClientRect();
    const w = Math.max(120, Math.round(rect.width));
    const h = Math.max(80, Math.round(rect.height));
    const dpr = Math.min(window.devicePixelRatio || 1, 3);
    trafficState.dpr = dpr;
    cv.width = Math.round(w * dpr);
    cv.height = Math.round(h * dpr);
    trafficState.ctx = cv.getContext('2d');
    if (trafficState.ctx) trafficState.ctx.setTransform(dpr, 0, 0, dpr, 0, 0);
    trafficState.w = w;
    trafficState.h = h;
    trafficDraw();
  }

  function trafficDraw() {
    const ctx = trafficState.ctx;
    if (!ctx || !trafficState.w) return;
    const w = trafficState.w;
    const h = trafficState.h;
    const padT = 8;
    const padB = 14;
    const padL = 44;
    const padR = 6;
    const plotW = Math.max(10, w - padL - padR);
    const plotH = Math.max(10, h - padT - padB);

    let max = 1;
    for (let i = 0; i < TRAFFIC_POINTS; i++) {
      if (trafficState.up[i] > max) max = trafficState.up[i];
      if (trafficState.down[i] > max) max = trafficState.down[i];
    }
    max = max * 1.15;

    ctx.clearRect(0, 0, w, h);

    // 网格 + 纵轴刻度。canvas 认不了 var()，先解析成真实颜色 ——
    // 这样切主题时网格线跟着 --border 走，不会再是三套主题同一个颜色。
    const colBorder = cssVar('--border', '#2e2e42');
    const colMuted = cssVar('--muted', '#8a8aa0');
    const colBg = cssVar('--bg', '#0a0a0f');
    ctx.strokeStyle = colBorder;
    ctx.lineWidth = 1;
    ctx.fillStyle = colMuted;
    ctx.font = '10px ui-monospace, Menlo, monospace';
    ctx.textAlign = 'right';
    ctx.textBaseline = 'middle';
    for (let g = 0; g <= 3; g++) {
      const y = Math.round(padT + (plotH * g) / 3) + 0.5;
      ctx.beginPath();
      ctx.moveTo(padL, y);
      ctx.lineTo(padL + plotW, y);
      ctx.stroke();
      const v = max * (1 - g / 3);
      ctx.fillText(fmtSpeed(v), padL - 5, y);
    }

    function trace(arr) {
      ctx.beginPath();
      for (let i = 0; i < TRAFFIC_POINTS; i++) {
        const x = padL + (plotW * i) / (TRAFFIC_POINTS - 1);
        const y = padT + plotH - (Math.min(arr[i], max) / max) * plotH;
        if (i === 0) ctx.moveTo(x, y);
        else ctx.lineTo(x, y);
      }
    }

    function fill(arr, color) {
      trace(arr);
      ctx.lineTo(padL + plotW, padT + plotH);
      ctx.lineTo(padL, padT + plotH);
      ctx.closePath();
      const grad = ctx.createLinearGradient(0, padT, 0, padT + plotH);
      grad.addColorStop(0, withAlpha(color, .22));
      // 渐变收口用画布底色，而不是写死的深灰值，否则纯黑主题下会透出一块浅底
      grad.addColorStop(1, withAlpha(colBg, 0));
      ctx.fillStyle = grad;
      ctx.fill();
    }

    function stroke(arr, color) {
      trace(arr);
      ctx.strokeStyle = color;
      ctx.lineWidth = 1.8;
      ctx.lineJoin = 'round';
      ctx.stroke();
    }

    const UP = cssVar('--green', '#22c55e');
    const DOWN = cssVar('--blue-strong', '#3b82f6');
    // 先画两块渐变底色，再把两条线叠在最上面，避免后画的填充压暗先画的线
    fill(trafficState.up, UP);
    fill(trafficState.down, DOWN);
    stroke(trafficState.up, UP);
    stroke(trafficState.down, DOWN);

    // 横轴时间标记
    ctx.fillStyle = colMuted;
    ctx.font = '10px ui-monospace, Menlo, monospace';
    ctx.textAlign = 'left';
    ctx.textBaseline = 'alphabetic';
    ctx.fillText('-60s', padL, h - 2);
    ctx.textAlign = 'right';
    ctx.fillText(t('net.now'), padL + plotW, h - 2);
  }

  function trafficPaint() {
    const upEl = document.getElementById('tr-up');
    const downEl = document.getElementById('tr-down');
    const peakUpEl = document.getElementById('tr-peak-up');
    const peakDownEl = document.getElementById('tr-peak-down');
    if (upEl) upEl.textContent = fmtSpeed(trafficState.curUp);
    if (downEl) downEl.textContent = fmtSpeed(trafficState.curDown);
    if (peakUpEl) peakUpEl.textContent = fmtSpeed(trafficState.peakUp);
    if (peakDownEl) peakDownEl.textContent = fmtSpeed(trafficState.peakDown);
    trafficDraw();
  }

  function trafficSetStatus(text, color) {
    const el = document.getElementById('tr-status');
    if (!el) return;
    if (color) el.innerHTML = '<span style="color:' + color + '">' + esc(text) + '</span>';
    else el.textContent = text;
  }

  function connectTraffic() {
    const myGen = gen;
    if (trafficState.sock) { closeSocket(trafficState.sock); trafficState.sock = null; }
    trafficSetStatus(t('common.connecting'), 'var(--muted)');

    let ws;
    try {
      ws = openWS('/traffic');
    } catch (e) {
      trafficSetStatus(t('net.cannotConnect', e.message), 'var(--red)');
      return;
    }
    trafficState.sock = ws;

    ws.onopen = function () {
      if (!alive(myGen) || trafficState.sock !== ws) return;
      trafficState.attempts = 0;
      trafficSetStatus(t('net.trafficConnected'), 'var(--green)');
    };

    ws.onmessage = function (ev) {
      if (!alive(myGen) || trafficState.sock !== ws) return;
      let msg = null;
      try { msg = JSON.parse(ev.data); } catch (e) { return; }
      if (!msg) return;
      const up = num(msg.up);
      const down = num(msg.down);
      trafficState.curUp = up;
      trafficState.curDown = down;
      if (up > trafficState.peakUp) trafficState.peakUp = up;
      if (down > trafficState.peakDown) trafficState.peakDown = down;
      trafficState.up.push(up);
      trafficState.up.shift();
      trafficState.down.push(down);
      trafficState.down.shift();
      trafficPaint();
    };

    ws.onerror = function () {
      if (!alive(myGen) || trafficState.sock !== ws) return;
      trafficSetStatus(t('net.reconnecting'), 'var(--red)');
    };

    ws.onclose = function () {
      if (!alive(myGen) || trafficState.sock !== ws) return;
      trafficState.sock = null;
      if (trafficState.attempts >= 3) {
        trafficSetStatus(t('net.trafficDisconnected'), 'var(--red)');
        toast(t('net.trafficConnFailed'), 3000);
        return;
      }
      trafficState.attempts++;
      trafficSetStatus(t('net.trafficReconnect', trafficState.attempts), 'var(--amber)');
      if (trafficState.retryTimer) clearTimeout(trafficState.retryTimer);
      trafficState.retryTimer = setTimeout(() => {
        trafficState.retryTimer = null;
        if (!alive(myGen)) return;
        connectTraffic();
      }, 2000);
    };
  }

  function bindTraffic() {
    const myGen = gen;
    const cv = document.getElementById('tr-canvas');
    if (!cv) return;

    trafficState.canvas = cv;
    // 等一帧，等布局完成再量尺寸
    requestAnimationFrame(() => {
      if (!alive(myGen) || !cv.isConnected) return;
      trafficResize();
    });

    const onResize = () => trafficResize();
    window.addEventListener('resize', onResize);
    window.addEventListener('orientationchange', onResize);
    cleanups.push(() => {
      window.removeEventListener('resize', onResize);
      window.removeEventListener('orientationchange', onResize);
    });

    // 屏幕旋转 / WebView 尺寸变化时，用 ResizeObserver 兜底
    if (typeof ResizeObserver === 'function') {
      const ro = new ResizeObserver(() => trafficResize());
      ro.observe(cv);
      cleanups.push(() => { try { ro.disconnect(); } catch (e) { /* noop */ } });
    }

    const resetBtn = document.getElementById('btn-tr-reset');
    if (resetBtn) {
      resetBtn.addEventListener('click', () => {
        trafficState.peakUp = trafficState.curUp;
        trafficState.peakDown = trafficState.curDown;
        trafficPaint();
        toast(t('net.peakReset'));
      });
    }

    trafficPaint();
    connectTraffic();
  }

  /* ============================================================
   * 对外接口
   * ============================================================ */

  /* 状态页内部的子页签：app.js 通过 OCApp.setNetTab(tab) 切换并重新 render/bind */
  const NET_TABS = [
    { key: 'connections', labelKey: 'net.tabConns', icon: '🔗' },
    // i18n.js 没有 net.tabRules，规则页签复用 net.rules（中「规则」/ 英「Rules」，语义一致）
    { key: 'rules', labelKey: 'net.rules', icon: '📋' },
    { key: 'logs', labelKey: 'net.tabLogs', icon: '📜' },
    { key: 'traffic', labelKey: 'net.tabTraffic', icon: '📈' },
  ];

  function netTabBar(active) {
    // role="tablist" / "tab"：四个页签是「同一组内容的不同视图」，光靠按钮文字
    // 加颜色，读屏用户不知道当前在哪个视图；aria-selected 会读成「已选中」。
    return '<div role="tablist" aria-label="' + esc(tf('net.tabs', '状态页视图')) + '"'
      + ' style="display:flex;gap:6px;margin-bottom:10px">' + NET_TABS.map((def) => {
      const on = def.key === active;
      return '<button type="button" role="tab" data-net-tab="' + def.key + '"'
        + ' id="net-tab-' + def.key + '"'
        + ' aria-selected="' + (on ? 'true' : 'false') + '"'
        + ' aria-controls="net-panel"' +
        ' style="flex:1;padding:9px 4px;border-radius:10px;font-size:12px;border:1px solid ' +
        (on ? 'var(--accent-base)' : 'var(--border)') + ';background:' + (on ? 'var(--accent-soft-2)' : 'var(--card)') +
        ';color:' + (on ? 'var(--accent-text-2)' : 'var(--muted)') + '">' +
        '<span aria-hidden="true" style="display:block;font-size:15px;line-height:1.2">' + def.icon + '</span>' + t(def.labelKey) + '</button>';
    }).join('') + '</div>';
  }

  function bindNetTabBar() {
    const btns = document.querySelectorAll('[data-net-tab]');
    for (let i = 0; i < btns.length; i++) {
      btns[i].addEventListener('click', () => {
        const key = btns[i].getAttribute('data-net-tab');
        if (!key || key === tab) return;
        // 交给 app.js 统一切页（它会先 destroy 再 render/bind）
        if (window.OCApp && typeof window.OCApp.setNetTab === 'function') {
          window.OCApp.setNetTab(key);
        }
      });
    }
  }

  function render(which) {
    if (NET_TABS.every((def) => def.key !== which)) which = 'connections';
    tab = which;
    const bar = netTabBar(which);
    // 内容包一层 tabpanel：role="tab" 的 aria-controls 必须指到一个真实元素，
    // 否则「已选中」和「控制了哪块内容」是断的。包一层 div 不影响布局
    // （里面的卡片都按 id / class 定位，没有依赖父级是 <main>）。
    const panel = '<div id="net-panel" role="tabpanel" tabindex="0"'
      + ' aria-labelledby="net-tab-' + which + '">';
    if (which === 'connections') return bar + panel + renderConnections() + '</div>';
    if (which === 'rules') return bar + panel + renderRules() + '</div>';
    if (which === 'logs') return bar + panel + renderLogs() + '</div>';
    return bar + panel + renderTraffic() + '</div>';
  }

  function bind(which) {
    if (!window.OCApp) {
      toast(t('error.appNotInit'), 2500);
      return;
    }
    bindNetTabBar();
    if (which === 'rules') {
      ruleState.loading = true;
      ruleState.error = '';
      ruleState.limit = 100;
      bindRules();
    } else if (which === 'logs') {
      bindLogs();
    } else if (which === 'traffic') {
      bindTraffic();
    } else {
      connState.loading = true;
      connState.error = '';
      bindConnections();
    }
  }

  function destroy() {
    gen++;  // 让所有在途的异步回调失效

    cleanups.forEach((fn) => { try { fn(); } catch (e) { /* noop */ } });
    cleanups.length = 0;

    // 关掉本页所有 WebSocket（closeSocket 会先摘掉回调，不会再触发重连）
    sockets.forEach((ws) => closeSocket(ws));
    sockets.length = 0;

    if (logState.retryTimer) { clearTimeout(logState.retryTimer); logState.retryTimer = null; }
    if (logState.timer) { clearTimeout(logState.timer); logState.timer = null; }
    logState.sock = null;
    logState.renderedIds = new Set();

    if (trafficState.retryTimer) { clearTimeout(trafficState.retryTimer); trafficState.retryTimer = null; }
    trafficState.sock = null;
    trafficState.canvas = null;
    trafficState.ctx = null;

    tab = null;
  }

  window.PageNet = { render: render, bind: bind, destroy: destroy };
})();
