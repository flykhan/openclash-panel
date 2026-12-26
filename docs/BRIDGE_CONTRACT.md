# 桥接契约（Native ↔ WebView）

`app/src/main/java/com/flykhan/openclash/MainActivity.kt` 的桥接层，回包必须经过
**唯一漏斗** `reply()`。本文档是它的契约、事故背景、核对结果与回归方式。

---

## 1. 为什么要有这条契约

`docs/POSTMORTEM.md` 记录了三次同构事故：**关联 id 丢失 → 回包匹配不到 pending
Promise → Promise 永不 settle → UI 表现为「点了没反应」或「一直转圈」，且没有任何
错误提示**。

| 次 | 丢失点 | 触发条件 | 用户可见症状 |
| --- | --- | --- | --- |
| 1 | 传输通道本身不回前端 | 特定 ROM 的 WebView | 全部桥接功能无响应 |
| 2 | 信封 id 被 payload 覆盖 | payload 里带业务 `id` | 删除/切换路由器无反应 |
| 3 | catch 兜底回包不带 id | 导入失败 / 任何 SSH 失败 | 按钮一直转；错误变成「超时」 |

三次的修复都是**在出事的那一行加局部补丁**。根因不是粗心，而是架构把「请求-响应
关联」这个横切关注点，实现成了 15 处各自负责的局部代码。

因此本期的结构性修复只有一条原则：

> **关联 id 是基础设施，不是业务字段。所有回包必须经过一个签名强制带 id 的漏斗。**

---

## 2. 回包信封格式

```jsonc
{
  "__ocId": "b12",          // 信封关联 id（保留字段）
  "ok": true,               // 布尔，必有
  "error": "密码至少 8 位",  // 仅 ok=false 时出现
  "profiles": [...],        // 业务 payload 的字段**摊平**在顶层
  "activeId": "..."
}
```

### 2.1 为什么 id 叫 `__ocId` 而不是 `id`

payload 里到处是业务 `id`：`providerCloseOne` 的连接 id、`setActive`/`deleteProfile`
的路由器 id、`toggleFavorite` 的 profile id。它们和信封 id 共用一个 `id` 字段时，
业务值一覆盖，原生回包就找不到回调（第 2 次事故）。`__ocId` 是保留字段，业务
payload 无论如何都碰不到它。

**注意**：`id` 字段在回包里只有一种情况会出现 —— SSH 通道的 legacy 别名
（见 2.3）。别在业务 payload 里发明 `id` 语义。

### 2.2 为什么 payload 是摊平的

前端 14 处调用点读的是**顶层字段**（`r.profiles` / `r.activeId` / `r.switched`…）。
如果包一层 `payload`，这些调用点全要改，而它们大部分不在本次允许修改的文件里。

摊平不等于「共用命名空间」：`reply()` 先摊平 body，**再**写 `__ocId` / `ok` /
`error`，并且跳过 body 里与保留字段同名的键。所以业务键盖不到信封上。

```kotlin
body.keys().forEach { k ->
    if (k != ENVELOPE_ID && k != "ok" && k != "error") o.put(k, body.get(k))
}
```

### 2.3 两条通道

| 通道 | 常量 | 前端回调 | 信封 id 字段 | 用途 |
| --- | --- | --- | --- | --- |
| bridge | `CHANNEL_BRIDGE` | `__ocBridgeReply` | `__ocId` | 全部 26 个 `cmd` |
| ssh | `CHANNEL_SSH` | `__ocSshReply` | `__ocId` + `id`（legacy） | `ssh()` 单条命令 |

SSH 通道的前端回调是更早的协议，读 `data.id`。为了让老前端和新前端都能认，这条
通道**同时**写 `__ocId` 和 `id`。两条通道互不覆盖。

---

## 3. 漏斗签名与实现

