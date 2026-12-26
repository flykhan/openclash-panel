package com.flykhan.openclash.notify

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkRequest
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.Log
import android.widget.Toast
import com.flykhan.openclash.R
import com.flykhan.openclash.core.AppConfigStore
import com.flykhan.openclash.core.AutoRoutePrefs
import com.flykhan.openclash.core.RouterProber
import com.flykhan.openclash.widget.WidgetRefresher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 常驻通知服务：显示当前节点 + 实时上下行速度，并挂上「切换 / 测速 / 停止」三个按钮。
 *
 * 前台服务类型是 dataSync。所有 IO 都在 Dispatchers.IO 上，
 * 协程作用域用 SupervisorJob，onDestroy 里整体 cancel 掉。
 */
class NodeMonitorService : Service() {

    companion object {
        /**
         * 服务是否真的在前台跑着。
         *
         * 设置页的「故障自愈」开关要区分两种情况：服务在跑 → 直接发 intent 让
         * 守卫跟着启停；服务没跑 → 只存偏好并提示用户先开常驻通知。
         * 用进程内标志而不是去查 ActivityManager：同进程内这个标志足够准，
         * 而且不用处理 Android 8+ 后台查服务的限制。
         */
        @Volatile
        var isRunning: Boolean = false
            private set

        /** 自愈提示在通知里停留多久，过期后恢复成正常的「当前节点」显示 */
        private const val NOTICE_TTL_MS = 24L * 60 * 60 * 1000

        /** 自动选路的轮询周期：平时 5 分钟探一次 */
        private const val POLL_INTERVAL_MS = 5L * 60 * 1000

        /** 网络变化后等一会儿再探：刚连上 WiFi 时 IP 还没配好，立刻探必失败 */
        private const val NETWORK_SETTLE_MS = 3_000L

        /** 两次探测的最小间隔，给「网络变化」和「轮询」去重 */
        private const val MIN_PROBE_GAP_MS = 20_000L

        /** 连续几次探测不可达才真的切（一次失败可能是路由器在重启） */
        private const val REQUIRED_CONSECUTIVE_FAILURES = 2

        private const val TAG = "OCAutoRoute"
    }

    private val mainHandler = Handler(Looper.getMainLooper())

    /** SupervisorJob：单个子协程挂掉不影响流量订阅 */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 流量订阅，长驻 */
    private var trafficJob: Job? = null

    /** 切换 / 测速的一次性任务 */
    private var actionJob: Job? = null

    /**
     * 初始化协程（确认配置 → 首帧通知 → 流量订阅 → 历史采样 → 起守卫）。
     *
     * 为什么必须和 [actionJob] 分开：通知栏的「切换 / 测速」是用户随时会点的，
     * 它们以前用 `actionJob?.cancel()` 把初始化一起杀掉 —— 而初始化要先等
     * `currentNode()` 的一次网络往返才走到 observeTraffic()/startHistorySampling()/
     * applyFailover()。用户手快一点，守卫和流量订阅就全都没起来，可 `isRunning`
     * 已经置 true，设置页照样显示「运行中」，故障自愈静默失效。
     */
    private var initJob: Job? = null

    /** 流量历史采样任务 */
    private var historyJob: Job? = null

    /** 自动选路（M5 F1）的轮询任务；开关关闭时为 null */
    private var autoRouteJob: Job? = null

    /**
     * 网络变化回调。只用来「立即探一次」，不做业务。
     *
     * 为什么用 `registerDefaultNetworkCallback` 而不是监听 WiFi 广播：
     * 前者零权限（`ACCESS_NETWORK_STATE` 已声明），后者在 Android 8+ 必须
     * 运行时注册且 App 死了就收不到。默认网络变了（换 WiFi、切流量、插网线）
     * 正是「该重新探测哪台路由器可达」的时刻。
     *
     * `@Volatile`：写它的是 `startAutoRoute()`（IO 协程），读它的是 `onDestroy()`（主线程）。
     */
    @Volatile
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    /**
     * 当前路由器连续「不可达」的探测次数。
     *
     * 只在**连续 2 次**都不可达时才切：路由器重启、AP 漫游、WiFi 刚连上还没
     * 拿到 IP，都会造成单次探测失败。一次就切会在用户面前来回跳。
     */
    private var autoRouteFailures = 0

