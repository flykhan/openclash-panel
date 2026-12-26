# 代码审查报告

审查日期：2026-12-26
审查范围：FailoverGuard / WidgetRefresher / MihomoClient 编码修复

审查对象：分支 `feat/polish`，提交 `4048b30 feat: widget polling + node failover guard`
（审查过程中文件被并行提交过一次，下文行号对应 `4048b30`，与工作区一致）

审查方式：静态阅读 + 交叉读调用方 + 核对 AOSP 源码与官方文档。**没有真机/模拟器验证**。

## 总评

模块整体质量不低：`FailoverGuard` 的状态机比作者自述的还要严谨，`pickTarget` 的绕回逻辑、
`switchAttempts` 的计数口径、`giveUp` 之后的去重都经得起推演；`encodeSegment` 的修复方向正确。

但有三个层面的问题：

1. **作者漏掉了最严重的一条**：这个「常驻」服务是 `dataSync` 前台服务，`targetSdk 36`，
   而 Android 15+ 对 `dataSync` 有 6 小时/24 小时的硬超时，`Service.onTimeout()` 的默认实现是
   **空方法**。也就是说作者列的局限「服务被杀且没重启 → 失效」描述错了 —— 实际不是静默失效，
   是**崩溃**（`RemoteServiceException`）。
2. **新功能和既有链路的接缝没接上**：自动切换成功后没有刷新桌面小组件（`WidgetRefresher`
   只接在 App 和磁贴两条路径上），守卫切完节点后小组件最长 30 分钟显示旧节点并高亮错位置。
3. **服务初始化路径有竞态**：`actionJob` 被「首次启动」和「切换/测速」共用，用户在服务刚起来
   的十几秒里点一下通知按钮，守卫和流量订阅就静默不启动了，而 `isRunning` 已经置 true。

作者声称修的那个「横跳」bug，我按代码时序完整推了一遍（见「验证过的部分」），**确实修对了**，
`switchAttempts` 只在连续 2 次探测成功后清零这个口径是正确的。

计数：**P0 × 1，P1 × 4，P2 × 8，P3 × 6**。

---

## P0 问题（必须修）

### P0-1: `dataSync` 前台服务没有实现 `onTimeout()`，Android 15+ 上跑满 6 小时会崩

- 位置：
  - `app/src/main/AndroidManifest.xml:46`（`android:foregroundServiceType="dataSync"`）
  - `app/build.gradle.kts:20`（`targetSdk = 36`）
  - `app/src/main/java/com/flykhan/openclash/notify/NodeMonitorService.kt:27`（`class NodeMonitorService : Service()`，全文没有 `onTimeout` 覆盖）
- 问题描述：
  Android 15（API 35）起，`dataSync` 前台服务在 24 小时内累计只能跑 **6 小时**，到点后系统调用
  `Service.onTimeout(int, int)`，服务必须在几秒内 `stopSelf()`；不调用就抛
  `RemoteServiceException: "A foreground service of type dataSync did not stop within its timeout"`。

  我核对了 AOSP `android15-release` 的 `core/java/android/app/Service.java`，两个重载的默认实现
  **都是空方法体**：

  ```java
  public void onTimeout(int startId) {
  }

  @FlaggedApi(Flags.FLAG_INTRODUCE_NEW_SERVICE_ONTIMEOUT_CALLBACK)
  public void onTimeout(int startId, @ForegroundServiceType int fgsType) {
  }
  ```

  即：不覆盖 = 不 `stopSelf` = 崩。`Service.java` 的 KDoc 原话是
  "if it fails to do so, the app will crash"。

- 触发条件：
  Android 15 / 16 设备，开着「常驻通知」，App 在后台累计跑满 6 小时。这是「常驻通知 + 故障自愈」
  的目标用法 —— 一个工作日必然达到。而且 6 小时计数只在 App 回到前台时清零
  （AOSP 注释："will only be reset once every 24 hours or if the app comes into the foreground state"），
  用户越依赖这个功能越容易撞上。

- 影响：进程崩溃；崩溃后守卫随进程消失，「故障自愈」静默失效。作者把它归到
  「服务被杀且没重启 → 失效」这一条里，但那是优雅退化，实际是硬崩。

