/* 设置页 —— 路由器与 SSH 凭据 */
(function () {
  'use strict';

  const LS_KEY = 'oc_cfg_v1';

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
  };

  window.PageSettings = {
    render: function () {
      const c = window.OCApp.cfg || {};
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

      return `
        <div class="card">
          <div style="font-weight:600;margin-bottom:8px">路由器</div>
          ${routerList || '<div class="hint" style="margin:0 0 8px">还没有添加路由器</div>'}
          <button class="btn ghost" data-act="add-router" style="margin-top:4px">+ 添加路由器</button>
        </div>

        ${backupCard}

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
          <input id="f-secret" placeholder="LuCI → 服务 → OpenClash → 插件设置 → 外部控制" value="${window.OCApp.esc(c.secret || '')}" autocapitalize="none" spellcheck="false">
        </div>

        <div class="card">
          <div style="font-weight:600;margin-bottom:4px">SSH（订阅管理需要）</div>
          <div class="hint" style="margin-top:0">用于更新订阅、切换配置。不开这个功能可以不填。</div>
          <label>用户名</label>
          <input id="f-sshuser" placeholder="root" value="${window.OCApp.esc(c.sshUser || 'root')}" autocapitalize="none">
          <label>端口</label>
          <input id="f-sshport" placeholder="22" value="${window.OCApp.esc(c.sshPort || '22')}" inputmode="numeric">
          <label>密码</label>
          <input id="f-sshpass" type="password" placeholder="路由器 root 密码" value="${window.OCApp.esc(c.sshPassword || '')}" autocapitalize="none">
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
          // 合并而不是整体替换，避免把没填的字段冲掉
          const next = Object.assign({}, window.OCApp.cfg || {}, {
            host: host, port: port, secret: secret,
            sshUser: sshUser, sshPort: sshPort,
          });
          // 密码留空表示不修改
          if (sshPassword !== '') next.sshPassword = sshPassword;
          window.OCApp.saveCfg(next);
          // 存到当前激活的路由器（Keystore 加密）；没有路由器就新建一台
          try {
            const active = window.OCApp.activeRouter ? window.OCApp.activeRouter() : null;
            const nameInput = document.querySelector('#f-name');
            const typedName = nameInput ? nameInput.value.trim() : '';
            const backendInput = document.querySelector('#f-backend');
            const backend = backendInput ? backendInput.value : 'mihomo';
            const profile = Object.assign({}, active || {}, {
              name: typedName || (active && active.name) || '默认',
              backend: backend,
              host: next.host, port: next.port, apiSecret: next.secret,
              sshUser: next.sshUser, sshPort: next.sshPort, sshPassword: next.sshPassword
            });
            // 新建状态下不继承当前激活路由器的 id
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

      // 路由器管理
      // 「添加路由器」只进入新建状态，填完点保存才落盘。
      // 以前这里会立刻创建一条空记录，误点就留下垃圾数据（地址为空的路由器删都删不掉）。
      let creatingNew = false;
      const addRouter = document.querySelector('[data-act="add-router"]');
      if (addRouter) {
        addRouter.addEventListener('click', () => {
          creatingNew = true;
          const set = (id, v) => { const el = document.querySelector(id); if (el) el.value = v; };
          set('#f-name', '');
          set('#f-host', '');
          set('#f-port', '9090');
          set('#f-secret', '');
          set('#f-sshuser', 'root');
          set('#f-sshport', '22');
          set('#f-sshpass', '');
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
          const id = el.getAttribute('data-id');
          const r = (window.OCApp.routers() || []).find(function (x) { return x.id === id; });
          if (!r) return;
          const h = document.querySelector('#f-host'); if (h) h.value = r.host || '';
          const pt = document.querySelector('#f-port'); if (pt) pt.value = r.port || '9090';
          const sec = document.querySelector('#f-secret'); if (sec) sec.value = r.apiSecret || '';
          const su = document.querySelector('#f-sshuser'); if (su) su.value = r.sshUser || 'root';
          const sp = document.querySelector('#f-sshport'); if (sp) sp.value = r.sshPort || '22';
          const sw = document.querySelector('#f-sshpass'); if (sw) sw.value = r.sshPassword || '';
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

      const clear = document.querySelector('[data-act="clear"]');
      if (clear) {
        clear.addEventListener('click', () => {
          if (!confirm('确定清除全部配置？')) return;
          localStorage.removeItem(LS_KEY);
          window.OCApp.toast('已清除');
          setTimeout(() => location.reload(), 600);
        });
      }
    },

    destroy: function () {},
  };
})();
