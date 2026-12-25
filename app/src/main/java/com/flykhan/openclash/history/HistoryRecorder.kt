package com.flykhan.openclash.history

import android.content.Context
import android.util.Log
import com.flykhan.openclash.core.AppConfigStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

/**
 * 采样 + 入库。
 *
 * 一次 [sample] 干三件事：
 *  1. 用当前激活的路由器拉 `GET /connections`（MihomoClient 没暴露这个方法，所以这里自己用 OkHttp 打）；
 *  2. 跟内存里的「上次累计值」比，算出每条连接的增量；
 *  3. 写 samples 表，顺手更新 daily_aggregate。
 *
 * 采样间隔由调用方（前台服务 / UI 定时器）决定，这个类只管一次采样。
 *
 * 线程安全：[sample] 内部用锁串行化，重复调用不会把 map 算乱；但 [sample] 是挂起函数，
 * 会切到 IO 线程池，调用方不用自己管线程。
 */
class HistoryRecorder(private val context: Context) {

    /** 上次采样的累计值：connectionId -> (upload, download) */
    private val lastCumulative = HashMap<String, Pair<Long, Long>>()

    /** 这批累计值属于哪台路由器；换路由器要清空，否则会拿 A 的基线减 B 的累计值 */
    private var lastRouterId: String = ""

    private val lock = Any()

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    /** 1% 概率触发清理，但两次清理之间至少隔 6 小时，避免高频采样下反复扫全表 */
    @Volatile
    private var lastPruneAt: Long = 0L

