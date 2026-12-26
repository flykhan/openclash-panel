package com.flykhan.openclash.core

import com.flykhan.openclash.SecureStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * 路由器可达性探测（M5 F1 的核心）。
 *
 * ## 为什么是「探测可达」而不是「读 SSID」
 *
 * `AndroidManifest.xml` 里没有 `ACCESS_FINE_LOCATION`，而 **Android 12+ 读 WiFi SSID
 * 需要定位权限**（拿不到时返回 `<unknown ssid>`）。为一个局域网工具加定位权限是实打实的
 * 信任成本，而且手机可能根本没连 WiFi（用流量、接 USB 网卡）。所以 MVP 换一个问法：
 * 不判断「连的是哪个 WiFi」，而是探测**哪台路由器还答话**。零新权限。
 *
 * ## 探测方式
 *
 * 打激活路由器的 `/version`（mihomo 的探活 + 验密钥接口，
 * 和 [MihomoClient.version] 同一个路径）。200 + 能解出 version 才算可达 ——
 * 光有 TCP 连接不够：密钥填错时端口是通的，但那个内核并不是用户配的那台。
 *
 * ## 超时
 *
 * 每台 3 秒，**自己带一个短超时的 OkHttpClient**。不用 [AppConfigStore.toClient]：
 * 那个客户端是给正常业务留的（connect 8s / read 15s），一台不可达的路由器就要拖 8 秒，
 * 而探测是要**并行**打 N 台的。这里的 `Timeout` 只是编译期需要具体实现类的占位，
 * 实际值由 Builder 上的 connect/read/write 三个超时决定。
 *
 * 全部方法都挂 [Dispatchers.IO]，不阻塞主线程。
 */
object RouterProber {

    /** 单台路由器的探测结果 */
    data class Result(
        val routerId: String,
        val routerName: String,
        val reachable: Boolean,
        /** mihomo 版本；可达时才有 */
        val version: String?,
        /** 探测耗时（毫秒）；不可达时为 null */
        val latencyMs: Long?
    )

    /**
     * 并行探测所有路由器，返回顺序与 [profiles] 一致。
     *
     * 用 `async` 而不是顺序 for：一台不可达就要等满 3 秒，顺序探测 N 台的最坏
     * 耗时是 3N 秒。并行之后最坏就是 3 秒。
     */
    suspend fun probeAll(
        profiles: List<SecureStore.RouterProfile>
    ): List<Result> = withContext(Dispatchers.IO) {
        if (profiles.isEmpty()) return@withContext emptyList()
        coroutineScope {
            profiles.map { p ->
                async { probeOne(p) }
            }.map { it.await() }
        }
    }

    /** 从配置里读出路由器列表再并行探测 */
    suspend fun probeAll(context: android.content.Context): List<Result> =
        probeAll(SecureStore.listProfiles(context))

    /**
     * 找一台该切过去的路由器；不该动时返回 null。
     *
     * **关键约束：只有「当前不可达」且「恰好一台别的可达」时才给结果。**
     * 多台都可达时返回 null —— 可达性分不出该用哪台，这时候切就是瞎猜，
     * 而且会在「都可达」的两台之间来回跳。
     *
     * 当前路由器可达 / 只有 1 台路由器 / 全都不可达 → 都是 null。
     * 分不清「不动」的具体原因时用 [pick]，它把探测明细一起带出来。
     */
    suspend fun findReachable(context: android.content.Context): RouterPick? =
        pick(context).pick

    /**
     * 探测 + 选路的完整结果，给调用方做日志和「多台都可达」的区分。
     *
     * 单看 [findReachable] 的 null 分不清「当前可达所以不动」和「当前不可达但有两台
     * 都可达所以不敢动」—— 后者对排查问题很重要，所以把探测明细一起带出来。
     */
    suspend fun pick(context: android.content.Context): PickOutcome {
        val profiles = runCatching { SecureStore.listProfiles(context) }.getOrDefault(emptyList())
        // 只有 1 台路由器：没有「另一台」可切，探测纯属浪费 3 秒。
        // 这个判断在 [decide] 里也有一份（那边才是权威），这里提前返回只是为了
        // 省掉一次必然没有结论的探测。
        if (profiles.size < 2) return PickOutcome(profiles, emptyList(), null, null)

        val active = runCatching { SecureStore.activeProfile(context) }.getOrNull()
        val results = probeAll(profiles)
        return decide(profiles, results, active)
    }