```kotlin
/**
 * 唯一的回包出口。签名强制带 id —— 这是三次 Promise 挂起事故的根因：
 * 回包曾经是各分支手拼 JSONObject，只要有一处漏了 id，前端的
 * __ocBridgeReply 就找不到对应 Promise，永久挂起。
 */
private fun reply(
    id: String,
    ok: Boolean,
    error: String? = null,
    body: JSONObject = JSONObject(),
    channel: String = CHANNEL_BRIDGE,
    legacyIdField: Boolean = false
) {
    if (id.isEmpty()) dbg("reply() 收到空 id（channel=$channel ok=$ok）—— 调用方把关联 id 丢了")
    val o = JSONObject()
        .put(ENVELOPE_ID, id)   // "__ocId"
        .put("ok", ok)
    body.keys().forEach { k ->
        if (k != ENVELOPE_ID && k != "ok" && k != "error") o.put(k, body.get(k))
    }
    if (legacyIdField) o.put("id", id)
    if (error != null) o.put("error", error)
    val js = "window." + replyFn(channel) + " && window." + replyFn(channel) +
        "(" + o.toString() + ");"
    runOnUiThread { webView.evaluateJavascript(js, null) }
}
```

设计要点：

1. **`id: String` 是必填参数** —— 漏 id 编译不过，不是「记得写」。
2. **`error` 默认 `null`** —— 成功路径不写 `error` 键，前端不会误判。
3. **空 id 有日志** —— 把「上游把 id 丢了」从静默挂起变成 `debug.log` 里一行。
4. **`runOnUiThread`** —— 调用方在 `@JavascriptInterface` 的 executor 线程上，
   漏斗自己切主线程，业务代码不用管。
5. **两条通道常量** —— 除 `setupBridge` 外不要新增通道：每多一条通道就是多一个
   能漏 id 的地方。

### 3.1 业务分支里的两个局部工具

`handleBridgeCall` 内部定义了两个 tool，它们都落到漏斗上：

```kotlin
fun replyOk(extra: JSONObject = JSONObject()): JSONObject {
    reply(reqId, true, null, extra)
    return extra              // 返回值只用来让 when 收口
}
fun replyFailThen(error: String): JSONObject {
    reply(reqId, false, error)
    return JSONObject()
}
```

`handleBridgeCall` 的返回值**不再是回包信封**，只是 payload。信封统一由 `reply()`
拼。`when (cmd)` 的每个分支必须返回 `JSONObject`（Kotlin 的类型要求），所以失败
分支写成 `return replyFailThen("...")`，一行收口。

> **踩过的坑**：`when` 的某个分支如果只调了 `replyFail(...)`（返回 `Unit`）而没有
> `return`，整个 `when` 的类型会被拉成 `Unit`，编译报
> `Return type mismatch: expected 'JSONObject', actual 'Unit'`。现在每个分支都是
> `return replyOk(...)` / `return replyFailThen(...)`。

---

## 4. 替换前后对比

| 指标 | 改前 | 改后 |
| --- | --- | --- |
| `put("ok"` 代码行数（手拼回包） | **15** | **1**（仅漏斗内部） |
| `put("id", id)` 手拼行数 | 13 | **0** |
| 漏 id 的回包站点 | 2（`ssh()` catch、`call()` catch） | **0** |
| 回包漏斗调用点 | 0 | **58**（`replyOk` 28 + `replyFailThen` 20 + `reply(` 10） |
| 前端 `bridgeCall` 超时 | 无 | **30 秒**（与 `ssh()` 对齐） |

统计口径说明：`grep -c 'put("ok"'` 会数到注释里的历史说明（改后共 3 处，其中
代码 1 处）。契约测试用「去掉注释后再数」的口径，见
`tools/bridge-contract-test.sh`。

### 4.1 逐个核对（26 个 cmd × 成功/失败两条路径）