- 修复建议（任一）：
  1. 覆盖 `onTimeout(startId: Int, fgsType: Int)`（API 35+ 加 `@RequiresApi` 保护）→ 先
     `Log.w` 记一笔，再 `stopSelf()`；同时在 `onDestroy` 里把守卫停掉、给设置页留个
     「服务因系统时限被回收」的提示。
  2. 换前台服务类型。`dataSync` 的 6 小时限制对这个场景本来就不合适；`specialUse`
     （需要 `FOREGROUND_SERVICE_SPECIAL_USE` 权限 + 在 manifest 里写 `property` 说明用途）
     没有这个时限，更贴合「常驻显示节点状态」的语义。
  3. 把守卫从常驻通知服务里拆出来（比如交给 `AlarmManager`/`WorkManager` 按需拉起），
     让通知服务死掉不影响自愈 —— 顺便把作者列的第 4 条局限（服务死 = 守卫死）一起解决。

---

## P1 问题（应该修）

### P1-1: 自动切换成功后没有刷新桌面小组件

- 位置：`app/src/main/java/com/flykhan/openclash/notify/NodeMonitorService.kt:167-173`
  （`onFailoverSwitched` 里只改了 `currentNode` / `extraText` / `failoverMessage` 并 `pushNotification()`）
- 问题描述：
  `WidgetRefresher.refreshAll` 全仓只有两个调用点 —— `MainActivity.kt:520`（桥接 `providerSwitch`）
  和 `SwitchNodeTileService.kt:142`（磁贴）。**守卫这条路径漏了**。
  `NodeWidgetProvider.kt:33` 的注释写的是「真正的即时性靠 `WidgetRefresher` —— 切节点成功后由
  调用方主动发一次更新广播」，但自动切换这个「切节点成功」的调用方没发。

- 触发条件：故障自愈触发一次自动切换（`FailoverGuard.attemptSwitch` 成功）。
- 后果：
  - 小组件最长 **30 分钟**（`updatePeriodMillis = 1800000`）显示旧节点；
  - 期间 `renderChips`（`NodeWidgetProvider.kt:408`）把 `name == state.nodeName` 的 chip 标成
    强调色，也就是**高亮一个并没有被选中的节点**，用户点它反而会「切回旧节点」；
  - `isStale` 要 10 分钟（`STALE_AFTER_MS`，`NodeWidgetProvider.kt:732`）才挂「旧」标记，
    前 10 分钟看起来完全正常。

- 修复建议：`onFailoverSwitched` 里加一行 `WidgetRefresher.refreshAll(this)`。
  顺便 `onFailoverGiveUp` 也可以刷一次，让小组件尽快反映「切换失败」的现状。

### P1-2: `actionJob` 被「首次启动」和「切换/测速」共用，初始化可被静默打断

- 位置：
  - `NodeMonitorService.kt:95`、`:114`（`actionJob?.cancel()`）
  - `NodeMonitorService.kt:127-145`（同一个 `actionJob` 承载首次启动初始化）
  - 关键顺序：`:138` `isRunning = true` → `:139` `currentNode()`（**网络请求**）→ `:141` `pushNotification()`
    → `:142` `observeTraffic()` → `:143` `startHistorySampling()` → `:144` `applyFailover(...)`
- 问题描述：
  `:139` 的 `NodeNotification.currentNode()` 是一次 `GET /proxies`（`MihomoClient` 的
  `connectTimeout = 8s`、`readTimeout = 15s`）。在这段窗口里如果用户点了通知上的「切换」或「测速」，
  `:95` / `:114` 的 `actionJob?.cancel()` 会把初始化协程杀掉 —— `:142`、`:143`、`:144` 三行
  **永远不会执行**。

  注意 `currentNode()` 内部是 `runCatching { ... }.getOrDefault("")`，会把
  `CancellationException` 一起吞掉，但 `withContext(Dispatchers.IO)` 会在返回时重新抛取消，
  所以协程确实会死在这里。

- 触发条件：服务启动后约 20 秒内（面板慢/不可达时窗口更长），用户点通知里的「切换」或「测速」。
- 后果：
  - `isRunning` 已在 `:138` 置 true，设置页 `getFailoverStatus` 会报 `running: true`，
    提示「已开启自动切换」—— 但守卫根本没起；
  - 流量订阅也没起，通知栏速度永远 0 B/s；历史采样也没起；
  - 只有用户再去拨一次「故障自愈」开关（走 `ACTION_FAILOVER_CHANGED` → `applyFailover`）才会补上守卫；
    流量/历史要等服务重启才恢复。属于「静默半残」。

