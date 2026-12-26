package com.flykhan.openclash.core

import android.content.Context

/**
 * 「自动选择路由器」（M5 F1）的开关与防抖状态。
 *
 * 为什么独立一个 SharedPreferences 文件而不是塞进 [com.flykhan.openclash.SecureStore.RouterProfile]：
 * 这是**本机偏好**，不是路由器属性 —— 换一台路由器不该把「自动选路」也一起换掉。
 * 里面只有布尔和时间戳，没有密钥，不加密也没有任何风险。
 * 和 [com.flykhan.openclash.notify.FailoverPrefs] 是同一个套路。
 *
 * 存了三样东西：
 *  - [KEY_ENABLED]：用户开关，默认 false（不想要被自动切走的人不受打扰）；
 *  - [KEY_LAST_MANUAL]：用户**手动**切路由器的时刻。之后 [MANUAL_PROTECT_MS] 内
 *    自动选路一律不动 —— 用户刚表达过意图，别跟他抢；
 *  - [KEY_LAST_AUTO]：上一次**自动**切换的时刻。两次自动切换之间至少隔
 *    [MIN_AUTO_GAP_MS]，防止「切过去 → 又切回来」的抖动。
 */
object AutoRoutePrefs {

    private const val FILE = "auto_route_prefs"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_LAST_MANUAL = "last_manual_switch"
    private const val KEY_LAST_AUTO = "last_auto_switch"

    /** 手动切换后的保护窗口：30 分钟内不自动切回来 */
    const val MANUAL_PROTECT_MS = 30L * 60 * 1000

    /** 两次自动切换之间的最小间隔：防抖 */
    const val MIN_AUTO_GAP_MS = 10L * 60 * 1000

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, v: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, v).apply()
    }

    /**
     * 用户手动切了路由器 → 记下时刻，进入 [MANUAL_PROTECT_MS] 保护期。
     *
     * 由桥接层 `setActive` 调用。自动选路**自己**切换时不能调这个 ——
     * 那会把保护期不断刷新，等于关掉防抖。
     */
    fun noteManualSwitch(context: Context) {
        prefs(context).edit().putLong(KEY_LAST_MANUAL, System.currentTimeMillis()).apply()
    }

    /** 自动切换成功后调用，作为下一次自动切换的冷却起点 */
    fun noteAutoSwitch(context: Context) {
        prefs(context).edit().putLong(KEY_LAST_AUTO, System.currentTimeMillis()).apply()
    }

    /** 最近一次手动切换的时刻；没切过返回 0 */
    fun manualSwitchAt(context: Context): Long = prefs(context).getLong(KEY_LAST_MANUAL, 0L)

    /** 最近一次自动切换的时刻；没切过返回 0 */
    fun autoSwitchAt(context: Context): Long = prefs(context).getLong(KEY_LAST_AUTO, 0L)

    /**
     * 现在能不能自动切。两个窗口都要过：
     *
     *  1. 距上次手动切换 ≥ [MANUAL_PROTECT_MS]（尊重用户意图）；
     *  2. 距上次自动切换 ≥ [MIN_AUTO_GAP_MS]（防抖）。
     *
     * 时钟回拨（用户改系统时间）会让差值变成负数，`>= 窗口` 直接不成立，
     * 结果是「暂时不自动切」—— 保守方向，可以接受。
     */
    fun canAutoSwitch(context: Context): Boolean {
        val now = System.currentTimeMillis()
        if (now - manualSwitchAt(context) < MANUAL_PROTECT_MS) return false
        if (now - autoSwitchAt(context) < MIN_AUTO_GAP_MS) return false
        return true
    }

    /** 保护期还有多久结束（毫秒，已过期返回 0），给设置页显示用 */
    fun manualProtectRemainingMs(context: Context): Long {
        val end = manualSwitchAt(context) + MANUAL_PROTECT_MS
        return (end - System.currentTimeMillis()).coerceAtLeast(0L)
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