    /** 上一次跑探测的时刻，用来给「网络变化」和「5 分钟轮询」去重 */
    private var lastAutoRouteProbeAt = 0L

    /** 节点故障自愈守卫；开关关闭时为 null */
    private var guard: FailoverGuard? = null

    private var upBytes: Long = 0L
    private var downBytes: Long = 0L
    private var currentNode: String = ""
    private var extraText: String = ""

    /** 自愈提示文案，有值时通知正文优先显示它 */
    private var failoverMessage: String? = null

    /** failoverMessage 的设置时间，用来做 24 小时过期 */
    private var failoverAt: Long = 0L

    private var started = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        NodeNotification.ensureChannel(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            NodeNotification.ACTION_STOP -> {
                stopSelf()
                return START_NOT_STICKY
            }
            NodeNotification.ACTION_FAILOVER_CHANGED -> {
                // 只启停守卫，不走下面的「首次启动」流程（那会重新订阅流量、起历史采样）
                applyFailover(intent.getBooleanExtra(NodeNotification.EXTRA_FAILOVER_ENABLED, false))
                return START_STICKY
            }
            NodeNotification.ACTION_SWITCH -> {
                actionJob?.cancel()
                actionJob = scope.launch {
                    val next = NodeNotification.switchToNext(this@NodeMonitorService)
                    if (next != null) {
                        currentNode = next
                        extraText = this@NodeMonitorService.getString(R.string.notif_switched, next)
                        // 用户手动切了 → 守卫的失败基线作废，别把刚切完的窗口判成故障。
                        // 不清 failoverMessage：那是上一次自愈的记录，让它自然过期。
                        guard?.resetBaseline()
                    } else {
                        extraText = this@NodeMonitorService.getString(R.string.notif_switch_failed)
                    }
                    // groups() 缓存里还是旧节点，不清掉的话守卫会继续探旧节点
                    NodeNotification.invalidateCache()
                    pushNotification()
                }
                return START_STICKY
            }
            NodeNotification.ACTION_SPEEDTEST -> {
                actionJob?.cancel()
                actionJob = scope.launch {
                    extraText = this@NodeMonitorService.getString(R.string.notif_speedtest_running)
                    pushNotification()
                    val ms = NodeNotification.measureCurrentDelay(this@NodeMonitorService)
                    extraText = if (ms != null) {
                        this@NodeMonitorService.getString(R.string.notif_speedtest_done, ms)
                    } else {
                        this@NodeMonitorService.getString(R.string.notif_speedtest_failed)
                    }
                    pushNotification()
                }
                return START_STICKY
            }
        }

