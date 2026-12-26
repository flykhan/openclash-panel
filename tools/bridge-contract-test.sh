#!/usr/bin/env bash
# 桥接契约测试 —— 验证每个 cmd 的回包都带 id、都 settle
#
# 背景（docs/POSTMORTEM.md 记了三次）：回包的关联 id 曾经是各分支手拼
# JSONObject 的普通字段，漏一处 id 前端 __ocBridgeReply 就找不到 Promise，
# Promise 永久挂起，UI 表现为「点了没反应」或「一直转圈」。
#
# 两种模式：
#
#   bash tools/bridge-contract-test.sh              # 静态检查（默认，不需要设备）
#   bash tools/bridge-contract-test.sh --device     # 真机/模拟器契约测试
#
# 静态检查（不需要设备，CI 可跑）：
#   1. 从 MainActivity.kt 的 `return when (cmd)` 里提取全部 cmd
#   2. 每个 cmd 分支必须调用回包漏斗（replyOk / replyFailThen / reply）
#   3. `put("ok"` 只能出现在 reply() 内部（手拼回包 = 0）
#   4. 信封 id 必须是保留字段 __ocId，SSH 通道必须带 legacy id
#   5. app.js 的 __ocBridgeReply 必须读 __ocId，bridgeCall 必须有超时
#
# 真机模式（--device）：
#   1. 装 debug 包、冷启动，注入 JS 逐个调用所有 cmd
#   2. 断言：回包有 __ocId 且 === 请求 id；有布尔 ok；失败有 error；30s 内 settle
#   3. 断言：页面真的渲染出来了（白屏 = 回包没到前端，见 2026-12 事故）
#
# 为什么用「注入 JS + logcat」而不是 adb shell 直接读状态：原生回包是
# evaluateJavascript 推给前端的，唯一能观测「Promise 是否 settle」的地方就是
# 前端页面本身。注入通道复用 MainActivity.handleDebugIntent（--es js_b64）。
set -u

cd "$(dirname "$0")/.." || exit 1

MODE="static"
for arg in "$@"; do
  case "$arg" in
    --device) MODE="device" ;;
    -h|--help) sed -n '2,40p' "$0"; exit 0 ;;
    *) echo "未知参数: $arg（可用：--device）" >&2; exit 2 ;;
  esac
done

MAIN="app/src/main/java/com/flykhan/openclash/MainActivity.kt"
APPJS="app/src/main/assets/web/app.js"
PKG="com.flykhan.openclash"
PASS=0
FAIL=0
FAILED_NAMES=""

ok()   { PASS=$((PASS + 1)); printf '  \033[32mPASS\033[0m %s\n' "$1"; }
bad()  { FAIL=$((FAIL + 1)); FAILED_NAMES="$FAILED_NAMES $1"; printf '  \033[31mFAIL\033[0m %s\n' "$1"; }
info() { printf '  %s\n' "$1"; }
head_() { printf '\n\033[1m%s\033[0m\n' "$1"; }

