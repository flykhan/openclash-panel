/* OC 面板 —— 流量历史页
 *
 * 数据全部来自原生桥接层（window.OCApp.bridgeCall）：
 *   historyByNode  { since, until }        -> { ok, items: [{ node, upload, download, samples }] }
 *   historyByHost  { since, until, limit } -> { ok, items: [{ host, upload, download, samples }] }
 *   historyByDay   { days }                -> { ok, items: [{ dayStart, upload, download }] }
 *   historySample  {}                      -> { ok, newConnections, updatedConnections,
 *                                                totalUploadDelta, totalDownloadDelta, dropped }
 *   historyInfo    {}                      -> { ok, sizeBytes, earliestSample, rowCount }
 *
 * 原生侧还没实现这些接口时（OCBridge 不存在 / 返回 ok:false），页面降级成一张提示卡片，
 * 不抛错、不卡死，数据齐了自然就正常显示。
 *
 * 对外只暴露 window.PageHistory = { render, bind, destroy, refresh }。
 * 依赖 window.OCApp（app.js）：esc / toast / reload / bridgeCall。
 */
(function () {
  'use strict';

  // i18n 取词。i18n.js / app.js 没起来时退回 key 本身，页面不至于白屏。
  // 页面里取翻译一律走 window.OCApp.t（那层有兜底），不要直接调 window.OCI18n。
  const t = (k, ...a) => (window.OCApp && window.OCApp.t) ? window.OCApp.t(k, ...a) : k;

  /* ============================================================
   * 常量与状态
   * ============================================================ */

  const DAY_MS = 86400000;

  // label 存 key、渲染时再取词：模块加载时求值的话，切语言不会跟着变。
  const RANGES = [
    { key: 'today', labelKey: 'history.today', days: 1 },
    { key: '7d', labelKey: 'history.days7', days: 7 },
    { key: '30d', labelKey: 'history.days30', days: 30 },
  ];

  const HOST_LIMIT = 20;

  const state = {
    range: 'today',        // today | 7d | 30d
    loading: false,
    loaded: false,         // 本次页面生命周期内是否已尝试过加载（防 render→bind→load 死循环）
    sampling: false,
    unsupported: false,    // 原生没有历史接口
    error: '',             // 降级原因（原生返回的原始错误）
    nodes: [],             // [{ node, upload, download, samples }]
    hosts: [],             // [{ host, upload, download, samples }]
    days: [],              // [{ dayStart, upload, download }]
    info: null,            // { sizeBytes, earliestSample, rowCount }
    summary: { upload: 0, download: 0, samples: 0 },
    seq: 0,                // 渲染代号：destroy / 新加载时自增，丢弃过期回调
    timer: null,           // 采样后的延迟重载
  };

  /* ============================================================
   * 小工具
   * ============================================================ */

  const esc = (s) => (window.OCApp && window.OCApp.esc ? window.OCApp.esc(s) : String(s == null ? '' : s));
  const toast = (m, ms) => { if (window.OCApp && window.OCApp.toast) window.OCApp.toast(m, ms); };
  const reloadUi = () => { if (window.OCApp && typeof window.OCApp.reload === 'function') window.OCApp.reload(); };

  function num(v) {
    const n = Number(v);
    return isFinite(n) && n > 0 ? n : 0;
  }

  function p2(v) { return v < 10 ? '0' + v : '' + v; }

  /** 字节数格式化：1.2 GB / 856 MB / 12.3 KB */
  function formatBytes(n) {
    n = Number(n) || 0;
    if (n < 1024) return Math.round(n) + ' B';
    const units = ['KB', 'MB', 'GB', 'TB', 'PB'];
    let i = -1;
    let v = n;
    do { v /= 1024; i++; } while (v >= 1024 && i < units.length - 1);
    let s = v.toFixed(v >= 100 ? 0 : (v >= 10 ? 1 : 2));
    s = s.replace(/\.0+$/, '').replace(/(\.\d*?)0+$/, '$1');
    return s + ' ' + units[i];
  }

  function dayStart(ts) {
    const d = new Date(Number(ts) || 0);
    d.setHours(0, 0, 0, 0);
    return d.getTime();
  }

  /** 日期格式化：今天 / 昨天 / MM-DD */
  function formatDay(ts) {
    // 局部变量别叫 t —— 会遮蔽上面的 i18n 取词函数。
    const today = dayStart(Date.now());
    const d = dayStart(ts);
    const diff = Math.round((today - d) / DAY_MS);
    if (diff === 0) return t('history.today');
    if (diff === 1) return t('history.yesterday');
    const dt = new Date(Number(ts) || 0);
    return p2(dt.getMonth() + 1) + '-' + p2(dt.getDate());
  }

  function formatTime(ts) {
    const d = new Date(Number(ts) || 0);
    return p2(d.getMonth() + 1) + '-' + p2(d.getDate()) + ' ' + p2(d.getHours()) + ':' + p2(d.getMinutes());
  }

  function rangeOf(key) {
    for (let i = 0; i < RANGES.length; i++) if (RANGES[i].key === key) return RANGES[i];
    return RANGES[0];
  }

  function rangeDays() { return rangeOf(state.range).days; }
  function rangeLabel() { return t(rangeOf(state.range).labelKey); }

  /** 时间范围起点：今天=本地零点，N 天=当前时刻往前 N 天 */
  function rangeStartMs() {
    if (state.range === 'today') return dayStart(Date.now());
    return Date.now() - rangeDays() * DAY_MS;
  }

  /* 节点名 → 国旗 emoji（纯名字匹配，匹配不到给 🌐） */
  const FLAGS = [
    [/DIRECT|直连|DIRECTOverflow/i, '🏠'],
    [/REJECT/i, '🚫'],
    [/香港|HONG ?KONG|\bHK\b|\bHKG\b/i, '🇭🇰'],
    [/台湾|TW|TAIWAN|\bTPE\b/i, '🇹🇼'],
    [/澳门|\bMO\b|MACAO/i, '🇲🇴'],
    [/日本|\bJP\b|JAPAN|\bTYO\b|东京|大阪/i, '🇯🇵'],
    [/新加坡|\bSG\b|SINGAPORE|\bSIN\b/i, '🇸🇬'],
    [/韩国|\bKR\b|KOREA|首尔|\bSEL\b/i, '🇰🇷'],
    [/美国|\bUS\b|UNITED STATES|洛杉矶|硅谷|\bLAX?\b|\bSJC\b|\bSEA\b/i, '🇺🇸'],
    [/德国|\bDE\b|GERMANY|法兰克福|\bFRA\b/i, '🇩🇪'],
    [/英国|\bUK\b|\bGB\b|伦敦|LONDON|\bLHR\b/i, '🇬🇧'],
    [/法国|\bFR\b|FRANCE|巴黎|\bCDG\b/i, '🇫🇷'],
    [/俄罗斯|\bRU\b|RUSSIA|莫斯科|\bLED\b/i, '🇷🇺'],
    [/加拿大|\bCA\b|CANADA|多伦多|温哥华/i, '🇨🇦'],
    [/澳大利亚|\bAU\b|AUSTRALIA|悉尼|墨尔本/i, '🇦🇺'],
    [/新西兰|\bNZ\b|NEW ZEALAND/i, '🇳🇿'],
    [/印度|\bIN\b|INDIA|孟买|\bBOM\b/i, '🇮🇳'],
    [/荷兰|\bNL\b|NETHERLAND|阿姆斯特丹/i, '🇳🇱'],
    [/土耳其|\bTR\b|TURKEY|伊斯坦布尔/i, '🇹🇷'],
    [/巴西|\bBR\b|BRAZIL|圣保罗/i, '🇧🇷'],
    [/芬兰|\bFI\b|FINLAND|赫尔辛基/i, '🇫🇮'],
    [/瑞典|\bSE\b|SWEDEN|斯德哥尔摩/i, '🇸🇪'],
    [/瑞士|\bCH\b|SWITZERLAND|苏黎世/i, '🇨🇭'],
    [/意大利|\bIT\b|ITALY|米兰/i, '🇮🇹'],
    [/西班牙|\bES\b|SPAIN|马德里/i, '🇪🇸'],
    [/波兰|\bPL\b|POLAND|华沙/i, '🇵🇱'],
    [/爱尔兰|\bIE\b|IRELAND|都柏林/i, '🇮🇪'],
    [/乌克兰|\bUA\b|UKRAINE|基辅/i, '🇺🇦'],
    [/墨西哥|\bMX\b|MEXICO/i, '🇲🇽'],
    [/阿根廷|\bAR\b|ARGENTINA/i, '🇦🇷'],
    [/南非|\bZA\b|SOUTH AFRICA/i, '🇿🇦'],
    [/埃及|\bEG\b|EGYPT/i, '🇪🇬'],
    [/以色列|\bIL\b|ISRAEL/i, '🇮🇱'],
    [/阿联酋|\bAE\b|DUBAI|迪拜/i, '🇦🇪'],
    [/沙特|\bSA\b|SAUDI/i, '🇸🇦'],
    [/越南|\bVN\b|VIETNAM|胡志明/i, '🇻🇳'],
    [/泰国|\bTH\b|THAILAND|曼谷/i, '🇹🇭'],
    [/菲律宾|\bPH\b|PHILIPPINES|马尼拉/i, '🇵🇭'],
    [/印度尼西亚|印尼|\bID\b|INDONESIA|雅加达/i, '🇮🇩'],
    [/马来西亚|\bMY\b|MALAYSIA|吉隆坡/i, '🇲🇾'],
  ];

  function flagFor(name) {
    const s = String(name == null ? '' : name);
    if (!s) return '🌐';
    if (/^DIRECT$/i.test(s)) return '🏠';
    if (/^REJECT$/i.test(s)) return '🚫';
    // 节点名自带 emoji（比如「🇭🇰 香港S01」）时不要再加一个，否则会出现两个旗子
    // 节点名自带 emoji（国旗、图标）时不要再加一个，否则会出现两个旗子。
    // 用 codePointAt 逐个判断，避免老 WebView 对 \p{...} 和代理对范围的支持差异。
    for (let i = 0; i < s.length; i++) {
      const cp = s.codePointAt(i);
      if (cp === undefined) continue;
      if (cp >= 0x1F000 && cp <= 0x1FAFF) return '';   // 各类 emoji 符号与国旗
      if (cp >= 0x2600 && cp <= 0x27BF) return '';     // 杂项符号与装饰符
      if (cp >= 0x2190 && cp <= 0x21FF) return '';     // 箭头
    }
    for (let i = 0; i < FLAGS.length; i++) {
      if (FLAGS[i][0].test(s)) return FLAGS[i][1];
    }
    return '🌐';
  }

  /* ============================================================
   * 桥接调用（全部 try/catch，失败只影响本块数据）
   * ============================================================ */

  function bridge(cmd, payload) {
    if (!window.OCApp || typeof window.OCApp.bridgeCall !== 'function') {
      return Promise.reject(new Error(t('error.appNotReady')));
    }
    return window.OCApp.bridgeCall(cmd, payload || {});
  }

  /**
   * 当前激活的路由器 id。原生历史库按路由器分开存，带上更稳；
   * 拿不到（还没配置路由器 / OCApp 没这个接口）就不传，让原生自己取活跃的。
   */
  function activeRouterId() {
    try {
      if (window.OCApp && typeof window.OCApp.activeRouterId === 'function') {
        return String(window.OCApp.activeRouterId() || '');
      }
    } catch (e) { /* ignore */ }
    return '';
  }

  /** 把 promise 变成 { ok, value | error }，调用方自己决定怎么降级 */
  function settle(p) {
    return Promise.resolve(p).then(
      (value) => ({ ok: true, value: value }),
      (e) => ({ ok: false, error: (e && e.message) || t('common.callFailed') })
    );
  }

  /** 从桥接返回值里取 items；返回 null 表示这次调用失败 */
  function itemsOf(res) {
    if (!res || !res.ok) return null;
    const v = res.value;
    if (Array.isArray(v)) return v;
    if (v && Array.isArray(v.items)) return v.items;
    return [];
  }

  function normNodes(list) {
    if (!Array.isArray(list)) return [];
    return list.map((it) => ({
      node: String((it && (it.node || it.name)) || t('history.unknownNode')),
      upload: num(it && it.upload),
      download: num(it && it.download),
      samples: num(it && it.samples),
    })).filter((x) => x.upload + x.download > 0 || x.samples > 0)
      .sort((a, b) => (b.upload + b.download) - (a.upload + a.download));
  }

  function normHosts(list) {
    if (!Array.isArray(list)) return [];
    return list.map((it) => ({
      host: String((it && (it.host || it.domain || it.name)) || t('history.unknownHost')),
      upload: num(it && it.upload),
      download: num(it && it.download),
      samples: num(it && it.samples),
    })).filter((x) => x.upload + x.download > 0 || x.samples > 0)
      .sort((a, b) => (b.upload + b.download) - (a.upload + a.download));
  }

  function normDays(list) {
    if (!Array.isArray(list)) return [];
    return list.map((it) => ({
      dayStart: Number(it && (it.dayStart || it.day || it.ts)) || 0,
      upload: num(it && it.upload),
      download: num(it && it.download),
    })).filter((x) => x.dayStart > 0)
      .sort((a, b) => a.dayStart - b.dayStart);
  }

  function hasData() {
    return state.nodes.length > 0 || state.hosts.length > 0
      || state.days.length > 0 || state.summary.samples > 0;
  }

  /* ============================================================
   * 数据加载
   * ============================================================ */

  async function load(force) {
    if (state.loading && !force) return;
    const mySeq = ++state.seq;
    state.loading = true;
    state.loaded = true;
    reloadUi();

    const since = rangeStartMs();
    const until = Date.now();
    const days = rangeDays();

    // 按路由器分库：带上当前激活的 routerId（可选字段，原生不认也会忽略）
    const range = { since: since, until: until };
    const rid = activeRouterId();
    if (rid) range.routerId = rid;

    try {
      const res = await Promise.all([
        settle(bridge('historyByNode', range)),
        settle(bridge('historyByHost', Object.assign({ limit: HOST_LIMIT }, range))),
        // 今天范围没有「按天」的意义，跳过这次调用
        state.range === 'today' ? { ok: true, skipped: true } : settle(bridge('historyByDay', { days: days })),
        settle(bridge('historyInfo')),
      ]);

      if (mySeq !== state.seq) return;   // 页面已销毁，或又发起了新加载

      const nodeItems = itemsOf(res[0]);
      const hostItems = itemsOf(res[1]);
      const dayItems = res[2] && res[2].skipped ? [] : itemsOf(res[2]);
      const infoVal = res[3] && res[3].ok ? res[3].value : null;

      // 真正发出去的桥接调用里有没有一个成功的
      const calls = [res[0], res[1], res[3]];
      if (!(res[2] && res[2].skipped)) calls.push(res[2]);
      let okCount = 0;
      calls.forEach((c) => { if (c && c.ok) okCount++; });

      if (okCount === 0) {
        // 原生还没有历史接口：整体降级成一张提示卡片
        state.unsupported = true;
        state.error = (calls[0] && calls[0].error) || '';
        state.nodes = [];
        state.hosts = [];
        state.days = [];
        state.info = null;
        state.summary = { upload: 0, download: 0, samples: 0 };
        return;
      }

      state.unsupported = false;
      state.error = '';
      state.nodes = normNodes(nodeItems);
      state.hosts = normHosts(hostItems);
      state.days = normDays(dayItems);
      state.info = infoVal && typeof infoVal === 'object' ? infoVal : null;

      // 总览：优先按节点聚合求和（节点是连接的必填维度），没有就退回按域名
      const src = state.nodes.length ? state.nodes : state.hosts;
      let up = 0;
      let down = 0;
      let samples = 0;
      src.forEach((it) => { up += it.upload; down += it.download; samples += it.samples; });
      state.summary = { upload: up, download: down, samples: samples };
    } catch (e) {
      if (mySeq !== state.seq) return;
      state.unsupported = true;
      state.error = (e && e.message) || t('history.bridgeFailed');
      state.nodes = [];
      state.hosts = [];
      state.days = [];
      state.info = null;
      state.summary = { upload: 0, download: 0, samples: 0 };
    } finally {
      if (mySeq === state.seq) {
        state.loading = false;
        reloadUi();
      }
    }
  }

  /** 手动采样一次，成功后延迟重载让新数据露出来 */
  async function sampleOnce() {
    if (state.sampling) return;
    state.sampling = true;
    reloadUi();
    try {
      const r = await bridge('historySample', {});
      const nc = num(r && r.newConnections);
      const uc = num(r && r.updatedConnections);
      const delta = num(r && r.totalUploadDelta) + num(r && r.totalDownloadDelta);
      const dropped = num(r && r.dropped);
      let msg = t('history.sampleDone', nc, uc, formatBytes(delta));
      if (dropped) msg += t('history.sampleDropped', dropped);
      toast(msg, 2600);
      state.unsupported = false;
      state.error = '';
      if (state.timer) clearTimeout(state.timer);
      state.timer = setTimeout(() => {
        state.timer = null;
        load(true);
      }, 800);
    } catch (e) {
      toast(t('history.sampleFailed', (e && e.message) || t('common.unknownError')), 3000);
    } finally {
      state.sampling = false;
      reloadUi();
    }
  }

  /* ============================================================
   * 渲染
   * ============================================================ */

  function rangeBar() {
    const btns = RANGES.map((r) => {
      const on = r.key === state.range;
      return '<button class="' + (on ? 'on' : '') + '" data-hist-range="' + r.key + '">' + t(r.labelKey) + '</button>';
    }).join('');
    return '<div class="hist-range">' + btns + '</div>';
  }

  function headCard() {
    const bits = [rangeLabel()];
    if (state.info && num(state.info.rowCount)) bits.push(t('history.rows', state.info.rowCount));
    if (state.info && num(state.info.sizeBytes)) bits.push(formatBytes(state.info.sizeBytes));
    return `
      <div class="hist-head">
        <div class="hist-title">${t('history.title')}</div>
        <div class="hist-sub">${esc(bits.join(' · '))}${state.loading ? ' · ' + t('history.updating') : ''}</div>
      </div>`;
  }

  function overviewCard() {
    const s = state.summary;
    return `
      <div class="card">
        <div class="hist-cap">${t('history.overview')}</div>
        <div class="hist-kv">
          <div>
            <div class="hist-k">${t('history.upload')}</div>
            <div class="hist-v" style="color:var(--green)">${formatBytes(s.upload)}</div>
          </div>
          <div>
            <div class="hist-k">${t('history.download')}</div>
            <div class="hist-v" style="color:var(--blue)">${formatBytes(s.download)}</div>
          </div>
        </div>
        <div class="hist-foot">${t('history.total')} ${formatBytes(s.upload + s.download)} · ${t('history.connRecords', s.samples)}</div>
      </div>`;
  }

  function nodeCard() {
    const max = state.nodes.reduce((m, it) => Math.max(m, it.upload + it.download), 0);
    const rows = state.nodes.map((it) => {
      const total = it.upload + it.download;
      const pct = max > 0 ? Math.max(2, Math.round((total / max) * 100)) : 0;
      return `
        <div class="hist-row">
          <span class="hist-ic">${flagFor(it.node)}</span>
          <span class="nm" title="${esc(it.node)}">${esc(it.node)}</span>
          <span class="val">${formatBytes(total)}</span>
        </div>
        <div class="hist-bar"><i style="width:${pct}%"></i></div>`;
    }).join('');
    return `
      <div class="card">
        <div class="hist-cap">${t('history.nodeRanking')}</div>
        ${rows}
      </div>`;
  }

  function hostCard() {
    const max = state.hosts.reduce((m, it) => Math.max(m, it.upload + it.download), 0);
    const rows = state.hosts.map((it, i) => {
      const total = it.upload + it.download;
      const pct = max > 0 ? Math.max(2, Math.round((total / max) * 100)) : 0;
      return `
        <div class="hist-row">
          <span class="hist-rank">${i + 1}</span>
          <span class="nm" title="${esc(it.host)}">${esc(it.host)}</span>
          <span class="val">${formatBytes(total)}</span>
        </div>
        <div class="hist-bar"><i style="width:${pct}%"></i></div>`;
    }).join('');
    return `
      <div class="card">
        <div class="hist-cap">${t('history.hostTop', HOST_LIMIT)}</div>
        ${rows}
      </div>`;
  }

  function daysCard() {
    if (state.days.length < 2) return '';
    const max = state.days.reduce((m, it) => Math.max(m, it.upload + it.download), 0);
    const n = state.days.length;
    const cols = state.days.map((it, i) => {
      const total = it.upload + it.download;
      const h = max > 0 ? Math.max(3, Math.round((total / max) * 64)) : 3;
      const showLabel = n <= 10 || i % 5 === 0 || i === n - 1;
      const lb = showLabel ? formatDay(it.dayStart) : '';
      return `
        <div class="col" title="${esc(formatDay(it.dayStart))} ↑${formatBytes(it.upload)} ↓${formatBytes(it.download)}">
          <div class="bar" style="height:${h}px"></div>
          <div class="lb">${esc(lb)}</div>
        </div>`;
    }).join('');
    return `
      <div class="card">
        <div class="hist-cap">${t('history.dailyTrend')}</div>
        <div class="hist-days">${cols}</div>
      </div>`;
  }

  function infoCard() {
    const info = state.info;
    if (!info) return '';
    const bits = [];
    if (num(info.sizeBytes)) bits.push(t('history.database') + ' ' + formatBytes(info.sizeBytes));
    if (num(info.rowCount)) bits.push(t('history.rows', num(info.rowCount)));
    if (num(info.earliestSample)) bits.push(t('history.earliestSample') + ' ' + formatTime(info.earliestSample));
    if (!bits.length) return '';
    return `<div class="hint" style="text-align:center;margin:4px 0 12px">${esc(bits.join(' · '))}</div>`;
  }

  function actionsCard() {
    const dis = state.sampling ? ' disabled' : '';
    return `
      <div style="display:flex;gap:8px;margin-top:2px">
        <button class="btn ghost" data-act="hist-refresh" style="margin:0;flex:1;padding:11px;font-size:13px">${t('common.refresh')}</button>
        <button class="btn" data-act="hist-sample"${dis} style="margin:0;flex:1;padding:11px;font-size:13px">${state.sampling ? t('history.sampling') : t('history.sampleNow')}</button>
      </div>`;
  }

  /** 原生没实现历史接口 */
  function unsupportedCard() {
    return `
      <div class="card">
        <div class="hist-warn">${t('history.unsupported')}</div>
        <div class="hint" style="margin-top:8px">
          ${t('history.unsupportedHint')}
        </div>
        ${state.error ? `<div class="hint" style="margin-top:8px;word-break:break-all">${esc(state.error)}</div>` : ''}
        <div style="margin-top:12px">${actionsCard()}</div>
      </div>`;
  }

  /** 有接口但当前时间段没数据 */
  function emptyCard() {
    return `
      <div class="card">
        <div class="hist-empty">
          ${t('history.empty')}<br>
          <span style="font-size:12px">${t('history.emptyHint')}</span>
        </div>
        <div style="margin-top:4px">${actionsCard()}</div>
      </div>`;
  }

  function render() {
    let html = headCard() + rangeBar();

    if (state.unsupported) return html + unsupportedCard();
    if (state.loading && !hasData()) return html + `<div class="spinner">${t('common.loading')}</div>`;
    if (!hasData()) return html + emptyCard();

    html += overviewCard();
    html += daysCard();
    html += nodeCard();
    html += hostCard();
    html += infoCard();
    html += actionsCard();
    return html;
  }

  /* ============================================================
   * 页面接口
   * ============================================================ */

  function bind() {
    // 每个 DOM 节点都重新获取：宿主 render() 会重建 DOM
    document.querySelectorAll('[data-hist-range]').forEach((el) => {
      el.addEventListener('click', () => {
        const key = el.getAttribute('data-hist-range');
        if (!key || key === state.range) return;
        state.range = key;
        state.loaded = true;   // 这次加载由下面主动发起，别让 bind 再触发一次
        load(true);
      });
    });

    document.querySelectorAll('[data-act="hist-refresh"]').forEach((el) => {
      el.addEventListener('click', () => load(true));
    });

    document.querySelectorAll('[data-act="hist-sample"]').forEach((el) => {
      el.addEventListener('click', sampleOnce);
    });

    if (!state.loaded) load();
  }

  function destroy() {
    state.seq++;                      // 让在途的桥接回调回来时丢弃结果
    if (state.timer) { clearTimeout(state.timer); state.timer = null; }
    state.loading = false;
    state.sampling = false;
    state.loaded = false;             // 下次进页面重新拉
    state.unsupported = false;
    state.error = '';
    state.nodes = [];
    state.hosts = [];
    state.days = [];
    state.info = null;
    state.summary = { upload: 0, download: 0, samples: 0 };
    // state.range 保留：来回切页面时记住用户选的时间范围
  }

  /** 下拉刷新入口（app.js 的 triggerRefresh 会调它） */
  function refresh() {
    return load(true);
  }

  window.PageHistory = { render: render, bind: bind, destroy: destroy, refresh: refresh };
})();