- 修复建议：初始化不要用可被业务动作取消的 `actionJob`。用一个独立的 `initJob`（或干脆
  把初始化拆成不共享字段的 `scope.launch`），`ACTION_SWITCH` / `ACTION_SPEEDTEST` 只取消自己那一份。

### P1-3: `startForeground()` 被推迟到网络请求之后，且失败被静默吞掉

- 位置：
  - `NodeMonitorService.kt:128-145`（`currentNode()` 在 `pushNotification()` 之前）
  - `NodeMonitorService.kt:250-270`（`mainHandler.post { runCatching { ... startForeground ... } }`）
- 问题描述：两个独立的问题叠在一起：
  1. **前台化被网络请求阻塞**。`startForeground()` 是 `startForegroundService()` 启动的服务
     必须尽快完成的动作。AOSP `android15-release` 的
     `ActivityManagerConstants.java`：
     `DEFAULT_SERVICE_START_FOREGROUND_TIMEOUT_MS = 30 * 1000`、
     `DEFAULT_SERVICE_START_FOREGROUND_ANR_DELAY_MS = 10 * 1000`（android13/14 同样取值）。
     而 `MainActivity.kt:308` 走的正是 `startForegroundService(i)`。冷启动 + 面板不可达时，
     `currentNode()` 最坏要 `connect 8s + read 15s ≈ 23s` 才轮到 `startForeground`，
     已经越过 10 秒的 ANR 延迟线、逼近 30 秒的崩溃线。
  2. **异常被 `runCatching` 完全吞掉**。`startForeground` 抛
     `ForegroundServiceStartNotAllowedException`（Android 12+ 后台启动）或 `SecurityException` 时，
     既不 `Log` 也不回滚，`started` 保持 false，服务以「非前台服务」身份继续跑（随时会被系统杀），
     而 `isRunning` 已经在 `:138` 被置 true，设置页照常报「运行中」。

- 触发条件：
  (a) 冷启动且路由器/面板不可达（正是这个功能要处理的场景）；
  (b) Android 12+ 上从后台路径触发服务启动（当前代码路径都是前台发起，属潜在风险）。
- 后果：(a) 卡在前台化超时边缘，可能 ANR / `ForegroundServiceDidNotStartInTimeException`；
  (b) 服务静默降级成后台服务，UI 状态与实际不符。
- 修复建议：把 `startForeground` 提前 —— 进 `onStartCommand` 立刻 `startForeground` 一个
  「连接中…」的通知占住前台位，再去读节点名；`:251` 的 `runCatching` 至少改成
  `onFailure { Log.e(...) }` 并把 `isRunning` 回滚为 false。

### P1-4: 小组件 Provider 是 exported，`ACTION_PICK` 无权限校验，任意 App 可切用户节点

- 位置：
  - `app/src/main/AndroidManifest.xml:50-51`（`<receiver android:name=".widget.NodeWidgetProvider" android:exported="true">`）
  - `NodeWidgetProvider.kt:118-123`（`onReceive` 里对 `ACTION_PICK` 只做 `!node.isNullOrBlank()` 判断）
  - `NodeWidgetProvider.kt:237-345`（`pick()` 直接执行 `client.switchNode(...)`）
  - `NodeWidgetProvider.kt:709`（`ACTION_PICK` 字面量）、`:714`（`EXTRA_NODE = "node"`）
- 问题描述：
  `onReceive` 对 `CUSTOM_ACTIONS`（`ACTION_PICK` / `ACTION_REFRESH`）不做任何来源校验。
  接收者是 `exported="true"`，而**显式广播（指定了 Component）不查询 intent-filter**，
  所以同机任意 App 都可以直接投递：

  ```java
  Intent i = new Intent();
  i.setComponent(new ComponentName("com.flykhan.openclash",
          "com.flykhan.openclash.widget.NodeWidgetProvider"));
  i.setAction("com.flykhan.openclash.widget.ACTION_PICK");
  i.putExtra("node", "任意节点名");
  i.putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, 1);
  sendBroadcast(i);
  ```

  `EXTRA_NODE` 的值 `"node"` 和 `EXTRA_APPWIDGET_ID` 都是公开/可猜的常量，`pick()` 会按节点名
  在所有策略组里找包含它的组然后切过去。
- 触发条件：设备上装了任意一个恶意 App。
- 后果：用户的代理出口被切到配置里任意一个节点，且没有任何提示（`pick()` 只在小组件上渲染）。
- 备注：这是**预存在**问题（`onReceive` 本次没改），不是新引入的；但本次新增的故障自愈同样依赖
  这条切换链路，且审查范围包含该文件，所以列出。