# ---------------------------------------------------------------- 静态检查
static_check() {
  head_ "静态检查：$MAIN"

  [ -f "$MAIN" ] || { bad "找不到 $MAIN"; return 1; }

  # --- 1. 提取所有 cmd ---
  CMDS=$(python3 - "$MAIN" <<'PY'
import re, sys
lines = open(sys.argv[1], encoding='utf-8').read().split('\n')
start = next((i for i, l in enumerate(lines) if 'return when (cmd)' in l), None)
if start is None:
    sys.exit(0)
out = []
for l in lines[start + 1:]:
    m = re.match(r'^            "([^"]+)" -> \{', l)
    if m:
        out.append(m.group(1))
    if l == '    }':
        break
print('\n'.join(out))
PY
)
  N_CMD=$(printf '%s\n' "$CMDS" | grep -c .)
  info "从 handleBridgeCall 提取到 $N_CMD 个 cmd"
  if [ "$N_CMD" -lt 10 ]; then
    bad "cmd 数量异常（$N_CMD < 10），可能 when (cmd) 结构被改坏了"
  else
    ok "cmd 清单可提取（$N_CMD 个）"
  fi

  # --- 2. 每个 cmd 分支都必须调回包漏斗 ---
  printf '%s\n' "$CMDS" > /tmp/oc-cmds.txt
  MISSING=0
  for cmd in $(cat /tmp/oc-cmds.txt); do
    branch=$(python3 - "$MAIN" "$cmd" <<'PY'
import re, sys
lines = open(sys.argv[1], encoding='utf-8').read().split('\n')
cmd = sys.argv[2]
start = next((i for i, l in enumerate(lines) if 'return when (cmd)' in l), None)
if start is None:
    print('')
    raise SystemExit
body = []
inside = False
for l in lines[start + 1:]:
    if re.match(r'^            "%s" -> \{' % re.escape(cmd), l):
        inside = True
        continue
    if inside:
        if l == '            }':
            break
        body.append(l)
print('\n'.join(body))
PY
)
    if printf '%s' "$branch" | grep -qE '(replyOk|replyFailThen|reply)\('; then
      PASS=$((PASS + 1))
    else
      MISSING=$((MISSING + 1))
      bad "cmd '$cmd' 分支里没有回包漏斗调用（replyOk/replyFailThen/reply）"
    fi
  done
  [ "$MISSING" -eq 0 ] && ok "全部 $N_CMD 个 cmd 分支都走回包漏斗"

  # --- 3. 手拼回包必须为 0（除了 reply() 内部那一处）---
  # 只数**代码**：注释里提到 put("ok") 是解释历史，不是风险点。
  # 判定口径：一行里出现 put("ok")，且去掉 // 之后的部分仍包含它。
  PUT_OK_LINES=$(python3 - "$MAIN" <<'PY'
import sys
out = []
for i, line in enumerate(open(sys.argv[1], encoding='utf-8'), 1):
    st = line.strip()
    if st.startswith('*') or st.startswith('/*') or st.startswith('//'):
        continue                      # 块注释 / 行注释：解释历史，不是代码
    code = line.split('//', 1)[0]     # 去掉行尾注释
    if 'put("ok"' in code:
        out.append('%d: %s' % (i, line.rstrip()))
print('\n'.join(out))
PY
)
  N_PUT_OK=$(printf '%s\n' "$PUT_OK_LINES" | grep -c . || true)
  # reply() 内部那一处是合法的（漏斗自己拼信封）
  if [ "$N_PUT_OK" -le 1 ]; then
    ok "手拼回包 put(\"ok\") 数量 = $N_PUT_OK（期望 0 或 reply() 内部 1 处）"
  else
    bad "手拼回包 put(\"ok\") 数量 = $N_PUT_OK（期望 ≤ 1，多出来的都是漏 id 风险点）"
    printf '%s\n' "$PUT_OK_LINES" | sed 's/^/      /'
  fi

  # --- 4. 信封 id 是保留字段 __ocId ---
  if grep -q 'put(ENVELOPE_ID, id)\|put("__ocId", id)' "$MAIN"; then
    ok "reply() 用保留字段 __ocId 作信封 id"
  else
    bad "reply() 里没有找到 __ocId 信封 id 写入"
  fi

  # --- 5. reply() 签名必须带 id ---
  if grep -q 'private fun reply(' "$MAIN" && grep -A3 'private fun reply(' "$MAIN" | grep -q 'id: String'; then
    ok "reply() 签名强制带 id 参数"
  else
    bad "reply() 签名缺失或没有 id 参数"
  fi

  # --- 6. 回包漏斗调用点统计 ---
  N_REPLY_OK=$(grep -c 'replyOk(' "$MAIN")
  N_REPLY_FAIL=$(grep -c 'replyFailThen(' "$MAIN")
  N_REPLY_RAW=$(grep -c 'reply(' "$MAIN")
  info "回包调用点：replyOk=$N_REPLY_OK  replyFailThen=$N_REPLY_FAIL  reply=$N_REPLY_RAW"
  TOTAL=$((N_REPLY_OK + N_REPLY_FAIL + N_REPLY_RAW))
  if [ "$TOTAL" -ge "$N_CMD" ]; then
    ok "回包调用点 $TOTAL >= cmd 数 $N_CMD"
  else
    bad "回包调用点 $TOTAL < cmd 数 $N_CMD（有 cmd 没回包）"
  fi

  # --- 7. SSH 通道不能漏 id（POSTMORTEM 的 live bug）---
  SSH_BLOCK=$(python3 - "$MAIN" <<'PY'
import re, sys
s = open(sys.argv[1], encoding='utf-8').read()
m = re.search(r'fun ssh\(payload: String\) \{(.*?)\n            \}\n', s, re.S)
print(m.group(1) if m else '')
PY
)
  if printf '%s' "$SSH_BLOCK" | grep -q 'channel = CHANNEL_SSH'; then
    ok "ssh() 通道走 reply() 漏斗（带 channel=CHANNEL_SSH）"
  else
    bad "ssh() 通道没有走 reply() 漏斗 —— 这正是 POSTMORTEM 记的 live bug"
  fi
  if printf '%s' "$SSH_BLOCK" | grep -q 'legacyIdField = true'; then
    ok "ssh() 回包同时写 legacy id（__ocSshReply 读 data.id）"
  else
    bad "ssh() 回包缺 legacy id —— __ocSshReply 读的是 data.id"
  fi

  # --- 8. 前端契约 ---
  head_ "静态检查：$APPJS（前端读的那一侧）"
  if [ -f "$APPJS" ]; then
    if grep -q '__ocId' "$APPJS"; then
      ok "app.js 读 __ocId（或做兼容回退）"
      grep -n '__ocId' "$APPJS" | head -3 | sed 's/^/      /'
    else
      bad "app.js 完全没读 __ocId —— 原生回包会被静默丢弃（2026-12 白屏事故）"
    fi
    if grep -q 'setTimeout' "$APPJS" && grep -q '桥接超时\|bridgePending.delete' "$APPJS"; then
      ok "app.js 的 bridgeCall 有超时兜底"
    else
      bad "app.js 的 bridgeCall 没有超时兜底 —— 漏 id 时 Promise 永久挂起"
    fi
    if node --check "$APPJS" 2>/dev/null; then
      ok "app.js 语法检查通过（node --check）"
    else
      bad "app.js 语法错误"
    fi
  else
    bad "找不到 $APPJS"
  fi
}

