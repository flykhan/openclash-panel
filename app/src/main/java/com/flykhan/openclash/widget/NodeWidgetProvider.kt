package com.flykhan.openclash.widget

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.util.Log
import android.view.View
import android.widget.RemoteViews
import com.flykhan.openclash.MainActivity
import com.flykhan.openclash.R
import com.flykhan.openclash.SecureStore
import com.flykhan.openclash.core.AppConfigStore
import com.flykhan.openclash.core.GroupPicker
import com.flykhan.openclash.core.MihomoClient
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.security.SecureRandom

/**
 * 桌面小组件 v2 —— 「收藏节点，点谁切谁」。
 *
 * 为什么重做：v1 的「上一个 / 下一个」是在策略组里盲切，用户看不到下一格
 * 会落到哪个节点，实测评价「没什么用」。v2 把选择权交回用户 —— 底行直接
 * 摆出 `RouterProfile.favorites` 里的常用节点，点一下切过去。
 *
 * 几个刻意的取舍：
 *  - 轮询交给系统：`updatePeriodMillis = 1800000`（30 分钟，Android 的下限，
 *    设更小会被直接忽略）。30 分钟对「刚切完节点」还是太粗，所以真正的
 *    即时性靠 [WidgetRefresher] —— 切节点成功后由调用方主动发一次更新广播，
 *    事件驱动补上轮询的粒度。轮询本身是兜底：App 没开、磁贴也没点时也能跟上。
 *  - 不用 WorkManager：那要加依赖，而这里要的是「事件触发的一次刷新」，
 *    不是「按周期跑后台任务」。
 *  - 网络动作全部跑在 `goAsync()` + IO 协程里，10 秒硬超时兜底，避免 ANR。
 *  - **先画缓存帧，再画网络帧**：命中缓存时秒开，内核慢也不会白屏。
 *  - 收藏列表 / 当前节点存在 SharedPreferences 里，**全局一份而不是每个
 *    widgetId 一份** —— 激活的路由器本来就是全局状态，多实例各存一份只会
 *    互相打架（用户在 A 上切了节点，B 还显示旧的）。
 *  - 只认「激活的那台路由器」。用户在 App 里换路由器后，小组件下次刷新
 *    自然显示新的，不需要重新添加小组件。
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
        if (appWidgetIds.isEmpty()) return
        // onUpdate 同样跑在主线程，必须走 goAsync，不能直接挂起。
        // 注意 refresh() 里**总是重新拉 groups()**，不读缓存当结果用 ——
        // 缓存只用来画第一帧，避免白屏。
        runGuarded(context) {
            appWidgetIds.forEach { id ->
                try {
                    refresh(context, appWidgetManager, id)
                } catch (_: Throwable) {
                    // 单个实例失败不影响其它实例
                }
            }
        }
    }

    /**
     * 第一个小组件实例加上时立刻拉一次。
     *
     * 不等 30 分钟的轮询：用户刚把小组件拖上桌，看到的就该是实时数据。
     * 这里发广播而不是直接 refresh，是为了和 onUpdate 走同一条代码路径。
     */
    override fun onEnabled(context: Context) {
        super.onEnabled(context)
        refreshAll(context)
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

        // 自定义 action 只认自己发出来的广播。理由见 isTrustedAction()。
        if (!isTrustedAction(context, intent)) return

        val manager = try {
            AppWidgetManager.getInstance(context)
        } catch (_: Throwable) {
            null
        } ?: return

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

        val node = intent.getStringExtra(EXTRA_NODE)

        runGuarded(context) {
            targets.forEach { id ->
                try {
                    when (action) {
                        ACTION_REFRESH -> refresh(context, manager, id)
                        ACTION_PICK -> if (!node.isNullOrBlank()) {
                            pick(context, manager, id, node)
                        }
                    }
                } catch (_: Throwable) {
                    // 单个实例失败不影响其它实例
                }
            }
        }
    }

    // ---------------------------------------------------------------------
    // 刷新：拉 groups()，更新当前节点 + 延迟 + 收藏
    // ---------------------------------------------------------------------

    private suspend fun refresh(context: Context, manager: AppWidgetManager, widgetId: Int) {
        val cached = loadCache(context)
        val profile = activeProfile(context)
        val legacy = legacyConfig(context, profile)

        val routerName = (profile?.displayName() ?: "").trim()
            .ifBlank { (legacy?.host ?: "").trim() }
        val favorites = profile?.favorites.orEmpty().filter { it.isNotBlank() }

        if (routerName.isBlank()) {
            // 没配置：不画底行、不发网络请求
            render(context, manager, widgetId, WidgetState(Status.UNCONFIGURED))
            return
        }

        val sameRouter = cached.routerName == routerName
        val base = WidgetState(
            status = Status.OK,
            routerName = routerName,
            groupName = if (sameRouter) cached.groupName else "",
            nodeName = if (sameRouter) cached.nodeName else "",
            delayMs = if (sameRouter) cached.delayMs else null,
            favorites = favorites
        )

        // 第一帧：缓存命中就是秒开；没缓存就显示「刷新中…」
        render(
            context, manager, widgetId,
            if (base.nodeName.isBlank()) base.copy(status = Status.BUSY) else base
        )

        val client = clientFor(profile, legacy)
        if (client == null) {
            render(context, manager, widgetId, WidgetState(Status.UNCONFIGURED))
            return
        }

        try {
            val groups = client.groups()
            if (groups.isEmpty()) {
                render(
                    context, manager, widgetId,
                    base.copy(
                        status = Status.UNREACHABLE,
                        message = context.getString(R.string.widget_no_group)
                    )
                )
                return
            }

            // 选组算法与通知 / 故障自愈 / Tile 共用 [GroupPicker]。
            // mode 不能省：不传会选中 GLOBAL，而它在 rule 模式下不承载流量，
            // 小组件显示的就会是用户根本没在用的节点。
            val mode = try {
                client.mode()
            } catch (_: Throwable) {
                null
            }
            // groups 非空时 pick 必非空，这里的 return 只是把 null 收干净。
            val group = GroupPicker.pick(groups, favorites, mode) ?: return
            val node = group.now.trim().takeIf { it.isNotEmpty() && it in group.all }
                ?: group.all.firstOrNull().orEmpty()

            val ok = base.copy(
                status = Status.OK,
                groupName = group.name,
                nodeName = node,
                delayMs = null,
                // 网络帧拿到了，这才是「数据新鲜度」的起点
                lastUpdate = System.currentTimeMillis()
            )
            saveCache(context, ok)
            render(context, manager, widgetId, ok)

            // 第二帧：补上延迟。测不出来就维持上一帧，不显示延迟。
            if (node.isNotEmpty()) {
                val delay = try {
                    client.delay(node, DELAY_TIMEOUT_MS)
                } catch (_: Throwable) {
                    null
                }
                if (delay != null && delay in 1 until MAX_SANE_DELAY_MS) {
                    val withDelay = ok.copy(delayMs = delay)
                    saveCache(context, withDelay)
                    render(context, manager, widgetId, withDelay)
                }
            }
        } catch (_: Throwable) {
            render(
                context, manager, widgetId,
                if (base.nodeName.isBlank()) {
                    base.copy(
                        status = Status.UNREACHABLE,
                        message = context.getString(R.string.widget_unreachable_short)
                    )
                } else {
                    base.copy(message = context.getString(R.string.widget_unreachable_short))
                }
            )
        } finally {
            try {
                client.close()
            } catch (_: Throwable) {
            }
        }
    }

    // ---------------------------------------------------------------------
    // 点收藏 chip：切到指定节点
    // ---------------------------------------------------------------------

    private suspend fun pick(
        context: Context,
        manager: AppWidgetManager,
        widgetId: Int,
        node: String
    ) {
        val cached = loadCache(context)
        val profile = activeProfile(context)
        val legacy = legacyConfig(context, profile)
        val routerName = (profile?.displayName() ?: "").trim()
            .ifBlank { (legacy?.host ?: "").trim() }
        val favorites = profile?.favorites.orEmpty().filter { it.isNotBlank() }

        val client = clientFor(profile, legacy)
        if (client == null) {
            render(context, manager, widgetId, WidgetState(Status.UNCONFIGURED))
            return
        }

        // 即时反馈：先把目标节点摆上去，避免用户连点
        render(
            context, manager, widgetId,
            WidgetState(
                status = Status.BUSY,
                routerName = routerName,
                groupName = cached.groupName,
                nodeName = node,
                favorites = favorites,
                message = context.getString(R.string.widget_switching)
            )
        )

        try {
            val groups = try {
                client.groups()
            } catch (_: Throwable) {
                emptyList()
            }

            // 收藏节点可能不在当前组里，按「记住的组优先，其次主策略组，再次任意包含它的组」找。
            // 名字走 GroupPicker 的归一化解析：收藏可能缺 emoji 前缀
            // （`日本S01 | IEPL` vs `🇯🇵 日本S01 | IEPL`），直接拿来当节点名
            // 发给内核会 404 —— 表现成「点了 chip 没反应」。
            //
            // **兜底必须排除 GLOBAL**：mihomo 的 `/proxies` 把 `GLOBAL` 放在
            // JSON 的第一个键（实测），`firstOrNull { node in it.all }` 会命中它 ——
            // 首次使用（缓存里还没有组名）时点 chip 会去切 GLOBAL，而 rule 模式下
            // 切它等于没切。主策略组交给 [GroupPicker] 算，和通知 / 磁贴保持一致。
            val mode = try {
                client.mode()
            } catch (_: Throwable) {
                null
            }
            val primary = GroupPicker.pick(groups, favorites, mode)
            val group = groups.firstOrNull { g ->
                g.name == cached.groupName && GroupPicker.resolveMemberName(node, g.all) != null
            } ?: primary?.takeIf { g -> GroupPicker.resolveMemberName(node, g.all) != null }
                ?: groups.firstOrNull { g ->
                    !g.name.equals(GroupPicker.GLOBAL_GROUP, ignoreCase = true) &&
                        GroupPicker.resolveMemberName(node, g.all) != null
                }
            val groupName = group?.name ?: cached.groupName
            // 内核里的真名。解析不到就退回原值（交给内核去判，失败路径照旧）
            val target = group?.let { GroupPicker.resolveMemberName(node, it.all) } ?: node
            if (groupName.isBlank()) {
                render(
                    context, manager, widgetId,
                    WidgetState(
                        status = Status.UNREACHABLE,
                        routerName = routerName,
                        nodeName = node,
                        favorites = favorites,
                        message = context.getString(R.string.widget_switch_failed)
                    )
                )
                return
            }

            val switched = try {
                client.switchNode(groupName, target)
            } catch (_: Throwable) {
                false
            }
            if (!switched) {
                render(
                    context, manager, widgetId,
                    WidgetState(
                        status = Status.ERROR,
                        routerName = routerName,
                        groupName = groupName,
                        nodeName = cached.nodeName.ifBlank { node },
                        delayMs = cached.delayMs,
                        favorites = favorites,
                        message = context.getString(R.string.widget_switch_failed)
                    )
                )
                return
            }

            val done = WidgetState(
                status = Status.OK,
                routerName = routerName,
                groupName = groupName,
                nodeName = target,
                delayMs = null,
                favorites = favorites,
                // 切换成功本身就是一次权威写入，缓存从此刻起是新的
                lastUpdate = System.currentTimeMillis()
            )
            saveCache(context, done)
            render(context, manager, widgetId, done)

            // 顺手测一下新节点延迟
            val delay = try {
                client.delay(target, SWITCH_DELAY_TIMEOUT_MS)
            } catch (_: Throwable) {
                null
            }
            if (delay != null && delay in 1 until MAX_SANE_DELAY_MS) {
                val withDelay = done.copy(delayMs = delay)
                saveCache(context, withDelay)
                render(context, manager, widgetId, withDelay)
            }
        } finally {
            try {
                client.close()
            } catch (_: Throwable) {
            }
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

        views.setTextViewText(
            R.id.widget_router,
            state.routerName.ifBlank { context.getString(R.string.widget_title) }
        )
        views.setTextViewText(R.id.widget_group, groupLine(context, state))
        views.setTextViewText(R.id.widget_btn_refresh, context.getString(R.string.widget_refresh))
        views.setTextViewText(R.id.widget_node, nodeLine(context, state))

        // 点空白区打开 App（子 View 有点击监听时会先消费掉，不会误触）
        views.setOnClickPendingIntent(R.id.widget_root, openAppIntent(context, widgetId, false))
        views.setOnClickPendingIntent(
            R.id.widget_btn_refresh,
            actionIntent(context, widgetId, ACTION_REFRESH, SLOT_REFRESH)
        )

        renderChips(context, views, widgetId, state)

        try {
            manager.updateAppWidget(widgetId, views)
        } catch (_: Throwable) {
            // Launcher 可能已经把小组件删了，update 会抛 IllegalArgumentException
        }
    }

    /**
     * 底行 4 个收藏槽位 + 「+N」/「去收藏」。
     *
     * RemoteViews 不支持运行期增删 View（`addView` 在部分 Launcher 上会丢
     * 点击事件），所以槽位写死在 XML 里，这里只做「填 / 隐藏」。
     */
    private fun renderChips(
        context: Context,
        views: RemoteViews,
        widgetId: Int,
        state: WidgetState
    ) {
        val favorites = state.favorites
        val shown = favorites.take(MAX_CHIPS)

        for (i in 0 until MAX_CHIPS) {
            val id = CHIP_IDS[i]
            val name = shown.getOrNull(i)
            if (name == null) {
                views.setViewVisibility(id, View.GONE)
                continue
            }
            views.setViewVisibility(id, View.VISIBLE)
            views.setTextViewText(id, shortName(name))
            // 当前节点的 chip 用强调色标出来，其余是普通文字色
            views.setTextColor(id, if (name == state.nodeName) COLOR_ACCENT else COLOR_TEXT)
            views.setOnClickPendingIntent(
                id,
                actionIntent(context, widgetId, ACTION_PICK, SLOT_CHIP_BASE + i, node = name)
            )
        }

        val extra = favorites.size - shown.size
        if (extra > 0) {
            views.setViewVisibility(R.id.widget_chip_more, View.VISIBLE)
            views.setTextViewText(
                R.id.widget_chip_more,
                context.getString(R.string.widget_more_format, extra)
            )
            // 「+N」点不开列表，只能跳 App 的代理页
            views.setOnClickPendingIntent(
                R.id.widget_chip_more,
                openAppIntent(context, widgetId, proxyPage = true)
            )
        } else {
            views.setViewVisibility(R.id.widget_chip_more, View.GONE)
        }

        val emptyFavorites = favorites.isEmpty() && state.status != Status.UNCONFIGURED
        views.setViewVisibility(
            R.id.widget_chip_empty,
            if (emptyFavorites) View.VISIBLE else View.GONE
        )
        if (emptyFavorites) {
            views.setOnClickPendingIntent(
                R.id.widget_chip_empty,
                openAppIntent(context, widgetId, proxyPage = true)
            )
        }
    }

    private fun groupLine(context: Context, state: WidgetState): String =
        state.groupName.trim().takeIf { it.isNotEmpty() }
            ?: context.getString(R.string.widget_group_placeholder)

    /**
     * 节点行：`🇭🇰 香港 01 · 42ms ✓`
     *
     * 延迟测不出来就不显示；当前节点在收藏里时尾巴上补一个 ✓。
     */
    private fun nodeLine(context: Context, state: WidgetState): String {
        if (state.status == Status.UNCONFIGURED) {
            return context.getString(R.string.widget_unconfigured)
        }
        val node = state.nodeName.trim()
        if (node.isEmpty()) {
            return when (state.status) {
                Status.UNREACHABLE -> context.getString(R.string.widget_unreachable)
                Status.BUSY -> context.getString(R.string.widget_refreshing)
                else -> context.getString(R.string.widget_node_placeholder)
            }
        }

        val sb = StringBuilder(node)
        state.delayMs?.let { sb.append(context.getString(R.string.widget_delay_format, it)) }
        // 收藏名可能缺 emoji 前缀（`日本S01 | IEPL` vs `🇯🇵 日本S01 | IEPL`），
        // 精确比较会让「当前节点明明就是收藏的」却不显示 ✓
        if (state.favorites.any { GroupPicker.sameNodeName(it, node) }) {
            sb.append(' ').append(context.getString(R.string.widget_fav_mark))
        }
        state.message?.takeIf { it.isNotBlank() }?.let { sb.append(" · ").append(it) }
        // 挂在最尾：它是对整行数据的注解，不是节点名的一部分
        if (isStale(state)) {
            sb.append(" · ").append(context.getString(R.string.widget_stale_mark))
        }
        return sb.toString()
    }

    /**
     * 这份数据是不是「旧」的。
     *
     * 判据：有节点名、记过时间戳、且距今超过 [STALE_AFTER_MS]。
     * 时间戳只在**网络帧成功**或**切换成功**时刷新，所以它衡量的是
     * 「内核里的真实状态有多久没被确认过」，而不是「小组件被画过几次」。
     */
    private fun isStale(state: WidgetState): Boolean =
        state.nodeName.isNotBlank() &&
            state.lastUpdate > 0L &&
            System.currentTimeMillis() - state.lastUpdate >= STALE_AFTER_MS

    // ---------------------------------------------------------------------
    // PendingIntent
    // ---------------------------------------------------------------------

    /**
     * 打开 App。`proxyPage = true` 时带 `view=proxy`，直接落在代理页
     * （MainActivity 会把它拼成 `index.html?view=proxy`）。
     */
    private fun openAppIntent(context: Context, widgetId: Int, proxyPage: Boolean): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
            if (proxyPage) putExtra(EXTRA_VIEW, VIEW_PROXY)
        }
        return PendingIntent.getActivity(
            context,
            REQ_ACTIVITY_BASE + (widgetId and 0xFFFF) * 4 + if (proxyPage) 1 else 0,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * 广播 PendingIntent。
     *
     * **requestCode 必须按槽位区分**：PendingIntent 的相等性只看
     * requestCode + Intent.filterEquals（action/data/type/class/category），
     * **不比较 extras**。4 个 chip 如果共用 requestCode，后设的会覆盖前面的，
     * 结果 4 个按钮全切同一个节点。
     */
    private fun actionIntent(
        context: Context,
        widgetId: Int,
        action: String,
        slot: Int,
        node: String? = null
    ): PendingIntent {
        val intent = Intent(context, NodeWidgetProvider::class.java).apply {
            this.action = action
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_ID, widgetId)
            putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, intArrayOf(widgetId))
            if (node != null) putExtra(EXTRA_NODE, node)
            // 来源凭证：接收侧会比对，对不上就当没收到（见 isTrustedAction）
            putExtra(EXTRA_TOKEN, actionToken(context))
            // 显式指定包名，避免被别的 App 截获
            setPackage(context.packageName)
        }
        return PendingIntent.getBroadcast(
            context,
            REQ_BROADCAST_BASE + (widgetId and 0xFFFF) * 16 + slot,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    // ---------------------------------------------------------------------
    // 数据层适配
    // ---------------------------------------------------------------------

    private suspend fun activeProfile(context: Context) = try {
        AppConfigStore.activeProfile(context)
    } catch (_: Throwable) {
        null
    }

    /**
     * 老版本只存了一份 AppConfig，没有 profile 概念。这里兜一下，
     * 否则升级上来的用户会看到「未配置」，而 App 本身是好的。
     */
    private suspend fun legacyConfig(
        context: Context,
        profile: SecureStore.RouterProfile?
    ): SecureStore.AppConfig? =
        if (profile?.isUsable() == true) {
            null
        } else {
            try {
                AppConfigStore.load(context).takeIf { AppConfigStore.isUsable(it) }
            } catch (_: Throwable) {
                null
            }
        }

    private fun clientFor(
        profile: SecureStore.RouterProfile?,
        legacy: SecureStore.AppConfig?
    ): MihomoClient? = try {
        when {
            profile?.isUsable() == true -> AppConfigStore.toClient(profile)
            legacy != null -> AppConfigStore.toClient(legacy)
            else -> null
        }
    } catch (_: Throwable) {
        null
    }

    // ---------------------------------------------------------------------
    // 节点名简短化
    // ---------------------------------------------------------------------

    /**
     * `🇭🇰 香港 01 | 机场名` → `香港01`
     *
     * 三步：砍掉 `|` 后面的后缀、去掉前导 emoji 与符号、去掉所有空白。
     * 底行一个 chip 只有 40dp 出头，原名直接塞进去只能显示前两个字。
     */
    private fun shortName(raw: String): String {
        var s = raw.trim()

        val bar = s.indexOf('|')
        if (bar > 0) s = s.substring(0, bar)

        s = s.replace(LEADING_NOISE, "")
        s = s.replace(WHITESPACE, "")

        if (s.isBlank()) s = raw.trim()
        if (s.length <= MAX_CHIP_CHARS) return s
        // 截断时别把代理对劈成两半（未配对的代理项在 TextView 里会变成 ?）
        var end = MAX_CHIP_CHARS
        if (Character.isHighSurrogate(s[end - 1])) end--
        return s.substring(0, end)
    }

    // ---------------------------------------------------------------------
    // 缓存
    // ---------------------------------------------------------------------

    private fun loadCache(context: Context): WidgetState {
        val p = prefs(context)
        return WidgetState(
            status = Status.OK,
            routerName = p.getString(KEY_ROUTER, "").orEmpty(),
            groupName = p.getString(KEY_GROUP, "").orEmpty(),
            nodeName = p.getString(KEY_NODE, "").orEmpty(),
            delayMs = p.getInt(KEY_DELAY, -1).takeIf { it > 0 },
            favorites = p.getString(KEY_FAVORITES, "")
                .orEmpty()
                .split('\n')
                .filter { it.isNotBlank() },
            lastUpdate = p.getLong(KEY_LAST_UPDATE, 0L)
        )
    }

    private fun saveCache(context: Context, state: WidgetState) {
        val editor = prefs(context).edit()
            .putString(KEY_ROUTER, state.routerName)
            .putString(KEY_GROUP, state.groupName)
            .putString(KEY_NODE, state.nodeName)
            .putString(KEY_FAVORITES, state.favorites.joinToString("\n"))
        if (state.delayMs != null) editor.putInt(KEY_DELAY, state.delayMs)
        else editor.remove(KEY_DELAY)
        if (state.lastUpdate > 0L) editor.putLong(KEY_LAST_UPDATE, state.lastUpdate)
        editor.apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ---------------------------------------------------------------------
    // 工具
    // ---------------------------------------------------------------------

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

    private data class WidgetState(
        val status: Status,
        val routerName: String = "",
        val groupName: String = "",
        val nodeName: String = "",
        val delayMs: Int? = null,
        val favorites: List<String> = emptyList(),
        val message: String? = null,
        /** 这份数据最后一次被内核确认的时间；0 表示还没拿到过网络帧 */
        val lastUpdate: Long = 0L
    )

    private enum class Status { OK, UNCONFIGURED, UNREACHABLE, BUSY, ERROR }

    companion object {
        private const val TAG = "NodeWidgetProvider"

        /** 点某个收藏节点 */
        const val ACTION_PICK = "com.flykhan.openclash.widget.ACTION_PICK"

        /** 重新拉 groups() + 测延迟 */
        const val ACTION_REFRESH = "com.flykhan.openclash.widget.ACTION_REFRESH"

        private const val EXTRA_NODE = "node"
        private const val EXTRA_TOKEN = "action_token"
        private const val EXTRA_VIEW = "view"
        private const val VIEW_PROXY = "proxy"

        private val CUSTOM_ACTIONS = setOf(ACTION_PICK, ACTION_REFRESH)

        private const val PREFS = "widget_node_state_v2"
        private const val KEY_ROUTER = "router"
        private const val KEY_GROUP = "group"
        private const val KEY_NODE = "node"
        private const val KEY_DELAY = "delay"
        private const val KEY_FAVORITES = "favorites"
        private const val KEY_LAST_UPDATE = "lastUpdate"
        private const val KEY_ACTION_TOKEN = "action_token"

        private const val INVALID_ID = AppWidgetManager.INVALID_APPWIDGET_ID
        private const val TIMEOUT_MS = 10_000L

        /** 超过这么久没被内核确认过，节点行尾挂一个「旧」 */
        private const val STALE_AFTER_MS = 10 * 60_000L

        /** 刷新时测延迟的超时。太长会把 10 秒的 goAsync 预算吃光。 */
        private const val DELAY_TIMEOUT_MS = 4_000

        /** 切完节点后补测延迟的超时，短一点，切完就渲染过了。 */
        private const val SWITCH_DELAY_TIMEOUT_MS = 3_000

        /** 超过这个值当成异常读数，不显示。 */
        private const val MAX_SANE_DELAY_MS = 60_000

        private const val MAX_CHIPS = 4
        private const val MAX_CHIP_CHARS = 8

        private val CHIP_IDS = intArrayOf(
            R.id.widget_chip_1,
            R.id.widget_chip_2,
            R.id.widget_chip_3,
            R.id.widget_chip_4
        )

        private const val COLOR_TEXT = 0xFFE6E6F0.toInt()
        private const val COLOR_ACCENT = 0xFF6366F1.toInt()

        // 广播槽位。activity 用另一段 base，避免和广播的 requestCode 撞车。
        private const val SLOT_REFRESH = 1
        private const val SLOT_CHIP_BASE = 2   // 2..5
        private const val REQ_BROADCAST_BASE = 200_000
        private const val REQ_ACTIVITY_BASE = 100_000_000

        private val LEADING_NOISE = Regex("^[^\\p{L}\\p{N}]+")
        private val WHITESPACE = Regex("[\\s\\u00A0\\u3000]+")

        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

        /**
         * 自定义广播的来源凭证。首次用到时生成 128 位随机值并持久化。
         *
         * 为什么需要：receiver 必须 `exported="true"`（系统的 APPWIDGET_UPDATE
         * 得能进来），但**显式 intent 不看 intent-filter**，所以同机任意 App 都能
         * `setComponent(NodeWidgetProvider).setAction(ACTION_PICK).putExtra("node", 任意节点)`
         * 把用户代理切走。加 `android:permission` 会连系统的 APPWIDGET_UPDATE 一起
         * 挡掉，所以只能在应用层认来源。
         *
         * 为什么不用 `PendingIntent.getCreatorPackage()`：`onReceive` 拿到的是
         * Intent，不是 PendingIntent；广播接收侧没有「发送方的 PendingIntent」这个
         * 概念，拿不到创建者身份。
         *
         * 为什么这个方案挡得住：token 存在 app 私有的 SharedPreferences 里
         * （MODE_PRIVATE，别的 App 读不到），128 位随机猜不出来，而带 token 的广播
         * 是显式指向本组件的，别的 App 也截获不到。
         *
         * 只在文件里没有时才生成 —— PendingIntent 由系统持有、能跨进程跨重启，
         * token 必须稳定，否则重启后第一次点击会被自己拒掉。
         */
        private fun actionToken(context: Context): String {
            // 和实例方法 prefs() 是同一份文件。这里内联一行是为了不让 companion
            // 反过来依赖实例方法。
            val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            p.getString(KEY_ACTION_TOKEN, null)?.takeIf { it.isNotEmpty() }?.let { return it }
            val bytes = ByteArray(16)
            SecureRandom().nextBytes(bytes)
            val hex = bytes.joinToString("") { "%02x".format(it) }
            // apply() 会立刻更新内存里的值，所以同进程内
            // 「生成 → 建 PendingIntent → 收到广播」这条链不会读到旧值
            p.edit().putString(KEY_ACTION_TOKEN, hex).apply()
            return hex
        }

        /**
         * 这条自定义广播是不是我们自己发出来的。
         *
         * 对不上的处理是**当没收到**（不崩、不降级、也不刷新任何实例）——
         * 刷新本身无害，但让外部 App 能反复触发网络请求没有意义。
         */
        private fun isTrustedAction(context: Context, intent: Intent): Boolean = try {
            val expected = actionToken(context)
            if (intent.getStringExtra(EXTRA_TOKEN) != expected) {
                Log.w(TAG, "reject untrusted widget broadcast: ${intent.action}")
                false
            } else {
                true
            }
        } catch (_: Throwable) {
            // 这个检查在 runGuarded 之外，抛出去会直接崩进程。
            // 读不到 token 就当不可信：宁可这次点击没反应，也不要崩。
            false
        }

        /**
         * 供外部（切节点成功后、onEnabled）主动触发一次全量刷新。
         * 实现放在 [WidgetRefresher]，这里只保留入口，避免两处逻辑分叉。
         */
        fun refreshAll(context: Context) = WidgetRefresher.refreshAll(context)
    }
}
