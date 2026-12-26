package com.flykhan.openclash.widget

import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * 主动唤醒桌面小组件。
 *
 * 为什么需要它：`updatePeriodMillis` 的下限就是 30 分钟（设更小系统直接忽略，
 * 不会退化成「更频繁」），靠它反映「用户刚切了节点」太慢。所以切节点成功后
 * 由调用方主动发一次更新广播，让用户下次看桌面时看到的就是新节点。
 *
 * 为什么不用 WorkManager：那要往 `app/build.gradle.kts` 里加依赖，而这里要的
 * 是「事件触发的一次刷新」，不是「按周期跑后台任务」。`updatePeriodMillis`
 * 已经覆盖了周期兜底，WorkManager 只会多一个进程唤醒源。
 *
 * 调用点：
 *  - `MainActivity.handleBridgeCall` 的 `providerSwitch` 成功分支
 *  - `SwitchNodeTileService.decide` 切换成功分支
 */
object WidgetRefresher {

    /**
     * 刷新所有小组件实例。没有实例时是空操作，任何异常都吞掉。
     *
     * 用 [AppWidgetManager.ACTION_APPWIDGET_UPDATE] 而不是自定义 action：
     * 这样走的是 `AppWidgetProvider.onUpdate()` 的标准路径，和系统 30 分钟
     * 轮询、首次添加、开机广播是同一条代码，行为不会分叉。
     *
     * 广播是显式的（指定了 Component + package），不受 Android 8.0 起
     * 「隐式广播不让静态注册接收」的限制影响。
     */
    fun refreshAll(context: Context) {
        try {
            val app = context.applicationContext ?: context
            val manager = AppWidgetManager.getInstance(app) ?: return
            val ids = manager.getAppWidgetIds(
                ComponentName(app, NodeWidgetProvider::class.java)
            )
            if (ids == null || ids.isEmpty()) return
            val intent = Intent(app, NodeWidgetProvider::class.java).apply {
                action = AppWidgetManager.ACTION_APPWIDGET_UPDATE
                putExtra(AppWidgetManager.EXTRA_APPWIDGET_IDS, ids)
                setPackage(app.packageName)
            }
            app.sendBroadcast(intent)
        } catch (_: Throwable) {
            // 刷新小组件失败不能影响调用方 —— 切节点本身已经成功了
        }
    }
}
