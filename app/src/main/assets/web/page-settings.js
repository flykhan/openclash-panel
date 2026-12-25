/* 设置页 —— 路由器与 SSH 凭据 */
(function () {
  'use strict';

  const LS_KEY = 'oc_cfg_v1';

  window.PageSettings = {
    render: function () {
      const c = window.OCApp.cfg || {};
      return `
        <div class="card">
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

        <button class="btn" data-act="save">保存</button>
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
        save.addEventListener('click', () => {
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
