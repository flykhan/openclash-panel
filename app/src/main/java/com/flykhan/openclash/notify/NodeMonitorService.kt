package com.flykhan.openclash.notify

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.widget.Toast
import com.flykhan.openclash.R
import com.flykhan.openclash.core.AppConfigStore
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