        // 首次启动：先确认配置可用，没配置就直接收工，不占前台服务名额。
        // 注意取消的是 initJob，不是 actionJob —— 见 initJob 的注释。
        initJob?.cancel()
        initJob = scope.launch {
            val cfg = runCatching { AppConfigStore.load(this@NodeMonitorService) }.getOrNull()
            if (cfg == null || !AppConfigStore.isUsable(cfg)) {
                withContext(Dispatchers.Main) { stopSelf() }
                return@launch
            }

            // 配置可用 = 这个服务确定要跑下去了。isRunning 在这里就置位，
            // 不等 pushNotification 回调：否则启动后头一百毫秒里改开关，
            // 桥接层会以为服务没跑，只存偏好不通知服务，守卫就跟着旧状态跑。
            isRunning = true
            currentNode = NodeNotification.currentNode(this@NodeMonitorService)
            extraText = this@NodeMonitorService.getString(R.string.notif_connected_waiting)
            pushNotification()
            observeTraffic()
            startHistorySampling()
            applyFailover(FailoverPrefs.isEnabled(this@NodeMonitorService))
            startAutoRoute()
        }
        return START_STICKY
    }

    /** 按开关启停守卫。开关关闭时守卫为 null，不占任何协程。 */
    private fun applyFailover(enabled: Boolean) {
        if (enabled) {
            if (guard == null) {
                guard = FailoverGuard(
                    context = this,
                    onSwitch = ::onFailoverSwitched,
                    onGiveUp = ::onFailoverGiveUp
                )
            }
            guard?.start()
        } else {
            guard?.stop()
            guard = null
        }
    }

    /** 守卫切成功了：写自愈文案 + 刷新节点名 + 刷通知 */
    private fun onFailoverSwitched(from: String, to: String) {
        currentNode = to
        extraText = getString(R.string.notif_auto_switched, from, to)
        failoverMessage = getString(R.string.notif_failover_switched, from, to)
        failoverAt = System.currentTimeMillis()
        pushNotification()
        // 桌面小组件也要跟着刷：不刷的话它最长 30 分钟（轮询周期）还显示旧节点，
        // 而且 NodeWidgetProvider 会把**未选中的旧节点**高亮成当前节点 ——
        // 要等 10 分钟后才挂上「旧」标记，这期间用户看到的是错的。
        // 和 MainActivity / SwitchNodeTileService 的切节点成功分支保持一致。
        WidgetRefresher.refreshAll(this)
    }

    /** 备用节点全挂了：守卫放弃，通知里说清楚，别让用户以为还在自动恢复 */
    private fun onFailoverGiveUp(node: String) {
        extraText = getString(R.string.notif_auto_switch_gave_up)
        failoverMessage = getString(R.string.notif_failover_gave_up, node)
        failoverAt = System.currentTimeMillis()
        pushNotification()
    }

    /**
     * 自愈提示过期检查。
     *
     * 放在历史采样循环里（每 60 秒）而不是只靠流量回调：WebSocket 断流时
     * 通知不会刷新，24 小时一到提示就永远赖在通知栏上了。
     */
    private suspend fun refreshNoticeExpiry() {
        val msg = failoverMessage ?: return
        if (System.currentTimeMillis() - failoverAt < NOTICE_TTL_MS) return
        failoverMessage = null
        failoverAt = 0L
        // 提示没了，正文要回到「当前节点」，顺便把节点名重新读一遍
        currentNode = NodeNotification.currentNode(this@NodeMonitorService)
        pushNotification()
    }

    /** 订阅 trafficFlow()，每来一条刷新一次通知（上游约 1 秒一条） */
    private fun observeTraffic() {
        if (trafficJob?.isActive == true) return
        trafficJob = scope.launch {
            val cfg = runCatching { AppConfigStore.load(this@NodeMonitorService) }.getOrNull()
            if (cfg == null || !AppConfigStore.isUsable(cfg)) return@launch
            val client = runCatching { AppConfigStore.toClient(cfg) }.getOrNull() ?: return@launch
            try {
                client.trafficFlow()
                    .catch { /* 断流不终止服务，等系统重启 */ }
                    .collect { traffic ->
                        upBytes = traffic.up
                        downBytes = traffic.down
                        pushNotification()
                    }
            } catch (_: Exception) {
            } finally {
                runCatching { client.close() }
            }
        }
    }

    /**
     * 定时采样流量历史。
     * 每 60 秒一次，失败不影响通知本身。
     */
    private fun startHistorySampling() {
        if (historyJob?.isActive == true) return
        historyJob = scope.launch {
            val recorder = com.flykhan.openclash.history.HistoryRecorder(this@NodeMonitorService)
            while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                try {
                    kotlinx.coroutines.delay(60_000L)
                    recorder.sample()
                    refreshNoticeExpiry()
                } catch (_: Throwable) {
                    // 采样失败不能影响前台服务
                }
            }
        }
    }

    /* ---------------- 自动选择路由器（M5 F1） ---------------- */

    /**
     * 启动自动选路：挂网络变化监听 + 起 5 分钟轮询。
     *
     * **为什么挂在常驻通知服务里而不是新起一个服务**：`dataSync` 前台服务有
     * 6 小时硬上限，v1.4.0 刚为这个崩过一次；再叠一个服务只是把同一个上限
     * 撞两次。这里的轮询跟着服务生死，服务被 `onTimeout` 收走时它也一起停。
     */
    private fun startAutoRoute() {
        observeNetworkChanges()
        if (autoRouteJob?.isActive == true) return
        autoRouteJob = scope.launch {
            while (kotlinx.coroutines.currentCoroutineContext().isActive) {
                try {
                    maybeAutoRoute(trigger = "poll")
                } catch (t: Throwable) {
                    // 探测失败不能把前台服务带走：轮询死掉等于功能静默失效
                    Log.w(TAG, "auto-route poll failed", t)
                }
                kotlinx.coroutines.delay(POLL_INTERVAL_MS)
            }
        }
    }

    /**
     * 注册默认网络变化回调。网络一变就**立即**探一次，不用等下一个 5 分钟。
     *
     * `registerDefaultNetworkCallback` 零权限（只需要已声明的
     * `ACCESS_NETWORK_STATE`），回调跑在系统的 binder 线程上，所以这里只做
     * `scope.launch`，不碰 UI。
     *
     * 去重：注册瞬间系统会立刻回调一次 `onAvailable`，而轮询也可能刚跑过。
     * 两次探测间隔不足 [MIN_PROBE_GAP_MS] 就跳过，否则「切 WiFi」会连着探两遍，
     * 其中一遍很可能撞上「IP 还没配好」的窗口。
     */
    private fun observeNetworkChanges() {
        if (networkCallback != null) return
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onAvailable(network: Network) {
                scope.launch {
                    kotlinx.coroutines.delay(NETWORK_SETTLE_MS)
                    maybeAutoRoute(trigger = "network")
                }
            }

            override fun onLost(network: Network) {
                // 断网时探测必然全失败，探了也是白探；等 onAvailable 再说
                Log.i(TAG, "network lost, skip auto-route probe")
            }
        }
        runCatching {
            cm.registerDefaultNetworkCallback(cb)
            networkCallback = cb
        }.onFailure {
            Log.w(TAG, "registerDefaultNetworkCallback failed", it)
        }
    }

    /**
     * 自动选路的一次判定。
     *
     * ```
     * 只有 1 台路由器           → 不动（没有「另一台」可切）
     * 当前激活的那台可达         → 不动（哪怕别的也可达）
     * 当前不可达 + 恰好一台可达   → 切过去 + 通知 + 刷小组件
     * 当前不可达 + 多台可达       → **不切**（可达性分不出该用哪台）
     * 当前不可达 + 全不可达       → 不动，只记日志
     * ```
     *
     * 切之前还要过 [AutoRoutePrefs.canAutoSwitch] 的两个窗口（手动保护 30 分钟、
     * 自动间隔 10 分钟）。
     *
     * 和故障自愈守卫的协调：守卫自己在 `tick()` 里比对 `profile.id`，发现激活
     * 路由器变了就 `resetBaseline()`（FailoverGuard.kt:174-178）。所以这里
     * **不需要**先 `guard.stop()` 再 `start()` —— 那是多余的一次性动作，而且
     * 停/起之间守卫会丢掉已经积累的失败计数。两个自动切换器改的是不同东西
     * （守卫改节点，这里改路由器），串行跑在同一个 scope 里，不会互相看到
     * 中间状态。
     */
    private suspend fun maybeAutoRoute(trigger: String) {
        if (!AutoRoutePrefs.isEnabled(this)) return
        val profiles = runCatching { AppConfigStore.listProfiles(this) }.getOrDefault(emptyList())
        // 只有 1 台路由器：功能完全不动作 —— 这是正确行为，不是 bug
        if (profiles.size < 2) return

        // 去重：网络变化和轮询挨得太近时只探一次
        val now = System.currentTimeMillis()
        if (now - lastAutoRouteProbeAt < MIN_PROBE_GAP_MS) return
        lastAutoRouteProbeAt = now

        val outcome = RouterProber.pick(this)
        val active = outcome.active
        if (active == null) return

        val activeResult = outcome.results.firstOrNull { it.routerId == active.id }
        if (activeResult?.reachable == true) {
            // 当前这台答话：失败计数清零，什么都不做
            if (autoRouteFailures != 0) Log.i(TAG, "auto-route: ${active.displayName()} reachable again")
            autoRouteFailures = 0
            return
        }

        autoRouteFailures++
        if (autoRouteFailures < REQUIRED_CONSECUTIVE_FAILURES) {
            Log.i(
                TAG,
                "auto-route: ${active.displayName()} unreachable " +
                    "($autoRouteFailures/$REQUIRED_CONSECUTIVE_FAILURES), wait for next probe"
            )
            return
        }

        val pick = outcome.pick
        if (pick == null) {
            val reachableOthers = outcome.results.count { it.reachable && it.routerId != active.id }
            if (reachableOthers > 1) {
                // 多台都可达：可达性分不出该用哪台，切就是瞎猜。
                // 保持现状，别在两台之间来回跳。
                Log.i(TAG, "auto-route: ${active.displayName()} down but $reachableOthers others reachable -> hold")
            } else {
                Log.i(TAG, "auto-route: all routers unreachable -> hold")
            }
            autoRouteFailures = 0
            return
        }

        if (!AutoRoutePrefs.canAutoSwitch(this)) {
            Log.i(TAG, "auto-route: ${pick.reason}, but cooldown/protection active -> hold")
            autoRouteFailures = 0
            return
        }

        val fromName = pick.from?.displayName() ?: ""
        val ok = runCatching { AppConfigStore.setActive(this, pick.to.id) }.isSuccess
        if (!ok) {
            Log.w(TAG, "auto-route: setActive failed, keep ${pick.from?.displayName()}")
            autoRouteFailures = 0
            return
        }

        // 记冷却起点。注意**不能**调 noteManualSwitch —— 那是给用户的手动操作留的
        // 30 分钟保护，自动切换调它等于自己把防抖关掉。
        AutoRoutePrefs.noteAutoSwitch(this)
        autoRouteFailures = 0
        Log.i(TAG, "auto-route: switched ${pick.from?.displayName()} -> ${pick.to.displayName()} ($trigger)")

        currentNode = NodeNotification.currentNode(this)
        extraText = getString(R.string.notif_auto_switched, fromName, pick.to.displayName())
        failoverMessage = getString(R.string.notif_router_switch, fromName, pick.to.displayName())
        failoverAt = System.currentTimeMillis()
        pushNotification()
        // 小组件必须跟着刷：不刷的话它最长 30 分钟（轮询周期）还显示旧路由器的节点，
        // 而 NodeWidgetProvider 会把未选中的旧节点高亮成当前节点。
        WidgetRefresher.refreshAll(this)
    }

    /** 组通知并刷新；首次调用必须走 startForeground */
    private fun pushNotification() {
        val status = NodeStatus(
            node = currentNode,
            up = upBytes,
            down = downBytes,
            extra = extraText,
            notice = failoverMessage ?: ""
        )
        mainHandler.post {
            runCatching {
                val notification = NodeNotification.build(this, status)
                if (!started) {
                    val type = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
                    } else {
                        0
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        startForeground(NodeNotification.NOTIFICATION_ID, notification, type)
                    } else {
                        startForeground(NodeNotification.NOTIFICATION_ID, notification)
                    }
                    started = true
                } else {
                    NodeNotification.notify(this, notification)
                }
                if (started) isRunning = true
            }
        }
    }

    /**
     * dataSync 前台服务的时限回调。
     *
     * Android 15+ 上 dataSync 类型的前台服务在 24 小时内累计最多跑 6 小时，
     * 到点系统会调 onTimeout()。AOSP `Service` 里这两个方法的默认实现是**空方法体**，
     * KDoc 原文写着「如果没在 onTimeout 里 stopSelf()，系统会抛
     * RemoteServiceException 把进程带走」。
     *
     * 不覆盖的后果：服务跑到 6 小时就崩，而且崩在系统回调里，现象是
     * 「常驻通知用着用着就没了」「流量历史只有几行」—— 看不出和前台服务有关。
     * 这里主动停掉：宁可让用户下次手动开，也不要把进程崩掉。
     */
    override fun onTimeout(startId: Int) {
        notifyTimeout()
        stopSelf()
    }

    /** API 34 起带前台服务类型的版本，语义同上 */
    override fun onTimeout(startId: Int, foregroundServiceType: Int) {
        notifyTimeout()
        stopSelf()
    }

    /**
     * 到点提示。以前这里是静默 stopSelf()，用户只能看到「通知用着用着就没了」；
     * 现在弹一条 Toast 说明是被系统时限收走的（本服务是前台服务，Toast 不会被拦）。
     */
    private fun notifyTimeout() {
        runCatching {
            Toast.makeText(this, getString(R.string.notif_timeout), Toast.LENGTH_LONG).show()
        }
    }

    override fun onDestroy() {
        guard?.stop()
        guard = null
        networkCallback?.let { cb ->
            runCatching {
                (getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)
                    ?.unregisterNetworkCallback(cb)
            }
        }
        networkCallback = null
        autoRouteJob?.cancel()
        autoRouteJob = null
        trafficJob?.cancel()
        actionJob?.cancel()
        initJob?.cancel()
        historyJob?.cancel()
        scope.cancel()
        started = false
        isRunning = false
        super.onDestroy()
    }
}
