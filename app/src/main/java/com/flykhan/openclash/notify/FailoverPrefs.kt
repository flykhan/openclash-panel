package com.flykhan.openclash.notify

import android.content.Context

/**
 * 「节点故障自愈」开关的存储。
 *
 * 为什么不放进 [com.flykhan.openclash.SecureStore.RouterProfile]：
 * 那个文件本次不允许改，而且这个开关是**本机偏好**而不是路由器属性 ——
 * 换一台路由器不该把「自动切换」也一起换掉。用独立的 SharedPreferences
 * 文件（不加密）就够了：里面只有一个布尔，泄露了也没有任何风险。
 *
 * 默认 false：用户可能在调试节点，不希望被自动切走。
 */
object FailoverPrefs {

    private const val FILE = "failover_prefs"
    private const val KEY_ENABLED = "enabled"

    fun isEnabled(context: Context): Boolean = prefs(context).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