    private val pruneExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "history-prune").apply { isDaemon = true }
    }

    /**
     * 采一次样。
     *
     * @throws HistoryException 拉取失败 / 密钥错 / 响应解析不了 / 写库失败
     */
    suspend fun sample(): SampleResult = withContext(Dispatchers.IO) {
        val profile = AppConfigStore.activeProfile(context)
            ?: throw HistoryException(HistoryError.NO_PROFILE, "没有配置路由器")
        if (profile.host.isBlank() || profile.port.isBlank()) {
            throw HistoryException(HistoryError.NO_PROFILE, "路由器配置不完整")
        }
        val routerId = profile.id.ifBlank { "${profile.host}:${profile.port}" }

        val connections = fetchConnections(profile.host, profile.port, profile.apiSecret)

        val now = System.currentTimeMillis()

        synchronized(lock) {
            // 换了路由器（或第一次采样）：基线归零，这一批全部按「新连接」处理
            if (lastRouterId != routerId) {
                lastCumulative.clear()
                lastRouterId = routerId
            }

            val outcome = computeDeltas(routerId, now, connections, lastCumulative)

            // 写库放在锁里，保证「内存基线」和「samples 表」不会错位
            try {
                val dao = HistoryDatabase.get(context).dao()
                dao.insertSamples(outcome.rows)
                dao.upsertAggregates(buildAggregates(now, routerId, outcome.rows))
            } catch (e: Exception) {
                throw HistoryException(HistoryError.DB, "写库失败：${e.message}", e)
            }

            SampleResult(
                newConnections = outcome.newConnections,
                updatedConnections = outcome.updatedConnections,
                totalUploadDelta = outcome.totalUploadDelta,
                totalDownloadDelta = outcome.totalDownloadDelta,
                dropped = outcome.dropped
            )
        }.also { maybePrune() }
    }

    /**
     * 清掉 [days] 天前的数据，返回删掉的采样行数。
     *
     * @param days 保留天数，<= 0 时用默认 [DEFAULT_RETENTION_DAYS]
     */
    suspend fun pruneOlderThan(days: Int): Int = withContext(Dispatchers.IO) {
        val keep = if (days > 0) days else DEFAULT_RETENTION_DAYS
        val cutoff = System.currentTimeMillis() - keep * DAY_MS
        try {
            val dao = HistoryDatabase.get(context).dao()
            val removed = dao.deleteSamplesBefore(cutoff)
            dao.deleteAggregatesBefore(cutoff)
            removed
        } catch (e: Exception) {
            Log.w(TAG, "pruneOlderThan($keep) failed: ${e.message}")
            0
        }
    }

    /** 库文件占用的磁盘字节数（含 -wal / -shm） */
    suspend fun sizeBytes(): Long = withContext(Dispatchers.IO) {
        try {
            HistoryDatabase.get(context).sizeBytes()
        } catch (e: Exception) {
            Log.w(TAG, "sizeBytes failed: ${e.message}")
            0L
        }
    }

    /** 采样总条数，排查用 */
    suspend fun sampleCount(): Int = withContext(Dispatchers.IO) {
        try {
            HistoryDatabase.get(context).dao().countSamples()
        } catch (e: Exception) {
            0
        }
    }

    /** 释放 OkHttp 资源（前台服务 onDestroy 时调） */
    fun close() {
        http.dispatcher.executorService.shutdown()
        http.connectionPool.evictAll()
        pruneExecutor.shutdown()
    }

    /* ---------------- 内部 ---------------- */

    /** 1% 概率 + 至少隔 6 小时，异步清理，不阻塞采样 */
    private fun maybePrune() {
        val now = System.currentTimeMillis()
        if (lastPruneAt != 0L && now - lastPruneAt < PRUNE_MIN_INTERVAL_MS) return
        if (Math.random() >= PRUNE_CHANCE) return
        lastPruneAt = now
        runCatching {
            pruneExecutor.execute {
                runCatching {
                    val cutoff = System.currentTimeMillis() - DEFAULT_RETENTION_DAYS * DAY_MS
                    val dao = HistoryDatabase.get(context).dao()
                    dao.deleteSamplesBefore(cutoff)
                    dao.deleteAggregatesBefore(cutoff)
                }.onFailure { Log.w(TAG, "maybePrune failed: ${it.message}") }
            }
        }
    }

    /**
     * 拉 /connections，网络类失败自动重试一次。
     *
     * 真机上遇到过：App 刚启动、WiFi 还没完全就绪时第一次连接会 8 秒超时，
     * 隔几秒再试就通。认证错误和 HTTP 错误不重试（重试也不会变好）。
     */
    internal fun fetchConnections(host: String, port: String, secret: String): List<RawConnection> {
        var last: HistoryException? = null
        for (attempt in 0..1) {
            try {
                return fetchConnectionsOnce(host, port, secret)
            } catch (e: HistoryException) {
                val retryable = e.error == HistoryError.NETWORK
                if (!retryable || attempt == 1) throw e
                last = e
                try { Thread.sleep(1500) } catch (_: InterruptedException) { }
            }
        }
        throw last ?: HistoryException(HistoryError.NETWORK, "拉取连接失败")
    }

    private fun fetchConnectionsOnce(host: String, port: String, secret: String): List<RawConnection> {
        val url = "http://$host:$port/connections"
        val request = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $secret")
            .get()
            .build()

        val body = try {
            http.newCall(request).execute().use { resp ->
                if (resp.code == 401 || resp.code == 403) {
                    throw HistoryException(HistoryError.AUTH, "密钥不对（HTTP ${resp.code}）")
                }
                if (resp.code != 200) {
                    throw HistoryException(HistoryError.HTTP, "HTTP ${resp.code}")
                }
                resp.body?.string().orEmpty()
            }
        } catch (e: HistoryException) {
            throw e
        } catch (e: Exception) {
            throw HistoryException(HistoryError.NETWORK, "拉取连接失败：${e.message}", e)
        }

        return try {
            val root = JSONObject(body)
            val arr = root.optJSONArray("connections") ?: return emptyList()
            val out = ArrayList<RawConnection>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val meta = o.optJSONObject("metadata")
                val chains = o.optJSONArray("chains")
                val chainHead = when {
                    chains == null || chains.length() == 0 -> "DIRECT"
                    else -> chains.optString(0).ifBlank { "DIRECT" }
                }
                out.add(
                    RawConnection(
                        id = o.optString("id").ifBlank { "$i" },
                        upload = o.optLong("upload", 0L),
                        download = o.optLong("download", 0L),
                        host = meta?.optString("host").orEmpty(),
                        destinationIP = meta?.optString("destinationIP").orEmpty(),
                        rule = o.optString("rule").orEmpty(),
                        rulePayload = o.optString("rulePayload").orEmpty(),
                        chainHead = chainHead
                    )
                )
            }
            out
        } catch (e: HistoryException) {
            throw e
        } catch (e: Exception) {
            throw HistoryException(HistoryError.PARSE, "解析连接列表失败：${e.message}", e)
        }
    }

    /**
     * 把这一批采样压成 daily_aggregate 的行。
     *
     * 维度三份：每条连接的 (节点) / (域名) / (全天总量)。
     * 这样「昨天哪个节点最久」「哪个域名最吃流量」不用扫原始表。
     */
    private fun buildAggregates(now: Long, routerId: String, rows: List<ConnectionSample>): List<DailyAggregate> {
        if (rows.isEmpty()) return emptyList()
        val dayStart = dayStartOf(now)
        val byNode = LinkedHashMap<String, LongArray>()   // [up, down, samples]
        val byHost = LinkedHashMap<String, LongArray>()
        val all = LongArray(3)

        for (r in rows) {
            val node = byNode.getOrPut(r.chainHead.ifBlank { "DIRECT" }) { LongArray(3) }
            node[0] += r.uploadDelta
            node[1] += r.downloadDelta
            node[2] += 1

            val hostKey = r.host.ifBlank { HOST_DIRECT }
            val host = byHost.getOrPut(hostKey) { LongArray(3) }
            host[0] += r.uploadDelta
            host[1] += r.downloadDelta
            host[2] += 1

            all[0] += r.uploadDelta
            all[1] += r.downloadDelta
            all[2] += 1
        }

        val out = ArrayList<DailyAggregate>(byNode.size + byHost.size + 1)
        for ((k, v) in byNode) {
            out.add(DailyAggregate(dayStart = dayStart, routerId = routerId, dimType = AggDim.NODE, dimValue = k, upload = v[0], download = v[1], samples = v[2].toInt()))
        }
        for ((k, v) in byHost) {
            out.add(DailyAggregate(dayStart = dayStart, routerId = routerId, dimType = AggDim.HOST, dimValue = k, upload = v[0], download = v[1], samples = v[2].toInt()))
        }
        out.add(DailyAggregate(dayStart = dayStart, routerId = routerId, dimType = AggDim.ALL, dimValue = AggDim.ALL_VALUE, upload = all[0], download = all[1], samples = all[2].toInt()))
        return out
    }

    /** 本地时区的当天 0 点 */
    private fun dayStartOf(ts: Long): Long {
        val offset = java.util.TimeZone.getDefault().getOffset(ts).toLong()
        return ((ts + offset) / DAY_MS) * DAY_MS - offset
    }

    companion object {
        private const val TAG = "HistoryRecorder"

        /** 默认保留 30 天 */
        const val DEFAULT_RETENTION_DAYS = 30

        /** 触发清理的概率（每次采样） */
        const val PRUNE_CHANCE = 0.01

        /** 两次清理的最小间隔：6 小时 */
        const val PRUNE_MIN_INTERVAL_MS = 6 * 60 * 60 * 1000L

        const val DAY_MS = 86_400_000L

        /** 域名缺失时的占位 */
        const val HOST_DIRECT = "(IP 直连)"
    }
}

