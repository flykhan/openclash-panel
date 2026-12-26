/*
 * 桥接契约测试 —— 注入到 App 的 WebView 里执行（tools/bridge-contract-test.sh --device）
 *
 * 为什么是「注入 JS」而不是 adb 读状态：原生回包是 evaluateJavascript 推给前端的，
 * 「Promise 到底 settle 没有」只有前端页面自己知道。注入通道复用
 * MainActivity.handleDebugIntent（am start --es js_b64 <base64>）。
 *
 * 断言（每个 cmd 一条）：
 *   1. 回包有 __ocId，且 === 请求 id
 *   2. 回包有布尔 ok
 *   3. ok=false 时必须有 error
 *   4. 30 秒内 settle（不挂起）
 *
 * 这里**故意不经过 app.js 的 bridgeCall**：那个函数不暴露请求 id，拿不到
 * 「回包 id === 请求 id」这条最关键的断言。app.js 那层（超时、摊平 payload、
 * __ocId 兼容回退）由 shell 脚本的静态检查 + e2e 冒烟测试覆盖。
 *
 * 下面 var cmds 那一行会被 shell 替换成真实的 cmd 清单（含 payload 和 expect）。
 * expect：'ok' 预期成功 / 'error' 预期失败 / 'any' 都行（取决于设备上有没有配置）。
 */
(function () {
  var TIMEOUT = 30000;
  var seq = 0;
  var results = [];
  var cmds = __CMDS_PLACEHOLDER__;
  var pending = {};

  // 挂一个旁路监听拿回包。原来那个 __ocBridgeReply 仍然调用（页面自己的
  // Promise 也要正常 settle，不然渲染不出来）。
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
    var timer = setTimeout(function () {
      if (settled) return;
      settled = true;
      delete pending[id];
      rec.settled = false;
      rec.error = 'NO_REPLY_IN_' + TIMEOUT + 'MS';
      results.push(rec);
      done();
    }, TIMEOUT);
    pending[id] = {
      timer: timer,
      done: function (data) {
        if (settled) return;
        settled = true;
        rec.settled = true;
        rec.replyId = (data.__ocId !== undefined) ? data.__ocId : data.id;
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
      clearTimeout(timer);
      rec.settled = true;
      rec.threw = String((e && e.message) || e);
      results.push(rec);
      done();
    }
  }

  // 收尾：删掉测试可能创建的空 host 垃圾 profile（saveProfile 的 payload 故意
  // 用空 host，正常不该入库；万一入了就清掉，别拿用户设备当测试垃圾桶）。
  // 清理结果只记在 cleanup 里，失败不影响契约结论。
  function cleanupAndEmit() {
    var cleanup = [];
    var orig2 = window.__ocBridgeReply;
    var emitted = false;
    function emit() {
      if (emitted) return;
      emitted = true;
      var text = JSON.stringify({
        done: true,
        n: results.length,
        appLen: (document.getElementById('app') || {}).innerHTML ?
          document.getElementById('app').innerHTML.length : -1,
        cleanup: cleanup,
        cmds: cmds,
        results: results
      });
      // logcat 单行上限约 4000 字符，整包 JSON 会被截断。分片发，shell 侧拼回来。
      var CHUNK = 3000;
      var parts = [];
      for (var k = 0; k < text.length; k += CHUNK) {
        parts.push(text.slice(k, k + CHUNK));
      }
      for (var m = 0; m < parts.length; m++) {
        console.log('OCCT-PART ' + (m + 1) + '/' + parts.length + ' ' + parts[m]);
      }
    }
    setTimeout(emit, 8000);
    window.__ocBridgeReply = function (data) {
      if (typeof orig2 === 'function') orig2(data);
      var id = data && (data.__ocId || data.id);
      if (id !== 'ct-cleanup') return;
      window.__ocBridgeReply = orig2;
      var junk = (data.profiles || []).filter(function (p) { return !p.host; });
      var j = 0;
      (function del() {
        if (j >= junk.length) { emit(); return; }
        var p = junk[j++];
        window.OCBridge.call(JSON.stringify({
          __ocId: 'ct-del-' + j, cmd: 'deleteProfile', id: p.id
        }));
        setTimeout(del, 200);
      })();
    };
    window.OCBridge.call(JSON.stringify({ __ocId: 'ct-cleanup', cmd: 'listProfiles' }));
  }

  var i = 0;
  function next() {
    if (i >= cmds.length) { cleanupAndEmit(); return; }
    var c = cmds[i++];
    callNative(c.cmd, c.payload || {}, next);
  }
  // 等页面真正渲染出来再打：白屏时这些调用也会挂，正好被测出来
  setTimeout(next, 800);
})();
