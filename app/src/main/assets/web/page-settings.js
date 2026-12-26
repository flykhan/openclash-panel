/* 设置页 —— 路由器与 SSH 凭据
 *
 * i18n：本页所有用户可见文案都走 t()。取词时机一律是**渲染/调用时**，
 * 不要在模块作用域提前算好字符串 —— 切换语言靠 app.js 监听 oc:langchange
 * 后整页重绘，模块只加载一次，提前算出来的常量会一直停在旧语言上。
 */
(function () {
  'use strict';

  const LS_KEY = 'oc_cfg_v1';

  // i18n 取词。i18n.js / app.js 没起来时退回 key 本身，页面不至于白屏。
  // 页面里取翻译一律走 window.OCApp.t（那层有兜底），不要直接调 window.OCI18n。
  const t = (k, ...a) => (window.OCApp && window.OCApp.t) ? window.OCApp.t(k, ...a) : k;

  // 密钥输入框的占位符。密钥不再回填明文（见 render 里的 secretSaved /
  // sshPassSaved），「这台已经存过密钥」这件事只能靠占位符表达。
  //
  // 写成函数而不是常量：语言切换后整页重绘，占位符必须跟着换。
  const PH_SECRET = () => t('common.secretPath');
  const PH_SSH_PASS = () => t('settings.sshPassPh');
  const PH_SAVED = () => t('settings.passSavedPh');

  /**
   * 取一个**尚未进 i18n.js** 的文案。
   *
   * 为什么要这层兜底：6 个折叠分组是刚重构出来的新结构，组标题、组头摘要、
   * 「历史功能已下线」这些文案在 docs/I18N_INVENTORY.md（381 条）里没有对应行，
   * 所以 i18n.js 里没有 key。本轮约束是「不改 i18n.js，缺 key 报给上游」，
   * 于是这里先给中文兜底：key 存在就用翻译，不存在就显示中文，页面不会露出
   * 一堆 settings.xxx 字面量。i18n.js 补上 key 之后这层自动失效（不用再改代码）。
   *
   * 用法：tf('settings.groupConnection', '当前连接')
   */
  function tf(key, fallback) {
    const v = t(key);
    return v === key ? fallback : v;
  }

  // tf + {0} 插值。用在「key 还没进 i18n.js」的兜底文案上。
  function tfmt(key, fallback, ...args) {
    return tf(key, fallback).replace(/\{(\d+)\}/g, function (m, i) {
      return args[i] !== undefined ? String(args[i]) : m;
    });
  }

  // 导入 / 导出表单的界面状态。
  // 放模块作用域而不是只放 DOM：window.OCApp.reload() 会整页重建 <main>，
  // 表单开关和用户已经敲进去的内容必须能跨渲染保留（否则一切换就白填）。
  const ui = {
    exportOpen: false,
    importOpen: false,
    exportPassword: '',
    importText: '',
    importPassword: '',
    lastExportPath: '',
    // 诊断报告面板。markdown 也放这里而不是只放 textarea.value：
    // reload() 会重建 DOM，用户生成完报告又切了个语言，报告不该凭空消失。
    // 只在内存里，不写 localStorage —— 报告里有环境信息，不该长期落盘。
    diagOpen: false,
    diagBusy: false,
    diagText: '',
    busy: false,
    // 故障自愈开关。favorites 用 -1 表示「还没从原生读到」，
    // 这时不能禁用复选框，否则状态回来之前用户会以为没收藏节点。
    failoverLoaded: false,
    failoverEnabled: false,
    failoverRunning: false,
    failoverFavorites: -1,
    // 自动选路开关（M5 F1）。和故障自愈同组：都跑在常驻通知服务里。
    autoRouteLoaded: false,
    autoRouteEnabled: false,
    autoRouteRunning: false,
    autoRouteProtectedUntil: 0,
    // 6 个折叠分组的展开/收起状态，key 是 data-group 的值。
    //
    // 为什么放模块作用域：和上面的 exportOpen 同一个理由 —— OCApp.reload() 会
    // 整页重建 <main>，而模块 IIFE 只加载一次，所以这个对象能跨重绘存活。
    // 只记会话内，不写 localStorage（设计文档 §3.2）。
    groupState: {},
    // 哪些组是**用户亲手点过**的。
    //
    // 为什么必须分开记：默认态是从配置推导的（defaultExpanded），而配置在真机上
    // 是异步注入的 —— 首帧 render 时 OCApp.cfg 还是 null，等 __ocInitConfig
    // 送到内存里已经重绘过一次了。如果默认态也像用户选择一样被缓存，首帧那份
    // 「未配置 → 当前连接展开」就会被钉死，配置到了也不收起来。
    // 于是：用户点过的组以 groupState 为准，没点过的组每次 bind() 重新推导。
    groupTouched: {},
  };

  // 每个分组面板的 DOM id。aria-controls 要指向它，所以集中在一处，
  // 避免 render 的模板字符串和这里各写一份、改一边漏一边。
  const GROUP_PANEL_ID = {
    connection: 'grp-connection',
    routers: 'grp-routers',
    automation: 'grp-automation',
    ssh: 'grp-ssh',
    backup: 'grp-backup',
    app: 'grp-app',
  };

  /**
   * 正在编辑的那台路由器的 id；null 表示不在编辑状态。
   *
   * 为什么需要它：edit-router 只是把某台路由器的参数填进表单，表单本身不携带
   * 「这份表单属于谁」。以前保存时用 activeRouter() 取目标，于是
   * 「编辑非激活的那台 → 保存」改的其实是激活的那台 —— 用户改的是「公司」，
   * 被改的却是「家里」，而「公司」一个字都没变。
   *
   * 为什么放模块作用域：edit-router 只填 DOM、不触发重绘，状态没法从 DOM 里
   * 推回来，必须有一处地方记着。
   *
   * 和 bind() 里的 creatingNew 互斥：新建时 editingId 必须是 null，
   * 否则保存会拿着 editingId 去找一台用户根本没在编辑的路由器。
   */
  let editingId = null;

  /**
   * 是否处于「新建路由器」状态。
   *
   * 以前它是 bind() 里的闭包变量。问题在于：任何让 bind() 重跑的操作
   * （下拉刷新兜底只调 bind、不重建 DOM）都会把它静默重置成 false，
   * 「添加路由器」就变成了「编辑当前激活的那台」。和 editingId 一样提到
   * 模块作用域（设计文档 §5.1 第 1 条，两者靠「互斥」约定配合）。
   */
  let creatingNew = false;

  // 开关下面的说明文字。分情况说清楚「为什么现在还不能自动切」，
  // 而不是只给一个开关让用户自己猜。
  function failoverHint() {
    if (!ui.failoverLoaded) return t('settings.failoverLoading');
    if (ui.failoverFavorites === 0) {
      return t('settings.failoverNoFav');
    }
    if (!ui.failoverRunning) {
      return t('settings.failoverSavedHint');
    }
    if (ui.failoverEnabled) {
      return t('settings.failoverOn');
    }
    return t('settings.failoverOff');
  }

  // 只改 DOM 不整页重绘：状态是异步读回来的，reload() 会让页面闪一下
  function updateFailoverUi() {
    const box = document.querySelector('#f-failover');
    if (box) {
      box.checked = !!ui.failoverEnabled;
      box.disabled = ui.failoverFavorites === 0;
    }
    const hint = document.querySelector('#failover-hint');
    if (hint) hint.textContent = failoverHint();
    // 自愈状态也会影响「自动化」组头的摘要，顺手一起刷新
    refreshGroupSummaries();
  }

  // 自动选路的说明文字。和 failoverHint() 一样分情况说清楚「为什么现在还不动」，
  // 而不是只给一个开关。
  //
  // 文案走 tf()（缺 key 时用中文兜底），和本轮其他页面同一套约定：
  // 新增 key 只改 i18n.js，不用回来改这里。
  function autoRouteHint() {
    if (!ui.autoRouteLoaded) return tf('settings.autoRouteLoading', '正在读取状态…');
    if (!ui.autoRouteRunning) {
      return tf(
        'settings.autoRouteSavedHint',
        '已保存。开启下面的「常驻通知」后才会生效 —— 自动选路跑在常驻通知服务里。'
      );
    }
    if (ui.autoRouteEnabled) {
      if (ui.autoRouteProtectedUntil > Date.now()) {
        return tf(
          'settings.autoRouteProtected',
          '已开启。你刚手动切过路由器，30 分钟内不会自动切回来。'
        );
      }
      return tf(
        'settings.autoRouteOn',
        '已开启：每 5 分钟探测一次，当前路由器连不上且恰好另一台可达时自动切过去。'
      );
    }
    return tf('settings.autoRouteOff', '已关闭：路由器连不上时不会自动切，需要手动切换。');
  }

  // 只改 DOM 不整页重绘
  function updateAutoRouteUi() {
    const box = document.querySelector('#f-autoroute');
    if (box) box.checked = !!ui.autoRouteEnabled;
    const hint = document.querySelector('#autoroute-hint');
    if (hint) hint.textContent = autoRouteHint();
    refreshGroupSummaries();
  }

  /* ══════════════════════════════════════════════════════════════════
     折叠分组

     三条硬约束（设计文档 §5.4，都是踩过的坑）：
     1. 只切 class，**不调 OCApp.reload()**。reload 会重建整个 <main>，
        新 DOM 没有过渡起点，动画一定失效，用户还会看到页面闪一下。
     2. 动画用 grid-template-rows 0fr → 1fr，不用 max-height —— 后者要拍一个
        数字，拍小了内容被裁。grid 的降级只是「没动画」，功能仍然正确。
     3. 折叠时必须设 inert：overflow:hidden + 0fr 只是视觉裁剪，DOM 里的
        input 仍然能被 Tab 聚焦、仍然会被 TalkBack 读出来。
        inert 是 Chrome 102+；老 WebView 上由 .no-inert 的 visibility 兜底。
     ══════════════════════════════════════════════════════════════════ */

  // 默认展开规则：按「配置是否完整」推导，不写死。
  // 没配完的组必须让用户看见，否则新用户卡在第一个屏上。
  function defaultExpanded(key) {
    const c = window.OCApp.cfg || {};
    if (key === 'connection') return !(c.host && c.secret);
    if (key === 'ssh') return !c.sshPassword;
    if (key === 'routers') return (window.OCApp.routers ? window.OCApp.routers() : []).length <= 1;
    return false;   // 其他一律折叠：低频，且折叠后组头仍有摘要可判断状态
  }

  // 组头右侧那行摘要。AOSP 设置指南要求「设置项和它们的当前值都呈现在顶层
  // 屏幕上」，所以折叠起来也得能看出这组是什么状态。
  // 390px 下摘要最多放 15~20 个汉字，长了一律走省略号，不放关键信息。
  // 返回**纯文本**：render 里用 textContent 写、refreshGroupSummaries() 里也用
  // textContent 写，两条路都不经过 innerHTML，所以这里不做 HTML 转义。
  function groupSummary(key) {
    const c = window.OCApp.cfg || {};
    if (key === 'connection') {
      if (!c.host) return tf('settings.summaryNotConfigured', '未配置');
      return c.host + ':' + (c.port || '9090');
    }
    if (key === 'routers') {
      const list = window.OCApp.routers ? window.OCApp.routers() : [];
      if (!list.length) return tf('settings.summaryNoRouter', '还没有路由器');
      const active = window.OCApp.activeRouter ? window.OCApp.activeRouter() : null;
      const name = active ? (active.displayName || active.name || active.host) : '';
      // 「N 台 · 当前：xxx」在英文里是「N routers · Current: xxx」，
      // 数量和单位必须由同一条 key 决定，不能拼 ' 台' 这种语言相关片段。
      return tfmt('settings.summaryRouterCount', '{0} 台', list.length) +
        (name ? ' · ' + tfmt('settings.summaryCurrent', '当前：{0}', name) : '');
    }
    if (key === 'automation') {
      if (!ui.failoverLoaded) return t('settings.failoverLoading');
      // 自愈 + 自动选路两个开关都在这组里，摘要要都覆盖到。
      // 只写「自动切换」会让用户以为这组的自动化只有关了的那一个。
      const fo = ui.failoverEnabled
        ? tf('settings.summaryFailoverOn', '自动切换已开启')
        : tf('settings.summaryFailoverOff', '自动切换已关闭');
      if (!ui.autoRouteLoaded) return fo;
      const ar = ui.autoRouteEnabled
        ? tf('settings.summaryAutoRouteOn', '自动选路已开启')
        : tf('settings.summaryAutoRouteOff', '自动选路已关闭');
      return fo + ' · ' + ar;
    }
    if (key === 'ssh') {
      const user = c.sshUser || 'root';
      const port = c.sshPort || '22';
      return user + '@' + (c.host || '…') + ':' + port +
        (c.sshPassword
          ? ' · ' + tf('settings.summarySshPassSaved', '密码已存')
          : ' · ' + tf('settings.summarySshPassMissing', '未填密码'));
    }
    if (key === 'backup') return tf('settings.summaryBackup', '导出 / 导入加密文件');
    if (key === 'app') {
      const lang = window.OCApp.currentLang ? window.OCApp.currentLang() : 'zh-CN';
      return lang === 'en' ? 'English' : '简体中文';
    }
    return '';
  }

  // 同上，但要塞进 HTML 属性/文本位置时用（render 的模板字符串里）。
  // 单独一个函数是为了「摘要文本只在一处生成」，转义各走各的。
  function groupSummaryHtml(key) {
    return window.OCApp.esc(groupSummary(key));
  }

  // 刷新所有组头摘要。**不重绘**，只改文本节点。
  //
  // 为什么需要它：摘要里有异步数据 —— 自动化组的「自动切换已开启/已关闭」来自
  // getFailoverStatus 的回包，而 render() 是同步的，那时还没回来。不刷新的话
  // 折叠起来会一直显示「读取状态…」（用户看到的是一句永远不结束的废话）。
  function refreshGroupSummaries() {
    const secs = document.querySelectorAll('section[data-group]');
    for (let i = 0; i < secs.length; i++) {
      const sum = secs[i].querySelector('.group-sum');
      if (sum) sum.textContent = groupSummary(secs[i].getAttribute('data-group'));
    }
  }

  // 把一个分组切到目标状态。只动 DOM，不重绘。
  function setGroupState(sec, expanded, focusHead) {
    const body = sec.querySelector('.group-body');
    const head = sec.querySelector('.group-head');
    if (!body || !head) return;
    sec.classList.toggle('collapsed', !expanded);
    head.setAttribute('aria-expanded', String(expanded));
    // inert：折叠时内容不可聚焦、不进无障碍树（Chrome 102+）
    body.inert = !expanded;
    // 老 WebView 兜底：inert 不存在时，transitionend 之后再加 .no-inert，
    // 让 visibility:hidden 把内容从 Tab 序列和 TalkBack 里彻底摘掉。
    // 等 transitionend 再加是为了不打断收起动画（立刻 hidden 会「啪」地消失）。
    if (expanded) {
      sec.classList.remove('no-inert');
    }
    if (!expanded && focusHead && body.contains(document.activeElement)) {
      // 焦点在折叠内容里时，收起会让它掉到 document.body —— 拉回组头
      head.focus();
    }
  }

  // 首次渲染 / 重绘后套用状态。
  // 用户点过的组以 ui.groupState 为准（否则每次 reload 都会把用户折叠过的组
  // 弹回来）；没点过的组每次重新按配置推导 —— 见 ui.groupTouched 的注释。
  function applyGroupStates() {
    const secs = document.querySelectorAll('section[data-group]');
    for (let i = 0; i < secs.length; i++) {
      const key = secs[i].getAttribute('data-group');
      const touched = Object.prototype.hasOwnProperty.call(ui.groupTouched, key);
      const expanded = touched ? !!ui.groupState[key] : defaultExpanded(key);
      ui.groupState[key] = expanded;
      setGroupState(secs[i], expanded, false);
    }
    refreshGroupSummaries();
  }

  // 组头点击。写成分离函数是为了能单测（测试里直接调，不用真的派发点击）。
  function toggleGroup(sec) {
    const head = sec.querySelector('.group-head');
    if (!head) return;
    const expanded = head.getAttribute('aria-expanded') === 'true';
    const next = !expanded;
    if (!next) {
      setGroupState(sec, false, true);
    } else {
      // 先摘掉老 WebView 的 visibility 兜底，下一帧再展开 —— 顺序反了
      // 会先跳到可见、动画还没开始，看起来像「闪一下再展开」。
      sec.classList.remove('no-inert');
      setGroupState(sec, true, false);
    }
    const key = sec.getAttribute('data-group');
    ui.groupState[key] = next;
    ui.groupTouched[key] = true;
  }

  window.PageSettings = {
    render: function () {
      // 表单被整页重建了 → 正在编辑的那台随之失效。
      //
      // 为什么在这里清、不在 bind() 里清：bind() 还会被下拉刷新单独重跑
      // （app.js 的 refresh 兜底只调 bind，不重建 DOM），那时表单里仍然
      // 是用户正在编辑的内容，清掉会让保存静默退回「激活的那台」——
      // 也就是这个 bug 本身。
      editingId = null;
      const c = window.OCApp.cfg || {};
      // 内存里的 cfg 有没有密钥，决定输入框显示「已保存」还是原始提示。
      // 密钥本身不写进 value —— 回填等于把明文铺在 DOM 上，以及被下一次
      // 读 DOM 的代码顺手带走。
      const secretSaved = !!(c && c.secret);
      const sshPassSaved = !!(c && c.sshPassword);
      const routers = window.OCApp.routers ? window.OCApp.routers() : [];
      const activeId = window.OCApp.activeRouterId ? window.OCApp.activeRouterId() : '';
      const routerList = routers.map(function (r) {
        const isActive = r.id === activeId;
        return `
          <div style="padding:10px 12px;border-radius:10px;background:${isActive ? 'rgba(99,102,241,.18)' : 'var(--card2)'};margin-bottom:8px">
            <div style="display:flex;align-items:center;justify-content:space-between;gap:8px;margin-bottom:2px">
              <div style="font-weight:600;font-size:14px;overflow:hidden;text-overflow:ellipsis;white-space:nowrap">${window.OCApp.esc(r.displayName || r.name || r.host)}</div>
              ${isActive ? '<span style="font-size:11px;color:var(--green);flex-shrink:0">' + t('common.current') + '</span>' : ''}
            </div>
            <div style="font-size:11px;color:var(--muted);overflow:hidden;text-overflow:ellipsis;white-space:nowrap;margin-bottom:8px">${window.OCApp.esc(r.host)}:${window.OCApp.esc(r.port)}${r.favorites && r.favorites.length ? ' · ' + tfmt('settings.summaryFavorites', '{0} 个收藏', r.favorites.length) : ''}</div>
            <div style="display:flex;gap:6px">
              ${isActive ? '' : '<button class="btn ghost" style="margin:0;padding:6px 10px;font-size:12px;flex:1" data-act="switch-router" data-id="' + window.OCApp.esc(r.id) + '">' + t('common.switch') + '</button>'}
              <button class="btn ghost" style="margin:0;padding:6px 10px;font-size:12px;flex:1" data-act="edit-router" data-id="${window.OCApp.esc(r.id)}">${t('common.edit')}</button>
              <button class="btn ghost" style="margin:0;padding:6px 10px;font-size:12px;flex:1;color:var(--red)" data-act="del-router" data-id="${window.OCApp.esc(r.id)}">${t('common.delete')}</button>
            </div>
          </div>
        `;
      }).join('');

      // 「备份与迁移」组的内容。组头已经接管了标题（「备份与迁移」），
      // 所以这里不再重复一张 .card 和一个 600 字重的标题 div。
      const backupBody = `
          <div class="hint" style="margin-top:0">${t('settings.transferHint')}</div>
          <div style="display:flex;gap:6px;margin-top:10px">
            <button class="btn ghost" style="margin:0;flex:1" data-act="toggle-export">${t('settings.exportConfig')}</button>
            <button class="btn ghost" style="margin:0;flex:1" data-act="toggle-import">${t('settings.importConfig')}</button>
          </div>
          ${ui.lastExportPath ? '<div class="hint">' + t('settings.exportedFile') + ' <code>' + window.OCApp.esc(ui.lastExportPath) + '</code></div>' : ''}

          <div style="display:${ui.exportOpen ? 'block' : 'none'};margin-top:12px">
            <!-- label 必须用 for 指到控件：原来只写了一个 <label> 挨着 <input>，
                 两者没有关联，读屏读到的输入框是「编辑框」而不是「导出密码」。 -->
            <label for="f-export-pass">${t('settings.exportPassword')}</label>
            <input id="f-export-pass" type="password" placeholder="${t('settings.exportPasswordPh')}" value="${window.OCApp.esc(ui.exportPassword)}" autocapitalize="none" autocorrect="off" spellcheck="false">
            <div class="hint" style="margin-top:6px">${t('settings.exportPasswordHint')}</div>
            <button class="btn" data-act="do-export" style="margin-top:8px">${t('settings.generateFile')}</button>
          </div>

          <div style="display:${ui.importOpen ? 'block' : 'none'};margin-top:12px">
            <label for="f-import-json">${t('settings.importJson')}</label>
            <textarea id="f-import-json" placeholder="${t('settings.importJsonPh')}" style="min-height:130px;resize:vertical;font-family:monospace;font-size:12px;line-height:1.5">${window.OCApp.esc(ui.importText)}</textarea>
            <label for="f-import-pass">${t('settings.importPassword')}</label>
            <input id="f-import-pass" type="password" placeholder="${t('settings.importPasswordPh')}" value="${window.OCApp.esc(ui.importPassword)}" autocapitalize="none" autocorrect="off" spellcheck="false">
            <button class="btn" data-act="do-import" style="margin-top:8px">${t('common.import')}</button>
          </div>
      `;

      // 「自动化」组里的故障自愈小节。它和「常驻通知」是同一个依赖关系
      // （自愈跑在常驻通知服务里），所以放进同一组，挨着排。
      const failoverBody = `
          <div style="font-weight:600;font-size:var(--fs-base)">${t('settings.failoverTitle')}</div>
          <div class="hint" style="margin-top:4px">${t('settings.failoverHint')}</div>
          <label style="display:flex;align-items:center;justify-content:space-between;gap:10px;margin-top:12px;font-size:15px;min-height:44px">
            <span>${t('settings.failoverToggle')}</span>
            <input id="f-failover" type="checkbox" style="width:22px;height:22px;flex-shrink:0"${ui.failoverEnabled ? ' checked' : ''}${ui.failoverFavorites === 0 ? ' disabled' : ''}>
          </label>
          <div class="hint" id="failover-hint" style="margin-top:8px">${window.OCApp.esc(failoverHint())}</div>
      `;

      // 「自动化」组里的自动选路小节（M5 F1）。和故障自愈并排：两者都依赖
      // 常驻通知服务，而且用户心智里是同一件事 —— 「让 App 自己处理」。
      const autoRouteBody = `
          <div style="font-weight:600;font-size:var(--fs-base);margin-top:var(--space-5)">${tf('settings.autoRouteTitle', '自动选择路由器')}</div>
          <div class="hint" style="margin-top:4px">${tf('settings.autoRouteHint', '当前路由器连不上时，自动切到另一台可达的。')}</div>
          <label style="display:flex;align-items:center;justify-content:space-between;gap:10px;margin-top:12px;font-size:15px;min-height:44px">
            <span>${tf('settings.autoRouteToggle', '自动选择路由器')}</span>
            <input id="f-autoroute" type="checkbox" style="width:22px;height:22px;flex-shrink:0"${ui.autoRouteEnabled ? ' checked' : ''}>
          </label>
          <div class="hint" id="autoroute-hint" style="margin-top:8px">${window.OCApp.esc(autoRouteHint())}</div>
      `;

      // 「App 设置」组里的语言小节。语言是 App 级偏好，不指向任何路由器。
      const curLang = window.OCApp.currentLang ? window.OCApp.currentLang() : 'zh-CN';
      const langBody = `
          <div style="font-weight:600;font-size:var(--fs-base)">${t('settings.language')}</div>
          <!-- 上面那行是 div 标题不是 <label>，select 需要自己的可读名称 -->
          <select id="f-lang" aria-label="${t('settings.language')}" style="width:100%;margin-top:8px;padding:12px;border-radius:10px;border:1px solid var(--border-strong);background:var(--card2);color:var(--text);font-size:15px">
            <option value="zh-CN"${curLang === 'zh-CN' ? ' selected' : ''}>简体中文</option>
            <option value="en"${curLang === 'en' ? ' selected' : ''}>English</option>
          </select>
      `;

      // 外观小节（主题 + 按钮风格）。
      //
      // 用分段选择器而不是 <select>：三四个选项用下拉要点两次，分段选择器一次到位，
      // 而且当前项一直可见 —— 设置项和它的当前值应该待在同一屏（AOSP 设置指南）。
      //
      // 选项文字存 key、渲染时取词（不能像以前那样写死中文数组）：切换语言靠
      // 整页重绘，这里必须是 t() 现算。
      const curTheme = window.OCApp.theme ? window.OCApp.theme() : 'dark';
      const curBtnStyle = window.OCApp.btnStyle ? window.OCApp.btnStyle() : 'filled';
      const THEME_OPTS = [
        ['dark', t('settings.themeDark')],
        ['amoled', t('settings.themeAmoled')],
        ['soft', t('settings.themeSoft')],
      ];
      const BTN_OPTS = [
        ['filled', t('settings.btnFilled')],
        ['outlined', t('settings.btnOutlined')],
        ['soft', t('settings.btnSoft')],
        ['ghost', t('settings.btnGhost')],
      ];
      // 分段选择器在语义上是「单选组」：role="radiogroup" + role="radio" +
      // aria-checked，读屏才会说「3 选 1，已选中」，而不是把三个按钮读成
      // 三个互不相干的按钮。labelId 是组名的 id（见下面的 appearanceBody）。
      //
      // 漫游 tabindex：只有选中项在 Tab 序列里，组内靠方向键移动 ——
      // 这是 WAI-ARIA radio 的标准模式，键位在 bindSeg() 里绑。
      function segRow(attr, opts, cur, labelId) {
        return '<div class="seg" role="radiogroup" aria-labelledby="' + labelId + '">' + opts.map(function (o) {
          const on = o[0] === cur;
          return '<button type="button" role="radio" ' + attr + '="' + o[0] + '"'
            + ' aria-checked="' + (on ? 'true' : 'false') + '"'
            + ' tabindex="' + (on ? '0' : '-1') + '"'
            + (on ? ' class="on"' : '') + '>' + o[1] + '</button>';
        }).join('') + '</div>';
      }
      const appearanceBody = `
          <div style="font-weight:600;font-size:var(--fs-base)">${t('settings.appearanceTitle')}</div>
          <div class="hint" style="margin-top:4px">${t('settings.appearanceHint')}</div>
          <!-- 这两行不是 <label>：label 只能关联一个 labelable 元素，
               而分段选择器是一组按钮。用 id + aria-labelledby 当组名。 -->
          <span class="field-label" id="lbl-theme">${t('settings.theme')}</span>
          ${segRow('data-theme-opt', THEME_OPTS, curTheme, 'lbl-theme')}
          <span class="field-label" id="lbl-btn-style">${t('settings.btnStyle')}</span>
          ${segRow('data-btn-style-opt', BTN_OPTS, curBtnStyle, 'lbl-btn-style')}
      `;

      // 诊断小包（「一键诊断包」，docs/CREATIVE.md 第 3 条）。
      //
      // 文案走 tf() 中文兜底而不是直接写死：i18n.js 还没这两条 key，
      // 按本轮约定「缺 key 报给上游，不改 i18n.js」，先用 tf 兜住，
      // key 补上之后这里自动变成翻译，不用再改代码。
      //
      // 用 textarea 而不是 <pre>：报告要「全选复制」，textarea 自带选中/滚动，
      // 而且 readonly 能防止用户手滑改坏再复制出去。
      const diagBody = `
          <div style="font-weight:600;font-size:var(--fs-base)">${tf('settings.diagTitle', '诊断报告')}</div>
          <div class="hint" style="margin-top:4px">${tf('settings.diagHint', '一键生成脱敏报告：版本 / 设备 / 网络 / 配置形态 / 连通性 / 近期日志。密钥、完整 IP、SSID 原文都会被过滤，可直接贴到 issue。')}</div>
          <button class="btn ghost" data-act="diagnostics" style="margin-top:8px"${ui.diagBusy ? ' disabled' : ''}>${tf('settings.diagGenerate', '生成诊断报告')}</button>
          <div id="diag-result" style="display:${ui.diagOpen ? 'block' : 'none'};margin-top:10px">
            <textarea readonly id="diag-text" aria-label="${window.OCApp.esc(tf('settings.diagTitle', '诊断报告'))}"
              style="width:100%;height:200px;font-family:monospace;font-size:12px;background:var(--card2);color:var(--text);border:1px solid var(--border);border-radius:8px;padding:10px">${window.OCApp.esc(ui.diagText)}</textarea>
            <div style="display:flex;gap:8px;margin-top:8px">
              <button class="btn" data-act="diag-copy">${tf('settings.diagCopy', '复制')}</button>
              <button class="btn ghost" data-act="diag-close">${tf('settings.diagClose', '关闭')}</button>
            </div>
          </div>
      `;

      // 6 个折叠分组。组头是 <button>（原生键盘行为 + 对屏幕阅读器友好），
      // 整行 48px 可点；.group-body 里是原来的字段，id 一个没改 ——
      // bind() 里那 200 行保存逻辑因此一行都不用动。
      //
      // 每个组初始的 collapsed / inert 由 bind() 末尾的 applyGroupStates() 统一套，
      // 这里不写死 aria-expanded="true"：写死了而状态推导说该折叠，
      // 首帧就会出现「箭头朝下但内容是收起的」这种自相矛盾的画面。
      const groupHead = function (key, title) {
        return `
          <button type="button" class="group-head" data-act="toggle-group"
                  aria-expanded="true" aria-controls="${GROUP_PANEL_ID[key]}">
            <span class="group-title">${title}</span>
            <span class="group-sum">${groupSummaryHtml(key)}</span>
            <!-- 字形由 CSS 按 aria-expanded 提供（▾ 收起 / ▴ 展开），
                 这里不放字面量：两处都写一份，改一处漏一处就会箭头反着指 -->
            <span class="group-chevron" aria-hidden="true"></span>
          </button>`;
      };

      return `
        <!-- 1. 当前连接：默认展开（host 或 secret 没配完时）。
             保存 / 测试连接都放在组内 —— 原来保存按钮在所有卡片之后，
             离它读的字段隔了两屏。 -->
        <section class="group" data-group="connection">
          ${groupHead('connection', tf('settings.groupConnection', '当前连接'))}
          <div class="group-body" id="${GROUP_PANEL_ID.connection}">
            <div class="group-inner">
            <label for="f-backend">${t('settings.backendType')}</label>
            <select id="f-backend" style="width:100%;padding:12px;border-radius:10px;border:1px solid var(--border-strong);background:var(--card2);color:var(--text);font-size:15px">
              <option value="mihomo">${t('settings.backendMihomo')}</option>
              <option value="singbox" disabled>${t('settings.backendSingbox')}</option>
              <option value="adguard" disabled>${t('settings.backendAdguard')}</option>
            </select>
            <label for="f-name">${t('settings.routerName')}</label>
            <input id="f-name" placeholder="${t('settings.routerNamePh')}" value="">
            <label for="f-host">${t('settings.apiAddress')}</label>
            <input id="f-host" placeholder="192.168.1.1" value="${window.OCApp.esc(c.host || '')}" inputmode="url" autocapitalize="none" spellcheck="false">
            <label for="f-port">${t('common.port')}</label>
            <input id="f-port" placeholder="9090" value="${window.OCApp.esc(c.port || '9090')}" inputmode="numeric">
            <label for="f-secret">Dashboard Secret</label>
            <input id="f-secret" placeholder="${secretSaved ? PH_SAVED() : PH_SECRET()}" value="" autocapitalize="none" autocorrect="off" spellcheck="false">
            <div class="group-actions">
              <button class="btn" data-act="save">${t('settings.saveToCurrent')}</button>
              ${window.OCApp.cfg ? '<button class="btn ghost" data-act="test">' + t('settings.testConnection') + '</button>' : ''}
            </div>
            </div>
          </div>
        </section>

        <!-- 2. 路由器 -->
        <section class="group" data-group="routers">
          ${groupHead('routers', t('settings.routersTitle'))}
          <div class="group-body" id="${GROUP_PANEL_ID.routers}">
            <div class="group-inner">
              ${routerList || '<div class="hint" style="margin:0 0 8px">' + t('settings.noRouters') + '</div>'}
              <button class="btn ghost" data-act="add-router" style="margin-top:4px">${t('settings.addRouter')}</button>
            </div>
          </div>
        </section>

        <!-- 3. 自动化：故障自愈 + 常驻通知。前者跑在后者里，挨着放 -->
        <section class="group" data-group="automation">
          ${groupHead('automation', tf('settings.groupAutomation', '自动化'))}
          <div class="group-body" id="${GROUP_PANEL_ID.automation}">
            <div class="group-inner">
              ${failoverBody}
              ${autoRouteBody}
              <div style="font-weight:600;font-size:var(--fs-base);margin-top:var(--space-5)">${t('settings.persistentNotif')}</div>
              <div class="hint" style="margin-top:4px">${t('settings.notifHint')}</div>
              <div class="group-actions">
                <button class="btn ghost" data-act="start-monitor">${t('settings.startNotif')}</button>
                <button class="btn ghost" data-act="stop-monitor">${t('settings.stopNotif')}</button>
              </div>
            </div>
          </div>
        </section>

        <!-- 4. SSH 订阅管理：独立凭证，和 mihomo API 是两套认证 -->
        <section class="group" data-group="ssh">
          ${groupHead('ssh', tf('settings.groupSsh', 'SSH 订阅管理'))}
          <div class="group-body" id="${GROUP_PANEL_ID.ssh}">
            <div class="group-inner">
              <div class="hint" style="margin-top:0">${t('settings.sshHint')}</div>
              <label for="f-sshuser">${t('settings.username')}</label>
              <input id="f-sshuser" placeholder="root" value="${window.OCApp.esc(c.sshUser || 'root')}" autocapitalize="none">
              <label for="f-sshport">${t('common.port')}</label>
              <input id="f-sshport" placeholder="22" value="${window.OCApp.esc(c.sshPort || '22')}" inputmode="numeric">
              <label for="f-sshpass">${t('settings.password')}</label>
              <input id="f-sshpass" type="password" placeholder="${sshPassSaved ? PH_SAVED() : PH_SSH_PASS()}" value="" autocapitalize="none" autocomplete="off">
            </div>
          </div>
        </section>

        <!-- 5. 备份与迁移：低频高风险，和日常配置分开避免误触 -->
        <section class="group" data-group="backup">
          ${groupHead('backup', tf('settings.groupBackup', '备份与迁移'))}
          <div class="group-body" id="${GROUP_PANEL_ID.backup}">
            <div class="group-inner">
              ${backupBody}
            </div>
          </div>
        </section>

        <!-- 6. App 设置：语言 / 引导 / 清除 / 外观，都是「App 本身的行为」 -->
        <section class="group" data-group="app">
          ${groupHead('app', tf('settings.groupApp', 'App 设置'))}
          <div class="group-body" id="${GROUP_PANEL_ID.app}">
            <div class="group-inner">
              ${langBody}
              <!-- 这行原来也是 <label>，但它下面没有控件（是个按钮）：
                   label 不能关联按钮，读屏会把它当成一个「没有控件的标签」。
                   换成 .field-label（同样的视觉，语义上只是小标题）。 -->
              <span class="field-label">${t('settings.replayOnboarding')}</span>
              <div class="hint" style="margin-top:4px">${t('settings.helpHint')}</div>
              <button class="btn ghost" data-act="restart-onboarding" style="margin-top:8px">${t('settings.replayOnboarding')}</button>
              <!-- 历史 tab 下线告知。放这里而不是「备份与迁移」：这句话是
                   「App 本身变了什么」，不是「怎么搬数据」；而且「备份与迁移」
                   组里全是导入导出按钮，插一句说明会被当成操作提示。
                   用 .hint（muted 小字）而不是警告样式：数据没丢，不必吓人。 -->
              <div class="hint">${tf('settings.historyRemovedNotice', '流量历史已从导航栏移除。已采集的数据仍保留在本机，未删除。')}</div>
              ${appearanceBody}
              ${diagBody}
              ${window.OCApp.cfg ? '<div class="group-danger">'
                + '<span id="clear-all-desc" class="sr-only">' + window.OCApp.esc(tf('settings.clearAllDesc', '删除本机保存的全部路由器配置和收藏，不影响路由器上的 OpenClash 本身。删除后需要重新填写。')) + '</span>'
                + '<button class="btn ghost" data-act="clear" aria-describedby="clear-all-desc">' + t('settings.clearAll') + '</button></div>' : ''}
              <div class="hint">
                ${t('settings.secretLocation')} <code>${t('settings.luciServices')}</code> → <code>OpenClash</code> → <code>${t('settings.luciPluginSettings')}</code> → <code>${t('settings.luciExternalControl')}</code>${t('settings.luciTabSuffix')}<br><br>
                ${t('settings.secretWarning')}
              </div>
            </div>
          </div>
        </section>
      `;
    },

    bind: function () {
      const save = document.querySelector('[data-act="save"]');
      if (save) {
        save.addEventListener('click', async () => {
          const host = document.querySelector('#f-host').value.trim();
          const port = document.querySelector('#f-port').value.trim() || '9090';
          const secret = document.querySelector('#f-secret').value.trim();
          const sshUser = document.querySelector('#f-sshuser').value.trim() || 'root';
          const sshPort = document.querySelector('#f-sshport').value.trim() || '22';
          const sshPassword = document.querySelector('#f-sshpass').value;
          if (!host) { window.OCApp.toast(t('settings.fillAddress')); return; }
          // 定「这次保存改的是哪台」，而且要在写任何数据之前定下来。
          // 编辑某台路由器 → 目标是它；否则（新建 / 直接改表单）→ 激活的那台。
          let target = null;
          if (editingId) {
            target = (window.OCApp.routers() || []).find(function (r) { return r.id === editingId; }) || null;
            if (!target) {
              // 正在编辑的那台不见了（比如刚被删掉）。这里绝不能退回
              // activeRouter() —— 那等于把表单里的内容写进另一台路由器，
              // 正是这个 bug 要修的行为。宁可让用户重来一次。
              window.OCApp.toast(t('settings.editingGone'), 4000);
              editingId = null;
              return;
            }
          } else {
            target = window.OCApp.activeRouter ? window.OCApp.activeRouter() : null;
          }

          // 密钥留空 = 不修改。这两个 key 直接不带给原生，让原生沿用**这台**
          // 已经存着的值（原生侧同语义，见 MainActivity 的 saveProfile 分支）。
          //
          // 以前这里是兜底成 cfg.secret —— 那是**激活的那台**的密钥。改之前保存
          // 永远打向激活的那台，所以碰巧是对的；现在能编辑别的路由器了，照原样
          // 兜底就会把人家的密钥写进来。而且 cfg 只是启动时注入的快照，切换
          // 路由器之后它本身就是过期的。
          const keepSecret = secret === '';
          const keepSshPassword = sshPassword === '';

          // cfg 是「App 当前连的那台」的镜像。只有存的就是它时才同步 ——
          // 编辑非激活的那台如果也同步，代理页就会拿着这台的地址 + 那台的密钥，
          // 直到重启才恢复。
          const activeNow = window.OCApp.activeRouter ? window.OCApp.activeRouter() : null;
          const mirrorsActive = creatingNew || !target || !activeNow || target.id === activeNow.id;
          if (mirrorsActive) {
            // 合并而不是整体替换，避免把没填的字段冲掉
            const next = Object.assign({}, window.OCApp.cfg || {}, {
              host: host, port: port,
              sshUser: sshUser, sshPort: sshPort,
            });
            if (!keepSecret) next.secret = secret;
            if (!keepSshPassword) next.sshPassword = sshPassword;
            // 新建路由器不能继承当前激活路由器的密钥，否则会悄悄把老密码带过去
            if (creatingNew) {
              if (keepSecret) next.secret = '';
              if (keepSshPassword) next.sshPassword = '';
            }
            window.OCApp.saveCfg(next);
          }
          // 存到正在编辑的那台（Keystore 加密）；没在编辑就存激活的那台；
          // 连激活的都没有就新建一台
          try {
            const nameInput = document.querySelector('#f-name');
            const typedName = nameInput ? nameInput.value.trim() : '';
            const backendInput = document.querySelector('#f-backend');
            const backend = backendInput ? backendInput.value : 'mihomo';
            const profile = Object.assign({}, target || {}, {
              name: typedName || (target && target.name) || t('common.default'),
              backend: backend,
              host: host, port: port,
              sshUser: sshUser, sshPort: sshPort
            });
            // 留空就不带这两个 key：原生会沿用这台已存的值，而不是清成空串
            if (!keepSecret) profile.apiSecret = secret;
            if (!keepSshPassword) profile.sshPassword = sshPassword;
            // 新建状态下不继承目标路由器的 id
            if (creatingNew) { delete profile.id; }
            if (!profile.host) {
              window.OCApp.toast(t('settings.fillAddress'));
              return;
            }
            await window.OCApp.bridgeCall('saveProfile', { profile: profile });
            await window.OCApp.refreshRouters();
          } catch (e) {
            window.OCApp.toast(t('common.saveFailed', e.message), 3000);
            return;
          }
          // 这次编辑已经落盘，编辑态收尾。失败时（上面 catch 已 return）
          // 故意不清：重试还要打向同一台。
          editingId = null;
          window.OCApp.toast(t('common.saved'));
          window.OCApp.setView('proxy');
        });
      }

      const test = document.querySelector('[data-act="test"]');
      if (test) {
        test.addEventListener('click', async () => {
          test.disabled = true;
          try {
            const v = await window.OCApp.api('/version');
            window.OCApp.toast(t('settings.apiOk', (v && v.version) || '?'));
          } catch (e) {
            window.OCApp.toast(t('settings.apiFailed', e.message), 3000);
          } finally {
            test.disabled = false;
          }
        });
      }

      // 重新查看引导
      const restartOb = document.querySelector('[data-act="restart-onboarding"]');
      if (restartOb) {
        restartOb.addEventListener('click', () => {
          if (window.OCOnboarding && typeof window.OCOnboarding.start === 'function') {
            window.OCOnboarding.start();
          } else {
            window.OCApp.toast(t('settings.onboardingMissing'));
          }
        });
      }

      /* ---------- 语言切换 ---------- */
      // setLang 会写 localStorage 并派发 oc:langchange，app.js 监听后整页重绘 ——
      // 界面立刻换语言，不用重启 App。
      const langSel = document.querySelector('#f-lang');
      if (langSel) {
        langSel.addEventListener('change', () => {
          const next = langSel.value;
          window.OCApp.setLang(next);
          // 兜底重绘：万一没有监听者（比如 i18n.js 没加载），界面也立刻跟上。
          // 有监听者时会多一次同步重绘，无副作用。
          if (window.OCApp.reload) window.OCApp.reload();
        });
      }

      /* ---------- 外观：主题 / 按钮风格 ---------- */
      // 只改 <html> 的 attribute + localStorage，**不重绘**：颜色全是 CSS 变量，
      // 改完立刻生效；重绘反而会清掉用户在路由器表单里敲了一半的内容。
      // 选中态手动切 class —— 没有重绘，DOM 还是这一份。
      function bindSeg(attr, setter) {
        const nodes = document.querySelectorAll('[' + attr + ']');
        // 选中态三处要一起改：视觉 class、aria-checked（读屏念的）、
        // tabindex（Tab 序列只留选中项）。
        function pick(btn) {
          const v = btn.getAttribute(attr);
          if (typeof setter === 'function') setter(v);
          for (let j = 0; j < nodes.length; j++) {
            const on = nodes[j] === btn;
            nodes[j].classList.toggle('on', on);
            nodes[j].setAttribute('aria-checked', on ? 'true' : 'false');
            nodes[j].setAttribute('tabindex', on ? '0' : '-1');
          }
        }
        for (let i = 0; i < nodes.length; i++) {
          const btn = nodes[i];
          btn.addEventListener('click', () => pick(btn));
          // 方向键在单选组里移动（WAI-ARIA radio 模式）：
          // 只有选中项在 Tab 序列里，不进方向键就等于「组内其他项够不着」。
          btn.addEventListener('keydown', (ev) => {
            let d = 0;
            if (ev.key === 'ArrowRight' || ev.key === 'ArrowDown') d = 1;
            else if (ev.key === 'ArrowLeft' || ev.key === 'ArrowUp') d = -1;
            else return;
            ev.preventDefault();
            const idx = Array.prototype.indexOf.call(nodes, btn);
            const next = nodes[(idx + d + nodes.length) % nodes.length];
            if (next) { pick(next); next.focus(); }
          });
        }
      }
      bindSeg('data-theme-opt', window.OCApp.setTheme);
      bindSeg('data-btn-style-opt', window.OCApp.setBtnStyle);

      // 路由器管理
      // 「添加路由器」只进入新建状态，填完点保存才落盘。
      // 以前这里会立刻创建一条空记录，误点就留下垃圾数据（地址为空的路由器删都删不掉）。
      const addRouter = document.querySelector('[data-act="add-router"]');
      if (addRouter) {
        addRouter.addEventListener('click', () => {
          creatingNew = true;
          // 新建和编辑互斥：不清掉的话保存会既删 id 又去找 editingId 那台
          editingId = null;
          const set = (id, v) => { const el = document.querySelector(id); if (el) el.value = v; };
          const setPh = (id, v) => { const el = document.querySelector(id); if (el) el.placeholder = v; };
          set('#f-name', '');
          set('#f-host', '');
          set('#f-port', '9090');
          set('#f-secret', '');
          // 新建时密钥框是空的，占位符要从「已保存」切回原始提示，
          // 否则用户会以为新路由器已经存了密钥
          setPh('#f-secret', PH_SECRET());
          set('#f-sshuser', 'root');
          set('#f-sshport', '22');
          set('#f-sshpass', '');
          setPh('#f-sshpass', PH_SSH_PASS());
          window.OCApp.toast(t('settings.fillThenSave'));
          const hostInput = document.querySelector('#f-host');
          if (hostInput) {
            hostInput.focus();
            if (hostInput.scrollIntoView) hostInput.scrollIntoView({ block: 'center', behavior: 'smooth' });
          }
        });
      }

      document.querySelectorAll('[data-act="switch-router"]').forEach((el) => {
        el.addEventListener('click', async () => {
          try {
            await window.OCApp.bridgeCall('setActive', { id: el.getAttribute('data-id') });
            await window.OCApp.refreshRouters();
            window.OCApp.toast(t('settings.routerSwitched'));
            window.OCApp.reload();
          } catch (e) { window.OCApp.toast(t('common.switchFailed', e.message)); }
        });
      });

      document.querySelectorAll('[data-act="del-router"]').forEach((el) => {
        el.addEventListener('click', async () => {
          if (!confirm(t('settings.confirmDeleteRouter'))) return;
          try {
            await window.OCApp.bridgeCall('deleteProfile', { id: el.getAttribute('data-id') });
            await window.OCApp.refreshRouters();
            window.OCApp.toast(t('common.deleted'));
            window.OCApp.reload();
          } catch (e) { window.OCApp.toast(t('common.deleteFailed', e.message)); }
        });
      });

      document.querySelectorAll('[data-act="edit-router"]').forEach((el) => {
        el.addEventListener('click', () => {
          // 退出「新建」状态：不然接着点编辑会带着 creatingNew=true 走到保存，
          // 把 id 删掉变成新建，还会把密钥当空值清掉
          creatingNew = false;
          const id = el.getAttribute('data-id');
          const r = (window.OCApp.routers() || []).find(function (x) { return x.id === id; });
          if (!r) return;
          // 记住「这份表单属于哪台」，保存时照着它落盘，不猜激活的那台
          editingId = id;
          const h = document.querySelector('#f-host'); if (h) h.value = r.host || '';
          const pt = document.querySelector('#f-port'); if (pt) pt.value = r.port || '9090';
          // 密钥不回填明文。原生只回 hasSecret / hasSshPassword（见 MainActivity.profileToJson），
          // 所以「这台存过密钥」用占位符表达，留空保存就沿用原值。
          const sec = document.querySelector('#f-secret');
          if (sec) { sec.value = ''; sec.placeholder = r.hasSecret ? PH_SAVED() : PH_SECRET(); }
          const su = document.querySelector('#f-sshuser'); if (su) su.value = r.sshUser || 'root';
          const sp = document.querySelector('#f-sshport'); if (sp) sp.value = r.sshPort || '22';
          const sw = document.querySelector('#f-sshpass');
          if (sw) { sw.value = ''; sw.placeholder = r.hasSshPassword ? PH_SAVED() : PH_SSH_PASS(); }
          const nm = document.querySelector('#f-name');
          if (nm) nm.value = r.name || '';
          const bk = document.querySelector('#f-backend');
          if (bk) bk.value = r.backend || 'mihomo';
          window.OCApp.toast(t('settings.loadedRouter', r.displayName || r.name || r.host));
        });
      });

      /* ---------- 配置导入 / 导出 ---------- */
      // 为什么不用 prompt()：WebView 里 prompt 要么不弹、要么直接返回 null
      // （不同 ROM 行为不一致），而且没法做输入校验和错误提示。内联表单是唯一
      // 在 App 里靠得住的做法。
      const redraw = function () {
        if (window.OCApp.reload) window.OCApp.reload();
      };

      // 输入即同步到 ui，这样 reload() 重建 DOM 后内容还在
      const syncInput = function (sel, key) {
        const el = document.querySelector(sel);
        if (el) el.addEventListener('input', function () { ui[key] = el.value; });
      };
      syncInput('#f-export-pass', 'exportPassword');
      syncInput('#f-import-json', 'importText');
      syncInput('#f-import-pass', 'importPassword');

      const toggleExport = document.querySelector('[data-act="toggle-export"]');
      if (toggleExport) {
        toggleExport.addEventListener('click', function () {
          ui.exportOpen = !ui.exportOpen;
          if (ui.exportOpen) ui.importOpen = false;
          redraw();
        });
      }

      const toggleImport = document.querySelector('[data-act="toggle-import"]');
      if (toggleImport) {
        toggleImport.addEventListener('click', function () {
          ui.importOpen = !ui.importOpen;
          if (ui.importOpen) ui.exportOpen = false;
          redraw();
        });
      }

      const doExport = document.querySelector('[data-act="do-export"]');
      if (doExport) {
        doExport.addEventListener('click', async function () {
          const el = document.querySelector('#f-export-pass');
          const password = el ? el.value : '';
          ui.exportPassword = password;
          if (password.length < 8) { window.OCApp.toast(t('settings.passTooShort'), 3000); return; }
          if (ui.busy) return;
          ui.busy = true;
          doExport.disabled = true;
          try {
            const r = await window.OCApp.bridgeCall('exportConfig', { password: password });
            ui.lastExportPath = (r && r.path) || '';
            ui.exportPassword = '';
            ui.exportOpen = false;
            // 路径要让用户看得见、找得着：toast 显示 6 秒，同时留在页面上
            window.OCApp.toast(t('settings.exportedTo', ui.lastExportPath || t('common.file')), 6000);
            redraw();
          } catch (e) {
            window.OCApp.toast(t('settings.exportFailed', e.message), 4000);
          } finally {
            ui.busy = false;
          }
        });
      }

      const doImport = document.querySelector('[data-act="do-import"]');
      if (doImport) {
        doImport.addEventListener('click', async function () {
          const jsonEl = document.querySelector('#f-import-json');
          const passEl = document.querySelector('#f-import-pass');
          const json = jsonEl ? jsonEl.value.trim() : '';
          const password = passEl ? passEl.value : '';
          ui.importText = json;
          ui.importPassword = password;
          if (!json) { window.OCApp.toast(t('settings.pasteJsonFirst'), 3000); return; }
          if (!password) { window.OCApp.toast(t('settings.enterPasswordFirst'), 3000); return; }
          if (ui.busy) return;
          ui.busy = true;
          doImport.disabled = true;
          try {
            const r = await window.OCApp.bridgeCall('importConfigFromText', {
              json: json,
              password: password,
            });
            const n = (r && r.imported) || 0;
            const skipped = (r && r.skipped) || 0;
            ui.importText = '';
            ui.importPassword = '';
            ui.importOpen = false;
            // 先刷数据再重绘，否则列表里看不到刚导入的路由器
            await window.OCApp.refreshRouters();
            redraw();
            if (n > 0) {
              // 有无「跳过」是两种不同句式（中文用括号补充、英文用括注），
              // 不能靠字符串拼接，拆成两个 key。
              window.OCApp.toast(
                skipped ? t('settings.importedSkipped', n, skipped) : t('settings.imported', n),
                3500
              );
            } else {
              window.OCApp.toast(t('settings.nothingToImport'), 3500);
            }
          } catch (e) {
            // 密码错误 / 格式不对都从这里冒出来，原生给的是中文原因
            window.OCApp.toast(t('settings.importFailed', e.message), 5000);
          } finally {
            ui.busy = false;
          }
        });
      }

      const startMon = document.querySelector('[data-act="start-monitor"]');
      if (startMon) {
        startMon.addEventListener('click', () => {
          try {
            if (window.OCBridge && window.OCBridge.startMonitor) {
              window.OCBridge.startMonitor();
              window.OCApp.toast(t('settings.notifStarted'));
            } else {
              window.OCApp.toast(t('settings.notifUnsupported'));
            }
          } catch (e) { window.OCApp.toast(t('settings.startFailed', e.message)); }
        });
      }

      const stopMon = document.querySelector('[data-act="stop-monitor"]');
      if (stopMon) {
        stopMon.addEventListener('click', () => {
          try {
            if (window.OCBridge && window.OCBridge.stopMonitor) {
              window.OCBridge.stopMonitor();
              window.OCApp.toast(t('settings.notifStopped'));
            }
          } catch (e) { window.OCApp.toast(t('settings.stopFailed', e.message)); }
        });
      }

      /* ---------- 节点故障自愈 ---------- */
      const failoverBox = document.querySelector('#f-failover');
      if (failoverBox) {
        failoverBox.addEventListener('change', async function () {
          const want = failoverBox.checked;
          failoverBox.disabled = true;
          try {
            const r = await window.OCApp.bridgeCall('setFailoverEnabled', { enabled: want });
            ui.failoverLoaded = true;
            ui.failoverEnabled = !!(r && r.enabled);
            ui.failoverRunning = !!(r && r.running);
            updateFailoverUi();
            if (!ui.failoverEnabled) {
              window.OCApp.toast(t('settings.failoverOffToast'));
            } else if (ui.failoverRunning) {
              window.OCApp.toast(t('settings.failoverOnToast'));
            } else {
              // 服务没跑：偏好存下来了，但守卫不会启动。必须说清楚，
              // 否则用户以为开了、实际上节点挂了也没人管。
              window.OCApp.toast(t('settings.failoverSavedNotif'), 4000);
            }
          } catch (e) {
            // 失败要回滚勾选，不然 UI 显示已开、实际没开
            failoverBox.checked = !want;
            window.OCApp.toast(t('settings.setFailed', e.message), 3000);
          } finally {
            updateFailoverUi();
          }
        });

        // 进页面拉一次真实状态（开关值 / 服务在不在跑 / 收藏节点数）
        window.OCApp.bridgeCall('getFailoverStatus').then(function (r) {
          ui.failoverLoaded = true;
          ui.failoverEnabled = !!(r && r.enabled);
          ui.failoverRunning = !!(r && r.running);
          ui.failoverFavorites = (r && typeof r.favorites === 'number') ? r.favorites : 0;
          updateFailoverUi();
        }).catch(function () {
          // 桥不可用（比如浏览器里打开）也要把「读取中」收掉，别永远转圈
          ui.failoverLoaded = true;
          updateFailoverUi();
        });
      }

      /* ---------- 自动选择路由器（M5 F1） ---------- */
      const autoRouteBox = document.querySelector('#f-autoroute');
      if (autoRouteBox) {
        autoRouteBox.addEventListener('change', async function () {
          const want = autoRouteBox.checked;
          autoRouteBox.disabled = true;
          try {
            const r = await window.OCApp.bridgeCall('setAutoRoute', { enabled: want });
            ui.autoRouteLoaded = true;
            ui.autoRouteEnabled = !!(r && r.enabled);
            ui.autoRouteRunning = !!(r && r.running);
            updateAutoRouteUi();
            if (!ui.autoRouteEnabled) {
              window.OCApp.toast(tf('settings.autoRouteOffToast', '已关闭自动选路'));
            } else if (ui.autoRouteRunning) {
              window.OCApp.toast(tf('settings.autoRouteOnToast', '已开启自动选路'));
            } else {
              // 服务没跑：偏好存下来了，但轮询不会启动。必须说清楚，
              // 否则用户以为开了、实际上路由器挂了也没人管。
              window.OCApp.toast(tf('settings.autoRouteSavedNotif', '已保存，开启常驻通知后生效'), 4000);
            }
          } catch (e) {
            // 失败要回滚勾选，不然 UI 显示已开、实际没开
            autoRouteBox.checked = !want;
            window.OCApp.toast(t('settings.setFailed', e.message), 3000);
          } finally {
            autoRouteBox.disabled = false;
            updateAutoRouteUi();
          }
        });

        // 进页面拉一次真实状态（开关值 / 服务在不在跑 / 手动保护期）
        window.OCApp.bridgeCall('getAutoRouteStatus').then(function (r) {
          ui.autoRouteLoaded = true;
          ui.autoRouteEnabled = !!(r && r.enabled);
          ui.autoRouteRunning = !!(r && r.running);
          ui.autoRouteProtectedUntil = (r && typeof r.protectedUntil === 'number') ? r.protectedUntil : 0;
          updateAutoRouteUi();
        }).catch(function () {
          // 桥不可用（比如浏览器里打开）也要把「读取中」收掉，别永远转圈
          ui.autoRouteLoaded = true;
          updateAutoRouteUi();
        });
      }

      const clear = document.querySelector('[data-act="clear"]');
      if (clear) {
        clear.addEventListener('click', () => {
          if (!confirm(t('settings.confirmClearAll'))) return;
          // 光清 localStorage 不够：Keystore 里那份还在，而配置注入是启动时从
          // Keystore 读的 —— 不把原生侧一起清掉，重载后配置会被原样注入回来，
          // 「清除」看起来就像没生效（路由器列表也还在，因为列表读的是原生）。
          try {
            if (window.OCBridge && typeof window.OCBridge.clearConfig === 'function') {
              window.OCBridge.clearConfig();
            }
          } catch (e) {
            // 清失败也继续：至少把本地这份清掉，别让用户卡在确认框里
            console.log('[OC] clearConfig 失败: ' + e);
          }
          localStorage.removeItem(LS_KEY);
          window.OCApp.toast(t('common.cleared'));
          // clearConfig 是异步的（丢进线程池）。留足时间再重载，否则重载时
          // Keystore 可能还没清完，配置又会被注入回来
          setTimeout(() => location.reload(), 1000);
        });
      }

      /* ---------- 诊断报告 ---------- */
      // 复制：WebView 里的 navigator.clipboard 要求安全上下文 + 用户手势，
      // appassets 的 https 源通常满足，但不是所有 ROM 的 WebView 都给；
      // execCommand 是兜底，两者都失败时明确告诉用户「手动全选复制」，
      // 而不是静默失败让用户以为已经复制了。
      function copyText(text) {
        if (navigator.clipboard && typeof navigator.clipboard.writeText === 'function') {
          return navigator.clipboard.writeText(text).then(function () { return true; })
            .catch(function () { return legacyCopy(text); });
        }
        return Promise.resolve(legacyCopy(text));
      }

      function legacyCopy(text) {
        try {
          const ta = document.querySelector('#diag-text') || document.createElement('textarea');
          if (!ta.parentNode) {
            ta.value = text;
            ta.setAttribute('readonly', '');
            // 屏幕外而不是 display:none：iOS/Android WebView 对不可见节点
            // 执行 select() 会静默失败
            ta.style.position = 'fixed';
            ta.style.left = '-9999px';
            document.body.appendChild(ta);
          }
          ta.select();
          ta.setSelectionRange(0, ta.value.length);
          const ok = document.execCommand('copy');
          if (!ta.parentNode || ta.id !== 'diag-text') document.body.removeChild(ta);
          return !!ok;
        } catch (e) {
          return false;
        }
      }

      const diagBtn = document.querySelector('[data-act="diagnostics"]');
      if (diagBtn) {
        diagBtn.addEventListener('click', async function () {
          if (ui.diagBusy) return;
          if (!window.OCApp || typeof window.OCApp.bridgeCall !== 'function') {
            window.OCApp.toast(t('error.bridgeUnavailable'));
            return;
          }
          ui.diagBusy = true;
          diagBtn.disabled = true;
          const original = diagBtn.textContent;
          diagBtn.textContent = tf('settings.diagGenerating', '生成中…');
          try {
            const r = await window.OCApp.bridgeCall('diagnostics', {}, 60000);
            // 原生只回 markdown + summary；这里只认 markdown，缺了就当失败
            if (!r || typeof r.markdown !== 'string' || !r.markdown) {
              throw new Error(tf('settings.diagEmpty', '原生没有返回报告内容'));
            }
            ui.diagText = r.markdown;
            ui.diagOpen = true;
            const box = document.querySelector('#diag-result');
            const ta = document.querySelector('#diag-text');
            if (box) box.style.display = 'block';
            if (ta) ta.value = ui.diagText;
            if (r.summary) window.OCApp.toast(String(r.summary));
          } catch (e) {
            window.OCApp.toast((e && e.message) || String(e));
          } finally {
            ui.diagBusy = false;
            diagBtn.disabled = false;
            diagBtn.textContent = original;
          }
        });
      }

      const diagCopy = document.querySelector('[data-act="diag-copy"]');
      if (diagCopy) {
        diagCopy.addEventListener('click', function () {
          const ta = document.querySelector('#diag-text');
          const text = (ta && ta.value) || ui.diagText || '';
          if (!text) return;
          copyText(text).then(function (ok) {
            if (ok) window.OCApp.toast(tf('settings.diagCopied', '已复制到剪贴板'));
            // 失败时把报告全选上，用户 Ctrl+C / 长按复制一下就行
            else {
              try { if (ta) { ta.focus(); ta.select(); } } catch (e) {}
              window.OCApp.toast(tf('settings.diagCopyFail', '自动复制失败，请手动全选复制'));
            }
          });
        });
      }

      const diagClose = document.querySelector('[data-act="diag-close"]');
      if (diagClose) {
        diagClose.addEventListener('click', function () {
          ui.diagOpen = false;
          const box = document.querySelector('#diag-result');
          if (box) box.style.display = 'none';
        });
      }

      /* ---------- 折叠分组 ---------- */
      // 只切 class / aria / inert，**不调 reload()** —— 整页重建会让过渡
      // 没有起点，动画必然失效，用户还会看到页面闪一下（设计文档 §3.3）。
      const heads = document.querySelectorAll('[data-act="toggle-group"]');
      for (let i = 0; i < heads.length; i++) {
        const head = heads[i];
        head.addEventListener('click', function () {
          toggleGroup(head.closest('section[data-group]'));
        });
      }

      // 收起动画结束后再补 .no-inert（老 WebView 的 visibility 兜底）。
      // 用 capture + 过滤属性名：grid-template-rows 的 transitionend 会冒泡到
      // section 上，而里面的 input 也可能冒出自己的 transitionend。
      document.querySelectorAll('section[data-group]').forEach(function (sec) {
        sec.addEventListener('transitionend', function (ev) {
          if (ev.target !== sec.querySelector('.group-body')) return;
          if (ev.propertyName !== 'grid-template-rows') return;
          if (sec.classList.contains('collapsed')) sec.classList.add('no-inert');
        });
      });

      // 默认态按配置完整度推导；用户切换过的组以 ui.groupState 为准。
      applyGroupStates();
    },

    destroy: function () {},
  };
})();