| # | cmd | 成功路径 | 失败路径 | 漏 id？ |
| --- | --- | --- | --- | --- |
| 1 | `listProfiles` | `return replyOk(...)` | 无（不抛） | 否 |
| 2 | `saveProfile` | `return replyOk(...)` | 异常上抛 → `call()` 兜底 `reply(id,...)` | 否 |
| 3 | `deleteProfile` | `return replyOk()` | 同上 | 否 |
| 4 | `setActive` | `return replyOk()` | 同上 | 否 |
| 5 | `toggleFavorite` | `return replyOk(...)` | `return replyFailThen("profile not found")` | 否 |
| 6 | `setFavorites` | `return replyOk(...)` | `return replyFailThen("profile not found")` | 否 |
| 7 | `setFailoverEnabled` | `return replyOk(...)` | 异常上抛 → `call()` 兜底 | 否 |
| 8 | `getFailoverStatus` | `return replyOk(...)` | 异常上抛 → `call()` 兜底 | 否 |
| 9 | `providerCapabilities` | `return replyOk(...)` | `return replyFailThen("未配置路由器…")` | 否 |
| 10 | `providerVersion` | `return replyOk(...)` | 同上 | 否 |
| 11 | `providerGroups` | `return replyOk(...)` | 同上 | 否 |
| 12 | `providerSwitch` | `return replyOk(...)` | 同上 | 否 |
| 13 | `providerDelay` | `return replyOk(...)` ×2（有/无延迟） | 同上 | 否 |
| 14 | `providerConnections` | `return replyOk(...)` | 同上 | 否 |
| 15 | `providerRules` | `return replyOk(...)` | 同上 | 否 |
| 16 | `providerCloseOne` | `return replyOk(...)` | 同上 | 否 |
| 17 | `providerCloseAll` | `return replyOk(...)` | 同上 | 否 |
| 18 | `historyByNode` | `return replyOk(...)` | 异常上抛 → `call()` 兜底 | 否 |
| 19 | `historyByHost` | `return replyOk(...)` | 同上 | 否 |
| 20 | `historyByDay` | `return replyOk(...)` | 同上 | 否 |
| 21 | `historySample` | `return replyOk(...)` | 同上 | 否 |
| 22 | `historyInfo` | `return replyOk(...)` | 同上 | 否 |
| 23 | `migrateLegacy` | `return replyOk()` | 同上 | 否 |
| 24 | `exportConfig` | `return replyOk(...)` | `return replyFailThen("密码至少 8 位")` | 否 |
| 25 | `importConfig` | `return replyOk(...)` | 3 个前置校验 + catch → `replyFailThen` | 否 |
| 26 | `importConfigFromText` | `return replyOk(...)` | 空内容 + catch → `replyFailThen` | 否 |
| — | *unknown cmd* | — | `reply(reqId, false, "unknown cmd: …")` | 否 |
| — | *`ssh`（ssh 通道）* | `reply(id, true, body=…, channel=SSH, legacyIdField=true)` | `reply(id, false, error=…, channel=SSH, legacyIdField=true)` | 否（**本期修掉的 live bug**） |

`call()` 的兜底路径（`handleBridgeCall` 抛出未捕获异常）也走漏斗：

```kotlin
var ok = true
var error: String? = null
val body = try {
    kotlinx.coroutines.runBlocking { handleBridgeCall(req) }
} catch (e: Exception) {
    ok = false
    error = e.message ?: e.toString()
    JSONObject()
}
reply(id, ok, error, body)
```

---

## 5. `ssh()` 的 live bug（本期修复）

**改前**（`POSTMORTEM.md` 记的那处）：

```kotlin
fun ssh(payload: String) {
    executor.execute {
        val reply = try {
            handle(JSONObject(payload))
        } catch (e: Exception) {
            JSONObject().put("ok", false).put("error", e.message ?: e.toString())  // ← 没有 id
        }
        ...
    }
}
```

`SshRunner.exec` 标注 `@Throws(Exception::class)`，连接被拒 / 密码错 / 超时 / DNS
失败都会抛 `JSchException`。异常落进这个没有 id 的 catch →
`__ocSshReply` 静默丢弃（`if (!data || !data.id) return;`）→ Promise 挂到 35 秒超时
→ reject 出**假的**「SSH 超时」，真实原因被吞。

**改后**：

```kotlin
val req = try { JSONObject(payload) } catch (_: Exception) { JSONObject() }
val id = req.optString("__ocId").ifEmpty { req.optString("id") }
try {
    val r = SshRunner.exec(...)
    reply(id, true, body = JSONObject().put("code", r.code).put("out", r.out).put("err", r.err),
          channel = CHANNEL_SSH, legacyIdField = true)
} catch (e: Exception) {
    reply(id, false, error = e.message ?: e.toString(),
          channel = CHANNEL_SSH, legacyIdField = true)
}
```

