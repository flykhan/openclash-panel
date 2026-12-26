package com.flykhan.openclash.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Mihomo / Clash Meta 后端的 [ProxyProvider] 实现。
 *
 * 已有的能力（版本、策略组、切节点、延迟、断连、流量流、日志流）全部转给内部的
 * [MihomoClient] —— 那个类被 Tile、通知、小组件、历史采样直接引用，签名不能动，
 * 所以这里只做组合，不搬代码。
 *
 * 新增的 [connections] / [rules] 走一个独立的 OkHttp 实例：
 * [MihomoClient] 的 `execute()` 是 private 的，而它的构造签名又必须保持不变，
 * 为了两个只读接口去改它不划算，就在这里自己打。代价是多一个连接池（可忽略）。
 *
 * 线程安全：[MihomoClient] 和这里的 OkHttpClient 都是线程安全的，provider 可被多处共享。
 */
class MihomoProvider(
    private val host: String,
    private val port: String = "9090",
    private val secret: String = ""
) : ProxyProvider, ConnectionSnapshotProvider {

    private val client = MihomoClient(host, port, secret)

    private val httpBase = "http://$host:$port"

    private val rawHttp: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .build()

    override val backend: BackendType = BackendType.MIHOMO

    /** mihomo 的 RESTful API 覆盖全部能力，全开 */
    override val capabilities: ProviderCapabilities = ProviderCapabilities(
        closeOneConnection = true
    )

    /* ---------------- 转给 MihomoClient 的部分 ---------------- */

    override suspend fun version(): String? = client.version()

    override suspend fun groups(): List<ProxyGroup> = client.groups()

    override suspend fun switchNode(group: String, node: String): Boolean =
        client.switchNode(group, node)

    override suspend fun delay(node: String, timeoutMs: Int): Int? =
        client.delay(node, timeoutMs)

    override suspend fun closeAllConnections(): Boolean = client.closeAllConnections()

    /** mihomo 从 v1.18 起支持 DELETE /connections/{id} */
    override suspend fun closeConnection(id: String): Boolean = runCatching {
        val encoded = java.net.URLEncoder.encode(id, "UTF-8").replace("+", "%20")
        withContext(Dispatchers.IO) {
            val req = okhttp3.Request.Builder()
                .url("$httpBase/connections/$encoded")
                .header("Authorization", "Bearer $secret")
                .delete()
                .build()
            rawHttp.newCall(req).execute().use { it.code == 204 || it.code == 200 }
        }
    }.getOrDefault(false)

    override fun trafficFlow(): Flow<Traffic> = client.trafficFlow()

    override fun logFlow(level: String): Flow<LogEntry> = client.logFlow(level)

    override fun close() {
        client.close()
        rawHttp.dispatcher.executorService.shutdown()
        rawHttp.connectionPool.evictAll()
    }

    /* ---------------- 新增：连接列表 / 规则列表 ---------------- */

    /**
     * `GET /connections` → [ConnectionInfo] 列表。
     *
     * 由 [connectionSnapshot] 派生，只打一次网络请求（全局累计流量顺手丢掉）。
     *
     * mihomo 返回 `{downloadTotal, uploadTotal, connections: [...]}`，我们只取 `connections`。
     * 单条连接的形状：
     * ```
     * { id, metadata: { host, destinationIP, destinationPort, network, type, start, ... },
     *   rule, rulePayload, chains: [...], upload, download, start }
     * ```
     * 字段位置在不同版本/分支之间有漂移（`start` / `rule` / `type` 有时在 metadata 里，
     * 有时在顶层；老 page-net.js 就是这么兼容的），所以两处都读，顶层优先。
     * 解析是「宽容」的：任何一条缺字段就填空串/空列表，不因为个别连接格式异常而整体失败。
     * 拉取失败或解析失败统一返回空列表（接口契约：失败给空值，不抛异常）。
     */
    override suspend fun connections(): List<ConnectionInfo> {
        return connectionSnapshot().connections
    }

    /**
     * 同上，但把响应顶层的 `downloadTotal` / `uploadTotal` 一起带出来
     * （mihomo 的「本机累计下载/上传」，前端状态页要用）。
     *
     * 拉取失败时返回空快照（总数 0），不抛异常。
     */
    override suspend fun connectionSnapshot(): ConnectionSnapshot {
        val empty = ConnectionSnapshot(emptyList(), 0L, 0L)
        val root = getJsonObject("/connections") ?: return empty
        val arr = root.optJSONArray("connections") ?: return empty
        val out = ArrayList<ConnectionInfo>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val meta = o.optJSONObject("metadata")
            out.add(
                ConnectionInfo(
                    id = o.optString("id").ifBlank { i.toString() },
                    host = meta?.optString("host").orEmpty(),
                    destinationIP = meta?.optString("destinationIP").orEmpty(),
                    destinationPort = meta?.optString("destinationPort").orEmpty(),
                    network = meta?.optString("network").orEmpty(),
                    type = o.optString("type").ifEmpty { meta?.optString("type").orEmpty() },
                    rule = o.optString("rule").ifEmpty { meta?.optString("rule").orEmpty() },
                    rulePayload = o.optString("rulePayload")
                        .ifEmpty { meta?.optString("rulePayload").orEmpty() },
                    chains = o.optJSONArray("chains").toStringList(),
                    upload = o.optLong("upload", 0L),
                    download = o.optLong("download", 0L),
                    start = o.optString("start").ifEmpty { meta?.optString("start").orEmpty() }
                )
            )
        }
        return ConnectionSnapshot(
            connections = out,
            uploadTotal = root.optLong("uploadTotal", 0L),
            downloadTotal = root.optLong("downloadTotal", 0L)
        )
    }

    /**
     * `GET /rules` → [RuleEntry] 列表。
     *
     * mihomo 返回 `{rules: [{type, payload, proxy, size}]}`，`size` 前端用不上，丢掉。
     * 规则条数通常几百条，这里不做分页，一次全给。
     */
    override suspend fun rules(): List<RuleEntry> {
        val root = getJsonObject("/rules") ?: return emptyList()
        val arr = root.optJSONArray("rules") ?: return emptyList()
        val out = ArrayList<RuleEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out.add(
                RuleEntry(
                    type = o.optString("type"),
                    payload = o.optString("payload"),
                    // 有的后端把出口节点叫 target（老 page-net.js 两个都读）
                    proxy = o.optString("proxy").ifEmpty { o.optString("target") }
                )
            )
        }
        return out
    }

    /* ---------------- 内部 ---------------- */

    /** 打一个 GET 并解析成 JSONObject；非 200 / 网络异常 / 不是 JSON 都返回 null */
    private suspend fun getJsonObject(path: String): JSONObject? = withContext(Dispatchers.IO) {
        runCatching {
            val request = Request.Builder()
                .url(httpBase + path)
                .header("Authorization", "Bearer $secret")
                .get()
                .build()
            rawHttp.newCall(request).execute().use { resp ->
                if (resp.code != 200) null
                else resp.body?.string()?.let { JSONObject(it) }
            }
        }.getOrNull()
    }
}

/** JSONArray → List<String>，null 或空数组都给空列表 */
private fun JSONArray?.toStringList(): List<String> {
    if (this == null) return emptyList()
    return (0 until length()).map { optString(it) }
}