- 修复建议：把点击动作从广播改成 `PendingIntent.getService` 到一个 `exported="false"` 的 Service
  （`PendingIntent` 以创建者身份发送，不受 `exported` 限制，小组件点击照常工作）；
  接收者只保留系统 `APPWIDGET_UPDATE`。**不要**简单加 `android:permission` —— 那会连带挡住
  系统下发的 `APPWIDGET_UPDATE`，小组件会彻底不刷新。

---

## P2 问题（建议修）

### P2-1: `group.now` 不在 `all` 里时，用 `all.first()` 冒充当前节点

- 位置：`NodeWidgetProvider.kt:186-187`
- 问题描述：
  ```kotlin
  val node = group.now.trim().takeIf { it.isNotEmpty() && it in group.all }
      ?: group.all.firstOrNull().orEmpty()
  ```
  `now` 非法时兜底成「组内第一个节点」，但这个节点**并没有被选中**。这个值会被写进缓存、
  画到小组件上，还会被 `renderChips`（`:408`）当成当前节点高亮。
- 触发条件：mihomo 报的 `now` 不在 `all` 里 —— 配置热重载、策略组类型变化、上游节点被删。
- 后果：小组件显示并高亮一个未选中的节点；用户点它等于「切到它」，而不是「切回当前」。
- 修复建议：兜底改成「显示占位文案 + 不画 ✓」，或者明确标成「未知」，不要伪造一个节点名。

### P2-2: 两套「主策略组」选择算法不一致

- 位置：`NodeNotification.kt:109-115`（`pickPrimaryGroup`）vs `NodeWidgetProvider.kt:592-600`（`pickGroup`）
- 问题描述：
  - 通知栏 / `FailoverGuard` 用 `pickPrimaryGroup`：**成员最多的 Selector**（没有 Selector 才取最大组）；
  - 小组件用 `pickGroup`：**优先「包含收藏节点最多」的组**，没有命中才退回 Selector。

  两者在「有多个 Selector」或「收藏分散在多个组」时会选出不同的组。
- 触发条件：配置里有多个 Selector（很常见，比如「节点选择」+「绕过大陆」+「Streaming」）。
- 后果：守卫在组 A 里探测和切换，小组件显示组 B 的 `now`。用户在小组件上看到的节点和
  通知栏/实际生效的节点不是同一个，切换「看起来没生效」。
- 修复建议：抽成一个公共函数（放 `NodeNotification` 或新工具类），两处共用。

### P2-3: `groupsCached` 的 30 秒缓存不按路由器区分

- 位置：`NodeNotification.kt:57-60`（单个 `AtomicReference`，缓存 key 里没有 host / profile id）
- 问题描述：缓存是全局的，只有时间戳 + 结果。`FailoverGuard.tick()` 检测到 `profileId` 变化时
  只调了 `resetBaseline()`（`FailoverGuard.kt:173-177`），**没有 `invalidateCache()`**。
- 触发条件：用户换激活路由器后的 30 秒内，守卫的第一次探测。
- 后果：守卫拿上一台路由器的 `group` / `now` 去探测 → 节点名在新路由器上不存在 → `delay()` 404 →
  返回 null → 控制面板可达（`version()` 成功）→ 记一次失败。实测影响很小：30 秒 TTL 之后缓存就换了，
  攒不到 3 次（阈值），不会误切。但这是新代码新引入的跨路由器耦合，且会白抬 1~2 次 `failureCount`。
- 修复建议：缓存 key 加上 `host:port`，或在 `profileId` 变化时一并 `invalidateCache()`。

### P2-4: `withTimeoutOrNull(10s)` 并不能给 `goAsync()` 兜底

- 位置：`NodeWidgetProvider.kt:675-691`（`runGuarded`）
- 问题描述：注释说「`withTimeoutOrNull` 只能中断挂起点，OkHttp 的阻塞 IO 不响应取消，
  但至少能保证 `PendingResult.finish()` 一定被调用，广播不会一直挂着把进程钉住」。
  前半句对，结论不对：`refresh()` 里的 `client.groups()` / `client.delay()` 是
  `MihomoClient.execute()`（`MihomoClient.kt:75-79`）里的**同步** `call.execute()`，
  跑在 `Dispatchers.IO` 上。超时计时器到点只能请求取消，取消要等阻塞调用返回才生效，
  所以 `finish()` 的真实时间上限是 `connect 8s + read 15s ≈ 23s`，不是 10 秒。
