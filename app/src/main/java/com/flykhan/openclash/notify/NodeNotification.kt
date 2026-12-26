package com.flykhan.openclash.notify

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.flykhan.openclash.MainActivity
import com.flykhan.openclash.R
import com.flykhan.openclash.SecureStore
import com.flykhan.openclash.core.AppConfigStore
import com.flykhan.openclash.core.GroupPicker
import com.flykhan.openclash.core.MihomoClient
import com.flykhan.openclash.core.ProxyGroup
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicReference

/**
 * 通知里显示的节点状态。纯数据，方便 Tile / 通知共用同一套渲染。
 */
data class NodeStatus(
    val node: String = "",
    val group: String = "",
    val up: Long = 0L,
    val down: Long = 0L,
    val extra: String = "",
    /**
     * 故障自愈的提示文案（比如「节点 香港01 不可用，已切到 日本01」）。
     * 非空时顶掉正文里的「当前节点：xxx」，过期由 NodeMonitorService 负责清。
     */
    val notice: String = ""
)

/**
 * 常驻通知的构建与节点切换/测速的公共逻辑。
 *
 * 抽出来是因为 QS Tile 和前台服务都要做「切到下一个节点」和「挑主策略组」，
 * 两边各写一份必然会跑偏。这里只做无状态的纯计算 + 一次性的 IO，
 * 不持有任何 Context 生命周期之外的东西。
 *
 * i18n：本对象以及 NodeMonitorService / SwitchNodeTileService / 小组件里的
 * 用户可见文案一律走字符串资源（values 与 values-en 下的 strings.xml），
 * 代码里不再出现中文字面量。
 *
 * 原生文案跟随**系统语言**（存在 values-en 就自动走英文），**不跟随 App 内
 * （WebView 前端）的语言切换** —— 前端自己管自己的一套。要让原生也跟 App 内
 * 切换，得用 AppCompatDelegate.setApplicationLocales()（AppCompat 1.6+，
 * 且要动 Activity 基类与所有 getString 调用点），这次没做。
 */
object NodeNotification {

    const val CHANNEL_ID = "oc_node_status"
    const val NOTIFICATION_ID = 1001

    const val ACTION_SWITCH = "com.flykhan.openclash.action.SWITCH_NODE"
    const val ACTION_SPEEDTEST = "com.flykhan.openclash.action.SPEEDTEST"
    const val ACTION_STOP = "com.flykhan.openclash.action.STOP_MONITOR"

    /** 设置页改了「故障自愈」开关 → 通知常驻服务里的守卫跟着启停 */
    const val ACTION_FAILOVER_CHANGED = "com.flykhan.openclash.action.FAILOVER_CHANGED"
    const val EXTRA_FAILOVER_ENABLED = "failover_enabled"

    /** groups() 结果缓存有效期，避免每次点击都拉一次全量 /proxies */
    private const val CACHE_TTL_MS = 30_000L

    /** 缓存：时间戳 + 结果。TileService 和 Service 共用，省一次 HTTP 往返。 */
    private val cache = AtomicReference<Pair<Long, List<ProxyGroup>>?>(null)

    /** mode() 的缓存，和 [cache] 同生命周期：一次选组只该打一次 /configs */
    private val modeCache = AtomicReference<Pair<Long, String>?>(null)

    fun ensureChannel(context: Context) {
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            val channel = NotificationChannel(
                CHANNEL_ID,
                context.getString(R.string.notif_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = context.getString(R.string.notif_channel_desc)
                setShowBadge(false)
                enableVibration(false)
                enableLights(false)
                setSound(null, null)
            }
            // 每次都调，不再判空：渠道已存在时系统只更新名称/描述（不会覆盖用户在
            // 系统设置里改过的重要性），这样切换系统语言后渠道名也跟着变。
            nm.createNotificationChannel(channel)
        }
    }

    /** 清缓存，配置变更后可以调用让它立刻重新拉取 */
    fun invalidateCache() {
        cache.set(null)
        modeCache.set(null)
    }

    /**
     * 带 30 秒缓存的 groups()。
     * 缓存过期或为空时回源，失败时退回缓存里的旧值（有旧值总比没有强）。
     */
    suspend fun groupsCached(client: MihomoClient): List<ProxyGroup> {
        val now = System.currentTimeMillis()
        val cached = cache.get()
        if (cached != null && now - cached.first < CACHE_TTL_MS && cached.second.isNotEmpty()) {
            return cached.second
        }
        val fresh = runCatching { client.groups() }.getOrDefault(emptyList())
        if (fresh.isNotEmpty()) {
            cache.set(now to fresh)
            return fresh
        }
        return cached?.second ?: emptyList()
    }

