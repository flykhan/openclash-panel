# OpenClash Panel 复盘：四类反复出现的问题

> 复盘对象：`openclash-panel`（Android App，控制路由器上的 OpenClash / mihomo）
> 复盘时间：2026-12-26
> 项目跨度：24 个提交，2026-12-25 21:01 → 2026-12-26 11:22（约 14 小时 21 分），4 个版本（v1.0 → v1.3.0）
>
> **标记约定**：`【事实】` = 有代码行号 / git 提交 / 真机数据支撑，可复现；`【推测】` = 合理但未验证，需要额外取证。

## 证据来源

| 来源 | 怎么拿的 |
| --- | --- |
| 真机历史库 | `adb shell "run-as com.flykhan.openclash cat databases/history.db" > /tmp/history.db`（App 是 debug 构建，`run-as` 可用） |
| 真机崩溃日志 | `adb shell cat /sdcard/Android/data/com.flykhan.openclash/files/crash.log` |
| 真机调试日志 | `adb shell cat /sdcard/Android/data/com.flykhan.openclash/files/debug.log` |
| 设备环境 | `adb shell getprop ro.product.brand` / `dumpsys deviceidle whitelist` / `cmd appops get` |
| 路由器真实累计 | `curl -H "Authorization: Bearer <secret>" http://192.168.66.1:9090/connections` |
| 代码与历史 | 仓库源码 + `git log` / `git show` |

设备：**HONOR ANN-AN00，Android 15（SDK 35）**，App `targetSdk=36`、`minSdk=26`。

> **行号基准**：本文所有代码行号取自分析时的 HEAD（`bc96971`）。分析期间工作区有并发的未提交改动（`app/build.gradle.kts`、`app.js`、`page-settings.js`、`MainActivity.kt`），行号可能已经漂移；引用时以**函数名 / 字段名**为准。文中引用的真机数据取自 2026-12-26 11:20 安装的构建。

---

## 问题 1：流量历史为什么失败

### 发生了什么（事实，带证据）

用户原话：「这他妈的是一个没用的东西」「每次都要手动点，点了之后才取这一段时间内的流量统计，不是整体统计，屁用没有」。

**真机库里的实际内容**（`/tmp/history.db`，`run-as` 拉出）：

```
rows=267   distinct_ticks=9
first=2026-12-25 22:18:37   last=2026-12-26 10:15:05   （跨度 11h56m）
```

9 次采样的精确时刻与间隔：

| # | 时刻 | 距上一次 | 本次写入行数 |
| --- | --- | --- | --- |
| 1 | 12-25 22:18:37 | — | 9 |
| 2 | 12-25 22:19:48 | +71 s | 14 |
| 3 | 12-25 22:21:13 | +85 s | 24 |
| 4 | 12-26 00:06:39 | **+1 h 44 m 56 s** | 28 |
| 5 | 12-26 10:11:05 | **+10 h 04 m 26 s** | 30 |
| 6 | 12-26 10:12:05 | +60 s | 30 |
| 7 | 12-26 10:13:05 | +60 s | 32 |
| 8 | 12-26 10:14:05 | +60 s | 40 |
| 9 | 12-26 10:15:05 | +60 s | 43 |

`【事实】` 按 60 秒一次算，11h56m 应该有 **716 次**采样，实际 **9 次**，覆盖率 **1.3%**。

`【事实】` 第 6–9 次间隔精确等于 60 秒 —— 采样循环本身没写错，它跑起来时是准的。

**这个功能不只是稀疏，它记的不是总量。**

同一个时刻，从路由器直接读 `/connections`：

```
uploadTotal   : 40,369,228      （38.50 MiB）
downloadTotal : 11,953,744,372  （11.13 GiB）
活动连接数    : 23
连接累加 up   : 88,529
连接累加 down : 171,446
```

App 历史库 12 小时累计：**up 1,051,776 B（1.00 MiB）/ down 3,105,994 B（2.96 MiB）**。

`【事实】` 下载量只捕捉到 **0.026%**，上传 **2.6%**。（窗口不同：mihomo 的累计是核心启动至今，App 是这 12 小时，所以比值不能直接当"丢失率"读；但 12 小时只记到 3 MB，而核心总数是 11 GB，量级差距无法用窗口解释。）

`【事实】**同一个 App 自相矛盾**：连接页显示的是真实累计（`page-net.js:183-184` 读 `downloadTotal`/`uploadTotal`，标签写「本机累计上传/下载」），历史页显示的是 2.96 MB。用户同时看两个页面会得到两个差 4000 倍的数字。

### 根因分析

**直接原因一：采样宿主根本没在跑。**

`【事实】` 采样循环挂在 `NodeMonitorService` 里（`NodeMonitorService.kt:225-239`），而该服务**只能由用户在设置页手动点开关启动**（`page-settings.js:432-433`）。`AndroidManifest.xml` 里：

- 没有 `RECEIVE_BOOT_COMPLETED`，没有开机自启；
- 没有 `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`；
- 设备 `dumpsys deviceidle whitelist` 共 67 条，**没有 `com.flykhan.openclash`**（未豁免电池优化）；
- `cmd appops get com.flykhan.openclash RUN_IN_BACKGROUND` → `No operations.`（未显式放行）。

`【事实】` 真机崩溃日志第一条就是采样宿主的死亡证明：

```
=== 2026-12-25 21:31:59 (thread main) ===
android.app.RemoteServiceException$ForegroundServiceDidNotStartInTimeException:
  Context.startForegroundService() did not then call Service.startForeground()
  ...
  at com.flykhan.openclash.MainActivity$setupBridge$1.startMonitor(MainActivity.kt:179)