- 触发条件：面板慢 / 不可达时刷新小组件。
- 后果：广播接收者的存活时间超过 Android 的广播时限（10 秒量级），有 ANR 风险；
  超时后协程还在后台跑，`client.close()` 也要等阻塞调用返回才执行。
- 修复建议：把 OkHttp 的 `callTimeout` 设成一个明确的小值（比如 5 秒），让阻塞调用自己有时限；
  或者把 `runGuarded` 的注释改成实话，别让后来人以为 10 秒有保证。
- 备注：`withTimeoutOrNull` 在阻塞段「不提前返回」这一点是**读 Kotlin 语义推断**，
  未在设备上实测；但「阻塞 IO 不响应取消」是确定的，注释的结论无论如何都不成立。

### P2-5: 每个小组件实例都完整跑一遍 `groups()` + `delay()`，共用同一个 10 秒预算

- 位置：`NodeWidgetProvider.kt:60-68`（`onUpdate` 里 `appWidgetIds.forEach { refresh(...) }`）
- 问题描述：`refresh()` 一次要做 `groups()` + `delay()` 两个 HTTP 往返，**每个实例各来一遍**，
  全部串在同一个 `goAsync()` 的 10 秒超时里。
- 触发条件：桌面上有 2 个及以上小组件实例。
- 后果：第 2 个实例大概率在预算耗尽前画不完，只停在缓存帧；而且 N 个实例 = N 倍请求量，
  纯浪费。
- 修复建议：`onUpdate` 里先并发拉一次 `groups()`（或只对第一个实例做网络请求，其余实例复用结果），
  再逐个渲染。

### P2-6: `trafficFlow()` / `logFlow()` 的 `token` 没做 query 编码

- 位置：`MihomoClient.kt:165`、`:188`
  （`"$wsBase/traffic?token=$secret"`、`"$wsBase/logs?level=$level&token=$secret"`）
- 问题描述：刚修完 path segment 的 `%20`，但 query 里的 `secret` 是原样拼的。
  `&` 会把 token 截断、`#` 会变成 fragment、`+` 在部分解析器里会被当成空格。
- 触发条件：mihomo 的 `secret` 含 `&` / `#` / `+` / 非 ASCII。
- 后果：WebSocket 握手后 token 不匹配 → `onFailure` → `close(t)` → `trafficFlow` 终止 →
  被 `NodeMonitorService.kt:208` 的 `.catch { }` 静默吞掉 → 通知栏速度**永远 0 B/s**，没有任何提示。
- 修复建议：`java.net.URLEncoder.encode(secret, "UTF-8")`（query 里 `+` 是合法的，不用替换），
  或者干脆像 HTTP 请求那样用 header 传 token（mihomo 支持 `Authorization: Bearer`）。

### P2-7: `stop()` 与在飞的 `tick()` 有竞态

- 位置：`FailoverGuard.kt:137-142`（`stop()`）
- 问题描述：`job?.cancel()` 是协作式取消，而 `tick()` 里 `client.delay()` 是阻塞 IO，
  取消要等它返回。这期间 `resetBaseline()`（`:140`）先跑完了，随后在飞的 `tick()` 可能把
  `failureCount` / `switchAttempts` 又写回去。
- 触发条件：用户关掉「故障自愈」的瞬间，守卫正好在探测。
- 后果：
  - 常见路径是安全的 —— `version()`（`:199`）的 `withContext` 会抛 `CancellationException`，
    被 `runCatching` 吞掉后 `controlPlaneAlive == null`，直接跳过计数；
  - 极端时序（取消恰好落在 `version()` 成功之后、`onFailure` 之前）会走到 `attemptSwitch` →
    `switchNode` 被 `withContext` 抛取消 → 被 `:279` 的 `catch (t: Throwable)` 吞成 `ok = false` →
    `switchAttempts++` → 可能 `giveUp()` → 用户刚关掉开关却收到一条「备用节点也不可用」的通知。
- 概率：低。但 `catch (t: Throwable)` 把 `CancellationException` 当普通失败处理，是这个竞态的放大器。
- 修复建议：`attemptSwitch` 的 catch 里先 `if (t is CancellationException) throw t`；
  `stop()` 之后用一个 `stopped` 标志让在飞的 tick 直接 return。

