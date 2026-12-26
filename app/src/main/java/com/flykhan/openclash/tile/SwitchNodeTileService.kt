package com.flykhan.openclash.tile

import android.content.Context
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
import com.flykhan.openclash.core.GroupPicker
import com.flykhan.openclash.core.MihomoClient
import com.flykhan.openclash.core.ProxyGroup
import com.flykhan.openclash.notify.NodeNotification
import com.flykhan.openclash.widget.WidgetRefresher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference

/**
 * 快捷设置里的「切换节点」磁贴。
 *
 * 设计前提：盲切（在策略组里循环）没有意义 —— 用户不知道会切到哪个节点。
 * 所以这里只在**用户自己收藏的常用节点**之间循环，切到哪一个是可预期的。
 *
 * 单击：
 *  1. 读激活的 [com.flykhan.openclash.SecureStore.RouterProfile]，没配置 -> UNAVAILABLE「未配置」
 *  2. 收藏为空 -> INACTIVE「未收藏节点」，并打开 App 代理页让用户去收藏
 *  3. 拉策略组 + 内核 mode，挑主策略组（rule 模式排除 GLOBAL），连不上 -> INACTIVE「连不上内核」
 *  4. 收藏里不在当前组 `all` 中的节点跳过；全跳过 -> INACTIVE「收藏节点不在组内」+ 打开代理页
 *  5. 当前节点在收藏里 -> 切到收藏列表的下一个（循环）；不在 -> 切到收藏的第一个
 *  6. 切换成功 -> ACTIVE + 新节点名；失败 -> INACTIVE「切换失败」
 *
 * 长按：不做。TileService 没有长按回调，系统会当成「打开 App 详情页」处理。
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
            render(decide(this@SwitchNodeTileService))
        }
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    /* ---------------- 单击决策 ---------------- */

    /**
     * 一次单击的完整决策。只在 IO 线程调用，永不抛异常。
     *
     * @return 要渲染的状态；[TileResult.openApp] 为 true 时顺带把用户送到代理页
     */
    private suspend fun decide(context: Context): TileResult {
        // 1) 激活的路由器
        val profile = runCatching { AppConfigStore.activeProfile(context) }.getOrNull()
        if (profile == null || !profile.isUsable()) {
            return TileResult(Tile.STATE_UNAVAILABLE, context.getString(R.string.tile_state_unconfigured))
        }

        // 2) 收藏（每次点击都重读，用户可能刚在 App 里改过）
        val favorites = profile.favorites
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        if (favorites.isEmpty()) {
            return TileResult(
                Tile.STATE_INACTIVE,
                context.getString(R.string.tile_state_no_favorites),
                openApp = true
            )
        }

        // 3) 主策略组
        val client = runCatching { AppConfigStore.toClient(profile) }.getOrNull()
            ?: return TileResult(Tile.STATE_INACTIVE, context.getString(R.string.tile_state_unreachable))
        try {
            val cacheKey = "${profile.host}:${profile.port}"
            val groups = groupsCached(client, cacheKey, force = false)
            // 带收藏 + mode：与小组件 / 通知 / 故障自愈共用 GroupPicker 的同一套算法。
            // mode 不能省：不传会选中 GLOBAL，而它在 rule 模式下不承载流量，
            // 磁贴切了等于没切。
            val group = NodeNotification.pickPrimaryGroup(
                groups, favorites, NodeNotification.modeCached(client)
            )
                ?: return TileResult(
                    Tile.STATE_INACTIVE,
                    context.getString(R.string.tile_state_unreachable)
                )

            // 4) 收藏里挑出当前组真正有的节点。
            // 走归一化兜底：收藏可能缺 emoji 前缀（`日本S01 | IEPL` vs `🇯🇵 日本S01 | IEPL`），
            // 只精确匹配会误报「收藏节点不在组内」，让用户白跑一趟代理页。
            val usable = GroupPicker.resolveFavorites(favorites, group.all)
            if (usable.isEmpty()) {
                // 内核是通的，只是收藏和当前组对不上，让用户去改收藏
                return TileResult(
                    Tile.STATE_INACTIVE,
                    context.getString(R.string.tile_state_not_in_group),
                    openApp = true
                )
            }

            // 5) 选目标：当前在收藏里 -> 下一个（循环）；不在 -> 第一个
            val current = group.now
            val target = if (usable.contains(current)) {
                usable[(usable.indexOf(current) + 1) % usable.size]
            } else {
                usable.first()
            }

            // 只有一个收藏且它已经是当前节点：不用发请求
            if (target == current) {
                return TileResult(Tile.STATE_ACTIVE, current)
            }

            // 6) 切换
            val ok = runCatching { client.switchNode(group.name, target) }.getOrDefault(false)
            return if (ok) {
                // 缓存里的 now 还是旧值，不校正的话 30 秒内再点会切回同一个节点
                applyNowToCache(group.name, target)
                NodeNotification.invalidateCache()
                // 桌面小组件跟着切，否则用户会以为磁贴没生效
                WidgetRefresher.refreshAll(context)
                TileResult(Tile.STATE_ACTIVE, target)
            } else {
                TileResult(Tile.STATE_INACTIVE, context.getString(R.string.tile_switch_failed))
            }
        } finally {
            runCatching { client.close() }
        }
    }

    /* ---------------- 状态刷新 ---------------- */

    /** 只读当前状态，不做任何切换 */
    private suspend fun refreshResult(context: Context): TileResult {
        val profile = runCatching { AppConfigStore.activeProfile(context) }.getOrNull()
        if (profile == null || !profile.isUsable()) {
            return TileResult(Tile.STATE_UNAVAILABLE, context.getString(R.string.tile_state_unconfigured))
        }
        val hasFavorites = profile.favorites.any { it.isNotBlank() }
        if (!hasFavorites) {
            return TileResult(Tile.STATE_INACTIVE, context.getString(R.string.tile_state_no_favorites))
        }
        val client = runCatching { AppConfigStore.toClient(profile) }.getOrNull()
            ?: return TileResult(Tile.STATE_INACTIVE, context.getString(R.string.tile_state_unreachable))
        try {
            // 面板展开时拉一次新的，保证显示的 now 是准的
            val groups = groupsCached(client, "${profile.host}:${profile.port}", force = true)
            // 同上：显示路径也要用同一套算法，否则磁贴显示的节点和它切进去的
            // 不在同一个组里（mode 同理，见 decide()）
            val group = NodeNotification.pickPrimaryGroup(
                groups, profile.favorites, NodeNotification.modeCached(client)
            )
            val now = group?.now.orEmpty()
            return if (now.isBlank()) {
                TileResult(Tile.STATE_INACTIVE, context.getString(R.string.tile_state_unreachable))
            } else {
                TileResult(Tile.STATE_ACTIVE, now)
            }
        } finally {
            runCatching { client.close() }
        }
    }

    private fun refresh() {
        val result = TileBridge.goAsync(this)
        runAsync(result) {
            render(refreshResult(this@SwitchNodeTileService))
        }
    }

    /* ---------------- groups() 缓存 ---------------- */

    /**
     * groups() 的 30 秒缓存。缓存项带 host:port，避免多台路由器之间串味
     * （[NodeNotification] 里那份是全局单例，跨 profile 会拿到别台的策略组）。
     * 回源失败时退回同 profile 的旧缓存：有旧值总比没有强。
     */
    private suspend fun groupsCached(
        client: MihomoClient,
        cacheKey: String,
        force: Boolean
    ): List<ProxyGroup> {
        val now = System.currentTimeMillis()
        val cached = groupCache.get()
        if (!force && cached != null && cached.key == cacheKey &&
            cached.groups.isNotEmpty() && now - cached.at < CACHE_TTL_MS
        ) {
            return cached.groups
        }
        val fresh = runCatching { client.groups() }.getOrDefault(emptyList())
        if (fresh.isNotEmpty()) {
            groupCache.set(GroupCache(now, cacheKey, fresh))
            return fresh
        }
        return cached?.takeIf { it.key == cacheKey }?.groups ?: emptyList()
    }

    /** 切换成功后就地校正缓存里的 now，免得 30 秒内再点切回原节点 */
    private fun applyNowToCache(groupName: String, node: String) {
        val cached = groupCache.get() ?: return
        val patched = cached.groups.map {
            if (it.name == groupName) it.copy(now = node) else it
        }
        groupCache.set(GroupCache(System.currentTimeMillis(), cached.key, patched))
    }

    /* ---------------- 渲染 ---------------- */

    private fun render(result: TileResult) {
        mainHandler.post {
            applyStatus(result)
            // 需要用户去收藏/改收藏时，直接把他送到代理页
            if (result.openApp) openProxyPage()
        }
    }

    /** 打开 App 的代理页；Intent extra + data 都带上，MainActivity 两种读法都认 */
    private fun proxyPageIntent(): Intent =
        Intent(this, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra("view", "proxy")
            data = android.net.Uri.parse("openclash://panel?view=proxy")
        }

    /** 走 androidx 兼容层，API 34 上下都安全 */
    private fun openProxyPage() {
        runCatching {
            TileServiceCompat.startActivityAndCollapse(
                this,
                PendingIntentActivityWrapper(this, REQUEST_PROXY_PAGE, proxyPageIntent(), 0, false)
            )
        }
    }

    /** 回主线程改磁贴；subtitle 是节点名，contentDescription 给读屏用 */
    private fun applyStatus(result: TileResult) {
        runCatching {
            val tile = qsTile ?: return@runCatching
            val label = getString(R.string.tile_label)
            val subtitle = result.subtitle.take(MAX_SUBTITLE)
            tile.state = result.state
            tile.icon = Icon.createWithResource(this, R.mipmap.ic_launcher)
            tile.label = label
            tile.subtitle = subtitle
            tile.contentDescription =
                if (subtitle.isBlank()) {
                    label
                } else {
                    getString(R.string.tile_subtitle_format, label, subtitle)
                }
            tile.updateTile()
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

    /** 一次渲染的结果。[openApp] 为 true 时渲染完顺带打开代理页 */
    private data class TileResult(
        val state: Int,
        val subtitle: String,
        val openApp: Boolean = false
    )

    private data class GroupCache(
        val at: Long,
        val key: String,
        val groups: List<ProxyGroup>
    )

    private companion object {
        const val MAX_SUBTITLE = 40
        const val CACHE_TTL_MS = 30_000L
        const val REQUEST_PROXY_PAGE = 2

        /** 时间戳 + profile key + 结果，见 [groupsCached] */
        val groupCache = AtomicReference<GroupCache?>(null)
    }
}
