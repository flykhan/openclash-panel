/* 代理页 —— 策略组、节点切换与节点延迟测试 */
(function () {
  'use strict';

  // i18n 取词：i18n.js 没加载时退回 key 本身，页面不至于白屏
  const t = (k, ...a) => (window.OCApp && window.OCApp.t) ? window.OCApp.t(k, ...a) : k;

  let proxies = [];        // [{name, type, now, all: []}]
  let openGroup = null;
  let loading = false;
  let loaded = false;      // 本次页面生命周期内是否已尝试加载（防死循环）
  let loadedSig = '';      // loaded 那次加载是为哪台路由器做的（host|port）；配置变了就说明缓存过期

  /* ---------- 延迟测试：常量与状态 ---------- */
  const TEST_URL = 'http://www.gstatic.com/generate_204';
  const DELAY_TIMEOUT = 5000;   // mihomo 侧超时（API 参数）
  const FETCH_TIMEOUT = 8000;   // 前端兜底超时
  const CONCURRENCY = 5;        // 并发上限，别把 mihomo 打爆

  let delays = {};          // 节点名 -> { ms } | { fail: true, msg }
  let testing = {};         // 节点名 -> true（正在测）
  let testingGroups = {};   // 组名   -> true（整组在测）
  let testingAll = false;   // 全部测速进行中
  let epoch = 0;            // destroy 后丢弃过期回调
  let switchTimer = null;   // 切节点成功后延迟 reload 的定时器（动画播完再重渲染）
  const SWITCH_HOLD_MS = 1500;  // 「已生效」停留时间，也是 reload 的延迟
  const SWITCH_FAIL_MS = 2000;  // 「失败」停留时间
  const FADE_MS = 300;          // 淡出动画时长，要跟 style.css 的 oc-fade-out 一致

  /* ---------- 工具 ---------- */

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

  /* ---------- 延迟测试：数据 ---------- */

  async function fetchDelay(name) {
    const path = '/proxies/' + encodeURIComponent(name) + '/delay'
      + '?url=' + encodeURIComponent(TEST_URL)
      + '&timeout=' + DELAY_TIMEOUT;
    const data = await withTimeout(window.OCApp.api(path), FETCH_TIMEOUT);
    // 成功 {"delay":123}；失败 {"message":"..."}（HTTP 可能仍是 200）
    if (data && typeof data.delay === 'number' && isFinite(data.delay)) {
      return { ms: data.delay };
    }
    return { fail: true, msg: (data && data.message) || t('proxy.errNoDelay') };
  }

  // 收藏：存在当前路由器的 profile.favorites 里，Tile 和小组件也读这个
  function favorites() {
    const r = window.OCApp.activeRouter ? window.OCApp.activeRouter() : null;
    return (r && r.favorites) || [];
  }

  function isFav(name) {
    return favorites().indexOf(name) !== -1;
  }

  async function toggleFav(name) {
    const r = window.OCApp.activeRouter ? window.OCApp.activeRouter() : null;
    if (!r) { window.OCApp.toast(t('proxy.needRouter')); return; }
    try {
      await window.OCApp.bridgeCall('toggleFavorite', { profileId: r.id, node: name });
      await window.OCApp.refreshRouters();
      paintFav(name);
      window.OCApp.toast(isFav(name) ? t('proxy.favorited') : t('proxy.unfavorited'));
    } catch (e) {
      window.OCApp.toast(t('proxy.favFailed', e.message));
    }
  }

  // 只更新收藏图标，不整页重渲染
  function paintFav(name) {
    document.querySelectorAll('.fav').forEach((el) => {
      if (el.getAttribute('data-fav') !== name) return;
      const on = isFav(name);
      el.textContent = on ? '★' : '☆';
      el.style.color = on ? '#fbbf24' : '#6b7280';
      el.title = on ? t('proxy.unfavorite') : t('proxy.favorite');
    });
  }

  async function testNode(name) {
    if (!name) return;
    const ep = epoch;
    testing[name] = true;
    paintDelay(name);
    let res;
    try {
      res = await fetchDelay(name);
    } catch (e) {
      res = { fail: true, msg: (e && e.message) || t('proxy.errRequestFailed') };
    }
    if (ep !== epoch) return;   // 页面已销毁，丢弃结果
    testing[name] = false;
    delays[name] = res;
    paintDelay(name);
  }

  function testNodes(names) {
    const seen = {};
    const list = [];
    names.forEach((n) => {
      if (!n || seen[n] || testing[n]) return;
      seen[n] = true;
      list.push(n);
    });
    if (!list.length) return Promise.resolve();
    list.forEach((n) => { testing[n] = true; paintDelay(n); });
    return pool(list.map((n) => () => testNode(n)), CONCURRENCY);
  }

  async function testGroup(group) {
    if (!group || testingGroups[group]) return;
    const g = proxies.find((x) => x.name === group);
    if (!g) return;
    testingGroups[group] = true;
    paintGroupBtn(group);
    try {
      await testNodes(g.all.slice());
    } finally {
      testingGroups[group] = false;
      paintGroupBtn(group);
    }
  }

  async function testAll() {
    if (testingAll) return;
    testingAll = true;
    paintAllBtn();
    const names = [];
    proxies.forEach((g) => g.all.forEach((n) => names.push(n)));
    try {
      await testNodes(names);
    } finally {
      testingAll = false;
      paintAllBtn();
    }
  }

  /* ---------- 延迟测试：显示 ---------- */

  function delayView(name) {
    if (testing[name]) return { text: '···', color: '#6b7280' };
    const d = delays[name];
    if (!d) return { text: '—', color: '' };
    if (d.fail || typeof d.ms !== 'number') return { text: t('proxy.timeout'), color: '#6b7280' };
    const ms = d.ms;
    const color = ms < 100 ? '#22c55e' : (ms < 300 ? '#eab308' : '#f97316');
    return { text: ms + 'ms', color: color };
  }

  function delaySpan(name, group) {
    const v = delayView(name);
    const style = 'font-size:12px;flex-shrink:0;min-width:38px;text-align:right;color:'
      + (v.color || 'inherit');
    return '<span class="delay" data-delay-for="' + window.OCApp.esc(name)
      + '" data-group="' + window.OCApp.esc(group)
      + '" style="' + style + '">' + v.text + '</span>';
  }

  // 只更新某一个节点的延迟显示，避免整页重渲染
  function paintDelay(name) {
    const v = delayView(name);
    document.querySelectorAll('.delay').forEach((el) => {
      if (el.getAttribute('data-delay-for') !== name) return;
      el.textContent = v.text;
      el.style.color = v.color || '';
    });
  }

  function paintGroupBtn(group) {
    const on = !!testingGroups[group];
    document.querySelectorAll('.group-test').forEach((el) => {
      if (el.getAttribute('data-group-test') !== group) return;
      el.textContent = on ? '···' : '⚡';
      el.style.opacity = on ? '.5' : '.8';
    });
  }

  function paintAllBtn() {
    const btn = document.querySelector('[data-act="test-all"]');
    if (!btn) return;
    btn.textContent = testingAll ? t('proxy.testingAll') : t('proxy.testAll');
    btn.disabled = testingAll;
  }

  /* ---------- 切节点状态反馈 ---------- */
  // 只在节点行上改 class / textContent，不整页重渲染，动画才不会被 innerHTML 抹掉。
  // 行被 render() 重建过（用户切了组、下拉刷新）就静默跳过，功能不受影响。

  function nodeRow(group, node) {
    if (!group || !node) return null;
    const rows = document.querySelectorAll('.node[data-node]');
    for (let i = 0; i < rows.length; i++) {
      if (rows[i].getAttribute('data-node') === node
        && rows[i].getAttribute('data-group') === group) return rows[i];
    }
    return null;
  }

  // 把状态写到节点行：切换中 → 已生效 / 失败
  function paintSwitch(group, node, state, msg) {
    const row = nodeRow(group, node);
    if (!row) return;
    const sw = row.querySelector('.sw');
    row.classList.remove('switching', 'switched', 'failed');
    if (state) row.classList.add(state);
    if (!sw) return;
    sw.classList.remove('sw-fading');
    sw.textContent = '';
    if (state === 'switching') {
      const spin = document.createElement('span');
      spin.className = 'sw-spin';
      sw.appendChild(spin);
      sw.appendChild(document.createTextNode(t('common.switching')));
    } else if (msg) {
      sw.appendChild(document.createTextNode(msg));
    }
  }

  // 淡出：先播 oc-fade-out，动画结束再摘掉 class，不留残影
  function fadeSwitch(group, node) {
    const row = nodeRow(group, node);
    if (!row) return;
    const sw = row.querySelector('.sw');
    if (!sw) return;
    sw.classList.add('sw-fading');
    setTimeout(function () {
      row.classList.remove('switching', 'switched', 'failed');
      sw.classList.remove('sw-fading');
      sw.textContent = '';
    }, FADE_MS);
  }

  // 只动高亮和勾，不重建 DOM —— 这一步做完，动画播完再 reload 对齐数据
  function paintSelection(group, node) {
    const rows = document.querySelectorAll('.node[data-node]');
    for (let i = 0; i < rows.length; i++) {
      const row = rows[i];
      if (row.getAttribute('data-group') !== group) continue;
      const on = row.getAttribute('data-node') === node;
      row.classList.toggle('sel', on);
      const tick = row.querySelector('.tick');
      if (on && !tick) {
        const tickEl = document.createElement('span');
        tickEl.className = 'tick';
        tickEl.textContent = '✓';
        const right = row.querySelector('.node-right');
        if (right) right.appendChild(tickEl);
      } else if (!on && tick) {
        tick.parentNode.removeChild(tick);
      }
    }
  }

  function clearSwitchTimer() {
    if (switchTimer) { clearTimeout(switchTimer); switchTimer = null; }
  }

  // 统一在动画停留时间之后再 reload：连点几个节点也只重渲染一次，
  // 且一定在最后一次动画播完之后，不会把还没播完的动画冲掉。
  function scheduleSwitchReload(ms) {
    clearSwitchTimer();
    switchTimer = setTimeout(function () {
      switchTimer = null;
      window.OCApp.reload();
    }, ms);
  }

  /* ---------- 数据加载与切换 ---------- */

  // 当前配置的身份。只取 host|port：这一页缓存的是「哪台路由器的策略组」，
  // 密钥换了不影响缓存有效性，地址换了就必须重拉。
  // 没配置时返回空串 —— 和「还没试过」的初始值一致，bind() 里据此判断。
  function cfgSig() {
    const c = window.OCApp && window.OCApp.cfg;
    if (!c || !c.host) return '';
    const port = (c.port === undefined || c.port === null) ? '' : c.port;
    return String(c.host) + '|' + String(port);
  }

  async function load() {
    if (loading) return;
    // 先记下「这次加载是为哪台路由器做的」，再判断有没有配置。
    // 没配置时记的是 ''，等配置到了（host|port 变成非空）bind() 就能看出
    // loadedSig 过期，重新拉一次 —— 这是「首帧没配置、配置后到」能自愈的关键。
    loaded = true;
    loadedSig = cfgSig();
    if (!window.OCApp.cfg) {   // 还没配置，别发请求（否则 reload→bind→load 死循环）
      loading = false;
      return;
    }
    loading = true;
    window.OCApp.reload();
    try {
      const data = await window.OCApp.api('/proxies');
      const all = (data && data.proxies) || {};
      proxies = Object.keys(all)
        .map((name) => ({
          name: name,
          type: all[name].type,
          now: all[name].now,
          all: all[name].all || [],
        }))
        .filter((g) => g.now !== undefined && g.all.length > 0);
    } catch (e) {
      proxies = [];
      window.OCApp.toast(t('common.loadFailedWith', e.message), 3000);
    } finally {
      loading = false;
      window.OCApp.reload();
    }
  }

  async function switchNode(group, node) {
    if (!group || !node) return;   // 行找不到 / 属性缺失，静默跳过
    // 先播「切换中」，再发请求 —— 用户立刻就能看到反馈
    paintSwitch(group, node, 'switching');
    try {
      await window.OCApp.api('/proxies/' + encodeURIComponent(group), {
        method: 'PUT',
        body: { name: node },
      });
      const g = proxies.find((x) => x.name === group);
      if (g) g.now = node;
      paintSelection(group, node);
      // 行内「已生效 ✓」已经是成功反馈，这里不再弹 toast（docs/DESIGN.md §E.3）：
      // 同一个信息两处说，toast 还会挡住列表。
      paintSwitch(group, node, 'switched', t('proxy.switched'));
      setTimeout(function () { fadeSwitch(group, node); }, SWITCH_HOLD_MS - FADE_MS);
      scheduleSwitchReload(SWITCH_HOLD_MS);
    } catch (e) {
      paintSwitch(group, node, 'failed', t('proxy.switchFailedBadge'));
      window.OCApp.toast(t('common.switchFailed', e.message), 3000);
      setTimeout(function () { fadeSwitch(group, node); }, SWITCH_FAIL_MS - FADE_MS);
      // 失败也要重渲染一次，把「当前节点」拉回服务端的真实状态
      scheduleSwitchReload(SWITCH_FAIL_MS);
    }
  }

  /* ---------- 页面接口 ---------- */

  // 调试入口：排除点击层问题
  window.__testNode = testNode;
  window.__testGroup = testGroup;
  window.__proxies = function () { return proxies; };

  window.PageProxy = {
    render: function () {
      if (loading) return '<div class="spinner">' + t('common.loading') + '</div>';
      if (!window.OCApp.cfg) {
        return `
          <div class="empty">
            ${t('common.noRouter')}<br><br>
            <button class="btn" data-act="go-settings">${t('proxy.goSettings')}</button>
          </div>
        `;
      }
      if (!proxies.length) {
        return `
          <div class="empty">
            ${t('proxy.noGroups')}<br>
            <span style="font-size:12px">${t('proxy.noGroupsHint')}</span><br><br>
            <button class="btn" data-act="retry">${t('common.retry')}</button>
          </div>
        `;
      }

      const toolbar = `
        <div style="display:flex;gap:8px;margin-bottom:10px">
          <button class="btn ghost" data-act="test-all"${testingAll ? ' disabled' : ''} style="margin:0;flex:1">${testingAll ? t('proxy.testingAll') : t('proxy.testAll')}</button>
          <button class="btn ghost" data-act="refresh" style="margin:0;flex:1">${t('common.refresh')}</button>
        </div>
      `;

      const cards = proxies.map((g) => {
        const isOpen = openGroup === g.name;
        const busy = !!testingGroups[g.name];
        return `
          <div class="card">
            <div class="group ${isOpen ? 'open' : ''}" data-group="${window.OCApp.esc(g.name)}">
              <div class="info">
                <div class="name">${window.OCApp.esc(g.name)}</div>
                <div class="now">${window.OCApp.esc(g.now)} · ${t('proxy.nodeCount', g.all.length)}</div>
              </div>
              <span class="group-test" data-group-test="${window.OCApp.esc(g.name)}" title="${t('proxy.testGroup')}" style="flex-shrink:0;margin-left:10px;padding:2px 6px;font-size:14px;line-height:1;cursor:pointer;user-select:none;opacity:${busy ? '.5' : '.8'}">${busy ? '···' : '⚡'}</span>
              <div class="chev">▶</div>
            </div>
            <div class="nodes ${isOpen ? 'show' : ''}">
              ${g.all.map((n) => `
                <div class="node ${n === g.now ? 'sel' : ''}" data-node="${window.OCApp.esc(n)}" data-group="${window.OCApp.esc(g.name)}">
                  <span class="nm">${window.OCApp.esc(n)}</span>
                  <span class="node-right" style="display:flex;align-items:center;gap:8px;flex-shrink:0">
                    ${delaySpan(n, g.name)}
                    <span class="fav ${isFav(n) ? 'on' : ''}" data-fav="${window.OCApp.esc(n)}" data-group="${window.OCApp.esc(g.name)}" title="${isFav(n) ? t('proxy.unfavorite') : t('proxy.favorite')}" style="cursor:pointer;font-size:16px;line-height:1;padding:2px 4px;color:${isFav(n) ? '#fbbf24' : '#6b7280'}">${isFav(n) ? '★' : '☆'}</span>
                    <span class="sw" data-sw-for="${window.OCApp.esc(n)}" data-sw-group="${window.OCApp.esc(g.name)}"></span>
                    ${n === g.now ? '<span class="tick">✓</span>' : ''}
                  </span>
                </div>
              `).join('')}
            </div>
          </div>
        `;
      }).join('');

      return toolbar + cards;
    },

    bind: function () {
      const goSettings = document.querySelector('[data-act="go-settings"]');
      if (goSettings) {
        goSettings.addEventListener('click', () => {
          if (typeof window.OCApp.setView === 'function') window.OCApp.setView('settings');
        });
      }

      const retry = document.querySelector('[data-act="retry"]');
      if (retry) retry.addEventListener('click', load);

      const allBtn = document.querySelector('[data-act="test-all"]');
      if (allBtn) allBtn.addEventListener('click', testAll);

      const refresh = document.querySelector('[data-act="refresh"]');
      if (refresh) refresh.addEventListener('click', load);

      // 组级一键测速（阻止冒泡，别把组展开/折叠）
      document.querySelectorAll('.group-test').forEach((el) => {
        el.addEventListener('click', (ev) => {
          ev.stopPropagation();
          testGroup(el.getAttribute('data-group-test'));
        });
      });

      // 收藏（阻止冒泡，别触发节点切换）
      document.querySelectorAll('.fav').forEach((el) => {
        el.addEventListener('click', (ev) => {
          ev.stopPropagation();
          toggleFav(el.getAttribute('data-fav'));
        });
      });

      // 单个节点测速（阻止冒泡，别触发节点切换）
      document.querySelectorAll('.delay').forEach((el) => {
        el.addEventListener('click', (ev) => {
          ev.stopPropagation();
          const name = el.getAttribute('data-delay-for');
          if (!name || testing[name]) return;   // 正在测就别再点
          testNode(name);
        });
      });

      document.querySelectorAll('.group[data-group]').forEach((el) => {
        el.addEventListener('click', () => {
          const g = el.getAttribute('data-group');
          openGroup = openGroup === g ? null : g;
          window.OCApp.reload();
        });
      });

      document.querySelectorAll('.node[data-node]').forEach((el) => {
        el.addEventListener('click', () => {
          switchNode(el.getAttribute('data-group'), el.getAttribute('data-node'));
        });
      });

      // 自动加载。条件不是「没试过」，而是「没试过 或 试的是另一台路由器」：
      // 配置可能在首帧之后才到（原生从 Keystore 注入，走 __ocInitConfig），
      // 那时 cfg 从 null 变成有值，光看 loaded 会以为已经加载过，页面就永久停在
      // 「还没配置路由器」。失败也不能反复触发，所以 loaded 照旧要置位。
      if (!loading && (!loaded || loadedSig !== cfgSig())) load();
    },

    destroy: function () {
      clearSwitchTimer();   // 别让延迟 reload 打-next 页面
      proxies = [];
      openGroup = null;
      loaded = false;      // 下次进页面重新加载
      loadedSig = '';
      delays = {};
      testing = {};
      testingGroups = {};
      testingAll = false;
      epoch++;   // 让还在飞的请求回来时丢弃结果
    },

    // 下拉刷新用：清缓存后重新拉 /proxies
    refresh: function () {
      clearSwitchTimer();
      epoch++;
      proxies = [];
      delays = {};
      testing = {};
      testingGroups = {};
      testingAll = false;
      loaded = false;
      loadedSig = '';
      return load();
    },
  };
})();