### P2-8: 每次探测都新建一个 `OkHttpClient` 再 `shutdown()`

- 位置：`FailoverGuard.kt:179`、`:272`；`MihomoClient.kt:33-38`（每个实例自建 client）、
  `:207-210`（`close()` 只 `shutdown()` + `evictAll()`）
- 问题描述：`AppConfigStore.toClient` 每次都 `MihomoClient(...)`，也就是每个实例一个独立的
  `Dispatcher`（自带线程池）+ `ConnectionPool`。守卫 30 秒一轮，每轮 1~2 个 client。
  `close()` 不调 `dispatcher.cancelAll()`，也不 `awaitTermination()`。
- 触发条件：常驻通知 + 自愈开着（长期）。
- 后果：线程池/连接池反复创建销毁，无谓的分配与 GC；`shutdown()` 后核心线程还会按 keepAlive
  滞留一段时间。不是泄漏，是持续的开销。
- 修复建议：把 `OkHttpClient` 提成进程级单例（连接池复用），`MihomoClient` 只持有配置；
  `close()` 改成只 `cancelAll()`。属于预存在模式，新守卫把它放大成了每 30 秒一次。

---

## P3 问题（可选）

### P3-1: `encodeSegment` 不是幂等的（当前无二次编码路径）

- 位置：`MihomoClient.kt:49-50`
- 问题描述：`URLEncoder.encode("%20")` → `%2520`，所以函数对已编码输入会双编码。
  **但当前 4 个调用点**（`:124` 的 `group`、`:139` 的 `node`）传的都是 mihomo API 返回的
  原始名字（`group.name` / `group.all` / `favorites` / widget 的 `EXTRA_NODE`），
  **没有二次编码的现行路径** —— 这一条不是现行 bug。
- 建议：在 KDoc 里写明「入参必须是原始未编码字符串」，避免以后有人从已编码的 URL 片段传进来。

### P3-2: `catch (_: Throwable)` / `catch (e: Exception)` 吞掉 `CancellationException`

- 位置：`FailoverGuard.kt:127`、`:279`；`NodeMonitorService.kt:234`；
  `NodeWidgetProvider.kt:64`、`:124`、`:682`；`MihomoClient.kt:86`、`:116`、`:131`、`:146`、`:156`
- 问题描述：这些 catch 都会把 `CancellationException` 当普通异常吞掉。当前不会挂死
  （`startHistorySampling` 的循环条件是 `isActive`，`runGuarded` 有 `finally` 兜底），
  但会让取消语义变得不可预测 —— P2-7 的竞态就是这么来的。
- 建议：至少在会做状态变更的地方（`FailoverGuard`）重新抛出
  `if (t is CancellationException) throw t`。

### P3-3: 作者自述的「最坏 3 × 120s ≈ 5 分钟」不准确

- 位置：`FailoverGuard.kt:67`（`SWITCH_COOLDOWN_MS = 120_000`）、`:70`（`MAX_SWITCH_FAILURES = 3`）
- 问题描述：按代码时序推：
  - t≈90s 第 1 次切换（3 次失败），`switchAttempts = 1`，`failureCount` 归零；
  - 之后每次要「再凑 3 次失败」且「距上次切换 ≥120s」，实际每次约 120s：
    第 2 次在 t≈210s，第 3 次在 t≈330s；
  - 第 3 次切完 `switchAttempts = 3`，再探 3 次（t=360/390/420）后判负 → **t≈420s ≈ 7 分钟**。
- 结论：`3 × 120s` 漏掉了「最后一次切换后还要再探 3 次才判负」这 90 秒。
  不是代码 bug，是给自己/给用户的预期估错了。

### P3-4: `isFailingOver` 是死代码

- 位置：`FailoverGuard.kt:116-117`
- 问题描述：KDoc（`:110-115`）说「服务侧用它避免在切换后的窗口期里再切一次」，
  但 `NodeMonitorService` 里没有任何读取点（只调了 `resetBaseline()`）。
- 建议：要么删掉，要么真的接上（比如在 `ACTION_SWITCH` 里判断，避免用户手动切和守卫自动切打架）。

### P3-5: 「连续 3 次失败」的口径与实现不符

