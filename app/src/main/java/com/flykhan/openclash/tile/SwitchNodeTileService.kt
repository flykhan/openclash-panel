package com.flykhan.openclash.tile

import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import androidx.core.service.quicksettings.PendingIntentActivityWrapper
import androidx.core.service.quicksettings.TileServiceCompat
import com.flykhan.openclash.MainActivity
import com.flykhan.openclash.R
import com.flykhan.openclash.core.AppConfigStore
import com.flykhan.openclash.notify.NodeNotification
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 快捷设置里的「切换节点」磁贴。
 *
 * - 点击：循环切到主策略组的下一个节点
 * - 长按：打开 App 的代理页（`?view=proxy`）
 * - 状态：ACTIVE = 已连上并显示当前节点；INACTIVE = 连不上；UNAVAILABLE = 配置不完整
 *
 * TileService 的回调在主线程且不能阻塞，所以点击一律走
 * goAsync()（见 [TileBridge]，SDK 裁剪时自动降级）+ IO 协程，
 * 处理完再回主线程 updateTile()。所有异常都被吞掉，磁贴不能崩。
 */
class SwitchNodeTileService : TileService() {

    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * SupervisorJob：单次点击的任务互相不影响。
     * 这里只做一次性 IO，不持有长连接。
     */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 当前这次异步操作的 PendingResult（不透明句柄），用于 finish 和去重 */
    private var pending: Any? = null

    override fun onTileAdded() {
        super.onTileAdded()
        runCatching { refresh() }
    }

    override fun onStartListening() {
        super.onStartListening()
        runCatching { refresh() }
    }

    override fun onClick() {
        super.onClick()
        val result = TileBridge.goAsync(this)
        runAsync(result) {
            val next = NodeNotification.switchToNext(this@SwitchNodeTileService)
            if (next != null) {
                setStatus(Tile.STATE_ACTIVE, next, "已切换到 $next")
            } else if (isConfigUsable()) {
                // 配置在，但内核连不上 / 切换被拒
                setStatus(Tile.STATE_INACTIVE, "", "切换失败")
            } else {
                setStatus(Tile.STATE_UNAVAILABLE, "", "未配置")
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** 打开 App 的代理页；Intent extra + data 都带上，MainActivity 两种读法都认 */
    private fun proxyPageIntent(): Intent =
        Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra("view", "proxy")
            data = android.net.Uri.parse("openclash://panel?view=proxy")
        }

    /** 长按磁贴 -> 打开代理页。走 androidx 兼容层，34 上下都安全 */
    private fun openProxyPage() {
        TileServiceCompat.startActivityAndCollapse(
            this,
            PendingIntentActivityWrapper(this, REQUEST_PROXY_PAGE, proxyPageIntent(), 0, false)
        )
    }

    /** 拉最新配置，刷新磁贴状态 */
    private fun refresh() {
        val result = TileBridge.goAsync(this)
        runAsync(result) {
            val cfg = runCatching { AppConfigStore.load(this@SwitchNodeTileService) }.getOrNull()
            if (cfg == null || !AppConfigStore.isUsable(cfg)) {
                setStatus(Tile.STATE_UNAVAILABLE, "", "未配置")
                return@runAsync
            }
            val node = NodeNotification.currentNode(this@SwitchNodeTileService)
            if (node.isBlank()) {
                setStatus(Tile.STATE_INACTIVE, "", "连不上内核")
            } else {
                setStatus(Tile.STATE_ACTIVE, node, node)
            }
        }
    }

    /**
     * 在 IO 上跑 [block]，结束后统一 finish 异步窗口。
     * 没有异步窗口时同步执行（SDK 裁剪或反射失败时的降级路径）。
     */
    private fun runAsync(result: Any?, block: suspend () -> Unit) {
        val prev = pending
        pending = result
        if (prev != null && prev !== result) TileBridge.finish(prev)

        if (result == null) {
            // 降级：没有 goAsync 就同步跑完，避免回调回来后窗口已失效
            scope.launch {
                runCatching { block() }
                TileBridge.finish(result)
            }
            return
        }

        scope.launch {
            try {
                block()
            } catch (_: Exception) {
                // 磁贴不能崩，异常一律吞
            } finally {
                withContext(Dispatchers.Main) {
                    if (pending === result) pending = null
                    TileBridge.finish(result)
                }
            }
        }
    }

    /** 配置是否完整到能连内核 */
    private suspend fun isConfigUsable(): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val cfg = AppConfigStore.load(this@SwitchNodeTileService)
            AppConfigStore.isUsable(cfg)
        }.getOrDefault(false)
    }

    /** 回主线程改磁贴；subtitle 是节点名，contentDescription 给读屏用 */
    private fun setStatus(state: Int, subtitle: String, label: String) {
        mainHandler.post {
            runCatching {
                val tile = qsTile ?: return@runCatching
                tile.state = state
                tile.icon = Icon.createWithResource(this, R.mipmap.ic_launcher)
                tile.label = "切换节点"
                tile.subtitle = subtitle.take(40)
                tile.contentDescription = if (subtitle.isBlank()) label else "$label $subtitle"
                tile.updateTile()
            }
        }
    }

    private companion object {
        const val REQUEST_PROXY_PAGE = 2
    }
}
