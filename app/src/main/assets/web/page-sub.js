/* ============================================================================
 * OC 面板 —— 订阅管理页 (page-sub.js)
 *
 * 依赖宿主全局对象：
 *   window.OCApp = { cfg, api, ssh, toast, esc }
 *
 * 导出：
 *   window.PageSub = { render(): string, bind(): void, destroy(): void }
 *
 * 说明：
 *   - 订阅 / 配置相关功能 9090 API 不提供，全部走 SSH 执行命令。
 *   - 页面自身负责异步刷新（paint() 重写内部 DOM），不依赖宿主重新 render。
 * ========================================================================== */
(function () {
  'use strict';

  var LS_KEY = 'oc_cfg_v1';
  var T_SSH = 60000;              // 长命令超时
  var T_FETCH = 15000;            // 原生 fetch 超时
  var T_UPDATE_COOLDOWN = 15000;  // 触发更新后的按钮冷却
  var T_SWITCH_COOLDOWN = 20000;  // 切换配置后的按钮冷却
  var MASK_LEN = 40;              // 订阅地址脱敏保留长度
  var DEFAULT_UA = 'clash-verge/v1.5.1';   // 新增订阅时的默认 User-Agent
  var NAME_RE = /^[A-Za-z0-9_-]{1,32}$/;   // 订阅名：同时是 UCI 选项值和下载后的文件名

  /* ---------- 页面状态 ---------- */
  var state = {
    root: null,
    domAc: null,        // 事件监听用的 AbortController
    pending: [],        // 在途 fetch 的 AbortController
    timers: [],
    dead: false,        // destroy 后置真，阻止异步回调继续画界面
    autoLoadDone: false,
    loading: false,
    showSsh: false,     // 已有凭据时是否强制显示修改表单
    subs: [],
    configs: [],
    currentPath: '',
    busy: {},           // 'upd:0' / 'usage:0' / 'sw:0' -> true
    usage: {},          // 数组下标 -> { loading, text }
    subErr: '',
    cfgErr: '',

    /* 订阅增删改 */
    creating: false,    // 「新增订阅」表单是否展开
    editing: null,      // 正在编辑的订阅在 state.subs 里的下标（null = 没在编辑）
    form: blankForm(),  // 表单草稿：paint() 重写 DOM 后靠它恢复输入
    saving: false,      // 表单提交中（禁用按钮，防重复提交）
    deleting: null,     // 正在删除的订阅下标
    confirmDel: null    // 原生 confirm 弹不出来时，退化成卡片内二次确认
  };

  /* ========================================================================
   * 宿主桥接（带兜底，宿主没就绪时也不至于白屏）
   * ====================================================================== */

  function ocApp() {
    return (typeof window !== 'undefined' && window.OCApp) ? window.OCApp : null;
  }

  function cfg() {
    var oc = ocApp();
    return (oc && oc.cfg) ? oc.cfg : null;
  }

  function hasSsh() {
    var c = cfg();
    return !!(c && c.sshPassword);
  }

  function esc(s) {
    var oc = ocApp();
    if (oc && typeof oc.esc === 'function') {
      try { return oc.esc(s == null ? '' : s); } catch (e) { /* 落到本地实现 */ }
    }
    return String(s == null ? '' : s).replace(/[&<>"']/g, function (c) {
      return { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' }[c];
    });
  }

  function toast(msg, ms) {
    var oc = ocApp();
    if (oc && typeof oc.toast === 'function') {
      try { oc.toast(msg, ms); return; } catch (e) { /* 落到 console */ }
    }
    try { console.warn('[page-sub] ' + msg); } catch (e) { /* ignore */ }
  }

  function ssh(cmd, timeoutMs) {
    var oc = ocApp();
    if (!oc || typeof oc.ssh !== 'function') {
      return Promise.reject(new Error('宿主桥未就绪（缺少 OCApp.ssh）'));
    }
    return Promise.resolve(oc.ssh(cmd, timeoutMs || T_SSH)).then(function (r) {
      if (!r || typeof r !== 'object') throw new Error('SSH 无返回');
      return r;
    });
  }

  function errText(e) {
    if (!e) return '未知错误';
    return e.message ? String(e.message) : String(e);
  }

  /* ========================================================================
   * 小工具
   * ====================================================================== */

  // shell 单引号安全包裹
  function shq(s) {
    return "'" + String(s == null ? '' : s).replace(/'/g, "'\\''") + "'";
  }

  function blankForm() {
    return { name: '', address: '', ua: DEFAULT_UA, enabled: true, autoUpdate: false };
  }

  // 去掉 uci show 输出里的引号包裹
  function unquote(v) {
    v = String(v == null ? '' : v).trim();
    if (v.length >= 2) {
      var q = v.charAt(0);
      if ((q === "'" || q === '"') && v.charAt(v.length - 1) === q) {
        var inner = v.slice(1, -1);
        if (q === "'") inner = inner.replace(/'\\''/g, "'");
        return inner;
      }
    }
    return v;
  }

  function truthy(v) {
    v = String(v == null ? '' : v).trim().toLowerCase();
    return v === '1' || v === 'true' || v === 'on' || v === 'yes' || v === 'enabled';
  }

  function triState(v) {
    var s = String(v == null ? '' : v).trim();
    if (s === '') return null;
    return truthy(s);
  }

  function maskUrl(u) {
    var s = String(u == null ? '' : u);
    if (!s) return '（空地址）';
    return s.length > MASK_LEN ? s.slice(0, MASK_LEN) + '...' : s;
  }

  function baseName(p) {
    return String(p == null ? '' : p).replace(/^.*\//, '');
  }

  function fmtBytes(n) {
    n = Number(n);
    if (!isFinite(n) || n <= 0) return '0 B';
    var GB = 1024 * 1024 * 1024;
    var MB = 1024 * 1024;
    var KB = 1024;
    if (n >= GB) return (n / GB).toFixed(2) + ' GB';
    if (n >= MB) return (n / MB).toFixed(1) + ' MB';
    if (n >= KB) return (n / KB).toFixed(1) + ' KB';
    return Math.round(n) + ' B';
  }

  function pad2(x) {
    return x < 10 ? '0' + x : '' + x;
  }

  function fmtDate(ts) {
    var n = Number(ts);
    if (!isFinite(n) || n <= 0) return '';
    var d = new Date(n * 1000);
    if (isNaN(d.getTime())) return '';
    return d.getFullYear() + '-' + pad2(d.getMonth() + 1) + '-' + pad2(d.getDate());
  }

  function badge(text, on) {
    var color = on ? '#22c55e' : '#8a8aa0';
    var bg = on ? 'rgba(34,197,94,.12)' : 'rgba(255,255,255,.04)';
    var bd = on ? 'rgba(34,197,94,.45)' : '#26263a';
    return '<span style="font-size:11px;line-height:1.7;padding:2px 8px;border-radius:999px;' +
      'border:1px solid ' + bd + ';color:' + color + ';background:' + bg + '">' +
      esc(text) + '</span>';
  }

  function later(fn, ms) {
    var id = setTimeout(function () {
      state.timers = state.timers.filter(function (x) { return x !== id; });
      if (state.dead) return;
      fn();
    }, ms);
    state.timers.push(id);
    return id;
  }

  function clearTimers() {
    state.timers.forEach(function (id) { clearTimeout(id); });
    state.timers = [];
  }

  /* ========================================================================
   * 解析
   * ====================================================================== */

  // 段头行：openclash.cfg7k2m=config_subscribe（命名段）
  //          或 openclash.@config_subscribe[0]=config_subscribe（匿名段）
  var SUB_SEC_RE = /^openclash\.([^\s=]+)=config_subscribe\s*$/;
  // 选项行：openclash.<段名>.<选项>='值'，段名部分不含点和等号
  var SUB_OPT_RE = /^openclash\.([^\s=.]+)\.(name|address|enabled|auto_update|sub_ua|sub_convert)=(.*)$/;

  // uci show 输出 -> [{ sec, idx, path, name, nameRaw, address, enabled, autoUpdate, subUa }]
  //   sec  —— UCI 段名（cfg7k2m 或 @config_subscribe[0]），增删改都用它定位
  //   idx  —— 段在 config_subscribe 里的序号（兼容老的 @config_subscribe[idx] 写法）
  function parseSubs(out) {
    var map = {};
    var order = [];
    var seq = 0;
    String(out || '').split('\n').forEach(function (raw) {
      var line = raw.trim();
      if (!line) return;
      var sm = SUB_SEC_RE.exec(line);
      if (sm) {
        var sec = sm[1];
        if (!map[sec]) {
          map[sec] = {
            sec: sec,
            idx: seq,
            name: '', nameRaw: '', address: '',
            enabled: '', auto_update: '', sub_ua: ''
          };
          seq += 1;
          order.push(sec);
        }
        return;
      }
      var om = SUB_OPT_RE.exec(line);
      if (!om) return;
      var o = map[om[1]];
      if (!o) return;   // 不属于订阅段的行（如 openclash.config.config_path）
      o[om[2]] = unquote(om[3]);
    });
    return order.map(function (sec, i) {
      var o = map[sec];
      return {
        sec: o.sec,
        idx: o.idx,
        path: 'openclash.' + o.sec,
        name: o.name || ('订阅 ' + (i + 1)),
        nameRaw: o.name,
        address: o.address,
        enabled: triState(o.enabled),
        autoUpdate: triState(o.auto_update),
        subUa: o.sub_ua
      };
    });
  }

  // ls + uci 输出 -> { files: [{path,file}], current }
  function parseConfigs(out) {
    var text = String(out || '');
    var parts = text.split('---CURRENT---');
    var head = parts[0] || '';
    var tail = parts.length > 1 ? parts.slice(1).join('---CURRENT---') : '';
    var seen = {};
    var files = [];
    head.split('\n').forEach(function (raw) {
      var p = raw.trim();
      if (!p) return;
      if (!/\.ya?ml$/i.test(p)) return;
      if (seen[p]) return;
      seen[p] = true;
      files.push({ path: p, file: baseName(p) });
    });
    files.sort(function (a, b) {
      return a.file.localeCompare(b.file, 'zh-CN');
    });
    var current = '';
    tail.split('\n').forEach(function (raw) {
      if (current) return;
      var p = raw.trim();
      if (p) current = p;
    });
    return { files: files, current: current };
  }

  function isCurrent(f) {
    var cur = state.currentPath || '';
    if (!cur) return false;
    return cur === f.path || baseName(cur) === f.file;
  }

  // 从响应头文本里抠出 Subscription-Userinfo
  function parseUserinfo(text) {
    if (!text) return null;
    var m = /subscription-userinfo\s*:\s*([^\r\n]+)/i.exec(String(text));
    if (!m) return null;
    var kv = {};
    m[1].split(';').forEach(function (part) {
      var i = part.indexOf('=');
      if (i < 0) return;
      var k = part.slice(0, i).trim().toLowerCase();
      var v = part.slice(i + 1).trim();
      if (k) kv[k] = v;
    });
    return Object.keys(kv).length ? kv : null;
  }

  function usageText(kv) {
    var upload = Number(kv.upload || 0) || 0;
    var download = Number(kv.download || 0) || 0;
    var total = Number(kv.total || 0) || 0;
    var expire = Number(kv.expire || 0) || 0;
    var used = upload + download;
    var out = [];

    if (total > 0) {
      var pct = Math.min(100, (used / total) * 100);
      out.push('已用 ' + fmtBytes(used) + ' / ' + fmtBytes(total) + '（' + pct.toFixed(1) + '%）');
    } else {
      out.push('已用 ' + fmtBytes(used) + '（套餐未标总量）');
    }

    if (expire > 0) {
      var d = fmtDate(expire);
      var days = Math.ceil((expire * 1000 - Date.now()) / 86400000);
      var tail = '到期 ' + d;
      if (days < 0) tail += '（已过期）';
      else if (days <= 30) tail += '（剩 ' + days + ' 天）';
      out.push(tail);
    } else {
      out.push('无到期时间');
    }
    return out.join(' · ');
  }

  /* ========================================================================
   * 取用量：先试原生 fetch，被 CORS 拦掉就用 SSH 里的 curl / wget 兜底
   * ====================================================================== */

  function trackAc(ac) {
    if (ac) state.pending.push(ac);
    return ac;
  }

  function untrackAc(ac) {
    if (!ac) return;
    state.pending = state.pending.filter(function (x) { return x !== ac; });
  }

  // => Promise<{ ok: boolean, info: string|null }>
  //    ok=false 表示请求本身失败（可以换通道重试）
  //    ok=true  info=null 表示请求成功但响应头里没有 Subscription-Userinfo
  function nativeFetchInfo(url, ua) {
    if (typeof fetch !== 'function') return Promise.resolve({ ok: false, info: null });
    var ac = null;
    try {
      if (typeof AbortController === 'function') ac = trackAc(new AbortController());
    } catch (e) { ac = null; }

    var headers = {};
    // 注意：User-Agent 属于 forbidden header，WebView 会静默丢弃这一项；
    // 这里仍然设置，是为了在允许自定义头的宿主里能生效。
    if (ua) headers['User-Agent'] = ua;

    var timer = setTimeout(function () {
      try { if (ac) ac.abort(); } catch (e) { /* ignore */ }
    }, T_FETCH);

    return fetch(url, {
      method: 'GET',
      headers: headers,
      credentials: 'omit',
      redirect: 'follow',
      cache: 'no-store',
      signal: ac ? ac.signal : undefined
    }).then(function (res) {
      clearTimeout(timer);
      untrackAc(ac);
      var info = null;
      try {
        info = res.headers.get('subscription-userinfo') ||
               res.headers.get('Subscription-Userinfo');
      } catch (e) { info = null; }
      return { ok: true, info: info || null };
    }).catch(function () {
      clearTimeout(timer);
      untrackAc(ac);
      return { ok: false, info: null };
    });
  }

  // => Promise<{ ok, info, err }>
  function sshFetchInfo(url, ua) {
    var u = shq(url);
    // 没有 UA 时不要发空 UA 头，有些机场会直接拒
    var a = ua ? ('-A ' + shq(ua) + ' ') : '';
    var cmd =
      '(command -v curl >/dev/null 2>&1 && ' +
        'curl -sS -L --max-time 25 ' + a + '-D - -o /dev/null ' + u + ' 2>/dev/null' +
      ') || (' +
        'wget -q -S --spider -T 25 ' + (ua ? ('-U ' + shq(ua) + ' ') : '') + u + ' 2>&1 >/dev/null' +
      ')';

    return ssh(cmd, T_SSH).then(function (r) {
      var text = String(r.out || '') + '\n' + String(r.err || '');
      var kv = parseUserinfo(text);
      if (kv) return { ok: true, info: kv, err: '' };
      if (/subscription-userinfo/i.test(text)) return { ok: true, info: null, err: '' };
      var e = String(r.err || '').trim() || String(r.out || '').trim();
      return { ok: false, info: null, err: e ? e.slice(0, 160) : ('命令退出码 ' + r.code) };
    }).catch(function (e) {
      return { ok: false, info: null, err: errText(e) };
    });
  }

  function fetchUsage(url, ua) {
    return nativeFetchInfo(url, ua).then(function (r) {
      if (r.ok) return r;
      return sshFetchInfo(url, ua);
    });
  }

  /* ========================================================================
   * 数据加载
   * ====================================================================== */

  // 只取 config_subscribe 段：段头行 + 属于该段的选项行。
  // 用 awk 按段名前缀过滤，不会把 openclash.config.config_path、config_rule.name 之类混进来；
  // 段头行也保留下来，才能拿到 cfgXXXX 段名（增删改要用）。
  // awk 万一不可用就退回全量 uci show —— parseSubs 自己会按段类型挑，结果一样。
  var CMD_SUBS =
    'uci show openclash 2>/dev/null' +
    ' | awk -F= \'/config_subscribe$/{ sec=$1; print; next }' +
    ' sec != "" && index($1, sec ".") == 1 { print }\' || uci show openclash';

  var CMD_CONFIGS =
    "ls -1 /etc/openclash/config/*.yaml 2>/dev/null; echo '---CURRENT---'; uci -q get openclash.config.config_path";

  function loadSubsSafe() {
    return ssh(CMD_SUBS, T_SSH).then(function (r) {
      var subs = parseSubs(r.out);
      if (!subs.length) {
        var e = String(r.err || '').trim();
        if (e) return { ok: false, err: e.slice(0, 160) };
      }
      return { ok: true, data: subs };
    }).catch(function (e) {
      return { ok: false, err: errText(e) };
    });
  }

  function loadConfigsSafe() {
    return ssh(CMD_CONFIGS, T_SSH).then(function (r) {
      return { ok: true, data: parseConfigs(r.out) };
    }).catch(function (e) {
      return { ok: false, err: errText(e) };
    });
  }

  function loadAll() {
    if (state.dead || state.loading) return Promise.resolve();
    if (!hasSsh()) { paint(); return Promise.resolve(); }

    state.loading = true;
    state.subErr = '';
    state.cfgErr = '';
    paint();

    return Promise.all([loadSubsSafe(), loadConfigsSafe()]).then(function (rs) {
      if (state.dead) return;
      var errs = [];

      if (rs[0].ok) {
        // 刷新后数组下标会变，正在编辑的那条按段名重新对一下
        var editingSec = (state.editing !== null && state.subs[state.editing])
          ? state.subs[state.editing].sec : '';
        state.subs = rs[0].data;
        state.usage = {};
        if (state.editing !== null) {
          var ni = -1;
          if (editingSec) {
            state.subs.forEach(function (s, k) {
              if (ni < 0 && s.sec === editingSec) ni = k;
            });
          }
          state.editing = ni;
          if (ni < 0) state.form = blankForm();
        }
        state.confirmDel = null;
      } else {
        state.subErr = rs[0].err;
        errs.push('订阅列表：' + rs[0].err);
      }

      if (rs[1].ok) {
        state.configs = rs[1].data.files;
        state.currentPath = rs[1].data.current;
      } else {
        state.cfgErr = rs[1].err;
        errs.push('配置文件：' + rs[1].err);
      }

      state.loading = false;
      paint();
      if (errs.length) toast(errs.join('；'), 4200);
    }).catch(function (e) {
      if (state.dead) return;
      state.loading = false;
      paint();
      toast('读取失败：' + errText(e), 3600);
    });
  }

  /* ========================================================================
   * 操作
   * ====================================================================== */

  function setBusy(key, ms) {
    state.busy[key] = true;
    paint();
    if (ms) {
      later(function () {
        delete state.busy[key];
        paint();
      }, ms);
    }
  }

  function clearBusy(key) {
    delete state.busy[key];
    paint();
  }

  function doUpdate(i) {
    var sub = state.subs[i];
    if (!sub) return;
    var key = 'upd:' + i;
    if (state.busy[key]) return;

    setBusy(key, 0);
    ssh('/usr/share/openclash/openclash.sh ' + shq(sub.name) + ' >/dev/null 2>&1 &', T_SSH)
      .then(function () {
        toast('已触发更新，内核会重启，约 5-30 秒', 3400);
        setBusy(key, T_UPDATE_COOLDOWN);
      })
      .catch(function (e) {
        toast('触发更新失败：' + errText(e), 3400);
        clearBusy(key);
      });
  }

  function doUsage(i) {
    var sub = state.subs[i];
    if (!sub) return;
    var key = 'usage:' + i;
    if (state.busy[key]) return;

    state.usage[i] = { loading: true, text: '' };
    setBusy(key, 0);

    var sec = sub.path || ('openclash.@config_subscribe[' + (sub.idx || 0) + ']');
    var cmd = 'uci -q get ' + shq(sec + '.address') +
              "; echo '---UA---'; uci -q get " + shq(sec + '.sub_ua');

    ssh(cmd, T_SSH).then(function (r) {
      var segs = String(r.out || '').split('---UA---');
      var url = (segs[0] || '').trim().split('\n').filter(Boolean).pop() || '';
      var ua = (segs[1] || '').trim().split('\n').filter(Boolean).pop() || '';
      if (!url) throw new Error('读不到订阅地址（uci 里可能没有 address 项）');
      return fetchUsage(url, ua);
    }).then(function (res) {
      if (res.info) {
        state.usage[i] = { loading: false, text: usageText(res.info) };
      } else if (res.ok) {
        state.usage[i] = { loading: false, text: '该机场未提供用量信息' };
      } else {
        state.usage[i] = {
          loading: false,
          text: '用量查询失败' + (res.err ? '：' + res.err : '')
        };
      }
    }).catch(function (e) {
      state.usage[i] = { loading: false, text: '用量查询失败：' + errText(e) };
      toast('用量查询失败：' + errText(e), 3400);
    }).then(function () {
      if (state.dead) return;
      delete state.busy[key];
      paint();
    });
  }

  function doSwitch(i) {
    var f = state.configs[i];
    if (!f) return;
    var key = 'sw:' + i;
    if (state.busy[key]) return;

    setBusy(key, 0);
    var cmd = 'uci set ' + shq('openclash.config.config_path=' + f.path) +
              ' && uci commit openclash && /etc/init.d/openclash restart >/dev/null 2>&1 &';

    ssh(cmd, T_SSH).then(function () {
      state.currentPath = f.path;
      toast('已切换，内核重启中，约 5-20 秒', 3400);
      setBusy(key, T_SWITCH_COOLDOWN);
    }).catch(function (e) {
      toast('切换失败：' + errText(e), 3400);
      clearBusy(key);
    });
  }

  function saveSsh() {
    var root = state.root;
    if (!root) return;
    var q = function (sel) {
      var el = root.querySelector(sel);
      return el ? String(el.value || '').trim() : '';
    };

    var user = q('#ps-ssh-user') || 'root';
    var pass = q('#ps-ssh-pass');
    var port = q('#ps-ssh-port') || '22';
    var portNum = parseInt(port, 10);

    if (!pass) { toast('请填写 SSH 密码', 2400); return; }
    if (!isFinite(portNum) || portNum < 1 || portNum > 65535) {
      toast('SSH 端口不合法', 2400);
      return;
    }

    // OCApp.cfg 是只读 getter，不能直接赋值；优先走 OCApp.saveCfg（宿主会同步写 localStorage）
    var oc = ocApp();
    var cur = (oc && oc.cfg) ? oc.cfg : null;
    if (!cur || !cur.host) {
      toast('请先在「设置」里填好路由器地址', 3000);
      return;
    }

    var next = {};
    Object.keys(cur).forEach(function (k) { next[k] = cur[k]; });
    next.sshUser = user;
    next.sshPassword = pass;
    next.sshPort = String(portNum);

    var saved = true;
    if (oc && typeof oc.saveCfg === 'function') {
      try { oc.saveCfg(next); } catch (e) { saved = false; }
    } else {
      try { localStorage.setItem(LS_KEY, JSON.stringify(next)); } catch (e) { saved = false; }
    }

    state.showSsh = false;
    toast(saved ? 'SSH 凭据已保存' : '凭据仅本次会话有效（本地存储写入失败）', saved ? 1800 : 3200);
    loadAll();
  }

  /* ========================================================================
   * 订阅增删改
   * ====================================================================== */

  // 新的 UCI 段名：cfg + 4 位随机小写字母/数字
  function randSec() {
    var src = 'abcdefghijklmnopqrstuvwxyz0123456789';
    var s = '';
    for (var i = 0; i < 4; i++) {
      s += src.charAt(Math.floor(Math.random() * src.length));
    }
    return 'cfg' + s;
  }

  // 极低概率撞上已有段名，撞了就重摇
  function uniqueSec() {
    var sec = randSec();
    for (var guard = 0; guard < 20; guard++) {
      var hit = false;
      for (var i = 0; i < state.subs.length; i++) {
        if (state.subs[i].sec === sec) { hit = true; break; }
      }
      if (!hit) return sec;
      sec = randSec();
    }
    return sec;
  }

  // 执行命令；退出码非 0 时带上 stderr 抛错
  function runCmd(cmd) {
    return ssh(cmd).then(function (r) {
      var hasCode = !!(r && r.code !== null && typeof r.code !== 'undefined');
      var code = hasCode ? Number(r.code) : 0;
      if (hasCode && isFinite(code) && code !== 0) {
        var msg = String((r && r.err) || '').trim() || String((r && r.out) || '').trim();
        throw new Error('命令退出码 ' + code + (msg ? '：' + msg.slice(0, 200) : ''));
      }
      return r;
    });
  }

  // 返回 '' 表示通过，否则是要 toast 的原因
  function validateForm(f, mode, editIdx) {
    var name = String(f.name == null ? '' : f.name).trim();
    var addr = String(f.address == null ? '' : f.address).trim();
    var ua = String(f.ua == null ? '' : f.ua).trim();

    if (!name) return '请填写订阅名称';
    if (!NAME_RE.test(name)) return '名称只允许字母、数字、下划线、短横线，长度 1-32 位';
    if (!addr) return '请填写订阅地址';
    if (!/^https?:\/\//i.test(addr)) return '订阅地址必须以 http:// 或 https:// 开头';
    if (ua.length > 200) return 'User-Agent 太长了（最多 200 字符）';

    // 名称同时是下载后的文件名，重名会互相覆盖
    for (var i = 0; i < state.subs.length; i++) {
      if (mode === 'edit' && i === editIdx) continue;
      if (String(state.subs[i].nameRaw || '') === name) return '已存在同名订阅：' + name;
    }
    return '';
  }

  // 从 DOM 读表单；DOM 还没画出来时退回 state.form
  function readForm() {
    var root = state.root;
    var base = state.form || blankForm();
    function val(sel, fallback) {
      var el = root ? root.querySelector(sel) : null;
      return el ? String(el.value == null ? '' : el.value) : fallback;
    }
    function checked(sel, fallback) {
      var el = root ? root.querySelector(sel) : null;
      if (!el) return fallback;
      if (typeof el.checked === 'boolean') return el.checked;
      return truthy(el.getAttribute('value'));
    }
    return {
      name: val('#ps-f-name', base.name),
      address: val('#ps-f-addr', base.address),
      ua: val('#ps-f-ua', base.ua),
      enabled: checked('#ps-f-enabled', base.enabled),
      autoUpdate: checked('#ps-f-auto', base.autoUpdate)
    };
  }

  function scrollToForm() {
    later(function () {
      var el = document.querySelector('#ps-f-name');
      if (!el || !el.scrollIntoView) return;
      try {
        el.scrollIntoView({ block: 'center' });
        return;
      } catch (e1) { /* 老 WebView 不吃对象参数 */ }
      try { el.scrollIntoView(); } catch (e2) { /* ignore */ }
    }, 90);
  }

  function startCreate() {
    if (state.saving || state.deleting !== null) return;
    state.creating = true;
    state.editing = null;
    state.confirmDel = null;
    state.form = blankForm();
    paint();
    scrollToForm();
  }

  function startEdit(i) {
    var s = state.subs[i];
    if (!s || state.saving || state.deleting !== null) return;
    state.editing = i;
    state.creating = false;
    state.confirmDel = null;
    state.form = {
      name: s.nameRaw || '',
      address: s.address || '',
      ua: (s.subUa == null || s.subUa === '') ? DEFAULT_UA : s.subUa,
      enabled: s.enabled === true,
      autoUpdate: s.autoUpdate === true
    };
    paint();
    scrollToForm();
  }

  function cancelForm() {
    state.creating = false;
    state.editing = null;
    state.form = blankForm();
    state.confirmDel = null;
    paint();
  }

  // 所有用户输入都过 shq：单引号包裹，内部 ' 转成 '\''
  function doSubmit() {
    if (state.saving) return;
    var editing = state.editing !== null;
    var i = state.editing;

    var f = readForm();
    f.name = String(f.name == null ? '' : f.name).trim();
    f.address = String(f.address == null ? '' : f.address).trim();
    f.ua = String(f.ua == null ? '' : f.ua).trim() || DEFAULT_UA;
    state.form = f;

    var err = validateForm(f, editing ? 'edit' : 'create', i);
    if (err) {
      paint();
      toast(err, 3400);
      return;
    }

    var sub = editing ? state.subs[i] : null;
    if (editing && !sub) {
      toast('这条订阅已经不在了，先刷新一下列表', 3000);
      return;
    }

    state.saving = true;
    state.confirmDel = null;
    paint();

    var sec = editing ? sub.sec : uniqueSec();
    var path = 'openclash.' + sec;
    var set = function (kv) { return 'uci set ' + shq(kv); };
    var parts = [];

    if (!editing) {
      parts.push(set(path + '=config_subscribe'));
      parts.push(set(path + '.sub_convert=0'));
    }
    parts.push(set(path + '.name=' + f.name));
    parts.push(set(path + '.address=' + f.address));
    parts.push(set(path + '.sub_ua=' + f.ua));
    parts.push(set(path + '.enabled=' + (f.enabled ? '1' : '0')));
    parts.push(set(path + '.auto_update=' + (f.autoUpdate ? '1' : '0')));
    parts.push('uci commit openclash');

    runCmd(parts.join(' && ')).then(function () {
      state.saving = false;
      if (state.dead) return;
      state.creating = false;
      state.editing = null;
      state.form = blankForm();
      if (editing && state.subs[i]) {
        // 顺手更新内存，paint 不会闪回旧值
        var o = state.subs[i];
        o.name = f.name;
        o.nameRaw = f.name;
        o.address = f.address;
        o.subUa = f.ua;
        o.enabled = f.enabled;
        o.autoUpdate = f.autoUpdate;
      }
      toast((editing ? '已保存：' : '已新增：') + f.name, 2400);
      loadAll();
    }).catch(function (e) {
      state.saving = false;
      if (!state.dead) paint();
      toast('保存失败：' + errText(e), 4600);
    });
  }

  // => true 确认 / false 取消 / null 原生弹窗不可用（调用方改用卡片内二次确认）
  // 安卓 WebView 没接管 onJsConfirm 时 confirm() 会立刻返回 false 且弹不出框，
  // 这里用耗时区分「人点了取消」和「框根本没弹」。
  function askConfirm(msg) {
    if (typeof window.confirm !== 'function') return null;
    var t0 = Date.now();
    var r = false;
    try { r = window.confirm(msg); } catch (e) { return null; }
    if (r) return true;
    return (Date.now() - t0) >= 250 ? false : null;
  }

  function doDelete(i) {
    var sub = state.subs[i];
    if (!sub || state.deleting !== null || state.saving) return;

    if (state.confirmDel === i) {
      state.confirmDel = null;
      deleteSub(i);
      return;
    }
    var ans = askConfirm('确定删除订阅「' + sub.name + '」？\n删掉后 OpenClash 里这条订阅就没了。');
    if (ans === true) { deleteSub(i); return; }
    if (ans === false) { toast('已取消删除', 1600); return; }
    state.confirmDel = i;
    paint();
    toast('再点一次「确认删除」', 2400);
  }

  function deleteSub(i) {
    var sub = state.subs[i];
    if (!sub) return;
    state.deleting = i;
    state.confirmDel = null;
    if (state.editing === i) { state.editing = null; state.form = blankForm(); }
    paint();

    runCmd('uci delete ' + shq(sub.path) + ' && uci commit openclash').then(function () {
      state.deleting = null;
      if (state.dead) return;
      toast('已删除：' + sub.name, 2400);
      loadAll();
    }).catch(function (e) {
      state.deleting = null;
      if (!state.dead) paint();
      toast('删除失败：' + errText(e), 4200);
    });
  }

  /* ========================================================================
   * 渲染
   * ====================================================================== */

  function topBar() {
    var bits = [];
    bits.push(state.subs.length + ' 个订阅');
    bits.push(state.configs.length + ' 个配置');
    if (state.loading) bits.push('加载中…');
    var sshToggle = hasSsh()
      ? '<button class="btn ghost" id="ps-ssh-toggle"' +
          ' style="width:auto;margin:0;padding:9px 12px;font-size:13px;flex-shrink:0">' +
          (state.showSsh ? '收起' : 'SSH') +
        '</button>'
      : '';
    return '' +
      '<div class="card" style="display:flex;align-items:center;justify-content:space-between;gap:10px">' +
        '<div style="min-width:0">' +
          '<div style="font-weight:600;font-size:15px">订阅管理</div>' +
          '<div class="hint" style="margin-top:2px">' + esc(bits.join(' · ')) + '</div>' +
        '</div>' +
        '<div style="display:flex;gap:8px;flex-shrink:0">' +
          sshToggle +
          '<button class="btn ghost" id="ps-refresh"' + (state.loading ? ' disabled' : '') +
            ' style="width:auto;margin:0;padding:9px 14px;font-size:13px">' +
            (state.loading ? '刷新中…' : '刷新') +
          '</button>' +
        '</div>' +
      '</div>';
  }

  function sshCard() {
    var c = cfg() || {};
    var canCancel = hasSsh();
    return '' +
      '<div class="card">' +
        '<div style="font-weight:600;font-size:15px">' +
          (canCancel ? '修改 SSH 凭据' : '需要 SSH 凭据') +
        '</div>' +
        '<div class="hint">订阅更新和配置切换要走 SSH 执行命令（9090 API 不提供这些功能），' +
          '所以先填一下路由器的登录账号。</div>' +
        '<label>SSH 用户名</label>' +
        '<input id="ps-ssh-user" value="' + esc(c.sshUser || 'root') + '"' +
          ' autocapitalize="none" spellcheck="false" autocomplete="off">' +
        '<label>SSH 密码</label>' +
        '<input id="ps-ssh-pass" type="password" placeholder="路由器登录密码"' +
          ' autocapitalize="none" spellcheck="false" autocomplete="off">' +
        '<label>SSH 端口</label>' +
        '<input id="ps-ssh-port" value="' + esc(c.sshPort || '22') + '"' +
          ' inputmode="numeric" autocapitalize="none" spellcheck="false">' +
        '<button class="btn" id="ps-ssh-save">保存并读取</button>' +
        (canCancel ? '<button class="btn ghost" id="ps-ssh-cancel">取消</button>' : '') +
      '</div>';
  }

  /* ---------- 订阅表单 ---------- */

  function field(label, id, value, ph) {
    return '<label>' + esc(label) + '</label>' +
      '<input id="' + id + '" value="' + esc(value) + '" placeholder="' + esc(ph) + '"' +
      ' autocapitalize="none" autocorrect="off" spellcheck="false" autocomplete="off">';
  }

  function checkRow(id, text, on) {
    return '<label style="display:flex;align-items:center;gap:8px;font-size:13px;' +
      'color:#e6e6f0;margin:12px 0 0">' +
      '<input type="checkbox" id="' + id + '"' + (on ? ' checked' : '') +
      ' style="width:auto;margin:0;padding:0;flex-shrink:0">' + esc(text) +
      '</label>';
  }

  // mode: 'create' | 'edit'，值全部来自 state.form（paint 后能恢复）
  function formBlock(mode) {
    var isEdit = mode === 'edit';
    var busy = !!state.saving;
    var f = state.form || blankForm();
    var ua = (f.ua == null || f.ua === '') ? DEFAULT_UA : f.ua;

    return '' +
      '<div class="group" style="cursor:default">' +
        '<div class="info">' +
          '<div class="name">' + (isEdit ? '编辑订阅' : '新增订阅') + '</div>' +
          '<div class="now">' +
            (isEdit
              ? '保存后立刻写进 OpenClash 的 config_subscribe'
              : '名称会同时作为 UCI 选项和下载后的文件名') +
          '</div>' +
        '</div>' +
      '</div>' +
      field('名称（字母 / 数字 / 下划线 / 短横线，1-32 位）', 'ps-f-name', f.name || '', '例如 my-sub') +
      field('订阅地址（http:// 或 https:// 开头）', 'ps-f-addr', f.address || '', 'https://example.com/subscribe') +
      field('User-Agent（选填）', 'ps-f-ua', ua, DEFAULT_UA) +
      checkRow('ps-f-enabled', '启用这条订阅', !!f.enabled) +
      checkRow('ps-f-auto', '自动更新', !!f.autoUpdate) +
      '<button class="btn" id="ps-f-save"' + (busy ? ' disabled' : '') +
        ' style="margin-top:16px">' +
        (busy ? '保存中…' : (isEdit ? '保存修改' : '保存并写入')) +
      '</button>' +
      '<button class="btn ghost" id="ps-f-cancel"' + (busy ? ' disabled' : '') + '>取消</button>';
  }

  // 原生 confirm 弹不出来时的卡片内二次确认
  function confirmRow(i) {
    return '<div style="margin-top:10px;padding:10px;border-radius:10px;' +
      'background:rgba(239,68,68,.08);border:1px solid rgba(248,113,122,.35)">' +
      '<div style="font-size:13px;color:#fca5a5">确定删除这条订阅？删了就没有了。</div>' +
      '<div style="display:flex;gap:6px">' +
        '<button class="btn" data-ps-del-ok="' + i + '"' +
          ' style="margin:8px 0 0;flex:1;padding:9px;font-size:13px;' +
          'background:#ef4444;color:#fff">确认删除</button>' +
        '<button class="btn ghost" data-ps-del-no="' + i + '"' +
          ' style="width:auto;margin:8px 0 0;padding:9px 14px;font-size:13px;flex:0 0 auto">取消</button>' +
      '</div>' +
    '</div>';
  }

  function subCard(s, i) {
    var u = state.usage[i];
    var updBusy = !!state.busy['upd:' + i];
    var useBusy = !!state.busy['usage:' + i];
    var editing = state.editing === i;
    var delBusy = state.deleting === i;
    var busyAny = !!state.saving || state.deleting !== null;
    var useText = u
      ? (u.loading ? '查询中…' : u.text)
      : '点「用量」查询流量与到期时间';

    var enabledText = s.enabled === null ? '状态未知' : (s.enabled ? '已启用' : '已停用');
    var autoText = s.autoUpdate === null ? '自动更新未知' : (s.autoUpdate ? '自动更新 开' : '自动更新 关');

    var ops = '';
    if (state.confirmDel === i) {
      ops = confirmRow(i);
    } else if (!editing) {
      ops = '<div style="display:flex;gap:6px;margin-top:8px">' +
          '<button class="btn ghost" data-ps-edit="' + i + '"' + (busyAny ? ' disabled' : '') +
            ' style="margin:0;flex:1;padding:10px;font-size:14px">编辑</button>' +
          '<button class="btn" data-ps-del="' + i + '"' + (busyAny ? ' disabled' : '') +
            ' style="width:auto;margin:0;padding:10px 14px;font-size:14px;flex:0 0 auto;' +
            'background:rgba(239,68,68,.14);color:#f8717a;border:1px solid rgba(248,113,122,.45)">' +
            (delBusy ? '删除中…' : '删除') +
          '</button>' +
        '</div>';
    }

    return '' +
      '<div class="card">' +
        '<div class="group">' +
          '<div class="info">' +
            '<div class="name">' + esc(s.name) + '</div>' +
            '<div class="now">' + esc(maskUrl(s.address)) + '</div>' +
          '</div>' +
        '</div>' +
        '<div style="display:flex;gap:6px;flex-wrap:wrap;margin-top:10px">' +
          badge(enabledText, s.enabled === true) +
          badge(autoText, s.autoUpdate === true) +
        '</div>' +
        '<div class="hint" style="margin-top:8px">' + esc(useText) + '</div>' +
        '<div style="display:flex;gap:8px;margin-top:12px">' +
          '<button class="btn ghost" data-ps-update="' + i + '"' + (updBusy ? ' disabled' : '') +
            ' style="margin:0;flex:1;padding:11px;font-size:14px">' +
            (updBusy ? '更新中…' : '更新') +
          '</button>' +
          '<button class="btn ghost" data-ps-usage="' + i + '"' + (useBusy ? ' disabled' : '') +
            ' style="margin:0;flex:1;padding:11px;font-size:14px">' +
            (useBusy ? '查询中…' : '用量') +
          '</button>' +
        '</div>' +
        ops +
        (editing
          ? '<div style="margin-top:16px;border-top:1px solid #26263a;padding-top:12px">' +
              formBlock('edit') +
            '</div>'
          : '') +
      '</div>';
  }

  function subsSection() {
    var head = state.creating
      ? '<div class="card">' + formBlock('create') + '</div>'
      : '<div class="card" style="padding:10px">' +
          '<button class="btn" id="ps-add" style="margin:0;padding:11px;font-size:14px">' +
            '+ 新增订阅' +
          '</button>' +
        '</div>';

    var body;
    if (state.loading && !state.subs.length) {
      body = '<div class="spinner">正在读取订阅列表…</div>';
    } else if (!state.subs.length) {
      body = '<div class="empty">没有检测到订阅<br>' +
        '<span style="font-size:12px">' +
          esc(state.subErr || 'OpenClash 里还没有 config_subscribe 订阅项') +
        '</span></div>';
    } else {
      body = state.subs.map(subCard).join('');
    }
    return head + body;
  }

  function cfgSection() {
    if (state.loading && !state.configs.length) {
      return '<div class="spinner">正在读取配置文件…</div>';
    }
    var cur = state.currentPath ? baseName(state.currentPath) : '';

    var body;
    if (!state.configs.length) {
      body = '<div class="hint" style="margin-top:8px">' +
        esc(state.cfgErr || '没有找到 /etc/openclash/config/*.yaml') +
        '</div>';
    } else {
      body = state.configs.map(function (f, i) {
        var cur2 = isCurrent(f);
        var busy = !!state.busy['sw:' + i];
        var right = cur2
          ? '<span class="tick">当前</span>'
          : '<button class="btn ghost" data-ps-switch="' + i + '"' + (busy ? ' disabled' : '') +
              ' style="width:auto;margin:0;padding:7px 14px;font-size:13px;flex-shrink:0">' +
              (busy ? '切换中…' : '切换') +
            '</button>';
        return '<div class="node ' + (cur2 ? 'sel' : '') + '">' +
          '<span class="nm">' + esc(f.file) + '</span>' + right +
          '</div>';
      }).join('');
    }

    return '' +
      '<div class="card">' +
        '<div class="group">' +
          '<div class="info">' +
            '<div class="name">配置文件</div>' +
            '<div class="now">' +
              (cur ? '当前：' + esc(cur) : '当前：未指定（使用默认配置）') +
            '</div>' +
          '</div>' +
        '</div>' +
        '<div style="margin-top:10px;border-top:1px solid #26263a;padding-top:8px">' + body + '</div>' +
      '</div>';
  }

  function inner() {
    var oc = ocApp();
    if (!oc || typeof oc.ssh !== 'function') {
      return '<div class="empty">宿主桥未就绪<br>' +
        '<span style="font-size:12px">缺少 window.OCApp.ssh</span></div>';
    }
    var c = cfg();
    if (!c || !c.host) {
      return '<div class="empty">还没配置路由器<br><br>' +
        '<span style="font-size:12px">请先在「设置」里填好路由器地址和 Dashboard Secret</span></div>';
    }
    var needSsh = !hasSsh() || state.showSsh;
    return topBar() + (needSsh ? sshCard() : '') + subsSection() + cfgSection();
  }

  function render() {
    return '<div id="pagesub-root">' + inner() + '</div>';
  }

  function paint() {
    if (state.dead) return;
    // 宿主每次 render() 都会重建 DOM，缓存旧 root 会更新到游离节点上，
    // 所以每次都重新按 id 取
    var root = document.getElementById('pagesub-root');
    if (!root) return;
    state.root = root;
    root.innerHTML = inner();
    bind();
  }

  /* ========================================================================
   * 事件绑定
   * ====================================================================== */

  function bind() {
    var root = document.getElementById('pagesub-root');
    state.root = root;
    state.dead = false;
    if (!root) return;

    if (state.domAc) {
      try { state.domAc.abort(); } catch (e) { /* ignore */ }
      state.domAc = null;
    }
    var ac = null;
    try {
      if (typeof AbortController === 'function') ac = new AbortController();
    } catch (e) { ac = null; }
    state.domAc = ac;
    var opt = ac ? { signal: ac.signal } : undefined;

    function $(sel) { return root.querySelector(sel); }
    function on(el, ev, fn) { if (el) el.addEventListener(ev, fn, opt); }

    on($('#ps-refresh'), 'click', function () { loadAll(); });

    on($('#ps-ssh-toggle'), 'click', function () {
      state.showSsh = !state.showSsh;
      paint();
    });

    on($('#ps-ssh-save'), 'click', saveSsh);
    on($('#ps-ssh-cancel'), 'click', function () {
      state.showSsh = false;
      paint();
    });

    Array.prototype.forEach.call(root.querySelectorAll('[data-ps-update]'), function (el) {
      on(el, 'click', function () {
        doUpdate(parseInt(el.getAttribute('data-ps-update'), 10));
      });
    });

    Array.prototype.forEach.call(root.querySelectorAll('[data-ps-usage]'), function (el) {
      on(el, 'click', function () {
        doUsage(parseInt(el.getAttribute('data-ps-usage'), 10));
      });
    });

    Array.prototype.forEach.call(root.querySelectorAll('[data-ps-switch]'), function (el) {
      on(el, 'click', function () {
        doSwitch(parseInt(el.getAttribute('data-ps-switch'), 10));
      });
    });

    /* ---- 订阅增删改 ---- */

    on($('#ps-add'), 'click', startCreate);

    on($('#ps-f-save'), 'click', doSubmit);
    on($('#ps-f-cancel'), 'click', cancelForm);

    // 输入即写回 state.form，paint() 重画 DOM 后不会丢
    ['#ps-f-name', '#ps-f-addr', '#ps-f-ua'].forEach(function (sel) {
      on($(sel), 'input', function () { state.form = readForm(); });
    });
    ['#ps-f-enabled', '#ps-f-auto'].forEach(function (sel) {
      on($(sel), 'change', function () { state.form = readForm(); });
    });

    Array.prototype.forEach.call(root.querySelectorAll('[data-ps-edit]'), function (el) {
      on(el, 'click', function () {
        startEdit(parseInt(el.getAttribute('data-ps-edit'), 10));
      });
    });

    Array.prototype.forEach.call(root.querySelectorAll('[data-ps-del]'), function (el) {
      on(el, 'click', function () {
        doDelete(parseInt(el.getAttribute('data-ps-del'), 10));
      });
    });

    Array.prototype.forEach.call(root.querySelectorAll('[data-ps-del-ok]'), function (el) {
      on(el, 'click', function () {
        deleteSub(parseInt(el.getAttribute('data-ps-del-ok'), 10));
      });
    });

    Array.prototype.forEach.call(root.querySelectorAll('[data-ps-del-no]'), function (el) {
      on(el, 'click', function () {
        state.confirmDel = null;
        paint();
      });
    });

    // 首次进入自动拉取。
    //
    // autoLoadDone 只在**真的发起过加载**时才置位。以前是先无条件置位、再判断
    // hasSsh()，于是「首帧 cfg 还没到」（原生从 Keystore 注入配置，走
    // __ocInitConfig）时这一页会永久锁死：配置到了、页面也重绘了，但仍然不会
    // 自动拉一次，只能干看着「还没配置路由器」。
    // 现在没配置时每次 bind() 都重新判断一次（很便宜），配置一到就自动拉。
    if (!state.autoLoadDone && hasSsh()) {
      state.autoLoadDone = true;
      loadAll();
    }
  }

  function destroy() {
    state.dead = true;
    if (state.domAc) {
      try { state.domAc.abort(); } catch (e) { /* ignore */ }
      state.domAc = null;
    }
    state.pending.forEach(function (c) {
      try { c.abort(); } catch (e) { /* ignore */ }
    });
    state.pending = [];
    clearTimers();
    state.root = null;
    state.busy = {};
    state.usage = {};
    state.loading = false;
    state.autoLoadDone = false;
    state.creating = false;
    state.editing = null;
    state.form = blankForm();
    state.saving = false;
    state.deleting = null;
    state.confirmDel = null;
    state.showSsh = false;
  }

  window.PageSub = {
    render: render,
    bind: bind,
    destroy: destroy,
    // 下拉刷新用
    refresh: function () {
      return loadAll();
    }
  };
})();