- 位置：`FailoverGuard.kt:60`（注释「连续失败多少次才动手」）、`:231`、`:211-220`
- 问题描述：`failureCount` 只在 `successCount >= 2` 时才清零，所以实际口径是
  「自上次连续 2 次成功以来累计 3 次失败」，中间夹一次成功**不会**重置。
  行为比注释更保守，不算 bug，但设置页文案（`page-settings.js`：「连续约 90 秒不可用就自动切」）
  容易让人以为中间夹一次成功就能重置。
- 建议：注释改成准确口径。

### P3-6: `updatePeriodMillis` 的注释与官方文档措辞不符

- 位置：`app/src/main/res/xml/widget_node_info.xml:10-11`、`NodeWidgetProvider.kt:31-32`
- 问题描述：注释说「设更小系统会直接忽略（不是『按 0 处理』，是真的不轮询）」。
  官方文档只说「`updatePeriodMillis` 不支持小于 30 分钟的值」，没说「直接忽略」；
  AOSP 的实际行为是把周期抬到 30 分钟下限，而不是关掉轮询。当前用的是 `1800000`，
  功能无误，只是这句注释会误导后来人。
- 备注：**推测**，未在设备上验证。

---

## 验证过的部分

### 完整读过的文件

`FailoverGuard.kt`(355) / `NodeMonitorService.kt`(284) / `WidgetRefresher.kt`(53) /
`NodeWidgetProvider.kt`(773) / `MihomoClient.kt`(222) 全文；
另交叉读了 `NodeNotification.kt`、`FailoverPrefs.kt`、`AppConfigStore.kt`、
`AndroidManifest.xml`、`app/build.gradle.kts`、`widget_node_info.xml`、`page-settings.js`。

### 特别检查项的结论

| 检查项 | 结论 |
| --- | --- |
| `FailoverGuard.start()/stop()` 是否成对、服务被 kill 会不会泄漏 | **成对，未发现泄漏**。`start()`（`:120-134`）用 `job?.isActive` 幂等；`stop()`（`:137-142`）`cancel` + 置 null + `resetBaseline()`；`applyFailover(false)`（`NodeMonitorService.kt:161-162`）随后 `guard = null`，`scope`（`:73`，`SupervisorJob + Dispatchers.IO`）从不 `cancel`，但 guard 被置 null 后整体可回收，不构成泄漏。`start()` 在 `stop()` 之后可重新拉起。唯一残留是 P2-7 的在飞竞态。 |
| `NodeMonitorService` 的 job 在 `onDestroy` 是否都 cancel | **是**。`:273-283` 里 `guard?.stop()`、`trafficJob?.cancel()`、`actionJob?.cancel()`、`historyJob?.cancel()`、`scope.cancel()` 全都有。**不存在 `failoverJob` 这个字段** —— 守卫自己持有 `scope`/`job`，由 `guard?.stop()` 停。 |
| `WidgetRefresher.refreshAll()` 的广播 `NodeWidgetProvider.onReceive` 能收到吗 | **能收到，action 匹配**。`WidgetRefresher.kt:43-47` 用显式 `Intent(app, NodeWidgetProvider::class.java)` + `action = ACTION_APPWIDGET_UPDATE` + `EXTRA_APPWIDGET_IDS` + `setPackage`；`onReceive`（`:82-93`）发现不在 `CUSTOM_ACTIONS` 里 → `super.onReceive()` → `AppWidgetProvider` 处理 `ACTION_APPWIDGET_UPDATE` → `onUpdate`（`:51-69`）→ `refresh()`。显式 component 不受 intent-filter 限制，manifest 里 `APPWIDGET_UPDATE` 的 filter（`AndroidManifest.xml:53-55`）只是给系统用的。相比改之前的自定义 `ACTION_REFRESH`，两条路径最终都落到 `refresh()`，行为一致。 |
| `encodeSegment()` 会不会二次编码 | **当前不会**（4 个调用点传的都是 API 返回的原始名），函数本身不幂等，见 P3-1。 |
| `catch (_: Throwable)` / `catch (_: Exception)` 有没有吞不该吞的 | **有**：P1-3（`startForeground` 失败被吞且不回滚状态）、P3-2（吞 `CancellationException`）、P2-6（WS 断流被吞成「速度为 0」）。 |
| `FailoverPrefs` 多线程读写 | **没问题**。`FailoverPrefs.kt:20-27`：同进程 `getSharedPreferences` 返回同一实例，`getBoolean` 读内存 map，`apply()` 是异步落盘但内存写入同步。调用方 `NodeMonitorService.kt:144`（IO 协程）和 `MainActivity.kt:468`（`handleBridgeCall` 跑在 `runBlocking` 的 executor 线程上，见 `MainActivity.kt:282`）都不在主线程，没有主线程阻塞。单进程，无跨进程问题。 |

