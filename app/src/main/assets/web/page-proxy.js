/* 代理页 —— 策略组、节点切换与节点延迟测试 */
(function () {
  'use strict';

  // i18n 取词：i18n.js 没加载时退回 key 本身，页面不至于白屏
  const t = (k, ...a) => (window.OCApp && window.OCApp.t) ? window.OCApp.t(k, ...a) : k;
  // 缺 key 时用中文兜底：本轮新加的 aria-label 文案 i18n.js 里还没有 key
  const tf = (k, fb, ...a) => (window.OCApp && window.OCApp.tf) ? window.OCApp.tf(k, fb, ...a) : fb;

  let openGroup = null;
  let loading = false;
  let loaded = false;      // 本次页面生命周期内是否已尝试加载（防死循环）
  let loadedSig = '';      // loaded 那次加载是为哪台路由器做的（host|port）；配置变了就说明缓存过期

  /* ---------- 延迟测试：状态搬到 app.js ----------
   *
   * proxies / delays / testing / epoch 现在住在 app.js 的 OCData 里
   * （见 app.js 的「策略组 / 节点：全 App 共享的一份数据」）。
   * 为什么必须搬：顶栏节点条要在四个 tab 下都显示，且它和代理页必须显示
   * 同一个延迟值 —— 两处各存一份就会出现「同一个节点两个延迟」（DESIGN B.1 警告过）。
   * 两个坑，都踩过：
   *  1. 不能把 OCData.proxies 存成局部别名（const p = OCData.proxies）——
   *     loadProxies() 里是整体替换数组（OCData.proxies = [...]），别名会一直
   *     指向旧的那个空数组，页面永远显示「没有拿到策略组」。
   *  2. 不能在模块顶层读 window.OCApp.nodeData —— index.html 里 page-proxy.js
   *     排在 app.js **前面**，那时 OCApp 还没定义，顶层一读就抛 TypeError，
   *     整个页面模块直接不注册（表现为「页面模块未加载」）。
   * 所以统一走 oc() 这个函数，用到的时候才取。
   */
  function oc() { return window.OCApp.nodeData; }
  const SWITCH_HOLD_MS = 1500;  // 「已生效」停留时间，也是 reload 的延迟
  const SWITCH_FAIL_MS = 2000;  // 「失败」停留时间
  const FADE_MS = 300;          // 淡出动画时长，要跟 style.css 的 oc-fade-out 一致

  /* ---------- 工具 ---------- */

  // 收藏 / 测速 / 延迟显示：实现搬到 app.js 了（面板也要用同一份数据）。
  // 同样不能在这里取 window.OCApp.xxx —— page-proxy.js 排在 app.js 前面，
  // 模块顶层读 OCApp 会抛 TypeError，整个页面模块不注册。全部改成函数。
  function isFav(n) { return window.OCApp.isFav(n); }
  function toggleFav(n) { return window.OCApp.toggleFav(n); }
  function testNode(n) { return window.OCApp.testNode(n); }
  function delayView(n) { return window.OCApp.delayView(n); }

  async function testGroup(group) {
    await window.OCApp.testGroupNodes(group, true);
  }

  async function testAll() {
    await window.OCApp.testAllNodes();
  }

  /* ---------- 延迟测试：显示 ---------- */

  function delaySpan(name, group) {
    const v = delayView(name);
    const esc = window.OCApp.esc;
    // 延迟区域本身是「点一下测这个节点」的按钮，不能只显示一个数字：
    // 纯 <span> 加 click 对 TalkBack 是不可见的，而且读出来只有「12ms」，
    // 用户不知道点它能测速。改成 <button> + 说明动作的 aria-label。
    const label = tf('proxy.testNodeDelay', '测 {0} 的延迟，当前 {1}', name, v.text);
    return '<button type="button" class="delay" data-delay-for="' + esc(name)
      + '" data-group="' + esc(group) + '"'
      + ' aria-label="' + esc(label) + '"'
      + ' style="color:' + (v.color || 'inherit') + '">' + v.text + '</button>';
  }

  // 收藏星。纯符号按钮必须带节点名，否则一屏几十个「收藏」，
  // 读屏用户没法知道这个星属于哪个节点。
  function favBtn(name, groupName) {
    const esc = window.OCApp.esc;
    const on = isFav(name);
    const label = (on ? t('proxy.unfavorite') : t('proxy.favorite')) + ' ' + name;
    return '<button type="button" class="fav' + (on ? ' on' : '') + '"'
      + ' data-fav="' + esc(name) + '" data-group="' + esc(groupName) + '"'
      + ' aria-label="' + esc(label) + '" aria-pressed="' + (on ? 'true' : 'false') + '">'
      + (on ? '★' : '☆') + '</button>';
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
      // aria-current 跟着选中态走：光靠 .sel 的背景色，读屏用户不知道
      // 哪个是「当前节点」（视觉上还有一颗 ✓，但那颗 ✓ 是 aria-hidden 的）。
      const nm = row.querySelector('.nm');
      if (nm) {
        if (on) nm.setAttribute('aria-current', 'true');
        else nm.removeAttribute('aria-current');
      }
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
      // force=true：这一页的「刷新」按钮和下拉刷新都必须拿到服务端的真实状态，
      // 不能被 30 秒缓存挡住（节点条那条路径才可以吃缓存）。
      await window.OCApp.loadProxies(true);
    } catch (e) {
      window.OCApp.toast(t('common.loadFailedWith', e.message), 3000);
    } finally {
      loading = false;
      window.OCApp.reload();
    }
  }

  // 切节点：真正的切换在 app.js 的 OCApp.switchNode 里（面板 / 代理页 / 以后的
  // 磁贴共用同一个入口）。这里只负责代理页自己的行内动画 —— 切换动作本身
  // 不关心「当前在哪个页面」，但「切换中 → 已生效 ✓」的动画必须贴着被点的那一行。
  function switchNode(group, node) {
    if (!group || !node) return;   // 行找不到 / 属性缺失，静默跳过
    window.OCApp.switchNode(group, node, {
      onSwitch: function (g, n, state, msg) {
        // 先播「切换中」，再发请求 —— 用户立刻就能看到反馈
        paintSwitch(g, n, state, msg);
        if (state === 'switched') {
          // 行内「已生效 ✓」已经是成功反馈，这里不再弹 toast（docs/DESIGN.md §E.3）：
          // 同一个信息两处说，toast 还会挡住列表。
          paintSelection(g, n);
          setTimeout(function () { fadeSwitch(g, n); }, SWITCH_HOLD_MS - FADE_MS);
        } else if (state === 'failed') {
          setTimeout(function () { fadeSwitch(g, n); }, SWITCH_FAIL_MS - FADE_MS);
        }
      },
      // 动画停留时间之后再重渲染：连点几个节点也只重渲染一次，且一定在最后一次
      // 动画播完之后，不会把还没播完的动画冲掉。
      reloadMs: SWITCH_HOLD_MS,
    });
  }

  /* ---------- 页面接口 ---------- */

  // 调试入口：排除点击层问题
  window.__testNode = testNode;
  window.__testGroup = testGroup;
  window.__proxies = function () { return oc().proxies; };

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
      if (!oc().proxies.length) {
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
          <button class="btn ghost" data-act="test-all"${oc().testingAll ? ' disabled' : ''} style="margin:0;flex:1">${oc().testingAll ? t('proxy.testingAll') : t('proxy.testAll')}</button>
          <button class="btn ghost" data-act="refresh" style="margin:0;flex:1">${t('common.refresh')}</button>
        </div>
      `;

      const cards = oc().proxies.map((g, gi) => {
        const isOpen = openGroup === g.name;
        const busy = !!oc().testingGroups[g.name];
        // aria-controls 要指向「被它展开的那块内容」。组名带 emoji 和空格，
        // 不能直接当 id 用（CSS 选择器 / URL 都会出问题），用序号最稳。
        const nodeId = 'pg-nodes-' + gi;
        return `
          <div class="card">
            <div class="group ${isOpen ? 'open' : ''}" data-group="${window.OCApp.esc(g.name)}">
              <!-- 组头：整行可点是 .group 的 click，但真正对读屏暴露的是这个
                   <button>。为什么不能把 .group 本身做成按钮：里面还有 ⚡
                   这个独立动作，按钮里套按钮非法，而且 role="button" 会把
                   子元素全变 presentational，⚡ 会从无障碍树里消失。 -->
              <button type="button" class="group-main"
                      aria-expanded="${isOpen ? 'true' : 'false'}" aria-controls="${nodeId}">
                <span class="info">
                  <span class="name">${window.OCApp.esc(g.name)}</span>
                  <span class="now">${window.OCApp.esc(g.now)} · ${t('proxy.nodeCount', g.all.length)}</span>
                </span>
              </button>
              <!-- ⚡ 只有字形，可读名称靠 aria-label；忙的时候 disabled，
                   而不是只把透明度调低（禁用态对读屏也是「不可操作」） -->
              <button type="button" class="group-test" data-group-test="${window.OCApp.esc(g.name)}"
                      aria-label="${window.OCApp.esc(tf('proxy.testGroup', '测全组延迟'))}"
                      ${busy ? ' disabled' : ''}>${busy ? '···' : '⚡'}</button>
              <!-- ▶ 纯装饰：展开态由 aria-expanded 表达，字形不该被读出来 -->
              <span class="chev" aria-hidden="true">▶</span>
            </div>
            <div class="nodes ${isOpen ? 'show' : ''}" id="${nodeId}">
              ${g.all.map((n) => `
                <div class="node ${n === g.now ? 'sel' : ''}" data-node="${window.OCApp.esc(n)}" data-group="${window.OCApp.esc(g.name)}">
                  <!-- 节点名做成按钮：整行是 div（里面还有收藏 / 延迟两个按钮，
                       不能整行做按钮），「点名字切节点」必须单独可聚焦 -->
                  <button type="button" class="nm"${n === g.now ? ' aria-current="true"' : ''}>${window.OCApp.esc(n)}${n === g.now ? '<span class="sr-only">' + window.OCApp.esc(tf('proxy.currentNode', '（当前节点）')) + '</span>' : ''}</button>
                  <span class="node-right" style="display:flex;align-items:center;gap:8px;flex-shrink:0">
                    ${delaySpan(n, g.name)}
                    ${favBtn(n, g.name)}
                    <span class="sw" data-sw-for="${window.OCApp.esc(n)}" data-sw-group="${window.OCApp.esc(g.name)}"></span>
                    ${n === g.now ? '<span class="tick" aria-hidden="true">✓</span>' : ''}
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
          if (!name || oc().testing[name]) return;   // 正在测就别再点
          testNode(name);
        });
      });

      document.querySelectorAll('.group[data-group]').forEach((el) => {
        el.addEventListener('click', () => {
          const g = el.getAttribute('data-group');
          openGroup = openGroup === g ? null : g;
          window.OCApp.reload();
          // reload() 重建了整页，刚被点的组头按钮也换了一个 DOM 节点，
          // 焦点会掉到 body。重新落到新的组头上 —— 否则读屏用户每展开
          // 一个组就得从页首重新找位置。
          const heads = document.querySelectorAll('.group[data-group]');
          for (let i = 0; i < heads.length; i++) {
            if (heads[i].getAttribute('data-group') !== g) continue;
            const btn = heads[i].querySelector('.group-main');
            if (btn) { try { btn.focus(); } catch (e) { /* ignore */ } }
            break;
          }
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
      // 别让切节点后那个延迟 reload 打到下一个页面去
      window.OCApp.cancelSwitchReload();
      openGroup = null;
      loaded = false;      // 下次进页面重新加载
      loadedSig = '';
      // 只清这一页的会话状态。OCData.proxies **不清** —— 顶栏节点条还要用它
      // （切到别的 tab，节点条不能跟着空掉）。
      window.OCApp.resetSession();
    },

    // 下拉刷新用：清缓存后重新拉 /proxies
    refresh: function () {
      window.OCApp.cancelSwitchReload();
      window.OCApp.resetSession();
      loaded = false;
      loadedSig = '';
      return load();
    },
  };
})();