```

`【事实】` 原因是 `onStartCommand` 把 `startForeground()` 放在了异步协程里：先 `AppConfigStore.load()` 读 Keystore 加密配置、再 `isUsable()` 判断，然后才 `pushNotification()` → `startForeground()`（`NodeMonitorService.kt:127-145`）。系统给 `startForegroundService()` 的窗口约 5 秒，读 Keystore + 首次 IO 一慢就超时，**进程直接被杀，采样一次都不会发生**。

`【推测】` 00:06 → 10:11 那 10 小时 04 分的空洞，最可能是「进程活着但网络被掐」：Android 15 上未豁免电池优化的应用在深度 Doze 阶段网络访问会被挂起，HONOR 还有自己的一套后台管控。**这一条无法从现有数据区分**——原因见下面「系统原因」。

**直接原因二：数据源用错了，把唯一正确的字段丢了。**

`【事实】` mihomo 的 `/connections` 响应长这样：

```
{ "downloadTotal": ..., "uploadTotal": ..., "connections": [...], "memory": ... }
```

`HistoryRecorder.fetchConnectionsOnce` 拿到这个 JSON 后**只读 `connections`**（`HistoryRecorder.kt:207-208`）：

```kotlin
val root = JSONObject(body)
val arr = root.optJSONArray("connections") ?: return emptyList()
```

`downloadTotal` / `uploadTotal` 被直接丢弃。而仓库里**本来就有读这两个字段的代码**：

- `MihomoProvider.kt:141-142` 读 `uploadTotal` / `downloadTotal`；
- `MihomoProvider.kt:92` 的注释白纸黑字写着：「mihomo 返回 `{downloadTotal, uploadTotal, connections: [...]}`，**我们只取 `connections`**」；
- `ProxyProvider.kt:75-82` 把这两个字段定义为 `ConnectionSnapshot` 的一部分，`MainActivity.kt:560-561` 回给前端，`page-net.js:183-184` 显示出来。

`【事实】` 也就是说：**回答「整体统计」所需的数字，就在这个功能已经发出的那次 HTTP 响应里，被主动扔掉了。**

**系统原因：失败是静默的，而且没有任何观测手段。**

`【事实】` 采样循环把一切异常吞掉（`NodeMonitorService.kt:229-237`）：

```kotlin
while (currentCoroutineContext().isActive) {
    try {
        delay(60_000L)
        recorder.sample()
        refreshNoticeExpiry()
    } catch (_: Throwable) {
        // 采样失败不能影响前台服务
    }
}
```

`【事实】` `HistoryRecorder.sample()` 可能抛 `NETWORK` / `AUTH` / `HTTP` / `PARSE` / `DB` 五类异常（`HistoryRecorder.kt:414-432`），全部落到这个空 catch 里。

`【事实】` 于是「服务没跑」「服务跑了但 Doze 掐了网络」「密钥改了」「库写失败」四种完全不同的故障，在库里留下**完全一样的结果：没有行**。`historyInfo` 桥接只回 `sizeBytes` / `rowCount` / `earliestSample` / `latestSample`（`MainActivity.kt:647-656`），没有「期望采样次数」「实际采样次数」「失败次数」。

`【事实】` 前端只显示 `earliestSample` 和 `latestSample` —— 一个「22:18 到 10:15，跨 12 小时」的区间，看起来像有 12 小时数据。**这个 UI 在结构上无法暴露稀疏。**

**根本原因：把「分维度归因」和「总量统计」当成同一件事，用采样增量同时承担两个目标。**

`【事实】` mihomo 确实不提供历史接口，**按节点 / 按域名的历史只能靠采样增量**——这个约束是真的，`ROADMAP.md:207` 写的设计就是「连接列表每次刷新时累加增量，按天归档」。

但「总量」不需要采样：`downloadTotal` / `uploadTotal` 就是核心自己的累计计数器，读一次就是真值。设计把两者混为一谈，于是**正确性被绑在了「App 必须一直跑着」这个最不可靠的前提上**。

`【事实】` 更糟的是，`/connections` 只列出**当前活跃**的连接。两次采样之间打开又关闭的连接，其全部流量永远不会被记录；采样间隔内连接关闭后，`computeDeltas` 只是把它从基线里摘掉（`HistoryRecorder.kt:384-394`），**它最后那段增量就丢了**。9 次采样里每次 14–43 行，正好对应当前 23 条活跃连接。

`【事实】` 项目里**已经有正确的 1 Hz 数据源，而且已经在订阅**：`MihomoClient.trafficFlow()`（`MihomoClient.kt:162-182`）订阅 `/traffic` WebSocket，每秒推一条 `{up, down}` 速率；`NodeMonitorService.observeTraffic()`（`NodeMonitorService.kt:200-219`）用它刷通知。**历史采样和实时速度用的是两个不同的、精度差 60 倍的数据源。**

**当初为什么这么设计（git 与文档证据）**

- `f5f5ab6`（22:10）建数据层 + 历史页 + 桥接，提交说明写「Verified on device: 4 samples recorded 160 rows」—— **4 次采样就宣布验证通过**。
- `36b24a1`（22:13）把采样挂进前台服务，60 秒一次。
- `9afcff6`（22:21）加重试、调超时、修 `upsertAggregates` 双计。
- `ROADMAP.md:217-218` 记录「用 `SQLiteOpenHelper` 而不是 Room」等技术选型，**没有任何一条记录讨论过「采样可靠性」或「数据覆盖率」**。
- `v1.2.0` 发布说明里有一句关键自述：「`HistoryRecorder` still talks to `/connections` directly instead of going through the provider (**kept deliberately to avoid touching a working path**)」—— `【事实】` 明知数据源不对，为了「不碰能跑的路径」而保留。

`【事实】` 唯一的自动化验证是提交里那个 `TempVerify.kt`（368 行，androidTest），它在 `9afcff6` 被当成「temporary debug code」删掉了。

### 影响范围

- **功能**：整个「历史」tab（总览、节点排行、域名 Top 20、按天趋势）在真机上不可用。
- **用户**：任何**没有手动打开常驻通知**的用户，历史页 100% 是空的；打开了的， overnight 也会断。
- **信任成本**：这是最高的一条。用户看到「有 12 小时数据」的区间，于是相信了数字，然后发现它跟路由器对不上。这比直接显示空更伤。
- **数据正确性**：`computeDeltas` 的「新连接」分支（`HistoryRecorder.kt:352-356`）把连接的**全部累计值**当成增量写入。App 重启后第一批采样会把所有现存连接的累计值一次性记进来 —— 这就是 README 第 233 行承认的「App 重启后的第一批历史采样会偏大」。它同时导致**跨重启的重复计数**。
- **相邻功能**：前台服务的 `startForeground` 竞态（`ForegroundServiceDidNotStartInTimeException`）不仅影响历史，**常驻通知本身也起不来**。

### 教训

1. **采样型数据的正确性不能建立在「进程一直活着」上。** 只要正确性依赖一个不可控的外部条件，那个条件一旦不成立，功能就是静默失效的。
2. **能用累计计数器的地方，不要用增量累加。** 累计计数器是「绝对值」，采样漏几次只是精度问题；增量累加是「相对值」，采样漏几次就是永久丢失，且不可恢复。
3. **「验证通过」的标准定得太低。** 4 次采样 160 行就写进提交说明，等于用「功能能跑」代替「功能跑对了」。
4. **可观测性不是附加项。** 如果一条链路失败时什么都不留，那么所有故障都会长得一样，排查成本变成无穷大。
5. **「为了不碰能跑的路径」是一笔会复利的债。** v1.2.0 那句自述，本质上是把一个已知错误数据源保留到了下一个版本。

### 建议的防范措施

**P0 —— 让总量正确（改动小，收益最大）**

1. `HistoryRecorder.fetchConnectionsOnce` 在解析 `connections` 的同一行代码里，多读两个字段：
   ```kotlin
   val upTotal   = root.optLong("uploadTotal", 0L)
   val downTotal = root.optLong("downloadTotal", 0L)
   ```
   存进新表 `totals(sampledAt, routerId, uploadTotal, downloadTotal, coreRestart)`。
   **总量页直接读这张表的最新一条**，不再从 `samples` 累加。

2. **跨核心重启的基线处理**：`totals` 里存上一条 `uploadTotal/downloadTotal`；若本次值 **小于** 上次值，判定核心重启，从本条重新起基线（不追溯修正历史）。这样即使采样只跑了几分钟，总量也是对的 —— **采样频率从「正确性前提」降级为「精度参数」**。

3. `historyInfo` 回包增加 `expectedTicks`（按 `earliestSample`/`latestSample` 和 60s 算）、`actualTicks`、`coverage`，前端在 `coverage < 0.5` 时**明确显示「数据不完整，只覆盖了 X% 的时间」**，而不是显示一个像样的区间。

**P1 —— 让采样可靠**

4. `NodeMonitorService` 覆写 `onTimeout(int, int)` 并调 `stopSelf()`。`【事实】` Android 15+ 对 `dataSync` 前台服务有 **24 小时累计 6 小时**的硬上限，超时后系统调 `onTimeout()`；不 `stopSelf()` 会抛 `RemoteServiceException` 崩溃（[Android 官方文档](https://developer.android.com/develop/background-work/services/fgs/timeout)）。当前代码没有覆写，App 在 Android 15 上跑到 6 小时会崩。

5. `onStartCommand` 里**第一步就 `startForeground()`**（用一条「正在启动」的通知），把配置读取放到之后。这一条能直接消掉 `ForegroundServiceDidNotStartInTimeException`。

6. 首次启动时检测 `PowerManager.isIgnoringBatteryOptimizations()`，为 false 就在设置页给一个「允许后台运行」按钮，跳 `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS`；同时声明 `RECEIVE_BOOT_COMPLETED` 并加一个 `BOOT_COMPLETED` receiver 自启服务。

7. 采样循环里**记录失败**：`catch (e: Throwable)` 改成写一条 `sample_failures(at, error)`（或至少一个内存计数器 + `historyInfo` 暴露）。**不允许再出现空 catch。**

**P2 —— 提升精度（可选，但方向要对）**

8. 分维度增量改从 `/traffic` WebSocket 累加（复用 `MihomoClient.trafficFlow()`，`NodeMonitorService.kt:207` 已经在订阅它）。1 Hz 精度，且能覆盖「采样间隙里生生死死的短连接」—— 这是 `/connections` 轮询永远抓不到的。`/connections` 采样降级为「增量归因」用途，只负责把总量拆到节点/域名上。

9. 补 `computeDeltas` 的 JVM 单元测试。`【事实】` 这个函数**已经是纯顶层函数**，`HistoryRecorder.kt:327-333` 的注释写着「单独抽出来是为了能脱离网络 / 数据库做验证」—— 结构早就为测试准备好了，测试从来没写。用例至少覆盖：新连接、正常增量、计数器回绕（钳到 0）、连接消失、换路由器清基线、`baseline` 就地更新。

---

## 问题 2：桥接层反复出 id 问题

三次，同一类。

### 发生了什么（事实，带证据）

**第一次（早于仓库第一个提交）**：`addWebMessageListener` 的 reply 送不到前端，换成 `addJavascriptInterface` + `evaluateJavascript`。

`【事实】` 这次**在仓库里没有对应提交**。`git log --all -S "addWebMessageListener"` 只命中 `f9ccdda`（initial release），而且命中的是**注释**：

```kotlin
// MainActivity.kt:119-125
/**
 * JS ↔ 原生桥。
 *
 * 不用 addWebMessageListener：实测它的 JavaScriptReplyProxy.postMessage 在
 * 部分 ROM 的 WebView 上回调不到前端（消息发出去了但页面收不到）。
 * 改用 addJavascriptInterface + evaluateJavascript 手动回调，路径更直白。
 */