### 作者声称修的那个 bug —— 核对通过

按 `FailoverGuard.kt` 的时序完整推演了一遍「备用节点能切过去但延迟一直超时」的场景：

```
t≈90s   3 次失败 → 切到备用 B，switchAttempts=1，switched=true，failureCount=0
t=120/150/180  失败 1/2/3；t=180 时冷却 90s < 120s → 不动
t=210   失败 4；冷却 120s ≥ 120s → switched=false → 切 C，switchAttempts=2
t=330   同上 → 切 D，switchAttempts=3
t=420   失败 3 次 → switchAttempts(3) >= MAX(3) → giveUp()
```

结论：**确实收敛，最多 3 次尝试后放弃，不会无限横跳**。作者的修复（预算只在
`onSuccess` 连续 2 次成功时清零，`:211-220`）是对的。`gaveUp` 之后每个 tick 会先撞
`failureCount < FAIL_THRESHOLD` 提前返回（`:231`），不会重复弹通知（`:233-236`）。
节点自己恢复时，连续 2 次成功能同时清掉 `gaveUp` 和 `switchAttempts`（`:213-219`），
出口是通的。

### 编译证据

- 仓库里已有 `app/build/outputs/apk/debug/app-debug.apk`（11:20 构建）。
- 用 `dexdump` 从 APK 的 `classes*.dex` 里搜到了
  `Lcom/flykhan/openclash/notify/FailoverGuard;` 和 `Lcom/flykhan/openclash/notify/FailoverPrefs;`。
- 说明这批新代码**至少编译通过并打进了 APK**（含 `R.string.widget_stale_mark` 等新资源）。

### 外部事实核对（源码 / 官方文档）

- AOSP `android15-release` `core/java/android/app/Service.java`：
  `onTimeout(int)` 与 `onTimeout(int, int)` 默认实现均为空方法体。
- AOSP `android15-release` `services/core/java/com/android/server/am/ActiveServices.java`：
  `serviceForegroundTimeout()` → `serviceForegroundCrash()`，
  注解为 `"Context.startForegroundService() did not then call Service.startForeground()"`。
- AOSP `ActivityManagerConstants.java`（android13/14/15 三个分支取值一致）：
  `DEFAULT_SERVICE_START_FOREGROUND_TIMEOUT_MS = 30s`、
  `DEFAULT_SERVICE_START_FOREGROUND_ANR_DELAY_MS = 10s`。
- 官方文档：[前台服务超时](https://developer.android.com/develop/background-work/services/fgs/timeout) ——
  `dataSync` 24 小时内 6 小时上限、`onTimeout()` 后需几秒内 `stopSelf()`，否则抛 `RemoteServiceException`。
- 官方文档：[创建高级 widget](https://developer.android.com/develop/ui/views/appwidgets/advanced) ——
  `updatePeriodMillis` 不支持小于 30 分钟的值；异步更新超过 10 秒系统认为 `BroadcastReceiver` 无响应。

## 没验证的部分

- **没有真机/模拟器**。所有结论都是静态阅读 + 外部文档推导，没有运行时证据。
- 没有跑 `./gradlew`（仓库里已有并行 agent 的构建产物，为避免抢 gradle 锁 / 互相 `clean`
  没有重新构建），编译证据来自既有 APK 的 dex。
- `withTimeoutOrNull` 在阻塞 IO 期间是否**提前**返回（P2-4 的核心假设）—— 读 Kotlin 语义推断，
  未实测。但「阻塞调用不响应取消、真实上限是 23 秒」这一点是确定的。
- Android 15+ `dataSync` 6 小时超时的实际触发时间点（系统是否严格按 6 小时、
  `onTimeout` 回调在真机上的时序）—— 只核对了文档与 AOSP 源码，未实测。
- `updatePeriodMillis` 小于 30 分钟时系统是「抬到 30 分钟」还是「真的不轮询」（P3-6）——
  只查了官方文档措辞，未查 AOSP `AppWidgetServiceImpl` 实现，标为推测。
- mihomo 对 `%20` 编码的真实响应（404 还是正常返回）—— 没有起 mock server 验证。
- 小组件 30 分钟轮询在真机上的实际触发频率（Doze / 厂商省电策略会影响）—— 未验证。
