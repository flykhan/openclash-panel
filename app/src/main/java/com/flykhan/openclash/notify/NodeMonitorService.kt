package com.flykhan.openclash.notify

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import com.flykhan.openclash.core.AppConfigStore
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

    private val mainHandler = Handler(Looper.getMainLooper())

    /** SupervisorJob：单个子协程挂掉不影响流量订阅 */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 流量订阅，长驻 */
    private var trafficJob: Job? = null

    /** 切换 / 测速的一次性任务 */
    private var actionJob: Job? = null

    /** 流量历史采样任务 */
    private var historyJob: Job? = null

    private var upBytes: Long = 0L
    private var downBytes: Long = 0L
    private var currentNode: String = ""
    private var extraText: String = ""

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
            NodeNotification.ACTION_SWITCH -> {
                actionJob?.cancel()
                actionJob = scope.launch {
                    val next = NodeNotification.switchToNext(this@NodeMonitorService)
                    if (next != null) {
                        currentNode = next
                        extraText = "已切换到：$next"
                    } else {
                        extraText = "切换失败，检查面板是否可达"
                    }
                    pushNotification()
                }
                return START_STICKY
            }
            NodeNotification.ACTION_SPEEDTEST -> {
                actionJob?.cancel()
                actionJob = scope.launch {
                    extraText = "测速中…"
                    pushNotification()
                    val ms = NodeNotification.measureCurrentDelay(this@NodeMonitorService)
                    extraText = if (ms != null) "延迟：${ms}ms" else "测速失败"
                    pushNotification()
                }
                return START_STICKY
            }
        }

        // 首次启动：先确认配置可用，没配置就直接收工，不占前台服务名额
        actionJob?.cancel()
        actionJob = scope.launch {
            val cfg = runCatching { AppConfigStore.load(this@NodeMonitorService) }.getOrNull()
            if (cfg == null || !AppConfigStore.isUsable(cfg)) {
                withContext(Dispatchers.Main) { stopSelf() }
                return@launch
            }

            currentNode = NodeNotification.currentNode(this@NodeMonitorService)
            extraText = "已连接，等待流量数据…"
            pushNotification()
            observeTraffic()
            startHistorySampling()
        }
        return START_STICKY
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
            extra = extraText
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
            }
        }
    }

    override fun onDestroy() {
        trafficJob?.cancel()
        actionJob?.cancel()
        historyJob?.cancel()
        scope.cancel()
        started = false
        super.onDestroy()
    }
}