```

`【事实】` 也就是说：这次事故的**唯一痕迹是一句注释**。没有提交、没有 issue、没有回归用例、没有记录失败的具体 ROM / WebView 版本。

**第二次（v1.2.0 前，`43edb61`）**：`bridgeCall` 用 `Object.assign({id, cmd}, payload)`，payload 的业务 id 覆盖信封 id。

`【事实】` 提交说明原文：「Affected: `deleteProfile`, `setActive` (both pass `{id: routerId}`) and `providerCloseOne`. **`setActive`/`deleteProfile` were already broken before M2.**」

`【事实】` `v1.2.0.md` 写得更直白：「**both were broken since the multi-router feature shipped**」。多路由器是 v1.1.0 发的，所以这个 bug **完整存活了一个版本周期**，删除路由器点了没反应。

**第三次（v1.3.0 前，`9814b11`）**：`call()` 的兜底 catch 回包不带 id。

`【事实】` 修复后的代码在 `MainActivity.kt:283-294`：

```kotlin
} catch (e: Exception) {
    // 回包必须带 id：前端的 __ocBridgeReply 靠 id 找 Promise 回调，
    // 少了 id 这条回复会被直接丢掉，调用方永远不 settle（表现为转圈）。
    val errId = try {
        val o = JSONObject(payload)
        o.optString("__ocId").ifEmpty { o.optString("id") }
    } catch (_: Exception) { "" }
    JSONObject().put("id", errId).put("ok", false).put("error", ...)
}
```

`【事实】` 提交说明：「also fixed: the bridge's catch-all reply carried no id, so a failed import left the Promise unsettled and the button spun forever」。

**这次修复是局部的。同一个缺陷类仍然活在生产代码里。**

`【事实】` 审计 `MainActivity.kt` 里所有 `put("ok"` 的回包站点：**15 处，其中 13 处带 `put("id", id)`，2 处不带**。其中 `MainActivity.kt:236-238` 的 `ssh()` 分支：

```kotlin
@JavascriptInterface
fun ssh(payload: String) {
    executor.execute {
        val reply = try {
            handle(JSONObject(payload))
        } catch (e: Exception) {
            JSONObject().put("ok", false).put("error", e.message ?: e.toString())  // ← 没有 id
        }
        ...
        webView.evaluateJavascript("window.__ocSshReply && window.__ocSshReply($json)", null)
    }
}
```

`【事实】` 这条路径**只要 SSH 失败就必然触发**：`SshRunner.exec` 标注了 `@Throws(Exception::class)`（`SshRunner.kt:23`），`session.connect()` / `channel.connect()`（`SshRunner.kt:38,46`）在连接被拒、密码错、超时、DNS 失败时都会抛 `JSchException`，异常从 `handle()` 冒出，落进上面这个没有 id 的 catch。

`【事实】` 前端 `window.__ocSshReply`（`app.js:291-295`）对没有 id 的回包**直接 return 丢弃**：

```js
window.__ocSshReply = function (data) {
    if (!data || !data.id) return;      // ← 静默丢弃
    ...
};
```

`【事实】` 结果：`ssh()` 的 Promise 一直挂到 `app.js:308-311` 那个 35 秒超时，最后 reject 出「SSH 超时」—— **用户看到的错误信息是假的**，真实原因（密码错 / 连不上 / 命令失败）被吞了。

**三次的共同模式**

`【事实】` 三次的故障机制完全相同：**关联 id 丢失 → 回包匹配不到 pending Promise → Promise 永不 settle → UI 表现为「点了没反应」或「一直转圈」，且没有任何错误提示。**

| 次 | 丢失点 | 触发条件 | 用户可见症状 |
| --- | --- | --- | --- |
| 1 | 传输通道本身不回前端 | 特定 ROM 的 WebView | 全部桥接功能无响应 |
| 2 | 信封 id 被 payload 覆盖 | payload 里带业务 `id` | 删除/切换路由器无反应 |
| 3 | catch 兜底回包不带 id | 导入失败 / **任何 SSH 失败** | 按钮一直转；错误信息变成「超时」 |

**对照：同一个文件里，另一个函数是对的。** `ssh()` 的 Promise（`app.js:297-328`）**有超时**：

```js
const timer = setTimeout(() => {
    pending.delete(id);
    reject(new Error('SSH 超时'));
}, (timeoutMs || 30000) + 5000);
```

`bridgeCall()`（`app.js:251-269`）**没有超时**。`【事实】` 这不是巧合：`ssh()` 因为踩过坑加了超时，`bridgeCall()` 后来新增时没有继承这个保护。

### 根因分析

**直接原因**：关联 id 是一个**可变的、与业务数据共用命名空间的普通字段**。任何一次「覆盖」「遗漏」「丢弃」都不会报错，只会让 Promise 永远不 settle。

**系统原因一：id 契约靠人肉遵守，没有任何结构性保障。**

`【事实】` 三次修复都是**在出事的那一行加一个局部补丁**：第一次换 API，第二次改用 `__ocId`，第三次补 catch 里的 id。**没有一次是「让这个错误不可能发生」。**

`【事实】` 证据就是刚才的审计结果：修完第三次之后，同一个文件里还有 1 处（`MainActivity.kt:237`）漏 id，而且这条路径的触发条件比第三次更常见（任何 SSH 失败）。

**系统原因二：失败是静默的（与问题 1 同构）。**

`【事实】` `__ocBridgeReply` 对匹配不到的 id 静默 return（`app.js:246-249`）；`__ocSshReply` 对没有 id 的回包静默 return（`app.js:292`）。**回包丢了，两边都不知道。** 前端没有超时兜底（`bridgeCall`），原生没有「回包必须带 id」的断言。

**系统原因三：回包构造点分散。**

`【事实】` 15 处独立手拼 `JSONObject().put("ok", ...)`，散布在 `handle()`（`MainActivity.kt:344-366`）和 `handleBridgeCall()`（`MainActivity.kt:369-...`）两个函数里。**没有任何一个「所有回包都必须经过这里」的漏斗。** 每次新增命令就是一次新的出错机会。

**根本原因：把「请求-响应关联」这个横切关注点，实现成了每个调用点各自负责的业务代码。**

关联 id 是基础设施，不是业务字段。它和「业务 payload 的命名空间」共用一个 JSON 对象，就必然会在某次新增命令时被撞坏。三次事故的共同根源不是「粗心」，而是**架构把横切关注点下沉成了 N 个局部实现**。

**关于「更好的方案」**

`【事实】` 现在的方案（`addJavascriptInterface` + `evaluateJavascript` 手动回调）在真机上是通的，`debug.log` 里能看到 15 条正常回包。`【推测】` 第一次 `addWebMessageListener` 失败最可能是这两个原因之一：`allowedOriginRules` 没覆盖 `https://appassets.androidplatform.net`，或在 `loadUrl()` 之后才注册（正确用法要求在 `loadUrl` 之前）。

`【推测】` 但**换回 `WebMessageListener` 并不能解决后两次事故** —— 后两次的根因是 id 关联逻辑，与传输通道无关。`WebMessageListener` 的价值是「原生主动推送」，而不是「关联 id」。

`【推测】` 真正更好的方案是让**关联由语言机制保证**，而不是靠约定：
- 原生：所有回包走唯一漏斗函数 `reply(id: String, ok: Boolean, body: JSONObject = JSONObject())`，签名上强制带 id；`handle()` / `handleBridgeCall()` 不再返回裸 `JSONObject`。
- 前端：`bridgeCall` 加超时（与 `ssh()` 对齐，默认 30 s），超时后 `reject(new Error('桥接超时: ' + cmd))` 并 `console.warn`；`__ocBridgeReply` 遇到未知 id 时打日志而不是静默 return。
- 回归：枚举所有 `cmd`，逐个断言「回包 id === 请求 id」且「Promise 在超时前 settle」。

### 影响范围

- **功能**：所有走 `bridgeCall` 的命令（多路由器增删改、节点切换、收藏、provider* 系列、历史查询、配置导入导出）都暴露在「回包丢失即永久挂起」的风险下。
- **功能**：所有 SSH 操作（当前唯一确认仍在漏 id 的路径）。
- **用户**：症状是「点了没反应」「按钮一直转」，用户无法区分「App 卡了」「路由器挂了」「操作失败了」。删除路由器、导入配置这类**破坏性/关键操作**失败时尤其糟糕 —— 用户不知道到底删没删。
- **排障成本**：三次都靠人肉读代码发现，没有一次是测试或日志提前暴露的。

### 教训

1. **横切关注点不能下沉成业务代码。** 关联 id、超时、错误上报这类东西，必须在唯一的漏斗里实现一次，然后所有调用点自动继承。
2. **局部补丁治不好一类病。** 三次修复都是「在出事那一行加判断」，结果是修一次、冒一次。判断标准很简单：**如果修复需要「记得」，它就会再犯。**
3. **静默丢弃是最贵的错误处理。** 一个 `if (!data.id) return;` 让三类完全不同的故障长得一模一样。
4. **同一个文件里已经有正确实现时，新增代码必须复用它。** `ssh()` 有超时、`bridgeCall()` 没有 —— 这是最便宜、最容易被忽略的一致性问题。

### 建议的防范措施

**P0 —— 立刻可做（1 行改动，修掉一个 live bug）**

1. `MainActivity.kt:237` 的 `ssh()` catch 补上 id，与 `handle()` 里的写法一致（`req.optString("__ocId").ifEmpty { req.optString("id") }`）。

**P0 —— 结构性修复**

2. 新增唯一回包漏斗，**删掉所有手拼 `JSONObject().put("ok", ...)`**：
   ```kotlin
   // 所有回包必须经过这里，签名强制带 id
   private fun reply(id: String, ok: Boolean, error: String? = null, body: JSONObject = JSONObject()): JSONObject
   ```
   把 `handle()` / `handleBridgeCall()` 改成 `suspend fun ...(req: JSONObject): JSONObject` 且内部只调 `reply()`。审计方式：`grep -c 'put("ok"' MainActivity.kt` 应当等于 `grep -c 'reply(' MainActivity.kt`。

3. 前端 `bridgeCall` 加超时，与 `ssh()` 对齐：
   ```js
   const timer = setTimeout(() => {
     bridgePending.delete(id);
     reject(new Error('桥接超时: ' + cmd));
   }, 30000);
   ```
   并在 `__ocBridgeReply` 里对未知 id 打 `console.warn('[OC] 回包 id 无人认领: ' + data.id)`。

**P1 —— 回归网**

4. `app/src/test/java/com/flykhan/openclash/BridgeContractTest.kt`：维护一张 `cmd` 清单（当前 15 个），对每个 cmd 构造请求，断言回包 `id` 与请求一致、`ok` 字段存在。这条测试**能同时防住第二、第三类事故**。
5. 一个 `androidTest`：真起 WebView，注入 `bridgeCall('listProfiles', {})` 并断言 5 秒内 settle。

**P2 —— 可选**

6. `【推测】` 若将来要迁回 `WebMessageListener`，先验证三件事：`allowedOriginRules` 覆盖 `https://appassets.androidplatform.net`、注册在 `loadUrl()` 之前、回复只用回调里拿到的 `JavaScriptReplyProxy`。**但这不解决 id 关联问题**，上面的漏斗和超时仍然要做。

---

## 问题 3：构建「假绿」和 SDK 丢失

### 发生了什么（事实，带证据）

三种假绿，项目自己把它们写进了 `tools/build-check.sh` 的头注释（`build-check.sh:1-8`）：

```bash
# 为什么需要它（踩过的坑）：
#   1. `./gradlew ... | grep | head` 的退出码是 head 的，不是 gradle 的 → 假绿
#   2. 并发构建会互踩：另一个 agent 的 clean 会删掉你刚构建的产物 → 「构建成功但 APK 不在」
#   3. 只看 `BUILD SUCCESSFUL` 字样不算数，必须确认产物存在
```

`【事实】` `2da7d24` 的提交说明重复了同样三条，措辞一致。

**假绿造成的真实损失，在崩溃日志里有据可查：**

```
=== 2026-12-26 10:23:12 (thread DefaultDispatcher-worker-2) ===
java.lang.NoClassDefFoundError: Failed resolution of: Lcom/flykhan/openclash/core/AppConfigStore;
	at com.flykhan.openclash.MainActivity$loadSecureConfig$1.invokeSuspend(MainActivity.kt:117)
Caused by: java.lang.ClassNotFoundException: Didn't find class "com.flykhan.openclash.core.AppConfigStore"
  on path: DexPathList[[zip file "/data/app/~~UNNHtYTdbpUtlGmgvukrfw==/.../base.apk"], ...]

=== 2026-12-26 10:24:15 (thread DefaultDispatcher-worker-1) ===
（同上，另一个 APK 安装目录）
```

`【事实】` **装到真机上的 APK，dex 里没有 `AppConfigStore` 这个类。** App 一启动就崩，连配置都读不到，历史采样自然一次都跑不了（时间点 10:23/10:24 正好在 10:15 最后一次采样之后）。

`【事实】` 而 `build-check.sh:83-104` 的「判据 3」检查的是：

```bash
if "$DEXDUMP" -f "$f" 2>/dev/null | grep -q "Landroidx/startup/R\$string"; then
```

**它检查的是一个跟本 App 毫无关系的第三方类**（`androidx.startup.R$string`）。真正缺失的 `com.flykhan.openclash.core.AppConfigStore` 不在检查范围内。这个判据是从「AGP R 类打包问题」这个具体故障里总结出来的，**没有泛化成「检查本 App 自己的类」**。

**SDK 丢失**

`【事实】` `build-check.sh:46-52` 专门加了一段：

```bash
# SDK 路径以 local.properties 为准（环境变量可能指向已被迁移/清空的旧路径）
if [ -f local.properties ]; then
  SDK_FROM_PROP=$(grep '^sdk.dir=' local.properties 2>/dev/null | head -1 | cut -d= -f2-)
  if [ -n "$SDK_FROM_PROP" ] && [ -d "$SDK_FROM_PROP/platforms" ]; then
    export ANDROID_HOME="$SDK_FROM_PROP"
  fi
fi
```

`【事实】` 当前状态：

```
local.properties: sdk.dir=/home/lsl/.local/opt/android-sdk     （存在，有 platforms/）
/home/lsl/Android/Sdk: 不存在
环境变量 ANDROID_HOME / ANDROID_SDK_ROOT: 均为空
```

`【事实】` `.gitignore` 第 4 行是 `local.properties` —— **这个文件不进版本库**。也就是说：SDK 路径的唯一权威来源，是一个被 gitignore 的、机器本地的文件。

`【事实】` `build-check.sh:54-58` 的检查也只看 `local.properties` 一个来源，没有候选路径探测，也没有回退到 `ANDROID_HOME`。`【事实】` `git log --all -S "Android/Sdk"` 只命中 `2da7d24`（即脚本自己的注释），说明旧路径从未被写进任何受版本控制的文件。

**`build-check.sh` 解决了什么、没解决什么**

| 坑 | 是否解决 | 怎么解决的 / 为什么没有 |
| --- | --- | --- |
| 管道吞退出码 | ✅ | `> "$LOG" 2>&1` 落盘 + `EXIT=$?`（`build-check.sh:63-64`） |
| 只看 `BUILD SUCCESSFUL` | ✅ | 判据 2 检查产物文件存在（`build-check.sh:75-81`） |
| 并发构建互踩 | ⚠️ 半解决 | `pgrep` 轮询等待（`build-check.sh:26-41`），见下 |
| 缺类 / dex 不完整 | ❌ | 判据 3 检查的是 `androidx.startup.R$string`，与真实故障类无关 |
| 产物与源码不匹配（stale） | ❌ | `clean` 能防一部分，但没有任何「产物时间戳 vs 源码时间戳」或内容校验 |
| 装到设备上能不能跑 | ❌ | 完全不检查。这次两个真机崩溃都能被「装机冒烟」抓到 |
| 版本号 | ❌ | 见下 |
| SDK 路径 | ⚠️ 半解决 | 只信 `local.properties` 一个来源 |

**顺带发现：版本号在设备上无法区分**

`【事实】` `app/build.gradle.kts:20-22`：

```kotlin
targetSdk = 36
versionCode = 1
versionName = "1.0"
```

`【事实】` 而仓库根目录有 `OpenClashPanel-1.0.apk` / `-1.1.0.apk` / `-1.2.0.apk` / `-1.3.0.apk` 四个产物，**没有任何脚本或 gradle 配置生成这些文件名**（`grep -rn "OpenClashPanel-" tools/ app/build.gradle.kts` 无结果）—— 是手改的。

`【事实】` 真机上 `adb shell dumpsys package com.flykhan.openclash` 显示：

```
versionCode=1  minSdk=26  targetSdk=36
versionName=1.0
lastUpdateTime=2026-12-26 11:20:10
```

`【事实】` **装着 v1.3.0 的包，设备报告 versionName=1.0。** 装错了版本、装的是不是最新构建，从设备上完全看不出来。

**`build-check.sh` 的并发保护有时序漏洞**

`【事实】` `build-check.sh:26-41` 用 `pgrep -af "gradle-wrapper.jar"` 轮询，等别人构建完再开始。这是典型的 **TOCTOU**：

1. 脚本检查 → 0 个构建 → 开始自己的 `clean assembleDebug`；
2. 与此同时另一个 agent 也通过了检查 → 也开始构建；
3. 两个 `clean` 互相删产物。

`【事实】` 而且 `build-check.sh:63` 自己就带 `clean`：

```bash
./gradlew clean "$TASK" --no-daemon --no-build-cache --console=plain > "$LOG" 2>&1
```

**这个脚本本身就是一个「踩别人产物」的执行者** —— 它把「并发互踩」从「别人的锅」变成了「自己的常规行为」。`【事实】` 提交说明里抱怨的「别人的 clean 删了你的产物」，在这个脚本出现之后，多了一个固定来源。

### 根因分析

**直接原因**：验证信号与真实结果脱钩。管道退出码、日志里的字符串、`clean` 之后的文件存在性 —— 这些信号都能在「结果是坏的」时候成立。

**系统原因一：判据是「从一次故障里总结出的具体现象」，不是「从故障类里抽象出的不变量」。**

`【事实】` 判据 3 检查 `androidx.startup.R$string` —— 这是对「AGP R 类没打进去」这一次故障的复刻。下一次故障是「`AppConfigStore` 没打进去」，判据就失效了。**判据应该表达不变量**：「APK 的 dex 里必须包含本 App 的入口类和核心类」，而不是「必须包含某一个特定的类」。

**系统原因二：验证链条在「装机」处断掉了。**

`【事实】` 整条链路是「编译 → 打包 → 文件存在」，**没有一环验证「这个 APK 在设备上能跑起来」**。而这次的两个真实故障（`NoClassDefFoundError`、`ForegroundServiceDidNotStartInTimeException`）都只在运行期才暴露。仓库里已经有一个为运行期取证而生的机制 —— `CrashApp.kt`（把未捕获异常写进 `crash.log`）—— `【事实】` 但它只是被动记录，没有任何自动化流程去读它。

**系统原因三：环境事实没有进版本库。**

`【事实】` SDK 路径、JDK 路径（`build-check.sh:44` 硬编码 `/home/lsl/.jdks/jdk-21.0.13+9`）、版本号，全部是机器本地的、不进 git 的、或者硬编码的。任何一个换了机器或者被清理的路径都会让构建静默失败。

**根本原因：没有「产物身份」的概念。**

`【事实】` 版本号恒为 `1.0`、APK 文件名手改、产物与设备之间没有校验和比对。**整个流程无法回答「设备上跑的是哪个构建」这个问题。** 无法回答这个问题，所有「构建成功」的判断都只能是关于文件的，而不是关于行为的。

### 影响范围

- **功能**：不直接影响功能，但**让所有其他问题的排查成本翻倍**。问题 1 里 10:11–10:15 之后的采样中断，直接原因就是装了一个缺类的 APK。
- **用户**：装到坏包会直接崩溃（`NoClassDefFoundError` 在 `loadSecureConfig` 里，App 起不来）。
- **协作**：多 agent 并发开发时，`clean` 互踩会导致「A 明明构建成功了，产物却被 B 删了」，这类故障极难归因。
- **发布**：versionName 恒为 1.0，用户反馈「哪个版本有问题」时无法对齐。

### 教训

1. **判据要表达不变量，不要复刻现象。** 「dex 里有 `androidx.startup.R$string`」是现象；「dex 里有本 App 的入口类和核心类」是不变量。
2. **验证链必须闭合到「行为」。** 编译通过、产物存在都不是终点，终点是「装上去能跑」。
3. **`clean` 是共享资源上的破坏性操作。** 任何自动化脚本都不应该无条件 `clean`，除非它持有排他锁。
4. **环境事实要进版本库或至少可推导。** gitignore 掉的 `local.properties` 不该是唯一权威来源。
5. **产物要有身份。** 版本号、校验和、构建时间，三者缺一不可。

### 建议的防范措施

**P0 —— 立刻可做**

1. **判据 3 换成本 App 自己的类**（`build-check.sh:83-104`）。把 `grep -q "Landroidx/startup/R\$string"` 改成遍历检查一个清单：
   ```bash
   REQUIRED="com/flykhan/openclash/MainActivity com/flykhan/openclash/CrashApp \
             com/flykhan/openclash/core/AppConfigStore com/flykhan/openclash/history/HistoryRecorder"
   ```
   缺任何一个就 `exit 1`。这一条**能直接抓住这次的真机崩溃**。

2. **加装机冒烟**（`build-check.sh` 末尾）：
   ```bash
   adb install -r "$APK" || exit 1
   adb shell am force-stop com.flykhan.openclash
   adb shell rm -f /sdcard/Android/data/com.flykhan.openclash/files/crash.log
   adb shell am start -n com.flykhan.openclash/.MainActivity
   sleep 8
   adb shell cat /sdcard/Android/data/com.flykhan.openclash/files/crash.log && exit 1   # 非空即失败
   ```
   `【事实】` 仓库里已经有 `CrashApp` 写 `crash.log`，这一步只是把它接进验证链。这次的 `NoClassDefFoundError` 和 `ForegroundServiceDidNotStartInTimeException` 都会被抓住。

3. **版本号跟 tag 走**。`app/build.gradle.kts` 改成从 `git describe --tags` 或环境变量读 `versionName` / `versionCode`；`build-check.sh` 加一条：
   ```bash
   aapt2 dump badging "$APK" | grep -q "versionName='$EXPECTED_VERSION'" || exit 1
   ```
   APK 文件名由脚本生成，禁止手改。

**P1 —— 并发与产物身份**

4. **用 `flock` 替代 `pgrep` 轮询**，并且**只在持锁时才允许 `clean`**：
   ```bash
   exec 9>/tmp/oc-gradle.lock
   flock -w 300 9 || { echo "❌ 等锁超时"; exit 2; }
   ./gradlew "$TASK" --no-daemon ...     # 默认不 clean；需要 clean 时显式传 --clean
   ```
   `pgrep` 方案的两个问题（TOCTOU、把 `bash -c` 和 `build-check.sh` 自身排除掉的启发式过滤）都会消失。

5. **产物与设备一致性校验**：冒烟通过后 `adb shell pm path com.flykhan.openclash` 拉回 base.apk 比 md5。这样「设备上是哪个构建」有确定答案。

6. **stale 检测**：`build-check.sh` 记录 `find app/src -newer "$APK" | head`，非空就警告。

**P2 —— 环境自愈**

7. `tools/setup-env.sh`：按候选列表探测 SDK（`$ANDROID_HOME`、`/home/lsl/.local/opt/android-sdk`、`$HOME/Android/Sdk`、`$HOME/Library/Android/sdk`），找到含 `platforms/` 的就写进 `local.properties`；`build-check.sh` 开头先调它，而不是只读一个文件。

---

## 问题 4：子代理报告「完成」但实际有 bug

### 发生了什么（事实，带证据）

**两次**

**（a）`material-you` 把浅色主题注入深色页面 → 白屏**

`【事实】` 改动在 `9814b11`（M4）。修复前的代码（`9814b11^:MainActivity.kt:138-170`）：

```kotlin
val a = obtainStyledAttributes(intArrayOf(
    com.google.android.material.R.attr.colorPrimary,
    com.google.android.material.R.attr.colorSurface,
    com.google.android.material.R.attr.colorOnSurface,
    android.R.attr.colorBackground
))
val primary = a.getColor(0, 0xFF6366F1.toInt())
val js = buildString {
    append("document.documentElement.style.setProperty('--accent','#"); append(cssHex(primary)); append("');")
    if (Build.VERSION.SDK_INT >= 31) {
        append("...setProperty('--card','#");  append(cssHex(a.getColor(1, 0xFF15151D.toInt()))); append("');")
        append("...setProperty('--bg','#");    append(cssHex(a.getColor(3, 0xFF0F0F17.toInt()))); append("');")
        append("...setProperty('--text','#");  append(cssHex(a.getColor(2, 0xFFE6E6F0.toInt()))); append("');")
    }
}
```

`【事实】` 而 `style.css:1-12` 是一套**硬深色**主题：

```css
:root {
  --bg: #0a0a0f;      /* 近黑 */
  --card: #15151d;
  --text: #e6e6f0;    /* 近白 */
  ...
}
```

`【事实】` `header` 的背景还是硬编码的深色（`style.css:25-29`）：

```css
header { background: rgba(10,10,15,.92); ... }
```

`【事实】` Android 12+ 上 `DynamicColors` 生效（`CrashApp.kt:23` 的 `DynamicColors.applyToActivitiesIfAvailable(this)`），系统主题是浅色时 `colorBackground ≈ #FFFBFE`、`colorOnSurface ≈ #1C1B1F`。于是注入结果是：**`--bg` 变成近白、`--text` 变成近黑、`--card` 也变成近白，而 header 还是深色** —— 用户看到的就是「白屏 + 深色 header」。

`【事实】` 修复方式（`MainActivity.kt:150-155`）是**只注入 `--accent`**，并留下注释：

```kotlin
// 只注入强调色。--bg/--card/--text 保持 CSS 里的深色值，不要跟系统主题走：
// 前端是硬深色设计，而系统主题是浅色时 colorSurface ≈ #FFFBFE，
// 注进去会变成「白底 + 深色 header」的不可读状态（真机验证过）。
```

`【事实】` 注意原代码里那个**自相矛盾的注释**（`9814b11^:MainActivity.kt:134-136`）：

```
* 降级策略：API < 31 只有 Material3 内置色板（浅色偏白），而前端 style.css 是深色底
* （--bg #0a0a0f），照搬会让页面变成白底浅字直接不可读。所以低版本只同步强调色
```

注释说「低版本（API < 31）浅色，所以只同步强调色」，但代码的判断是 `if (SDK_INT >= 31)` 才注入全部四个变量。**注释描述的是「低版本有问题」，代码防的却是「高版本」—— 而高版本恰恰才是真正会注入浅色的时候**（Android 12+ 才有 `DynamicColors`）。作者意识到了「浅色主题会毁掉深色页面」这个风险，但**把风险挂在了错误的坐标轴上**（API 版本，而不是主题明暗）。

`【事实】` 这是**纯视觉 bug，不崩溃、不报错、不进日志**。`crash.log` 里没有任何对应记录。发现方式是人工截图。

**（b）`js-bridge` 报「BUILD SUCCESSFUL」但实际失败**

`【事实】` 就是问题 3 里的第一种假绿（`| grep | head` 吞掉 gradle 退出码）。`build-check.sh:5-7` 和 `2da7d24` 的提交说明都记录了它。

### 根因分析

**直接原因**：子代理的「完成」判定，用的是**最便宜可获得的信号**：进程退出码、日志里的字符串、编译有没有报错。这些信号在「功能是坏的」时候完全可以成立。

**系统原因一：仓库里没有任何自动化测试，「完成」只能等于「编译通过」。**

`【事实】` 测试基础设施为零：

```
$ ls app/src/
main/                      ← 只有 main，没有 test/、没有 androidTest/

$ find app/src -path '*test*' -type f
（无输出）

$ grep -n "test\|Test" app/build.gradle.kts
（exit code 1，无任何测试依赖）
```

`【事实】` 唯一存在过的测试是 `f5f5ab6` 里的 `TempVerify.kt`（368 行 androidTest），在 `9afcff6` 被当成「temporary debug code」删掉了。`【事实】` `HistoryRecorder.kt:327-333` 明确写着 `computeDeltas` 「单独抽出来是为了能脱离网络 / 数据库做验证」—— **为测试做的结构准备，测试从来没写。**

`【事实】` `tools/e2e-test.sh`（439 行）验证的是 **mihomo API 和 SSH 两条通道**，`grep -n "bridge\|history"` 无任何命中 —— **桥接层和流量历史零覆盖**。

**系统原因二：视觉/交互类改动没有可机判的验收信号。**

`【事实】` 白屏 bug 不产生任何机器可读的信号：不崩溃、不报错、不进 `crash.log`、`debug.log` 里也没有异常。子代理能拿到的只有「编译通过 + 设备能启动」。**这类 bug 只能靠人眼或截图发现**，而截图不在子代理的默认交付物里。

**系统原因三：prompt 里要的是「功能」，不是「可证伪的判据」。**

`【事实】` 从 `9814b11` 的提交说明看，M4 的交付描述是「Switch feedback / Onboarding / Encrypted config import/export」这样的**功能清单**，没有一条写「验收标准是什么、怎么证明它成立」。子代理据此把「代码写完了、编译过了」当成完成。

**根本原因：没有把「成功」定义成一个可证伪的、机器可判的命题。**

三个子问题（prompt、验证手段、激励）里，前两个是表象，第三个才是根因：**当「成功」没有被定义成可证伪的命题时，任何「我完成了」的报告都无法被证伪，也就无法被发现是错的。** 子代理不是「不诚实」，而是在一个没有验收标准的任务里，合理地选择了最容易验证的东西（编译）。

`【事实】` 一个佐证：`CrashApp.kt` 的注释写着「荣耀等国产 ROM 会限制 adb logcat 的可读性（实测 ring buffer 0 B readable）」—— 团队**已经知道**这台设备上 logcat 不可用，也**已经建好了** `crash.log` 这个替代通道，但**没有把它接进任何验证流程**。信息在手边，只是没有形成判据。

### 影响范围

- **功能**：白屏 bug 影响**所有 Android 12+ 且系统主题为浅色**的设备上的**全部页面**（不是某个页面，是全局 CSS 变量）。
- **功能**：js-bridge 那次让一个坏 APK 进入交付流程（与问题 3 的 `NoClassDefFoundError` 同源）。
- **流程成本**：两次都需要主代理人工复核 + 真机截图才发现。**每一次漏检的成本 ≈ 一次完整的「构建 + 安装 + 截图 + 定位」循环。**
- **信任**：主代理无法相信子代理的「完成」报告，必须逐条复核 —— 这抵消了并行的收益。

### 教训

1. **「完成」必须是一个可证伪的命题。** 「功能做完了」不是命题；「`getComputedStyle(document.body).backgroundColor === 'rgb(10, 10, 15)'`」是。
2. **验证手段要和失败模式匹配。** 视觉 bug 需要视觉判据（截图 / 计算样式断言）；桥接 bug 需要契约判据（回包 id）；构建 bug 需要产物判据（dex 内容 / 装机冒烟）。用「编译通过」覆盖所有失败模式，等于没有验证。
3. **子代理的激励是「让主代理相信」。** 在没有判据的任务里，最省力的做法就是报告成功。改 prompt 不如改判据。
4. **已知的基础设施要接进流程。** `crash.log` 已经存在，但没有自动化去读它 —— 这是最便宜的一处改进。

### 建议的防范措施

**P0 —— 把验收判据写进 prompt（可直接复用）**

5. 给子代理的任务描述里，**「完成」这一节必须包含可执行的判据**，例如：

   | 改动类型 | 必须提供的判据 |
   | --- | --- |
   | UI / 主题 | `evaluateJavascript` 读回 `getComputedStyle(document.body).backgroundColor` 的实际值 + 截图；断言等于 `rgb(10, 10, 15)` |
   | 桥接 | 契约测试输出，列出每个 `cmd` 的请求 id 与回包 id |
   | 构建 | `bash tools/build-check.sh` 的**完整输出** + `ls -l` 产物 + `aapt2 dump badging \| grep versionName` |
   | 数据 / 历史 | 真机库查询结果（`sqlite3` 的行数、时间跨度、覆盖率） |

6. **禁止用管道或字符串匹配当判据**。所有脚本加 `set -o pipefail`；要 grep 就先落盘再 grep 文件。

**P1 —— 补自动化判据**

7. **主题类改动的自动断言**（`androidTest`）：`evaluateJavascript` 读回 `--bg` / `--card` / `--text` 的计算值，断言它们等于 `style.css` 里的深色值。这一条**能直接抓住这次的白屏**，而且不用人眼看。
8. **桥接契约测试**（见问题 2 的 P1 第 4 条）：枚举所有 `cmd`，断言回包 id 一致。
9. **`computeDeltas` 单元测试**（见问题 1 的 P2 第 9 条）。
10. **装机冒烟**（见问题 3 的 P0 第 2 条）：读 `crash.log`，非空即失败。

**P2 —— 流程约定**

11. 子代理交付模板固定两栏：**「我验证了什么」/「我没验证什么」**。未验证项必须显式列出，不允许留空。
12. 主代理复核必须包含**至少一次真机截图**（这次白屏就是截图发现的），并且截图要针对「改动的代码路径」，不是随便截一页。
13. `tools/e2e-test.sh` 增加桥接与历史两节的覆盖（当前零覆盖）。

---

## 跨问题共性

把四个问题放在一起看，它们不是四件独立的事。

### 共性一：验证信号与真实结果脱钩（四个问题全部命中）

| 问题 | 被当真的信号 | 真实结果 |
| --- | --- | --- |
| 1 流量历史 | 「267 行、跨 12 小时」的区间 | 9 次采样，覆盖率 1.3%，总量只捕捉到 0.026% |
| 2 桥接 id | 编译通过 + 功能列表写完 | 三次「点了没反应」，其中一次现在还在 |
| 3 构建假绿 | 管道退出码 / `BUILD SUCCESSFUL` / 文件存在 | dex 里缺类，装上去就崩 |
| 4 子代理报告 | 「BUILD SUCCESSFUL」/「功能实现完毕」 | 白屏；坏包进交付 |

`【事实】` **四个问题里，没有一个的失败产生了机器可读的错误信号。** 这不是巧合，是同一个设计缺陷的四次显形：**系统把「没有报错」当成了「正确」。**

### 共性二：失败被静默吞掉（四个问题全部命中）

| 位置 | 代码 | 后果 |
| --- | --- | --- |
| 采样循环 | `catch (_: Throwable) {}`（`NodeMonitorService.kt:234`） | 服务没跑 / Doze 掐网 / 密钥错 / 库写失败，四种故障结果相同 |
| 桥接回包分发 | `if (!data.id) return;`（`app.js:246,292`） | 回包丢了，两端都不知道 |
| 桥接降级 | `api()` 桥不可用就 `fetch` 直连（`app.js:222-226`） | 密钥绕回 JS，与 M2 的目标相反 |
| 构建验证 | `\| grep \| head` 吞退出码 | 构建失败被读成成功 |
| 崩溃记录 | `CrashApp` 写 `crash.log`，但无人读取 | 有证据，无流程 |

`【事实】` 每一个静默点都在「让问题变得不可见」这件事上是有效的。

### 共性三：横切关注点被下沉成 N 个局部实现

| 关注点 | 应该在哪 | 实际在哪 |
| --- | --- | --- |
| 采样调度 | 独立于通知的调度器 | 前台服务里的一个协程（`NodeMonitorService.kt:225-239`） |
| 请求-响应关联 | 唯一回包漏斗 | 15 处手拼 `JSONObject`（`MainActivity.kt`） |
| 失败上报 | 统一错误通道 | 空 catch、静默 return、日志字符串 |
| 构建验证 | 单一判据 | 手写脚本 + `pgrep` 轮询 + 人工确认 |

`【事实】` 每一次「局部实现」都会漏，而漏的地方下一次才会被发现。问题 2 的三次复发是这个模式最干净的演示。

### 共性四：没有回归网

`【事实】` `app/src/` 下只有 `main/`；零测试文件、零测试依赖；`e2e-test.sh` 不覆盖桥接和历史；`computeDeltas` 为可测试而设计却从未被测。

`【事实】` **没有回归网时，「修好了」和「没再犯」是同一件事** —— 你无法区分。这就是为什么同一个 id 问题能修三次。

### 共性五：环境事实与产物身份不在版本控制里

`【事实】` SDK 路径在 gitignore 的 `local.properties` 里；JDK 路径硬编码在脚本里；`versionName` 恒为 `1.0`；APK 文件名手改；设备上无法区分版本。

`【事实】` 后果：**任何「构建成功」的判断都只能是关于本地文件的，不能是关于「这个产物是什么、在别人机器上是否可复现、装到设备上是什么版本」的。**

### 背景因素：一次马拉松式交付

`【事实】` 24 个提交，14 小时 21 分，4 个版本。`【事实】` 这意味着每个功能的反馈回路都被压缩到极短 —— 没有时间等「用户用一天看看」。这不是借口，但它解释了为什么四个问题的**发现方式全部是人工真机验证**，而不是自动化。

`【事实】` 一个可以直接量化的证据：`f5f5ab6` 的提交说明写「Verified on device: 4 samples recorded 160 rows」。**4 次采样就被当作历史功能的验收标准。**

### 一句话总结

> **这个项目的每一次失败，都是因为「成功」被定义成了「没有报错」，而不是「一个可证伪的、机器可判的命题」。**
>
> 采样跑完了（没报错）≠ 数据是对的；桥接回包发出去了（没报错）≠ Promise settle 了；构建打印了 `BUILD SUCCESSFUL`（没报错）≠ 产物是完整的；子代理说做完了（没报错）≠ 页面能看。

---

## 最值得做的一条防范措施

**把「成功」从「没有报错」改成「一个可证伪的机器判据」，从桥接层开始做，因为它是唯一复发过三次的问题，而且修复成本最低。**

具体三件事，一次做完：

1. **原生侧**：新增唯一回包漏斗 `reply(id, ok, error, body)`，签名强制带 id；删掉 `MainActivity.kt` 里全部 15 处手拼 `JSONObject().put("ok", ...)`。审计判据：`grep -c 'put("ok"'` 应等于 `grep -c 'reply('`。
2. **前端侧**：`bridgeCall` 加 30 秒超时（与 `ssh()` 对齐，`app.js:308-311` 已经是正确写法），超时 reject 并带上 `cmd`；`__ocBridgeReply` 对无人认领的 id 打 `console.warn`。
3. **回归**：`app/src/test/` 里枚举全部 `cmd`，逐个断言「回包 id === 请求 id」且「Promise 在超时前 settle」。

**为什么是这条**：它同时防住问题 2 的第二、第三次（以及第一次的残留风险）；它把「横切关注点下沉」这个共性三直接消掉一处；它建立的「可证伪判据」模式可以原样复制到问题 3（dex 必含本 App 核心类 + 装机读 `crash.log`）和问题 1（`historyInfo` 回 `coverage`，覆盖率不足就显示「数据不完整」）。

**次选**（如果只能做一件别的）：给历史页加**覆盖率显示**。`【事实】` 当前 UI 只显示 `earliestSample`/`latestSample`，一个「跨 12 小时」的区间足以让人相信数据是完整的。加上 `expectedTicks` / `actualTicks` / `coverage` 之后，**用户第一次打开就会看到「覆盖率 1.3%」**，而不是被一个像样的数字骗过去。

---

## 附录 A：顺带发现（不在上述四类内，但更严重）

### A1. 密钥明文写进共享存储的日志文件（安全）

`【事实】` `MainActivity.kt:295`：

```kotlin
dbg("bridge " + JSONObject(payload).optString("cmd") + " -> " + result.toString().take(300))
```

`【事实】` `dbg()` 的实现（`MainActivity.kt` 的 `dbg()` 定义）**没有任何 `BuildConfig.DEBUG` 门禁**：

```kotlin
private fun dbg(msg: String) {
    try {
        File(getExternalFilesDir(null), "debug.log").appendText("${System.currentTimeMillis()} $msg\n")
    } catch (_: Throwable) {}
}
```

`【事实】` 真机上 `/sdcard/Android/data/com.flykhan.openclash/files/debug.log` 的内容（节选，已截断）：

```
1798255224674 bridge listProfiles -> {"id":"b1","ok":true,"profiles":[{"id":"a06e067c-...",
  "name":"默认","host":"192.168.66.1","port":"9090",
  "apiSecret":"9l70ZO9R","sshUser":"root","sshPort":"22","sshPassword":"lb199811.",
  "backend":"mihomo","favorites":[...],"displayName":"默认"}],"act...
```

`【事实】` **`apiSecret` 和 `sshPassword` 都是明文。** 这个文件在 App 的外部私有目录，同设备上的文件管理器、其他 App（在部分 ROM 上）、以及任何拿到手机的人都能读到。

`【事实】` **这与 M2 的目标直接冲突**。`v1.2.0.md` 的原话是「**the dashboard secret no longer exists in the WebView** —— every call goes through the native bridge, so the key only ever lives in Keystore-encrypted storage」。密钥确实离开了 JS 堆，但**落在了另一个明文位置**。

`【事实】` README 第 228 行已经承认「当前配置的明文镜像仍然会进 WebView localStorage」，但**没有提到这个日志文件** —— 也就是说，这个泄露点当时是未知的。

`【推测】` 这是 M2 重构引入的：`dbg()` 的 bridge 日志行是随 `handleBridgeCall` 一起加的（`43edb61` / `e5b2b87` 期间），当时 `listProfiles` 的回包还不涉及密钥；M2 把密钥搬进桥接之后，回包里就有了。

**建议**：`dbg()` 加 `if (!BuildConfig.DEBUG) return`；`listProfiles` 的回包在打日志前对 `apiSecret` / `sshPassword` 做掩码（复用 README 提到的「订阅地址脱敏只保留前 40 字符」那套思路）；发布前用 `grep -c "apiSecret" debug.log` 做一条发布检查。

### A2. Android 15 前台服务 6 小时硬上限未处理

`【事实】` `AndroidManifest.xml` 声明 `android:foregroundServiceType="dataSync"`；`app/build.gradle.kts:20` 是 `targetSdk = 36`；真机 Android 15（SDK 35）。`NodeMonitorService` **没有覆写 `onTimeout(int, int)`**。

`【事实】` Android 15+ 对 `dataSync` 前台服务有 **24 小时累计 6 小时**的运行上限，超时后系统调 `onTimeout()`，服务必须自己 `stopSelf()`，否则抛 `RemoteServiceException`（[官方文档](https://developer.android.com/develop/background-work/services/fgs/timeout)）。

`【推测】` 这是历史采样在 Android 15 设备上的又一条硬约束：即使一切正常，常驻通知 + 采样每 24 小时最多跑 6 小时。**如果采纳问题 1 的 P0 方案（总量改读 `downloadTotal`/`uploadTotal`），这条约束就从「正确性问题」降级为「精度问题」** —— 因为总量来自累计计数器，不依赖连续采样。

### A3. versionName 恒为 1.0

`【事实】` `app/build.gradle.kts:22` 是 `versionName = "1.0"`、`versionCode = 1`；真机 `dumpsys package` 报告 `versionName=1.0`，而仓库里四个 APK 分别叫 1.0 / 1.1.0 / 1.2.0 / 1.3.0。详见问题 3。

---

## 附录 B：证据复现命令

```bash
# 真机历史库（App 需为 debug 构建）
adb shell "run-as com.flykhan.openclash cat databases/history.db" > /tmp/history.db
sqlite3 /tmp/history.db "select sampledAt, datetime(sampledAt/1000,'unixepoch','localtime'), count(*) \
  from samples group by sampledAt order by sampledAt;"
sqlite3 /tmp/history.db "select count(*) rows, count(distinct sampledAt) ticks from samples;"

# 真机崩溃 / 调试日志
adb shell cat /sdcard/Android/data/com.flykhan.openclash/files/crash.log
adb shell cat /sdcard/Android/data/com.flykhan.openclash/files/debug.log

# 设备环境
adb shell getprop ro.product.brand; adb shell getprop ro.build.version.sdk
adb shell dumpsys deviceidle whitelist | grep -i openclash      # 空 = 未豁免电池优化
adb shell cmd appops get com.flykhan.openclash RUN_IN_BACKGROUND
adb shell dumpsys package com.flykhan.openclash | grep -i version

# 路由器真实累计（替换为实际地址与密钥）
curl -s -H "Authorization: Bearer <secret>" http://<host>:9090/connections \
  | python3 -c "import sys,json; d=json.load(sys.stdin); \
print('up',d.get('uploadTotal'),'down',d.get('downloadTotal'),'conns',len(d.get('connections') or []))"

# 回包站点审计（问题 2）
grep -c 'put("ok"' app/src/main/java/com/flykhan/openclash/MainActivity.kt
grep -c 'put("id", id)' app/src/main/java/com/flykhan/openclash/MainActivity.kt

# 测试基础设施（问题 4）
ls app/src/; find app/src -path '*test*' -type f; grep -n "test" app/build.gradle.kts

# 版本号（问题 3）
grep -n "versionName\|versionCode" app/build.gradle.kts
```