    /**
     * 带缓存的 [MihomoClient.mode]。
     *
     * 为什么也要缓存：选组现在要 mode + groups 两样东西，而选组在通知首帧、
     * 故障自愈的每个 tick、磁贴每次点击都会发生。不缓存就是每次多一个 HTTP 往返。
     *
     * 失败时退回旧值；没有旧值就返回 null —— 调用方（[GroupPicker]）会按
     * **保守的 rule** 处理，也就是排除 `GLOBAL`。
     */
    suspend fun modeCached(client: MihomoClient): String? {
        val now = System.currentTimeMillis()
        val cached = modeCache.get()
        if (cached != null && now - cached.first < CACHE_TTL_MS) return cached.second
        val fresh = runCatching { client.mode() }.getOrNull()
        if (fresh != null) {
            modeCache.set(now to fresh)
            return fresh
        }
        return cached?.second
    }

    /**
     * 主策略组。算法统一在 [GroupPicker]，这里只做转发。
     *
     * 为什么必须统一：以前这里是「成员最多的 Selector」，而桌面小组件那边是
     * 「含收藏最多的组」，多 Selector 配置下会选出不同的组 —— 故障自愈在 A 组
     * 切了节点，小组件却显示 B 组的当前节点。
     *
     * [favorites] 不传时退化成「不含收藏信息」的老行为，那只是给还没拿到收藏的
     * 调用方留的兼容口。新代码都应该把收藏传进来（见 [activeConfigAndFavorites]）。
     *
     * [mode] 是内核 `/configs` 的 `mode`。**调用方必须传**（用 [modeCached]），
     * 否则选组会把 `GLOBAL` 当成主组 —— 它在 rule 模式下不承载流量，
     * 故障自愈会去探它、切它，通知和小组件会显示它的 `now`。传 null 时
     * [GroupPicker] 按保守的 rule 处理（排除 `GLOBAL`）。
     */
    fun pickPrimaryGroup(
        groups: List<ProxyGroup>,
        favorites: List<String> = emptyList(),
        mode: String? = null
    ): ProxyGroup? = GroupPicker.pick(groups, favorites, mode)

    /**
     * 读「激活的那台」的配置 + 收藏。
     *
     * 收藏只挂在 [SecureStore.RouterProfile] 上，老的 [SecureStore.AppConfig]
     * 没有这个字段，所以还没迁移出 profile 的兼容路径下收藏是空的 ——
     * 那时选组退化成老行为，不会比改之前更差。
     *
     * 用 [AppConfigStore.activeProfile] 一次读出两样东西，而不是先
     * [AppConfigStore.load] 再单独读一次 profile：后者会把 Keystore 解密做两遍
     * （[AppConfigStore.load] 内部本来就调了一次 activeProfile），而这个方法
     * 在通知首帧和 60 秒一次的提示过期检查里都会被调到。
     */
    private suspend fun activeConfigAndFavorites(
        context: Context
    ): Pair<SecureStore.AppConfig, List<String>> {
        val profile = runCatching { AppConfigStore.activeProfile(context) }.getOrNull()
        if (profile != null) return profile.toAppConfig() to profile.favorites
        val legacy = runCatching { SecureStore.load(context) }.getOrDefault(SecureStore.AppConfig())
        return legacy to emptyList()
    }

    /** 从当前节点往后循环取下一个，单成员组返回 null */
    fun nextNode(group: ProxyGroup): String? {
        val all = group.all
        if (all.size <= 1) return null
        val idx = all.indexOf(group.now)
        return all[(if (idx < 0) 0 else idx + 1) % all.size]
    }

    /**
     * 切到下一个节点。返回「新节点名」，失败返回 null。
     * 每次调用都重新 load 配置，Tile 和通知都不会拿到过期的主机/密钥。
     */
    suspend fun switchToNext(context: Context): String? = withContext(Dispatchers.IO) {
        runCatching {
            val (cfg, favorites) = activeConfigAndFavorites(context)
            if (!AppConfigStore.isUsable(cfg)) return@runCatching null
            val client = AppConfigStore.toClient(cfg)
            try {
                val groups = groupsCached(client)
                val group = GroupPicker.pick(groups, favorites, modeCached(client))
                    ?: return@runCatching null
                val next = nextNode(group) ?: return@runCatching null
                if (client.switchNode(group.name, next)) next else null
            } finally {
                runCatching { client.close() }
            }
        }.getOrNull()
    }

