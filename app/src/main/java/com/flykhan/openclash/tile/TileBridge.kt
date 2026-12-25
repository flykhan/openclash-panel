package com.flykhan.openclash.tile

import android.service.quicksettings.TileService
import android.util.Log

/**
 * TileService 的「异步回调」适配层。
 *
 * 背景：`goAsync()` / `PendingResult` 是 API 34 才加入 TileService 的公开 API，
 * 本机 Android SDK（android-37.0/android.jar）里这两个符号被裁掉了，
 * 直接调用编译不过。但运行真机时它们一定存在，所以这里用反射桥接：
 * 编译期不依赖符号，运行期能拿到就用，拿不到就同步降级。
 *
 * 反射失败时返回 null，调用方走同步降级路径 —— 不会崩，最多是这次点击慢一点。
 */
internal object TileBridge {

    private const val TAG = "TileBridge"

    /** 反射拿到的 goAsync 方法，类初始化时解析一次 */
    private val goAsyncMethod = runCatching {
        TileService::class.java.getMethod("goAsync")
    }.getOrElse { e ->
        Log.w(TAG, "TileService.goAsync() 不可用，磁贴点击将同步执行", e)
        null
    }

    /**
     * 申请一次异步回调窗口。
     * 返回的 opaque 对象就是框架的 PendingResult，用完必须 finish()。
     */
    fun goAsync(service: TileService): Any? = runCatching {
        goAsyncMethod?.invoke(service)
    }.getOrNull()

    /** 结束异步窗口；传 null 或者反射失败都安全忽略 */
    fun finish(pending: Any?) {
        if (pending == null) return
        runCatching {
            pending.javaClass.getMethod("finish").invoke(pending)
        }.onFailure { e ->
            Log.w(TAG, "PendingResult.finish() 失败", e)
        }
    }
}