旧 `handle()` 函数（只被 `ssh()` 调用的死代码）已删除，避免同一逻辑存在两份。

---

## 6. 前端契约

`app/src/main/assets/web/app.js`：

### 6.1 `__ocBridgeReply` 读 `__ocId`（带兼容回退）

```js
window.__ocBridgeReply = function (data) {
  if (!data) return;
  const id = data.__ocId || data.id;        // 两个都认，兼容老原生包
  if (!id) { console.warn('[OC] 桥接回包缺 id，丢弃:', data); return; }
  let flat = data;
  if (data.payload && typeof data.payload === 'object') {
    flat = Object.assign({}, data.payload, { __ocId: id, id: id, ok: data.ok });
    if (data.error) flat.error = data.error;
  }
  const cb = bridgePending.get(id);
  if (cb) { bridgePending.delete(id); cb(flat); }
  else console.warn('[OC] 桥接回包无对应请求:', id);
};
```

三个要点：

1. **读 `__ocId`**，回退 `id`（老原生包/SSH 通道）。只读 `data.id` 会直接
   `return`，所有 14 处 `bridgeCall` 挂起 → `refreshRouters().then(render)` 永不
   settle → **整页白屏**（2026-12 真机实测过一次）。
2. **摊平 `payload`**（如果原生发的是嵌套格式）：14 处调用点读顶层字段。
3. **未知 id 打 `console.warn`** 而不是静默 `return` —— 静默丢弃是最贵的错误处理。

### 6.2 `bridgeCall` 的 30 秒超时

```js
function bridgeCall(cmd, payload, timeoutMs) {
  return new Promise((resolve, reject) => {
    ...
    const id = 'b' + (++bridgeSeq);
    const timer = setTimeout(() => {
      bridgePending.delete(id);                 // 必须删，否则内存泄漏
      reject(new Error('桥接超时: ' + cmd));     // 带 cmd，排障能定位到具体命令
    }, timeoutMs || 30000);                     // 30 秒，与 ssh() 对齐
    bridgePending.set(id, (data) => {
      clearTimeout(timer);
      if (data.ok === false) reject(new Error(data.error || '调用失败'));
      else resolve(data);
    });
    ...
  });
}
```

**这条超时是最后一道网**：它不能让漏 id 不发生，但它保证「发生了也不会永久转圈」。
`ssh()` 因为踩过坑早有超时（35 秒），`bridgeCall` 后来新增时没有继承 —— 同一份
代码里已经有正确实现，新增代码必须复用它。

---

## 7. 回归方式

### 7.1 静态检查（不需要设备，CI 可跑）

```bash
bash tools/bridge-contract-test.sh
```

检查 8 项：

1. 从 `handleBridgeCall` 的 `return when (cmd)` 提取全部 `cmd`（当前 **26** 个）
2. 每个 `cmd` 分支都调用了回包漏斗（`replyOk` / `replyFailThen` / `reply`）
3. `put("ok"` 代码行数 ≤ 1（只允许漏斗内部那一处）
4. 信封 id 是保留字段 `__ocId`
5. `reply()` 签名带 `id: String`
6. 回包调用点总数 ≥ `cmd` 数
7. `ssh()` 走漏斗（`channel = CHANNEL_SSH`）且带 `legacyIdField = true`
8. `app.js` 读 `__ocId`、`bridgeCall` 有超时、`node --check` 语法通过

当前结果：**37 项通过 / 0 失败**。

### 7.2 真机契约测试

```bash
bash tools/build-check.sh          # 先构建（测试需要 debug APK）
bash tools/bridge-contract-test.sh --device
```

流程：

1. 装 debug 包，冷启动
2. 用 `am start --es js_b64 <base64>` 注入 `tools/bridge-contract-test.js`
3. 注入脚本**直接打原生桥**（不经过 `app.js` 的 `bridgeCall`，因为那个函数不暴露
   请求 id），对 26 个 `cmd` 逐个断言：
   - 回包有 `__ocId` 且 `===` 请求 id
   - 回包有布尔 `ok`
   - `ok=false` 时必须有 `error`
   - 30 秒内 settle
