package com.flykhan.openclash.tile

import android.content.Intent
import android.app.PendingIntent
import android.os.Build
import android.graphics.drawable.Icon
import android.os.Handler
import android.os.Looper
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import android.service.quicksettings.TileService.PendingResult
import androidx.core.service.quicksettings.TileServiceCompat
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
 * TileService 的回调运行在主线程且不能阻塞，所以一律 goAsync() + IO 协程，
 * 回调里再回主线程 updateTile()。
 */
class SwitchNodeTileService : TileService() {

    private val mainHandler = Handler(Looper.getMainLooper())

    /**
     * SupervisorJob：单次点击的任务互相不影响。
     * 注意这里不能持有 Tile 的 Context 去做长连接，用完即弃。
     */
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    /** 当前这次异步操作的 PendingResult，超时兜底用 */
    private var pending: PendingResult? = null

    override fun onTileAdded() {
        super.onTileAdded()
        // API 34+ 的长按回调走 androidx 兼容入口，低版本靠重写 onLongClick()
        runCatching {
            TileServiceCompat.setOnTileLongClickListener(this) {
                runCatching { openProxyPage() }
            }
        }
        runCatching { refresh() }
    }

    override fun onStartListening() {
        super.onStartListening()
        runCatching { refresh() }
    }

    override fun onClick() {
        super.onClick()
        val result = goAsync()
        runAsync(result) {
            val next = NodeNotification.switchToNext(this@SwitchNodeTileService)
            if (next != null) {
                setStatus(Tile.STATE_ACTIVE, next, "已切换到 $next")
            } else {
                // 切不动：配置没配好算 UNAVAILABLE，配好了但连不上算 INACTIVE
                val usable = isConfigUsable()
                if (usable) {
                    setStatus(Tile.STATE_INACTIVE, "", "切换失败")
                } else {
                    setStatus(Tile.STATE_UNAVAILABLE, "", "未配置")
                }
            }
        }
    }

    /** API 34 之前系统只会回调这个方法 */
    override fun onLongClick(): Boolean {
        super.onLongClick()
        runCatching { openProxyPage() }
        return true
    }

    /** 长按：打开 App 的代理页。API 34+ 必须给 PendingIntent */
    private fun openProxyPage() {
        val intent = openProxyIntent()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            val pi = PendingIntent.getActivity(
                this,
                2,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /** 打开 App 的代理页。API 34+ 用新的 PendingIntent 版本 */
    private fun openProxyIntent(): Intent {
        return Intent(this, com.flykhan.openclash.MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra("view", "proxy")
            data = android.net.Uri.parse("openclash://panel?view=proxy")
        }
    }

    /** 拉最新配置，刷新磁贴状态 */
    private fun refresh() {
        val result = goAsync()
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
     * 在 IO 上跑 [block]，结束后统一 finish PendingResult。
     * 所有异常都在这里被吞掉，磁贴不能崩。
     */
    private fun runAsync(result: PendingResult, block: suspend () -> Unit) {
        val prev = pending
        pending = result
        if (prev != null && prev !== result) {
            runCatching { prev.finish() }
        }
        scope.launch {
            try {
                block()
            } catch (_: Exception) {
            } finally {
                withContext(Dispatchers.Main) {
                    if (pending === result) pending = null
                    runCatching { result.finish() }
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

    /** 回主线程改磁贴。state 之外的文案放副标题，长点击提示放 label */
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
}
