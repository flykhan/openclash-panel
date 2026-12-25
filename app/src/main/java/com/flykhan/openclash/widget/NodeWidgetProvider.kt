package com.flykhan.openclash.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import com.flykhan.openclash.MainActivity
import com.flykhan.openclash.R
import com.flykhan.openclash.core.AppConfigStore
import com.flykhan.openclash.core.ProxyGroup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * 桌面小组件：只看节点、切节点、测速三件事。
 *
 * 设计取舍（和 QS Tile / 常驻通知不同）：
 *  - 不订阅 `/traffic` WebSocket。RemoteViews 每次更新都要跨进程序列化，
 *    秒级刷新既费电又容易被 Launcher 限流，收益为零，所以流量行直接砍掉。
 *  - 不做定时轮询（`updatePeriodMillis = 0`），只在用户点「刷新」时拉一次。
 *  - 所有网络动作跑在 [goAsync] 里，并且有 10 秒硬超时兜底，避免 ANR。
 *  - 每个 widgetId 的「当前组 / 当前节点 / 上次延迟」存在 SharedPreferences 里，
 *    这样多个小组件实例互不干扰，重启后也能记住位置。
 */
class NodeWidgetProvider : AppWidgetProvider() {

    // ---------------------------------------------------------------------
    // AppWidgetProvider 回调
    // ---------------------------------------------------------------------

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        // onUpdate 同样跑在主线程，也必须走 goAsync，不能直接挂起
        runGuarded(context) {
            appWidgetIds.forEach { id ->
                try {
                    refresh(context, appWidgetManager, id)
                } catch (_: Throwable) {
                }
            }
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return

        // 系统广播（首次添加、包更新、开机等）交给父类处理
        if (action !in CUSTOM_ACTIONS) {
            try {
                super.onReceive(context, intent)
            } catch (_: Throwable) {
                // 小组件不能崩
            }
            return
        }

        val manager = AppWidgetManager.getInstance(context) ?: return
        val ids = intent.getIntArrayExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS)
            ?: intArrayOf(intent.getIntExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, INVALID_ID))
        val targets = ids.filter { it != INVALID_ID }.ifEmpty {
            // 兜底：广播里没带 id（理论上不会发生），就刷全部实例
            try {
                manager.getAppWidgetIds(ComponentName(context, NodeWidgetProvider::class.java)).toList()
            } catch (_: Throwable) {
                emptyList()
            }
        }
        if (targets.isEmpty()) return

        runGuarded(context) {
            targets.forEach { id ->
                try {
                    when (action) {
                        ACTION_REFRESH -> refresh(context, manager, id)
                        ACTION_NEXT -> step(context, manager, id, +1)
                        ACTION_PREV -> step(context, manager, id, -1)
                        ACTION_SPEEDTEST -> speedTest(context, manager, id)
                    }
                } catch (_: Throwable) {
                    // 单个实例失败不影响其它实例
                }
            }
        }
    }

    override fun onDeleted(context: Context, appWidgetIds: IntArray) {
        val prefs = prefs(context)
        appWidgetIds.forEach { id ->
            prefs.edit()
                .remove(keyGroup(id))
                .remove(keyNode(id))
                .remove(keyDelay(id))
                .apply()
        }
    }

    // ---------------------------------------------------------------------
    // 四个动作
    // ---------------------------------------------------------------------

    /** 拉一次 groups()，决定显示什么 */
    private suspend fun refresh(context: Context, manager: AppWidgetManager, widgetId: Int) {
        val state = loadState(context, widgetId)
        render(context, manager, widgetId, state)

        val cfg = AppConfigStore.load(context)
        if (!AppConfigStore.isUsable(cfg)) {
            // 没配置：只显示「未配置」，不做网络请求
            render(
                context, manager, widgetId,
                WidgetState(status = Status.UNCONFIGURED)
            )
            return
        }

        val client = AppConfigStore.toClient(cfg)
        try {
            val groups = client.groups()
            if (groups.isEmpty()) {
                render(
                    context, manager, widgetId,
                    WidgetState(status = Status.UNREACHABLE)
                )
                return
            }

            val group = pickGroup(groups)
            // 记住的组如果还在列表里就用它（用户可能在 App 里换过组），
            // 否则回落到自动选出来的组。
            val groupName = state.groupName
                ?.takeIf { name -> groups.any { it.name == name } }
                ?: group.name
            val target = groups.firstOrNull { it.name == groupName } ?: group

            // 记住的节点必须仍在该组成员里，否则以组内 now 为准
            val node = state.nodeName
                ?.takeIf { it in target.all }
                ?: target.now.takeIf { it in target.all }
                ?: target.all.firstOrNull()
                ?: ""

            val delay = if (node.isNotEmpty() && node == state.nodeName) state.delayMs else null

            saveSelection(context, widgetId, target.name, node, target.all, delay)
            render(
                context, manager, widgetId,
                WidgetState(
                    status = Status.OK,
                    groupName = target.name,
                    nodeName = node,
                    delayMs = delay,
                    nodes = target.all
                )
            )
        } catch (_: Throwable) {
            render(
                context, manager, widgetId,
                WidgetState(status = Status.UNREACHABLE)
            )
        } finally {
            client.close()
        }
    }

    /** 上一个 / 下一个：在当前组成员列表里前后挪一格，绕回 */
    private suspend fun step(
        context: Context,
        manager: AppWidgetManager,
        widgetId: Int,
        direction: Int
    ) {
        val state = loadState(context, widgetId)
        val cfg = AppConfigStore.load(context)
        if (!AppConfigStore.isUsable(cfg)) {
            render(context, manager, widgetId, WidgetState(status = Status.UNCONFIGURED))
            return
        }

        // 先按本地缓存给个「切换中」的即时反馈，避免用户连点
        if (state.status == Status.OK) {
            render(
                context, manager, widgetId,
                state.copy(status = Status.BUSY)
            )
        }

        val client = AppConfigStore.toClient(cfg)
        try {
            val groups = client.groups()
            if (groups.isEmpty()) {
                render(context, manager, widgetId, WidgetState(status = Status.UNREACHABLE))
                return
            }
            val group = groups.firstOrNull { it.name == state.groupName } ?: pickGroup(groups)

            val current = state.nodeName?.takeIf { it in group.all } ?: group.now
            val from = group.all.indexOf(current).let { if (it < 0) 0 else it }
            val next = group.all[(from + direction + group.all.size) % group.all.size]

            val ok = client.switchNode(group.name, next)
            if (!ok) {
                render(
                    context, manager, widgetId,
                    state.copy(
                        status = Status.ERROR,
                        message = context.getString(R.string.widget_switch_failed)
                    )
                )
                return
            }
            saveSelection(context, widgetId, group.name, next, group.all, null)
            render(
                context, manager, widgetId,
                WidgetState(
                    status = Status.OK,
                    groupName = group.name,
                    nodeName = next,
                    delayMs = null,
                    nodes = group.all
                )
            )
        } catch (_: Throwable) {
            render(context, manager, widgetId, WidgetState(status = Status.UNREACHABLE))
        } finally {
            client.close()
        }
    }

    /** 测当前节点延迟，结果显示在节点名后面 */
    private suspend fun speedTest(
        context: Context,
        manager: AppWidgetManager,
        widgetId: Int
    ) {
        val state = loadState(context, widgetId)
        val cfg = AppConfigStore.load(context)
        if (!AppConfigStore.isUsable(cfg)) {
            render(context, manager, widgetId, WidgetState(status = Status.UNCONFIGURED))
            return
        }
        if (state.status != Status.OK || state.nodeName.isNullOrBlank()) {
            // 还没刷出节点，先刷新一次
            refresh(context, manager, widgetId)
            return
        }

        render(context, manager, widgetId, state.copy(status = Status.TESTING))

        val client = AppConfigStore.toClient(cfg)
        try {
            val delay = client.delay(state.nodeName!!)
            saveSelection(
                context, widgetId,
                state.groupName ?: "", state.nodeName!!, state.nodes.orEmpty(), delay
            )
            render(
                context, manager, widgetId,
                state.copy(status = Status.OK, delayMs = delay, message = null)
            )
        } catch (_: Throwable) {
            render(context, manager, widgetId, state.copy(status = Status.OK, message = null))
        } finally {
            client.close()
        }
    }

    // ---------------------------------------------------------------------
    // 渲染
    // ---------------------------------------------------------------------

    private fun render(
        context: Context,
        manager: AppWidgetManager,
        widgetId: Int,
        state: WidgetState
    ) {
        val views = RemoteViews(context.packageName, R.layout.widget_node)

        views.setTextViewText(R.id.widget_title, context.getString(R.string.widget_title))
        views.setTextViewText(R.id.widget_btn_refresh, context.getString(R.string.widget_refresh))
        views.setTextViewText(R.id.widget_btn_prev, context.getString(R.string.widget_prev))
        views.setTextViewText(R.id.widget_btn_next, context.getString(R.string.widget_next))
        views.setTextViewText(R.id.widget_btn_speed, context.getString(R.string.widget_speedtest))

        // 点击区域
        views.setOnClickPendingIntent(
            R.id.widget_root,
            openAppIntent(context, widgetId)
        )
        views.setOnClickPendingIntent(
            R.id.widget_btn_refresh,
            actionIntent(context, widgetId, ACTION_REFRESH, REQ_REFRESH)
        )
        views.setOnClickPendingIntent(
            R.id.widget_btn_prev,
            actionIntent(context, widgetId, ACTION_PREV, REQ_PREV)
        )
        views.setOnClickPendingIntent(
            R.id.widget_btn_next,
            actionIntent(context, widgetId, ACTION_NEXT, REQ_NEXT)
        )
        views.setOnClickPendingIntent(
            R.id.widget_btn_speed,
            actionIntent(context, widgetId, ACTION_SPEEDTEST, REQ_SPEED)
        )

        val showActions = !state.nodes.isNullOrEmpty()

        views.setViewVisibility(
            R.id.widget_actions,
            if (showActions) android.view.View.VISIBLE else android.view.View.GONE
        )
        views.setViewVisibility(
            R.id.widget_group,
            if (state.status == Status.UNCONFIGURED) android.view.View.GONE
            else android.view.View.VISIBLE
        )

        when (state.status) {
            Status.UNCONFIGURED -> {
                views.setTextViewText(R.id.widget_node, context.getString(R.string.widget_unconfigured))
                views.setTextViewText(R.id.widget_group, "")
            }

            Status.UNREACHABLE -> {
                views.setTextViewText(R.id.widget_node, context.getString(R.string.widget_unreachable))
                views.setTextViewText(R.id.widget_group, "")
            }

            Status.BUSY -> {
                views.setTextViewText(R.id.widget_group, groupLine(context, state.groupName))
                views.setTextViewText(
                    R.id.widget_node,
                    nodeLine(state.nodeName, null, context.getString(R.string.widget_switching))
                )
            }

            Status.TESTING -> {
                views.setTextViewText(R.id.widget_group, groupLine(context, state.groupName))
                views.setTextViewText(
                    R.id.widget_node,
                    nodeLine(state.nodeName, null, context.getString(R.string.widget_testing))
                )
            }

            Status.ERROR -> {
                views.setTextViewText(R.id.widget_group, groupLine(context, state.groupName))
                views.setTextViewText(
                    R.id.widget_node,
                    nodeLine(state.nodeName, state.delayMs, state.message)
                )
            }

            Status.OK -> {
                views.setTextViewText(R.id.widget_group, groupLine(context, state.groupName))
                views.setTextViewText(
                    R.id.widget_node,
                    nodeLine(state.nodeName, state.delayMs, state.message)
                )
            }
        }

        try {
            manager.updateAppWidget(widgetId, views)
        } catch (_: Throwable) {
            // Launcher 可能已经把小组件删了，update 会抛 IllegalArgumentException
        }
    }

    private fun groupLine(context: Context, groupName: String?): String {
        if (groupName.isNullOrBlank()) return context.getString(R.string.widget_group_placeholder)
        return context.getString(R.string.widget_group_prefix, groupName)
    }

    /**
     * 节点行：`🟢 香港 01 · 128ms`
     *
     * 前缀用 emoji 区分状态：测出延迟是 🟢，没测过是 🔰。
     * 没有走 ImageView，是因为节点名本身是变长的，混排 emoji 比
     * 再摆一个图标 View 更省横向空间，也不用多引一套图标资源。
     */
    private fun nodeLine(nodeName: String?, delayMs: Int?, suffix: String?): String {
        val sb = StringBuilder()
        sb.append(if (delayMs != null) "🟢 " else "🔰 ")
        sb.append(nodeName?.takeIf { it.isNotBlank() } ?: "—")
        if (delayMs != null) sb.append(" · ").append(delayMs).append("ms")
        if (!suffix.isNullOrBlank()) sb.append(" · ").append(suffix)
        return sb.toString()
    }

    // ---------------------------------------------------------------------
    // PendingIntent
    // ---------------------------------------------------------------------

    private fun openAppIntent(context: Context, widgetId: Int): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
        }
        return PendingIntent.getActivity(
            context,
            REQ_OPEN_APP + widgetId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun actionIntent(
        context: Context,
        widgetId: Int,
        action: String,
        requestCode: Int
    ): PendingIntent {
        val intent = Intent(context, NodeWidgetProvider::class.java).apply {
            this.action = action
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, intArrayOf(widgetId))
            // 显式指定包名，避免被别的 App 截获
            setPackage(context.packageName)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCode + widgetId,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    // ---------------------------------------------------------------------
    // 状态存取
    // ---------------------------------------------------------------------

    private data class WidgetState(
        val status: Status,
        val groupName: String? = null,
        val nodeName: String? = null,
        val delayMs: Int? = null,
        val nodes: List<String>? = null,
        val message: String? = null
    )

    private enum class Status { OK, UNCONFIGURED, UNREACHABLE, BUSY, TESTING, ERROR }

    private fun loadState(context: Context, widgetId: Int): WidgetState {
        val prefs = prefs(context)
        val group = prefs.getString(keyGroup(widgetId), null)
        val node = prefs.getString(keyNode(widgetId), null)
        val delay = prefs.getInt(keyDelay(widgetId), -1).takeIf { it > 0 }
        val nodes = prefs.getStringSet(keyNodes(widgetId), null)
            ?.sorted()
            ?.takeIf { it.isNotEmpty() }
        return WidgetState(
            status = if (group.isNullOrBlank() || node.isNullOrBlank()) Status.UNCONFIGURED
            else Status.OK,
            groupName = group,
            nodeName = node,
            delayMs = delay,
            nodes = nodes
        )
    }

    private fun saveSelection(
        context: Context,
        widgetId: Int,
        group: String,
        node: String,
        nodes: List<String>,
        delayMs: Int?
    ) {
        val nodeSet = LinkedHashSet(nodes)
        val editor = prefs(context).edit()
            .putString(keyGroup(widgetId), group)
            .putString(keyNode(widgetId), node)
            .putStringSet(keyNodes(widgetId), nodeSet)
        if (delayMs != null) editor.putInt(keyDelay(widgetId), delayMs)
        else editor.remove(keyDelay(widgetId))
        editor.apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun keyGroup(id: Int) = "group_$id"
    private fun keyNode(id: Int) = "node_$id"
    private fun keyDelay(id: Int) = "delay_$id"
    private fun keyNodes(id: Int) = "nodes_$id"

    // ---------------------------------------------------------------------
    // 工具
    // ---------------------------------------------------------------------

    /**
     * 跟 TileService 保持一致的选组逻辑：
     * 优先取第一个 `type == "Selector"` 且成员最多的组，没有 Selector 就取成员最多的组。
     */
    private fun pickGroup(groups: List<ProxyGroup>): ProxyGroup {
        val selectors = groups.filter { it.type.equals("Selector", ignoreCase = true) }
        val pool = selectors.ifEmpty { groups }
        return pool.maxByOrNull { it.all.size } ?: groups.first()
    }

    /**
     * goAsync + 10 秒硬超时。
     *
     * `withTimeoutOrNull` 只能中断挂起点，OkHttp 的阻塞 IO 不响应取消，
     * 但至少能保证 `PendingResult.finish()` 一定被调用，广播不会一直挂着
     * 把进程钉住。finish() 在 finally 里，任何路径都会走到。
     */
    private fun runGuarded(context: Context, block: suspend () -> Unit) {
        val pending = goAsync()
        scope.launch {
            try {
                withTimeoutOrNull(TIMEOUT_MS) {
                    block()
                }
            } catch (_: Throwable) {
                // 吞掉一切异常：小组件绝不能崩
            } finally {
                try {
                    pending.finish()
                } catch (_: Throwable) {
                }
            }
        }
    }

    companion object {
        const val ACTION_NEXT = "com.flykhan.openclash.widget.ACTION_NEXT"
        const val ACTION_PREV = "com.flykhan.openclash.widget.ACTION_PREV"
        const val ACTION_REFRESH = "com.flykhan.openclash.widget.ACTION_REFRESH"
        const val ACTION_SPEEDTEST = "com.flykhan.openclash.widget.ACTION_SPEEDTEST"

        private val CUSTOM_ACTIONS = setOf(
            ACTION_NEXT, ACTION_PREV, ACTION_REFRESH, ACTION_SPEEDTEST
        )

        private const val PREFS = "widget_node_state"
        private const val INVALID_ID = AppWidgetManager.INVALID_APPWIDGET_ID

        private const val TIMEOUT_MS = 10_000L

        private const val REQ_OPEN_APP = 10_000
        private const val REQ_REFRESH = 20_000
        private const val REQ_PREV = 30_000
        private const val REQ_NEXT = 40_000
        private const val REQ_SPEED = 50_000

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /** 供外部（如调试页）主动触发一次全量刷新 */
        fun refreshAll(context: Context) {
            try {
                val manager = AppWidgetManager.getInstance(context) ?: return
                val ids = manager.getAppWidgetIds(
                    ComponentName(context, NodeWidgetProvider::class.java)
                )
                if (ids.isEmpty()) return
                val intent = Intent(context, NodeWidgetProvider::class.java).apply {
                    action = ACTION_REFRESH
                    putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                    setPackage(context.packageName)
                }
                context.sendBroadcast(intent)
            } catch (_: Throwable) {
            }
        }
    }
}
