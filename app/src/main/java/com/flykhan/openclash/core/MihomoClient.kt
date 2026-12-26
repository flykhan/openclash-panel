package com.flykhan.openclash.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * Mihomo / Clash Meta 内核 API 客户端。
 *
 * 对应 OpenClash 的「外部控制」端口（默认 9090），认证用静态 Bearer secret。
 * 这个类把原先跑在 JS 里的所有 API 调用搬到原生侧，
 * 供 QS Tile、常驻通知、小组件这些不进 WebView 的组件复用。
 */
class MihomoClient(
    val host: String,
    val port: String = "9090",
    val secret: String = ""
) {
    private val httpBase = "http://$host:$port"
    private val wsBase = "ws://$host:$port"

    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .pingInterval(20, TimeUnit.SECONDS)
        .build()

    private val jsonType = "application/json; charset=utf-8".toMediaType()

    /**
     * 路径段编码。
     *
     * 不能用 URLEncoder.encode —— 它把空格编成 `+`，那是 query string 的语义；
     * 放在 path segment 里服务器会当成字面加号，mihomo 直接回 404。
     * 节点名普遍带空格（"🇭🇰 香港S01"），所以每个都要换成 %20。
     */
    private fun encodeSegment(raw: String): String =
        java.net.URLEncoder.encode(raw, "UTF-8").replace("+", "%20")

    /**
     * query 参数值编码。
     *
     * 密钥里可能带 `&`、`#`、`+`、空格。不编码的话 `&` 会把 token 截断 ——
     * mihomo 收到的只剩前半截，WS 握手失败，而 onFailure 里只是 `close(t)`，
     * 异常被静默吞掉，表现成「通知栏速度永远是 0 B/s」这种看不出所以然的症状。
     */
    private fun encodeQueryValue(raw: String): String =
        java.net.URLEncoder.encode(raw, "UTF-8")

    private fun buildRequest(
        path: String,
        method: String,
        body: JSONObject?
    ): Request {
        val builder = Request.Builder()
            .url(httpBase + path)
            .header("Authorization", "Bearer $secret")

        when (method) {
            "PUT" -> builder.put((body?.toString() ?: "{}").toRequestBody(jsonType))
            "PATCH" -> builder.patch((body?.toString() ?: "{}").toRequestBody(jsonType))
            "POST" -> builder.post((body?.toString() ?: "{}").toRequestBody(jsonType))
            "DELETE" -> builder.delete()
            else -> builder.get()
        }
        return builder.build()
    }

    private suspend fun execute(
        path: String,
        method: String = "GET",
        body: JSONObject? = null
    ): Pair<Int, String> = withContext(Dispatchers.IO) {
        client.newCall(buildRequest(path, method, body)).execute().use { resp: Response ->
            resp.code to (resp.body?.string() ?: "")
        }
    }

    /** 探活 + 验密钥，返回内核版本号；失败返回 null */
    suspend fun version(): String? {
        return try {
            val (code, text) = execute("/version")
            if (code != 200) null else JSONObject(text).optString("version").ifEmpty { null }
        } catch (e: Exception) {
            null
        }
    }

    /**
     * 拿运行配置，主要用 mode（rule / global / direct）。
     *
     * 为什么选组需要它：mihomo 的 `GLOBAL` 选择器**只在 explicit `global`
     * 模式下参与路由**。`rule` 模式（mihomo 的默认值）下改 `GLOBAL`
     * 不影响任何真实流量，所以「选主策略组」时必须先知道当前模式，
     * 否则会把一个不承载流量的组当成主组 —— 故障自愈会去探它、切它，
     * 通知和小组件会显示它的 `now`，全都不对用户。
     *
     * 失败返回 null。调用方要**保守处理：当成 rule**（见 [GroupPicker]）。
     */
    suspend fun mode(): String? {
        return try {
            val (code, text) = execute("/configs")
            if (code != 200) null else JSONObject(text).optString("mode").ifEmpty { null }
        } catch (e: Exception) {
            null
        }
    }

    /** 列出所有策略组（只保留有 now 且 all 非空的） */
    suspend fun groups(): List<ProxyGroup> {
        return try {
            val (code, text) = execute("/proxies")
            if (code != 200) return emptyList()
            val root = JSONObject(text).optJSONObject("proxies") ?: return emptyList()
            val out = mutableListOf<ProxyGroup>()
            val keys = root.keys()
            while (keys.hasNext()) {
                val name = keys.next()
                val obj = root.optJSONObject(name) ?: continue
                if (!obj.has("now")) continue
                val allArr = obj.optJSONArray("all") ?: continue
                if (allArr.length() == 0) continue
                val all = (0 until allArr.length()).map { allArr.optString(it) }
                out.add(
                    ProxyGroup(
                        name = name,
                        type = obj.optString("type"),
                        now = obj.optString("now"),
                        all = all
                    )
                )
            }
            out
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** 切换策略组里的节点，成功返回 true */
    suspend fun switchNode(group: String, node: String): Boolean {
        return try {
            val encoded = encodeSegment(group)
            val (code, _) = execute(
                "/proxies/$encoded",
                "PUT",
                JSONObject().put("name", node)
            )
            code == 204 || code == 200
        } catch (e: Exception) {
            false
        }
    }

    /** 测单个节点延迟，返回毫秒；失败返回 null */
    suspend fun delay(node: String, timeoutMs: Int = 5000): Int? {
        return try {
            val encoded = encodeSegment(node)
            val path = "/proxies/$encoded/delay?url=" +
                "http%3A%2F%2Fwww.gstatic.com%2Fgenerate_204&timeout=$timeoutMs"
            val (code, text) = execute(path)
            if (code != 200) return null
            val d = JSONObject(text).optInt("delay", -1)
            if (d > 0) d else null
        } catch (e: Exception) {
            null
        }
    }

    /** 断开全部连接 */
    suspend fun closeAllConnections(): Boolean {
        return try {
            val (code, _) = execute("/connections", "DELETE")
            code == 204 || code == 200
        } catch (e: Exception) {
            false
        }
    }

    /** 实时流量流，每条约 {up, down} 字节/秒 */
    fun trafficFlow(): Flow<Traffic> = callbackFlow {
        val ws = client.newWebSocket(
            Request.Builder()
                .url("$wsBase/traffic?token=" + encodeQueryValue(secret))
                .build(),
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    try {
                        val o = JSONObject(text)
                        trySend(Traffic(o.optLong("up"), o.optLong("down")))
                    } catch (_: Exception) {
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    close(t)
                }
            }
        )
        awaitClose { ws.close(1000, null) }
    }

    /** 实时日志流 */
    fun logFlow(level: String = "info"): Flow<LogEntry> = callbackFlow {
        val ws = client.newWebSocket(
            Request.Builder()
                // level 是内部枚举（debug/info/warning/error），不含特殊字符；
                // secret 是用户填的，必须编码
                .url("$wsBase/logs?level=$level&token=" + encodeQueryValue(secret))
                .build(),
            object : WebSocketListener() {
                override fun onMessage(webSocket: WebSocket, text: String) {
                    try {
                        val o = JSONObject(text)
                        trySend(LogEntry(o.optString("type"), o.optString("payload")))
                    } catch (_: Exception) {
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    close(t)
                }
            }
        )
        awaitClose { ws.close(1000, null) }
    }

    fun close() {
        client.dispatcher.executorService.shutdown()
        client.connectionPool.evictAll()
    }
}

data class ProxyGroup(
    val name: String,
    val type: String,
    val now: String,
    val all: List<String>
)

data class Traffic(val up: Long, val down: Long)

data class LogEntry(val type: String, val payload: String)