    /** 测主策略组当前节点的延迟，返回毫秒 */
    suspend fun measureCurrentDelay(context: Context): Int? = withContext(Dispatchers.IO) {
        runCatching {
            val (cfg, favorites) = activeConfigAndFavorites(context)
            if (!AppConfigStore.isUsable(cfg)) return@runCatching null
            val client = AppConfigStore.toClient(cfg)
            try {
                val group = GroupPicker.pick(groupsCached(client), favorites, modeCached(client))
                    ?: return@runCatching null
                if (group.now.isBlank()) return@runCatching null
                client.delay(group.now)
            } finally {
                runCatching { client.close() }
            }
        }.getOrNull()
    }

    /** 读当前节点名（通知首帧 / 恢复显示用） */
    suspend fun currentNode(context: Context): String = withContext(Dispatchers.IO) {
        runCatching {
            val (cfg, favorites) = activeConfigAndFavorites(context)
            if (!AppConfigStore.isUsable(cfg)) return@runCatching ""
            val client = AppConfigStore.toClient(cfg)
            try {
                GroupPicker.pick(groupsCached(client), favorites, modeCached(client))?.now ?: ""
            } finally {
                runCatching { client.close() }
            }
        }.getOrDefault("")
    }

    /** 字节/秒 -> 人类可读的速率 */
    fun formatSpeed(bytesPerSecond: Long): String {
        val v = bytesPerSecond.coerceAtLeast(0L).toDouble()
        return when {
            v < 1024 -> "%.0f B/s".format(v)
            v < 1024 * 1024 -> "%.1f KB/s".format(v / 1024)
            else -> "%.2f MB/s".format(v / 1024 / 1024)
        }
    }

    fun speedLine(status: NodeStatus): String =
        "↑ ${formatSpeed(status.up)}  ↓ ${formatSpeed(status.down)}"

    /** 打开 App；带 view 参数时直接落到代理页 */
    fun openAppIntent(context: Context, view: String? = null): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            view?.let {
                putExtra("view", it)
                data = android.net.Uri.parse("openclash://panel?view=$it")
            }
        }
        return PendingIntent.getActivity(
            context,
            if (view == null) 0 else 1,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private fun serviceAction(context: Context, action: String, requestCode: Int): PendingIntent {
        val intent = Intent(context, NodeMonitorService::class.java).setAction(action)
        return PendingIntent.getService(
            context,
            requestCode,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    /**
     * 组装常驻通知。
     * 标题固定「OC 面板」，正文是当前节点，副标题是上下行速度。
     */
    fun build(context: Context, status: NodeStatus): Notification {
        val nodeText = status.node.ifBlank { context.getString(R.string.notif_no_node) }
        // 自愈提示优先：用户最想知道的是「刚才发生了什么」，而不是当前挂着哪个节点
        val contentText = status.notice.ifBlank {
            context.getString(R.string.notif_current_node, nodeText)
        }
        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(context.getString(R.string.notif_title))
            .setContentText(contentText)
            .setSubText(speedLine(status))
            .setContentIntent(openAppIntent(context))
            .setOngoing(true)
            .setSilent(true)
            .setShowWhen(false)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOnlyAlertOnce(true)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)

        if (status.extra.isNotBlank()) {
            builder.setStyle(NotificationCompat.BigTextStyle().bigText(status.extra))
        }

        builder.addAction(
            0,
            context.getString(R.string.action_switch),
            serviceAction(context, ACTION_SWITCH, 11)
        )
        builder.addAction(
            0,
            context.getString(R.string.action_speedtest),
            serviceAction(context, ACTION_SPEEDTEST, 12)
        )
        builder.addAction(
            0,
            context.getString(R.string.action_stop),
            serviceAction(context, ACTION_STOP, 13)
        )

        return builder.build()
    }

    /** 刷新已存在的通知；渠道没建好时兜底建一次 */
    fun notify(context: Context, notification: Notification) {
        runCatching {
            val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            if (nm.getNotificationChannel(CHANNEL_ID) == null) ensureChannel(context)
            nm.notify(NOTIFICATION_ID, notification)
        }
    }
}
