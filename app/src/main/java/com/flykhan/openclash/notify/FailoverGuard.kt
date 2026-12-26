package com.flykhan.openclash.notify

import android.content.Context
import android.util.Log
import com.flykhan.openclash.SecureStore
import com.flykhan.openclash.core.AppConfigStore
import com.flykhan.openclash.core.GroupPicker
import com.flykhan.openclash.core.ProxyGroup
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.atomic.AtomicBoolean

/**
 * 节点故障自愈守卫：探测当前节点，连续不可用时自动切到收藏的备用节点。
 *
 * 为什么单独抽一个类而不是塞进 [NodeMonitorService]：
 * 服务要管前台通知、流量订阅、历史采样，再叠一层「探测 + 状态机」会把
 * onStartCommand 变成几百行的面条。守卫只依赖 Context 和两个回调，
 * 可以单独读、单独测，服务侧只负责「开关」和「把切换结果写进通知」。
 *
 * 状态机（全部跑在 [scope] 的 IO 协程里，单写者，不需要锁）：
 *
 *   探测成功 x2  ──────────────► 清零失败计数 / 退出「已切换」态
 *        ▲                              │
 *        │                              │ 连续失败 x3
 *        │                              ▼
 *   正常态 ◄──── 切换成功 ◄──── 满足触发条件
 *        ▲            │
 *        │            └──► 「已切换」态：新节点又连续失败 x3 → 上一次切换判负，
 *        │                  冷却结束后接着切下一个备用
 *        └── 自上次确认健康以来已切满 3 次 → 放弃，等 resetBaseline()
 *
 * 「预算」的计数口径很关键：**切换 API 成功不等于节点可用**。所以预算只在
 * 探测连续成功 2 次（确认新节点真的活了）时才清零，而不是在切换成功时清零。
 * 否则备用节点全都「能切过去但延迟一直超时」时，守卫会无限横跳。
 */