/** /connections 里一条连接的必要字段（只取历史记录用得上的） */
data class RawConnection(
    val id: String,
    val upload: Long,
    val download: Long,
    val host: String,
    val destinationIP: String,
    val rule: String,
    val rulePayload: String,
    val chainHead: String
)

/** [computeDeltas] 的结果：要入库的行 + 计数 */
data class DeltaOutcome(
    val rows: List<ConnectionSample>,
    val newConnections: Int,
    val updatedConnections: Int,
    val dropped: Int,
    val totalUploadDelta: Long,
    val totalDownloadDelta: Long
)

/**
 * 把「本次累计值」和「上次累计值」相减，得到每条连接的增量。
 *
 * 单独抽出来是为了能脱离网络 / 数据库做验证（见交付说明里的验证记录）。
 *
 * @param baseline 上次采样的累计值，会被就地更新（新增当前连接、移除消失的连接）
 */
fun computeDeltas(
    routerId: String,
    sampledAt: Long,
    connections: List<RawConnection>,
    baseline: MutableMap<String, Pair<Long, Long>>
): DeltaOutcome {
    val seen = HashSet<String>(connections.size)
    val rows = ArrayList<ConnectionSample>(connections.size)
    var newConnections = 0
    var updatedConnections = 0
    var totalUp = 0L
    var totalDown = 0L

    for (c in connections) {
        seen.add(c.id)
        val previous = baseline[c.id]
        val upDelta: Long
        val downDelta: Long
        if (previous == null) {
            // 新连接（或 App 重启后的第一条采样）：累计值就是从 0 开始的增量
            upDelta = c.upload.coerceAtLeast(0L)
            downDelta = c.download.coerceAtLeast(0L)
            newConnections++
        } else {
            // 正常情况：当前累计 - 上次累计；内核计数器回绕 / 重置时钳到 0，不写负数
            upDelta = (c.upload - previous.first).coerceAtLeast(0L)
            downDelta = (c.download - previous.second).coerceAtLeast(0L)
            updatedConnections++
        }
        baseline[c.id] = c.upload to c.download

        totalUp += upDelta
        totalDown += downDelta

        rows.add(
            ConnectionSample(
                sampledAt = sampledAt,
                routerId = routerId,
                connectionId = c.id,
                host = c.host,
                destinationIP = c.destinationIP,
                rule = c.rule,
                rulePayload = c.rulePayload,
                chainHead = c.chainHead,
                uploadDelta = upDelta,
                downloadDelta = downDelta
            )
        )
    }

    // 连接消失：从基线里摘掉，避免 map 无限涨
    var dropped = 0
    if (baseline.keys.any { it !in seen }) {
        val iter = baseline.keys.iterator()
        while (iter.hasNext()) {
            if (iter.next() !in seen) {
                iter.remove()
                dropped++
            }
        }
    }

    return DeltaOutcome(rows, newConnections, updatedConnections, dropped, totalUp, totalDown)
}

/** 一次采样的结果 */
data class SampleResult(
    /** 新出现的连接数（含 App 重启后第一批） */
    val newConnections: Int,
    /** 上次采样就存在、这次继续累计的连接数 */
    val updatedConnections: Int,
    /** 本次采样累加的上传字节 */
    val totalUploadDelta: Long,
    /** 本次采样累加的下载字节 */
    val totalDownloadDelta: Long,
    /** 消失的连接数（已从内存基线里移除） */
    val dropped: Int
)

/** 采样失败的错误分类，UI 可以按这个给提示 */
enum class HistoryError {
    /** 没有配置 / 配置不完整 */
    NO_PROFILE,

    /** 网络不通 */
    NETWORK,

    /** 密钥不对（401/403） */
    AUTH,

    /** 非 200 响应 */
    HTTP,

    /** 响应不是预期 JSON */
    PARSE,

    /** 写库失败 */
    DB
}

/** 采样异常。所有失败都归到这里，调用方 catch 一个类型就够。 */
class HistoryException(
    val error: HistoryError,
    override val message: String,
    cause: Throwable? = null
) : Exception(message, cause)