4. 断言页面真的渲染出来（`#app.innerHTML.length > 1000`，白屏即失败）
5. 收尾删掉测试可能创建的空 host 垃圾 profile

结果分片通过 `OCCT-PART n/m` 打到 logcat，由 `tools/bridge-logcat-parse.py`
按序号拼回整包 JSON（logcat 单行上限约 4000 字符，整包会被截断）。

当前结果（设备 `AGQVVB2B21000212`）：**26/26 通过，页面渲染正常
（`#app.innerHTML.length = 151871`）**。

### 7.3 测试 payload 的安全约定

契约测试**不破坏用户数据**：

| 命令类别 | payload 策略 |
| --- | --- |
| 只读（`listProfiles` / `history*` / `getFailoverStatus`） | 空 payload 或最小参数 |
| 破坏性（`deleteProfile` / `setActive` / `providerClose*`） | 不存在的 id `__ct_missing__` |
| `saveProfile` | 空 host（正常不该入库；万一入了，收尾自动删） |
| `exportConfig` | 短密码（走错误分支，不写文件） |
| `importConfig` | 不存在的路径 |
| `importConfigFromText` | 空文本 |

`expect` 字段标出每条命令预期走成功还是失败分支，用来发现「payload 意外打到真
数据」（预期失败却成功 → 报警）。

---

## 8. 本次改动未能验证的部分（诚实清单）

| 项 | 状态 | 说明 |
| --- | --- | --- |
| 26 个 cmd 的回包契约 | ✅ 真机验证 | 26/26 带 id、30 秒内 settle |
| 页面渲染 | ✅ 真机验证 | `#app.innerHTML.length = 151871` |
| `ssh()` 失败带 id | ⚠️ **未真机验证** | 需要一台「密码故意配错」的路由器。当前设备上的路由器 SSH 可用，失败分支走不到。代码路径已核对，且 `ssh()` 与 `handleBridgeCall` 共用同一个 `reply()` 漏斗 |
| 第 2 次事故场景（业务 id 覆盖信封 id） | ⚠️ 未真机回归 | `setActive` / `deleteProfile` / `providerCloseOne` 都带业务 `id`，真机测试覆盖了「带业务 id 的请求能拿到正确回包」，但没有构造「payload 里有 `__ocId` 键」的对抗性用例。契约测试的静态检查项 4 保证漏斗用保留字段 |
| 30 秒超时真的触发 | ⚠️ 未真机验证 | 触发需要原生不回包（例如主线程卡死）。超时逻辑与 `ssh()` 同款写法，`node --check` 通过，但没做过故障注入 |
| ROM 兼容性 | ⚠️ 未验证 | 仍是 `addJavascriptInterface` + `evaluateJavascript`（POSTMORTEM 记录第 1 次事故与 ROM 相关）。本次没换通道，也没在多台 ROM 上回归 |
| 真机 SSH 成功路径 | ✅ 未覆盖 | 当前测试没跑 `ssh` 命令（它走独立通道，且需要真实路由器凭据） |

---

## 9. 新增回包站点时必须遵守的规则

1. **不许手拼 `JSONObject().put("ok", ...)`**。契约测试第 3 项会拦。
2. **新命令加进 `handleBridgeCall` 的 `when (cmd)`**，成功 `return replyOk(body)`，
   失败 `return replyFailThen("...")`。分支必须返回 `JSONObject`。
3. **不要新增回包通道**。要新通道请先想清楚：它是怎么保证带 id 的？
4. **改了信封格式就两边一起改**：原生 `reply()` 和前端 `__ocBridgeReply` 是同一份
   契约的两半。2026-12 那次白屏就是原生单方面把 `id` 换成 `__ocId`、没同步前端。
5. **改完跑**：

```bash
bash tools/bridge-contract-test.sh            # 静态（必跑）
bash tools/build-check.sh                     # 构建（必跑）
cd app/src/main/assets/web && node --check app.js
bash tools/bridge-contract-test.sh --device   # 有设备时（推荐）
```