class FailoverGuard(
    private val context: Context,
    /** 切换成功回调（旧节点, 新节点），服务用它刷新通知 */
    private val onSwitch: (from: String, to: String) -> Unit,
    /** 备用节点全挂、放弃自动切换时的回调，服务用它发「备用节点也不可用」 */
    private val onGiveUp: (node: String) -> Unit = {}
) {

    companion object {
        private const val TAG = "FailoverGuard"

        /** 探测间隔 */
        const val PROBE_INTERVAL_MS = 30_000L

        /** 单次探测超时。比 UI 上的测速短一点，探测要的是「通不通」不是「多快」 */
        const val PROBE_TIMEOUT_MS = 4_000

        /** 连续失败多少次才动手（3 x 30s ≈ 90 秒不可用） */
        const val FAIL_THRESHOLD = 3

        /** 连续成功多少次才清零失败计数（容忍偶发失败，避免计数被一点点磨上去） */
        const val SUCCESS_RESET_THRESHOLD = 2

        /** 两次自动切换之间的最小间隔，防反复横跳 */
        const val SWITCH_COOLDOWN_MS = 120_000L

        /** 自上次确认健康以来，最多自动切多少次（超了就放弃，防无限横跳） */
        const val MAX_SWITCH_FAILURES = 3
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var job: Job? = null

    /** 连续探测失败次数 */
    @Volatile
    private var failureCount = 0

    /** 连续探测成功次数 */
    @Volatile
    private var successCount = 0

    /** 上次自动切换（含失败的尝试）的时间戳，0 表示还没切过 */
    @Volatile
    private var lastSwitchAt = 0L

    /**
     * 自上次「确认节点健康」以来，已经自动切了多少次。
     *
     * 注意它**不是**「切换失败次数」：切换 API 返回成功只代表「切过去了」，
     * 不代表切过去的那个节点是活的。如果这里在切换成功时清零，那么备用节点
     * 全都半死不活（能切过去、但延迟一直超时）时，计数永远回不到阈值，
     * 守卫会每 120 秒横跳一次、永远不放弃。所以只在 [onSuccess] 确认健康时清零。
     */
    @Volatile
    private var switchAttempts = 0

    /** 守卫启动时锁定的路由器 id，变了说明用户换了路由器 */
    @Volatile
    private var profileId = ""

    /** 已自动切换过、还没确认新节点可用 */
    private val switched = AtomicBoolean(false)

    /** 已经宣布放弃过（通知发过了），避免每个 tick 重复触发回调 */
    @Volatile
    private var gaveUp = false

    /**
     * 是否处于「已切换」状态。
     *
     * 含义是「已经自动切过一次，新节点还没被证实可用」。
     * 服务侧用它避免在切换后的窗口期里再切一次；确认健康或放弃后自动变回 false。
     */
    val isFailingOver: Boolean
        get() = switched.get()

    /** 开始守卫。重复调用是幂等的。 */
    fun start() {
        if (job?.isActive == true) return
        job = scope.launch {
            // 第一次探测立刻做，不用等 30 秒才建立基线
            while (currentCoroutineContext().isActive) {
                try {
                    tick()
                } catch (t: Throwable) {
                    // 探测里的任何异常都不能让守卫协程死掉，否则自愈静默失效
                    Log.w(TAG, "probe tick failed", t)
                }
                delay(PROBE_INTERVAL_MS)
            }
        }
    }

    /** 停止守卫并清空所有基线，下次 start() 从零开始。 */
    fun stop() {
        job?.cancel()
        job = null
        resetBaseline()
        lastSwitchAt = 0L
    }

    /**
     * 重置基线。用户手动切节点、换路由器、停止守卫时调用。
     *
     * 不清 [lastSwitchAt]：它是限流阀而不是基线，手动切完立刻又挂掉时
     * 也不该绕过冷却时间乱切。
     */
    fun resetBaseline() {
        failureCount = 0
        successCount = 0
        switchAttempts = 0
        switched.set(false)
        gaveUp = false
    }

    /* ---------------- 探测 ---------------- */

    private suspend fun tick() {
        val profile = runCatching { AppConfigStore.activeProfile(context) }.getOrNull()
        // 没配置 / 配置不完整：守卫直接不启动（调用方也会先判一次，这里兜底）
        if (profile == null || !AppConfigStore.isUsable(profile)) {
            resetBaseline()
            return
        }
        // 没有收藏节点 = 没有备用可切，守卫没有意义
        if (profile.favorites.none { it.isNotBlank() }) {
            resetBaseline()
            return
        }
        // 用户换了路由器：上一台的探测基线全部作废
        if (profileId != profile.id) {
            profileId = profile.id
            resetBaseline()
            Log.i(TAG, "active profile changed -> ${profile.displayName()}, baseline reset")
        }

        val client = runCatching { AppConfigStore.toClient(profile) }.getOrNull() ?: return
        try {
            // 带上收藏 + mode：选组算法与小组件 / 通知共用 GroupPicker。
            // 不传收藏的话守卫会切 A 组、小组件却显示 B 组（多 Selector 配置下）；
            // 不传 mode 的话会选中 GLOBAL —— 它在 rule 模式下不承载流量，
            // 探它永远健康（漏报），切它等于空转（切了没用）。
            val group = NodeNotification.pickPrimaryGroup(
                NodeNotification.groupsCached(client),
                profile.favorites,
                NodeNotification.modeCached(client)
            ) ?: return
            val current = group.now.ifBlank { NodeNotification.currentNode(context) }
            if (current.isBlank()) return

            val ms = runCatching { client.delay(current, PROBE_TIMEOUT_MS) }.getOrNull()
            if (ms != null && ms > 0) {
                onSuccess()
            } else {
                // 探测超时（可能是本机网络抽风，不是节点挂）也走同一条计数路径，
                // 靠「连续 3 次」来容错，单次超时不判死。
                //
                // 但要先排掉一种更常见的情况：手机离开局域网 / 路由器断电，
                // 这时 delay() 一样返回 null，可那是**控制面板**连不上，不是节点挂了。
                // 这时候切节点毫无意义（切换请求同样发不出去），只会白烧 3 次预算，
                // 最后还弹一条「备用节点也不可用」的假警报。所以先探一次控制面板，
                // 连不上就当作「未知」，不计失败。
                val controlPlaneAlive = runCatching { client.version() }.getOrNull()
                if (controlPlaneAlive == null) {
                    Log.w(TAG, "control plane unreachable, probe skipped (not counted as node failure)")
                } else {
                    onFailure(profile, group, current)
                }
            }
        } finally {
            runCatching { client.close() }
        }
    }

    private fun onSuccess() {
        successCount++
        if (successCount >= SUCCESS_RESET_THRESHOLD) {
            failureCount = 0
            // 只有确认健康了才把切换预算还回来
            switchAttempts = 0
            switched.set(false)
            gaveUp = false
        }
    }

    /* ---------------- 触发与切换 ---------------- */

    private suspend fun onFailure(
        profile: SecureStore.RouterProfile,
        group: ProxyGroup,
        current: String
    ) {
        successCount = 0
        failureCount++
        if (failureCount < FAIL_THRESHOLD) return

        if (gaveUp) {
            // 已经宣布放弃过，等 resetBaseline()（用户手动切 / 换路由器 / 重启服务）
            return
        }
        if (switchAttempts >= MAX_SWITCH_FAILURES) {
            // 预算见底：这一次不再切了，直接告诉用户
            giveUp(current)
            return
        }

        val now = System.currentTimeMillis()
        if (lastSwitchAt != 0L && now - lastSwitchAt < SWITCH_COOLDOWN_MS) return

        if (switched.get()) {
            // 「已切换」态下新节点又连续失败 → 上一次切换判负。
            // 这是对 isFailingOver 门禁的刻意放宽：不然切到一个同样挂了的备用节点后
            // 就永远卡住，永远等不到下一个备用。放宽后仍受冷却 + 3 次预算约束，
            // 不会变成无限横跳。
            switched.set(false)
            Log.w(TAG, "switched node $current still dead, trying next favorite")
        }

        attemptSwitch(profile, group, current)
    }

    private suspend fun attemptSwitch(
        profile: SecureStore.RouterProfile,
        group: ProxyGroup,
        current: String
    ) {
        val target = pickTarget(profile.favorites, group, current)
        if (target == null) {
            // 收藏节点一个都不在当前策略组里（或者收藏里只有当前节点）
            Log.w(TAG, "no switchable favorite for group=${group.name}, favorites=${profile.favorites}")
            giveUp(current)
            return
        }

        lastSwitchAt = System.currentTimeMillis()
        val client = runCatching { AppConfigStore.toClient(profile) }.getOrNull()
        if (client == null) {
            bumpAttempts(current, "client unavailable")
            return
        }
        val ok = try {
            client.switchNode(group.name, target)
        } catch (t: Throwable) {
            Log.w(TAG, "switchNode failed", t)
            false
        } finally {
            runCatching { client.close() }
        }

        // 预算在**尝试时**就 +1，成功失败都一样。切换成功只代表切过去了，
        // 新节点活不活得下来由后面的探测说话；活下来了才在 onSuccess 里清零。
        switchAttempts++
        if (ok) {
            failureCount = 0
            successCount = 0
            switched.set(true)
            // 缓存里还是旧节点，不清掉的话下一次探测会继续探旧节点
            NodeNotification.invalidateCache()
            Log.i(TAG, "failover $current -> $target (group=${group.name}), attempt $switchAttempts/$MAX_SWITCH_FAILURES")
            onSwitch(current, target)
        } else {
            Log.w(TAG, "switch to $target failed, attempt $switchAttempts/$MAX_SWITCH_FAILURES")
            if (switchAttempts >= MAX_SWITCH_FAILURES) giveUp(current)
        }
    }

    private fun bumpAttempts(current: String, reason: String) {
        switchAttempts++
        Log.w(TAG, "failover attempt $switchAttempts/$MAX_SWITCH_FAILURES aborted: $reason")
        if (switchAttempts >= MAX_SWITCH_FAILURES) giveUp(current)
    }

    private fun giveUp(current: String) {
        // 放弃后把失败计数压回阈值以下，避免每个 tick 都重复触发回调
        failureCount = 0
        switchAttempts = MAX_SWITCH_FAILURES
        // 放弃后就不再算「切换中」了：isFailingOver 应该如实反映状态
        switched.set(false)
        gaveUp = true
        Log.e(TAG, "giving up auto failover, current=$current")
        onGiveUp(current)
    }

    /**
     * 选切换目标。
     *
     * 「可用」= 名字出现在当前策略组的 all 列表里（能切过去）。这里不额外
     * 探测候选节点的延迟：那会让每次切换多等好几秒，而且备用节点本身也可能
     * 正好在抖。切过去之后由下一轮探测接手判断。
     *
     * 名字匹配走 [GroupPicker.resolveFavorites]：收藏名可能缺 emoji 前缀
     * （实测收藏存的是 `日本S01 | IEPL`，内核里的真名是 `🇯🇵 日本S01 | IEPL`）。
     * 只精确匹配的话会误判成「收藏里没有可用备用节点」直接放弃 ——
     * 而实际上那个节点好好地在组里。
     *
     * 1. 当前节点在收藏里 → 按策略组 all 的顺序取它后面的第一个，到末尾绕回开头
     * 2. 当前节点不在收藏里 → 取收藏列表的第一个可用节点（按收藏声明顺序）
     * 3. 收藏里除了当前节点没有别的 → null（没得切）
     */
    private fun pickTarget(
        favorites: List<String>,
        group: ProxyGroup,
        current: String
    ): String? {
        // 收藏里能匹配到当前策略组节点的那些。
        // 返回值是**内核里的真名**，可以直接和 current / group.all 比较。
        val members = GroupPicker.resolveFavorites(favorites, group.all)
        if (members.isEmpty()) return null

        val candidates = members.filter { it != current }
        if (candidates.isEmpty()) return null

        if (!members.contains(current)) {
            // 当前节点不在收藏里：按收藏声明顺序取第一个
            return candidates.first()
        }

        // 当前节点在收藏里：按策略组顺序取它后面的第一个，绕回
        val idx = group.all.indexOf(current)
        val ordered = candidates.sortedBy { group.all.indexOf(it) }
        return ordered.firstOrNull { group.all.indexOf(it) > idx } ?: ordered.first()
    }
}