    /**
     * 选路判定本身 —— **纯函数**，不碰 Context / 网络 / 时钟。
     *
     * 单独抽出来是为了能写 JVM 单测：真机上只有 1 台路由器，「多台」这条核心分支
     * 在设备上根本跑不到（`tools/sim-autoroute.py` 是先用的推演器，这里是它的
     * 可执行版本）。`pick()` 只负责取数据，判断全在这里。
     *
     * @param profiles 全部路由器（顺序即探测顺序）
     * @param results  [RouterProber.probeAll] 的结果，顺序与 [profiles] 一致
     * @param active   当前激活的路由器；可能为 null
     */
    fun decide(
        profiles: List<SecureStore.RouterProfile>,
        results: List<Result>,
        active: SecureStore.RouterProfile?
    ): PickOutcome {
        // 只有 1 台路由器 → 没有「另一台」可切，功能完全不动作。
        //
        // 这条判断必须待在**纯函数里**而不只是 [pick] 的提前返回：否则「一台都没
        // 激活 + 唯一那台可达」会被下面「恰好一台别的可达」的规则命中，凭空切一次。
        // （RouterProberTest 的「只有一台路由器且没激活」就是抓这个的。）
        if (profiles.size < 2) return PickOutcome(profiles, results, active, null)

        // 当前这台还答话 → 什么都不做（哪怕别的也答话）
        val activeReachable = active?.let { a ->
            results.firstOrNull { it.routerId == a.id }?.reachable
        } ?: false
        if (activeReachable) return PickOutcome(profiles, results, active, null)

        // 当前这台不可达：只在「恰好一台别的可达」时切。
        // 两台以上可达时不切 —— 可达性分不出该用哪台，切就是瞎猜。
        val candidates = results.filter { it.reachable && it.routerId != active?.id }
        if (candidates.size != 1) return PickOutcome(profiles, results, active, null)

        val target = profiles.firstOrNull { it.id == candidates[0].routerId }
            ?: return PickOutcome(profiles, results, active, null)
        val reason = if (active == null) {
            "没有激活的路由器，${target.displayName()} 可达"
        } else {
            "${active.displayName()} 不可达，${target.displayName()} 可达"
        }
        return PickOutcome(profiles, results, active, RouterPick(active, target, reason))
    }

    /** [pick] 的完整返回：探测明细 + 选路结论（[RouterPick] 为 null 表示不切） */
    data class PickOutcome(
        val profiles: List<SecureStore.RouterProfile>,
        val results: List<Result>,
        val active: SecureStore.RouterProfile?,
        val pick: RouterPick?
    )

    /** 探测一台。任何异常（超时 / 拒连 / DNS 失败 / 密钥错）都归成「不可达」 */
    private suspend fun probeOne(p: SecureStore.RouterProfile): Result {
        if (!p.isUsable()) {
            return Result(p.id, p.displayName(), reachable = false, version = null, latencyMs = null)
        }
        val started = System.currentTimeMillis()
        val version = withTimeoutOrNull(PROBE_TIMEOUT_MS) {
            runCatching { requestVersion(p) }.getOrNull()
        }
        val latency = System.currentTimeMillis() - started
        return Result(
            routerId = p.id,
            routerName = p.displayName(),
            reachable = version != null,
            version = version,
            latencyMs = if (version != null) latency else null
        )
    }

    /**
     * 打一次 `/version`。非 200 或解不出 version 返回 null（= 不可达 / 不是目标内核）。
     *
     * 路径和鉴权头跟 [MihomoClient] 保持一致：`GET /version` + `Bearer <secret>`。
     */
    private fun requestVersion(p: SecureStore.RouterProfile): String? {
        val req = Request.Builder()
            .url("http://${p.host}:${p.port}/version")
            .header("Authorization", "Bearer ${p.apiSecret}")
            .build()
        client.newCall(req).execute().use { resp ->
            if (resp.code != 200) return null
            val text = resp.body?.string() ?: return null
            return JSONObject(text).optString("version").ifEmpty { null }
        }
    }

    /** 探测专用客户端：3 秒封顶，不跟业务请求抢连接池 */
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .readTimeout(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .writeTimeout(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .callTimeout(PROBE_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .build()

    /** 单台探测超时（毫秒） */
    const val PROBE_TIMEOUT_MS = 3_000L
}

/**
 * 一次选路决定。
 *
 * @param from 切换前激活的路由器；可能是 null（一台都没激活，比如配置被清空过）
 * @param to   要切过去的那台
 * @param reason 为什么切，给用户看 / 写日志
 */
data class RouterPick(
    val from: SecureStore.RouterProfile?,
    val to: SecureStore.RouterProfile,
    val reason: String
)