# ---------------------------------------------------------------- 真机测试
device_check() {
  head_ "真机契约测试（$PKG）"

  if ! command -v adb >/dev/null 2>&1; then
    bad "没有 adb，跳过真机测试"
    return 1
  fi
  if ! adb get-state >/dev/null 2>&1; then
    bad "没有已连接的设备（adb get-state 失败）"
    return 1
  fi
  DEV=$(adb get-serialno 2>/dev/null | tr -d '\r')
  info "设备：$DEV"

  APK="app/build/outputs/apk/debug/app-debug.apk"
  if [ ! -f "$APK" ]; then
    info "没找到 $APK，先跑 bash tools/build-check.sh"
    if ! bash tools/build-check.sh >/dev/null 2>&1; then
      bad "构建失败"
      return 1
    fi
  fi

  info "安装 debug 包…"
  if ! adb install -r "$APK" >/dev/null 2>&1; then
    bad "安装失败（$APK）"
    return 1
  fi

  # 注入的 JS：逐个 cmd 发请求，断言 __ocId / ok / error / settle
  JS=$(cat <<'JS'
(function(){
  var TIMEOUT = 30000;
  var seq = 0;
  var results = [];
  var cmds = __CMDS__;
  var pending = {};

  // 直接打原生桥（不经过 app.js 的 bridgeCall），这样才能拿到请求 id 本身
  // 去断言「回包 id === 请求 id」。app.js 那层的超时在静态检查里单独验。
  var origReply = window.__ocBridgeReply;
  window.__ocBridgeReply = function (data) {
    var id = data && (data.__ocId || data.id);
    if (id && pending[id]) {
      var p = pending[id];
      delete pending[id];
      clearTimeout(p.timer);
      p.done(data);
    }
    if (typeof origReply === 'function') origReply(data);
  };

  function callNative(cmd, payload, done) {
    var id = 'ct' + (++seq);
    var rec = { cmd: cmd, id: id };
    var settled = false;
    pending[id] = {
      timer: setTimeout(function () {
        if (settled) return;
        settled = true;
        delete pending[id];
        rec.settled = false;
        rec.error = 'NO_REPLY_IN_' + TIMEOUT + 'MS';
        results.push(rec);
        done();
      }, TIMEOUT),
      done: function (data) {
        if (settled) return;
        settled = true;
        rec.settled = true;
        rec.replyId = data.__ocId !== undefined ? data.__ocId : data.id;
        rec.idMatch = String(rec.replyId) === String(id);
        rec.hasOk = typeof data.ok === 'boolean';
        rec.ok = data.ok;
        if (data.ok === false) rec.error = data.error || '(失败但没给 error)';
        else if (data.error) rec.error = data.error;
        results.push(rec);
        done();
      }
    };
    try {
      window.OCBridge.call(JSON.stringify(Object.assign({}, payload, { __ocId: id, cmd: cmd })));
    } catch (e) {
      settled = true;
      delete pending[id];
      clearTimeout(pending[id] && pending[id].timer);
      rec.settled = true;
      rec.threw = String(e && e.message || e);
      results.push(rec);
      done();
    }
  }

  function emit(cleanup) {
    console.log('OCCT ' + JSON.stringify({
      done: true, n: results.length,
      appLen: (document.getElementById('app') || {}).innerHTML ?
              document.getElementById('app').innerHTML.length : -1,
      cleanup: cleanup || [],
      cmds: cmds,
      results: results
    }));
  }

  var i = 0;
  function next() {
    if (i >= cmds.length) {
      // 收尾：删掉测试可能创建的空 host 垃圾 profile。
      // saveProfile 的 payload 故意用空 host（不该入库），万一入了就清掉，
      // 别拿用户的设备当测试垃圾桶。清理失败不影响契约结论，只记在 cleanup 里。
      var cleanup = [];
      window.OCBridge.call(JSON.stringify({ __ocId: 'ct-cleanup', cmd: 'listProfiles' }));
      var orig = window.__ocBridgeReply;
      setTimeout(function () { emit(cleanup); }, 8000);
      window.__ocBridgeReply = function (data) {
        if (typeof orig === 'function') orig(data);
        var id = data && (data.__ocId || data.id);
        if (id !== 'ct-cleanup') return;
        window.__ocBridgeReply = orig;
        var junk = (data.profiles || []).filter(function (p) { return !p.host; });
        var j = 0;
        (function del() {
          if (j >= junk.length) { emit(cleanup); return; }
          var p = junk[j++];
          window.OCBridge.call(JSON.stringify({
            __ocId: 'ct-del-' + j, cmd: 'deleteProfile', id: p.id
          }));
          setTimeout(del, 200);
        })();
      };
      return;
    }
  function emit(cleanup) {
    console.log('OCCT ' + JSON.stringify({
      done: true, n: results.length,
      appLen: (document.getElementById('app') || {}).innerHTML ?
              document.getElementById('app').innerHTML.length : -1,
      cleanup: cleanup || [],
      cmds: cmds,
      results: results
    }));
  }

  var i = 0;
  function next() {
    if (i >= cmds.length) {
      // 收尾：删掉测试可能创建的空 host 垃圾 profile（saveProfile 的 payload
      // 故意用空 host，正常情况下不该入库；万一入了就清掉，别污染用户数据）
      window.OCBridge.call(JSON.stringify({ __ocId: 'ct-cleanup', cmd: 'listProfiles' }));
      var t0 = Date.now();
      var wait = setInterval(function () {
        if (Date.now() - t0 > 8000) { finish(); return; }
      }, 200);
      function finish() { clearInterval(wait); emit(); }
      // 简化：直接再列一次，删掉 host 为空的
      var orig = window.__ocBridgeReply;
      window.__ocBridgeReply = function (data) {
        if (typeof orig === 'function') orig(data);
        var id = data && (data.__ocId || data.id);
        if (id !== 'ct-cleanup') return;
        window.__ocBridgeReply = orig;
        var junk = (data.profiles || []).filter(function (p) { return !p.host; });
        var j = 0;
        (function del() {
          if (j >= junk.length) { finish(); return; }
          var p = junk[j++];
          window.OCBridge.call(JSON.stringify({ __ocId: 'ct-del-' + j, cmd: 'deleteProfile', id: p.id }));
          setTimeout(del, 250);
        })();
      };
      return;
    }
    var c = cmds[i++];
    callNative(c.cmd, c.payload || {}, next);
  }
  // 等页面真正渲染出来再打（白屏时这些调用也会挂，正好被测出来）
  setTimeout(next, 800);
})();
JS
)
  # 生成 cmd + 安全 payload 表
  PAYLOADS=$(python3 - "$MAIN" <<'PY'
import json, re, sys
lines = open(sys.argv[1], encoding='utf-8').read().split('\n')
start = next((i for i, l in enumerate(lines) if 'return when (cmd)' in l), None)
cmds = []
for l in lines[start + 1:]:
    m = re.match(r'^            "([^"]+)" -> \{', l)
    if m:
        cmds.append(m.group(1))
    if l == '    }':
        break
# 逐 cmd 给一个「不会破坏设备数据」的 payload。
# 破坏性命令（deleteProfile / setActive / providerSwitch ...）一律给不存在的
# 目标 id，走「找不到」的错误分支 —— 照样验证回包契约，不动用户数据。
# expect：预期这条命令走成功分支还是错误分支。契约测试不关心业务结果，
# 但「预期错误却回 ok=true」往往说明分支走偏了（或 payload 打到了真数据）。
P = {
  'listProfiles':          ({}, 'ok'),
  'saveProfile':           ({'profile': {'name': '__ct__', 'host': ''}}, 'any'),
  'deleteProfile':         ({'id': '__ct_missing__'}, 'ok'),   # 删不存在的 id：幂等成功
  'setActive':             ({'id': '__ct_missing__'}, 'ok'),   # 同上
  'toggleFavorite':        ({'profileId': '__ct_missing__', 'node': '__ct__'}, 'error'),
  'setFavorites':          ({'profileId': '__ct_missing__', 'nodes': []}, 'error'),
  'setFailoverEnabled':    ({'enabled': False}, 'ok'),
  'getFailoverStatus':     ({}, 'ok'),
  'providerCapabilities':  ({}, 'any'),      # 取决于有没有激活的路由器
  'providerVersion':       ({}, 'any'),
  'providerGroups':        ({}, 'any'),
  'providerSwitch':        ({'group': '__ct__', 'node': '__ct__'}, 'any'),
  'providerDelay':         ({'node': '__ct__', 'timeoutMs': 1000}, 'any'),
  'providerConnections':   ({}, 'any'),
  'providerRules':         ({}, 'any'),
  'providerCloseOne':      ({'id': '__ct_missing__'}, 'any'),
  'providerCloseAll':      ({}, 'any'),
  'historyByNode':         ({'since': 0, 'until': 0}, 'ok'),
  'historyByHost':         ({'limit': 1}, 'ok'),
  'historyByDay':          ({'days': 1}, 'ok'),
  'historySample':         ({}, 'ok'),
  'historyInfo':           ({}, 'ok'),
  'migrateLegacy':         ({}, 'ok'),
  'exportConfig':          ({'password': 'x'}, 'error'),       # 短密码 → 错误分支
  'importConfig':          ({'path': '/nonexistent/__ct__.json'}, 'error'),
  'importConfigFromText':  ({'json': ''}, 'error'),
}
out = []
for c in cmds:
    payload, expect = P.get(c, ({}, 'any'))
    out.append({'cmd': c, 'payload': payload, 'expect': expect})
print(json.dumps(out, ensure_ascii=False))
PY
)
  JS=${JS/__CMDS__/$PAYLOADS}
  printf '%s' "$JS" > /tmp/oc-contract.js

  info "冷启动 App 并注入契约测试脚本…"
  adb logcat -c >/dev/null 2>&1
  adb shell am force-stop "$PKG" >/dev/null 2>&1
  sleep 2
  B64=$(base64 -w0 /tmp/oc-contract.js)
  adb shell am start -n "$PKG/.MainActivity" --es js_b64 "$B64" >/dev/null 2>&1

  # 等测试跑完（26 个 cmd 串行，每个最长 30s，但正常都是毫秒级）
  LINE=""
  for _ in $(seq 1 60); do
    sleep 2
    LINE=$(adb logcat -d -s chromium 2>/dev/null | grep -a 'OCCT ' | tail -1)
    if printf '%s' "$LINE" | grep -q '"done":true'; then break; fi
  done
  if [ -z "$LINE" ]; then
    bad "60 秒内没有收到测试结果（App 没起来 / 注入没生效）"
    return 1
  fi
  JSON=$(printf '%s' "$LINE" | sed 's/.*OCCT //' | sed 's/", source:.*$//' | sed 's/"$//')

  # 结果判定
  python3 - "$JSON" <<'PY'
import json, sys
raw = sys.argv[1]
try:
    d = json.loads(raw)
except Exception as e:
    print('FAIL 结果 JSON 解析失败: %s' % e)
    print(raw[:400])
    sys.exit(1)
results = d.get('results', [])
app_len = d.get('appLen', -1)
expect = {c['cmd']: c.get('expect', 'any') for c in d.get('cmds', [])}
npass = nfail = 0
for r in results:
    name = r.get('cmd')
    probs = []
    if not r.get('settled'):
        probs.append('30s 内没回包')
    else:
        if not r.get('idMatch'):
            probs.append('回包 id=%r != 请求 id=%r' % (r.get('replyId'), r.get('id')))
        if not r.get('hasOk'):
            probs.append('回包没有布尔 ok')
        if r.get('ok') is False and not r.get('error'):
            probs.append('ok=false 但没有 error')
        if r.get('threw'):
            probs.append('调用抛异常: %s' % r['threw'])
        e = expect.get(name, 'any')
        if e == 'ok' and r.get('ok') is False:
            probs.append('预期成功却失败: %s' % r.get('error'))
        if e == 'error' and r.get('ok') is True:
            probs.append('预期失败却成功（payload 可能打到真数据）')
    tag = 'PASS' if not probs else 'FAIL'
    if probs:
        nfail += 1
    else:
        npass += 1
    extra = ''
    if r.get('ok') is False:
        extra = ' (ok=false: %s)' % r.get('error', '')
    elif r.get('ok') is True:
        extra = ' (ok=true)'
    print('%-4s %-24s %s%s' % (tag, name, '; '.join(probs), extra))
print('----')
print('回包契约：%d 通过 / %d 失败' % (npass, nfail))
print('页面渲染：app.innerHTML.length = %d %s' % (
    app_len, '(渲染正常)' if app_len and app_len > 1000 else '(疑似白屏！)'))
sys.exit(0 if nfail == 0 and app_len and app_len > 1000 else 1)
PY
  RC=$?
  if [ "$RC" -eq 0 ]; then
    ok "真机契约测试通过（全部 cmd 都带 id 回包，页面渲染正常）"
  else
    bad "真机契约测试有失败项（见上表）"
  fi
}

# ---------------------------------------------------------------- main
printf '\033[1m桥接契约测试\033[0m  mode=%s\n' "$MODE"
if [ "$MODE" = "device" ]; then
  device_check
else
  static_check
fi

printf '\n\033[1m汇总\033[0m 通过 %d / 失败 %d\n' "$PASS" "$FAIL"
if [ "$FAIL" -gt 0 ]; then
  printf '失败项:%s\n' "$FAILED_NAMES"
  exit 1
fi
exit 0
