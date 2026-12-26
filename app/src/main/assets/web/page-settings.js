/* 设置页 —— 路由器与 SSH 凭据 */
(function () {
  'use strict';

  const LS_KEY = 'oc_cfg_v1';

  // 密钥输入框的占位符。密钥不再回填明文（见 render 里的 secretSaved /
  // sshPassSaved），「这台已经存过密钥」这件事只能靠占位符表达。
  const PH_SECRET = 'LuCI → 服务 → OpenClash → 插件设置 → 外部控制';
  const PH_SSH_PASS = '路由器 root 密码';
  const PH_SAVED = '已保存，留空表示不修改';

  // i18n 取词。第一步只用于语言卡片自己的标题，本页其余文案还是硬编码中文
  // （第二步由另一个 agent 批量翻）。
  function t(key) {
    return window.OCApp && typeof window.OCApp.t === 'function' ? window.OCApp.t(key) : key;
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
    busy: false,
    // 故障自愈开关。favorites 用 -1 表示「还没从原生读到」，
    // 这时不能禁用复选框，否则状态回来之前用户会以为没收藏节点。
    failoverLoaded: false,
    failoverEnabled: false,
    failoverRunning: false,
    failoverFavorites: -1,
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

  // 开关下面的说明文字。分情况说清楚「为什么现在还不能自动切」，
  // 而不是只给一个开关让用户自己猜。
  function failoverHint() {
    if (!ui.failoverLoaded) return '正在读取状态…';
    if (ui.failoverFavorites === 0) {
      return '需要先收藏节点：在「代理」页点节点卡片上的星标收藏，至少有 1 个收藏才能自动切换。';
    }
    if (!ui.failoverRunning) {
      return '已保存。开启下面的「常驻通知」后才会生效 —— 自动切换跑在常驻通知服务里。';
    }
    if (ui.failoverEnabled) {
      return '已开启：每 30 秒探测一次当前节点，连续约 90 秒不可用就自动切到收藏的备用节点。';
    }
    return '已关闭：节点挂了不会自动切，需要手动切换。';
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
              ${isActive ? '<span style="font-size:11px;color:var(--green);flex-shrink:0">当前</span>' : ''}
            </div>
            <div style="font-size:11px;color:var(--muted);overflow:hidden;text-overflow:ellipsis;white-space:nowrap;margin-bottom:8px">${window.OCApp.esc(r.host)}:${window.OCApp.esc(r.port)}${r.favorites && r.favorites.length ? ' · ' + r.favorites.length + ' 个收藏' : ''}</div>
            <div style="display:flex;gap:6px">
              ${isActive ? '' : '<button class="btn ghost" style="margin:0;padding:6px 10px;font-size:12px;flex:1" data-act="switch-router" data-id="' + window.OCApp.esc(r.id) + '">切换</button>'}
              <button class="btn ghost" style="margin:0;padding:6px 10px;font-size:12px;flex:1" data-act="edit-router" data-id="${window.OCApp.esc(r.id)}">编辑</button>
              <button class="btn ghost" style="margin:0;padding:6px 10px;font-size:12px;flex:1;color:var(--red)" data-act="del-router" data-id="${window.OCApp.esc(r.id)}">删除</button>
            </div>
          </div>
        `;
      }).join('');

      // 配置迁移卡片。表单默认折叠，点开才出现 —— 设置页已经够长了。
      const backupCard = `
        <div class="card">
          <div style="font-weight:600;margin-bottom:4px">配置导入 / 导出</div>
          <div class="hint" style="margin-top:0">把全部路由器（含 Dashboard Secret 和 SSH 密码）加密导出成一个文件，换手机或重装后导回来。导出时设的密码就是导入时的钥匙。</div>
          <div style="display:flex;gap:6px;margin-top:10px">
            <button class="btn ghost" style="margin:0;flex:1" data-act="toggle-export">导出配置</button>
            <button class="btn ghost" style="margin:0;flex:1" data-act="toggle-import">导入配置</button>
          </div>
          ${ui.lastExportPath ? '<div class="hint">导出文件：<code>' + window.OCApp.esc(ui.lastExportPath) + '</code></div>' : ''}

          <div style="display:${ui.exportOpen ? 'block' : 'none'};margin-top:12px">
            <label>导出密码（至少 8 位）</label>
            <input id="f-export-pass" type="password" placeholder="至少 8 位，导入时要用" value="${window.OCApp.esc(ui.exportPassword)}" autocapitalize="none" autocorrect="off" spellcheck="false">
            <div class="hint" style="margin-top:6px">密码不保存在任何地方，忘了就解不开这个文件。</div>
            <button class="btn" data-act="do-export" style="margin-top:8px">生成加密文件</button>
          </div>

          <div style="display:${ui.importOpen ? 'block' : 'none'};margin-top:12px">
            <label>粘贴导出的 JSON</label>
            <textarea id="f-import-json" placeholder="把 oc-export-xxx.json 的内容整段粘贴到这里" style="min-height:130px;resize:vertical;font-family:monospace;font-size:12px;line-height:1.5">${window.OCApp.esc(ui.importText)}</textarea>
            <label>导出时用的密码</label>
            <input id="f-import-pass" type="password" placeholder="导出时设的密码" value="${window.OCApp.esc(ui.importPassword)}" autocapitalize="none" autocorrect="off" spellcheck="false">
            <button class="btn" data-act="do-import" style="margin-top:8px">导入</button>
          </div>
        </div>
      `;

      // 故障自愈卡片。放在「常驻通知」和「帮助」之间：它依赖常驻通知服务，
      // 挨着放用户一眼能看出两者的关系。
      const failoverCard = `
        <div class="card">
          <div style="font-weight:600;margin-bottom:4px">节点故障自愈</div>
          <div class="hint" style="margin-top:0">当前节点连续不可用时，自动切到收藏的备用节点，并在通知栏告诉你。默认关闭。</div>
          <label style="display:flex;align-items:center;justify-content:space-between;gap:10px;margin-top:12px;font-size:15px">
            <span>自动切换到备用节点</span>
            <input id="f-failover" type="checkbox" style="width:22px;height:22px;flex-shrink:0"${ui.failoverEnabled ? ' checked' : ''}${ui.failoverFavorites === 0 ? ' disabled' : ''}>
          </label>
          <div class="hint" id="failover-hint" style="margin-top:8px">${window.OCApp.esc(failoverHint())}</div>
        </div>
      `;

      // 语言卡片。放在「帮助」前面：都是「App 本身的行为」而不是「路由器配置」。
      const curLang = window.OCApp.currentLang ? window.OCApp.currentLang() : 'zh-CN';
      const langCard = `
        <div class="card">
          <div style="font-weight:600;margin-bottom:8px">${t('settings.language')}</div>
          <select id="f-lang" style="width:100%;padding:12px;border-radius:10px;border:1px solid var(--line);background:var(--card2);color:var(--text);font-size:15px">
            <option value="zh-CN"${curLang === 'zh-CN' ? ' selected' : ''}>简体中文</option>
            <option value="en"${curLang === 'en' ? ' selected' : ''}>English</option>
          </select>
        </div>
      `;

      // 外观卡片（主题 + 按钮风格）。
      //
      // 文案硬编码中文、没走 t()：i18n 的 key 表在 i18n.js 里，那个文件本轮明确
      // 不在改动范围内。等批量翻译那步做完，把这几个字符串换成 t('settings.appearance')
      // 之类即可，结构不用动。
      //
      // 用分段选择器而不是 <select>：三四个选项用下拉要点两次，分段选择器一次到位，
      // 而且当前项一直可见 —— 设置项和它的当前值应该待在同一屏（AOSP 设置指南）。
      const curTheme = window.OCApp.theme ? window.OCApp.theme() : 'dark';
      const curBtnStyle = window.OCApp.btnStyle ? window.OCApp.btnStyle() : 'filled';
      const THEME_OPTS = [['dark', '深色'], ['amoled', '纯黑'], ['soft', '柔和']];
      const BTN_OPTS = [['filled', '填充'], ['outlined', '描边'], ['soft', '柔和'], ['ghost', '幽灵']];
      function segRow(attr, opts, cur) {
        return '<div class="seg">' + opts.map(function (o) {
          return '<button type="button" ' + attr + '="' + o[0] + '"' +
            (o[0] === cur ? ' class="on"' : '') + '>' + o[1] + '</button>';
        }).join('') + '</div>';
      }
      const appearanceCard = `
        <div class="card">
          <div style="font-weight:600;margin-bottom:4px">外观</div>
          <div class="hint" style="margin-top:0">换主题和按钮风格立刻生效，退出 App 后保持。</div>
          <label>主题</label>
          ${segRow('data-theme-opt', THEME_OPTS, curTheme)}
          <label>按钮风格</label>
          ${segRow('data-btn-style-opt', BTN_OPTS, curBtnStyle)}
        </div>
      `;

      return `
        <div class="card">
          <div style="font-weight:600;margin-bottom:8px">路由器</div>
          ${routerList || '<div class="hint" style="margin:0 0 8px">还没有添加路由器</div>'}
          <button class="btn ghost" data-act="add-router" style="margin-top:4px">+ 添加路由器</button>
        </div>

        ${backupCard}

        ${failoverCard}

        ${langCard}

        ${appearanceCard}

        <div class="card">
          <div style="font-weight:600;margin-bottom:8px">帮助</div>
          <div class="hint" style="margin:0 0 10px">第一次用？重新走一遍三步引导。</div>
          <button class="btn ghost" data-act="restart-onboarding">重新查看引导</button>
        </div>

        <div class="card">
          <label>后端类型</label>
          <select id="f-backend" style="width:100%;padding:12px;border-radius:10px;border:1px solid var(--line);background:var(--card2);color:var(--text);font-size:15px">
            <option value="mihomo">Mihomo / Clash Meta（OpenClash / PassWall）</option>
            <option value="singbox" disabled>sing-box（未实现）</option>
            <option value="adguard" disabled>AdGuard Home（未实现）</option>
          </select>
          <div class="hint" style="margin-top:6px">目前只支持 mihomo 内核。其他后端会在后续版本加入。</div>
          <label>路由器名称</label>
          <input id="f-name" placeholder="比如「家里」「公司」（可留空）" value="">
          <label>Mihomo API 地址</label>
          <input id="f-host" placeholder="192.168.1.1" value="${window.OCApp.esc(c.host || '')}" inputmode="url" autocapitalize="none" spellcheck="false">
          <label>端口</label>
          <input id="f-port" placeholder="9090" value="${window.OCApp.esc(c.port || '9090')}" inputmode="numeric">
          <label>Dashboard Secret</label>
          <input id="f-secret" placeholder="${secretSaved ? PH_SAVED : PH_SECRET}" value="" autocapitalize="none" autocorrect="off" spellcheck="false">
        </div>

        <div class="card">
          <div style="font-weight:600;margin-bottom:4px">SSH（订阅管理需要）</div>
          <div class="hint" style="margin-top:0">用于更新订阅、切换配置。不开这个功能可以不填。</div>
          <label>用户名</label>
          <input id="f-sshuser" placeholder="root" value="${window.OCApp.esc(c.sshUser || 'root')}" autocapitalize="none">
          <label>端口</label>
          <input id="f-sshport" placeholder="22" value="${window.OCApp.esc(c.sshPort || '22')}" inputmode="numeric">
          <label>密码</label>
          <input id="f-sshpass" type="password" placeholder="${sshPassSaved ? PH_SAVED : PH_SSH_PASS}" value="" autocapitalize="none" autocomplete="off">
        </div>

        <div class="card">
          <div style="font-weight:600;margin-bottom:4px">常驻通知</div>
          <div class="hint" style="margin-top:0">在通知栏显示当前节点和实时速度，可以直接切节点。</div>
          <button class="btn ghost" data-act="start-monitor" style="margin-top:10px">开启常驻通知</button>
          <button class="btn ghost" data-act="stop-monitor">关闭常驻通知</button>
        </div>

        <button class="btn" data-act="save">保存到当前路由器</button>
        ${window.OCApp.cfg ? '<button class="btn ghost" data-act="test">测试连接</button>' : ''}
        ${window.OCApp.cfg ? '<button class="btn ghost" data-act="clear">清除全部配置</button>' : ''}

        <div class="hint">
          Dashboard Secret 位置：LuCI → <code>服务</code> → <code>OpenClash</code> → <code>插件设置</code> → <code>外部控制</code> 标签页
          （英文界面叫 Dashboard Settings）。<br><br>
          密钥等同于密码，请勿泄露。本 App 的配置存在本机，不上传任何地方。
        </div>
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
          if (!host) { window.OCApp.toast('请填写路由器地址'); return; }
          // 定「这次保存改的是哪台」，而且要在写任何数据之前定下来。
          // 编辑某台路由器 → 目标是它；否则（新建 / 直接改表单）→ 激活的那台。
          let target = null;
          if (editingId) {
            target = (window.OCApp.routers() || []).find(function (r) { return r.id === editingId; }) || null;
            if (!target) {
              // 正在编辑的那台不见了（比如刚被删掉）。这里绝不能退回
              // activeRouter() —— 那等于把表单里的内容写进另一台路由器，
              // 正是这个 bug 要修的行为。宁可让用户重来一次。
              window.OCApp.toast('正在编辑的路由器已不存在，请重新选择', 4000);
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
              name: typedName || (target && target.name) || '默认',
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
              window.OCApp.toast('请填写路由器地址');
              return;
            }
            await window.OCApp.bridgeCall('saveProfile', { profile: profile });
            await window.OCApp.refreshRouters();
          } catch (e) {
            window.OCApp.toast('保存失败: ' + e.message, 3000);
            return;
          }
          // 这次编辑已经落盘，编辑态收尾。失败时（上面 catch 已 return）
          // 故意不清：重试还要打向同一台。
          editingId = null;
          window.OCApp.toast('已保存');
          window.OCApp.setView('proxy');
        });
      }

      const test = document.querySelector('[data-act="test"]');
      if (test) {
        test.addEventListener('click', async () => {
          test.disabled = true;
          try {
            const v = await window.OCApp.api('/version');
            window.OCApp.toast('API 正常 · mihomo ' + ((v && v.version) || '?'));
          } catch (e) {
            window.OCApp.toast('API 失败: ' + e.message, 3000);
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
            window.OCApp.toast('引导模块未加载');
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
        for (let i = 0; i < nodes.length; i++) {
          const btn = nodes[i];
          btn.addEventListener('click', () => {
            const v = btn.getAttribute(attr);
            if (typeof setter === 'function') setter(v);
            for (let j = 0; j < nodes.length; j++) {
              nodes[j].classList.toggle('on', nodes[j] === btn);
            }
          });
        }
      }
      bindSeg('data-theme-opt', window.OCApp.setTheme);
      bindSeg('data-btn-style-opt', window.OCApp.setBtnStyle);

      // 路由器管理
      // 「添加路由器」只进入新建状态，填完点保存才落盘。
      // 以前这里会立刻创建一条空记录，误点就留下垃圾数据（地址为空的路由器删都删不掉）。
      let creatingNew = false;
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
          setPh('#f-secret', PH_SECRET);
          set('#f-sshuser', 'root');
          set('#f-sshport', '22');
          set('#f-sshpass', '');
          setPh('#f-sshpass', PH_SSH_PASS);
          window.OCApp.toast('填写地址和密钥后点保存');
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
            window.OCApp.toast('已切换路由器');
            window.OCApp.reload();
          } catch (e) { window.OCApp.toast('切换失败: ' + e.message); }
        });
      });

      document.querySelectorAll('[data-act="del-router"]').forEach((el) => {
        el.addEventListener('click', async () => {
          if (!confirm('删除这台路由器的配置？')) return;
          try {
            await window.OCApp.bridgeCall('deleteProfile', { id: el.getAttribute('data-id') });
            await window.OCApp.refreshRouters();
            window.OCApp.toast('已删除');
            window.OCApp.reload();
          } catch (e) { window.OCApp.toast('删除失败: ' + e.message); }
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
          if (sec) { sec.value = ''; sec.placeholder = r.hasSecret ? PH_SAVED : PH_SECRET; }
          const su = document.querySelector('#f-sshuser'); if (su) su.value = r.sshUser || 'root';
          const sp = document.querySelector('#f-sshport'); if (sp) sp.value = r.sshPort || '22';
          const sw = document.querySelector('#f-sshpass');
          if (sw) { sw.value = ''; sw.placeholder = r.hasSshPassword ? PH_SAVED : PH_SSH_PASS; }
          const nm = document.querySelector('#f-name');
          if (nm) nm.value = r.name || '';
          const bk = document.querySelector('#f-backend');
          if (bk) bk.value = r.backend || 'mihomo';
          window.OCApp.toast('已载入「' + (r.displayName || r.name || r.host) + '」，改完点保存');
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
          if (password.length < 8) { window.OCApp.toast('密码至少 8 位', 3000); return; }
          if (ui.busy) return;
          ui.busy = true;
          doExport.disabled = true;
          try {
            const r = await window.OCApp.bridgeCall('exportConfig', { password: password });
            ui.lastExportPath = (r && r.path) || '';
            ui.exportPassword = '';
            ui.exportOpen = false;
            // 路径要让用户看得见、找得着：toast 显示 6 秒，同时留在页面上
            window.OCApp.toast('已导出到 ' + (ui.lastExportPath || '文件'), 6000);
            redraw();
          } catch (e) {
            window.OCApp.toast('导出失败: ' + e.message, 4000);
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
          if (!json) { window.OCApp.toast('请先粘贴导出的 JSON', 3000); return; }
          if (!password) { window.OCApp.toast('请输入导出时用的密码', 3000); return; }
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
              window.OCApp.toast('导入了 ' + n + ' 台路由器' + (skipped ? '（跳过 ' + skipped + ' 条无效记录）' : ''), 3500);
            } else {
              window.OCApp.toast('文件里没有可导入的路由器', 3500);
            }
          } catch (e) {
            // 密码错误 / 格式不对都从这里冒出来，原生给的是中文原因
            window.OCApp.toast('导入失败: ' + e.message, 5000);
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
              window.OCApp.toast('已开启常驻通知');
            } else {
              window.OCApp.toast('当前环境不支持');
            }
          } catch (e) { window.OCApp.toast('开启失败: ' + e.message); }
        });
      }

      const stopMon = document.querySelector('[data-act="stop-monitor"]');
      if (stopMon) {
        stopMon.addEventListener('click', () => {
          try {
            if (window.OCBridge && window.OCBridge.stopMonitor) {
              window.OCBridge.stopMonitor();
              window.OCApp.toast('已关闭');
            }
          } catch (e) { window.OCApp.toast('关闭失败: ' + e.message); }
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
              window.OCApp.toast('已关闭自动切换');
            } else if (ui.failoverRunning) {
              window.OCApp.toast('已开启自动切换');
            } else {
              // 服务没跑：偏好存下来了，但守卫不会启动。必须说清楚，
              // 否则用户以为开了、实际上节点挂了也没人管。
              window.OCApp.toast('已保存，开启常驻通知后生效', 4000);
            }
          } catch (e) {
            // 失败要回滚勾选，不然 UI 显示已开、实际没开
            failoverBox.checked = !want;
            window.OCApp.toast('设置失败: ' + e.message, 3000);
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

      const clear = document.querySelector('[data-act="clear"]');
      if (clear) {
        clear.addEventListener('click', () => {
          if (!confirm('确定清除全部配置？')) return;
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
          window.OCApp.toast('已清除');
          // clearConfig 是异步的（丢进线程池）。留足时间再重载，否则重载时
          // Keystore 可能还没清完，配置又会被注入回来
          setTimeout(() => location.reload(), 1000);
        });
      }
    },

    destroy: function () {},
  };
})();
