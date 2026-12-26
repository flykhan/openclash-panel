package com.flykhan.openclash.core

import com.flykhan.openclash.SecureStore
import kotlinx.coroutines.flow.Flow

/**
 * 代理后端类型。
 *
 * 存在 [SecureStore.RouterProfile.backend] 里，用 [id] 做持久化键（不要改已有的 id，
 * 改了等于让老用户的配置全部退回默认后端）。
 */
enum class BackendType(val id: String, val displayName: String) {
    MIHOMO("mihomo", "Mihomo / Clash Meta"),

    /** 预留，本期不实现 */
    SINGBOX("singbox", "sing-box"),

    /** 预留，本期不实现 */
    ADGUARD("adguard", "AdGuard Home");

    companion object {
        /** 认不出的 id 一律退回 [MIHOMO]，保证老配置（没有 backend 字段）行为不变 */
        fun fromId(id: String?): BackendType =
            entries.firstOrNull { it.id == id } ?: MIHOMO
    }
}

/**
 * 后端能力位。
 *
 * 前端（assets/web）按这个决定显示/隐藏某个功能，而不是自己判断「我现在连的是谁」。
 * 新增后端时，没实现的能力置 false，前端自然就把它藏起来，不用改前端代码。
 */
data class ProviderCapabilities(
    val groups: Boolean = true,          // 列策略组
    val switchNode: Boolean = true,      // 切节点
    val delay: Boolean = true,           // 测延迟
    val connections: Boolean = true,     // 连接列表
    val rules: Boolean = true,           // 规则列表
    val traffic: Boolean = true,         // 实时流量
    val logs: Boolean = true,            // 实时日志
    val closeConnections: Boolean = true,
    val closeOneConnection: Boolean = false // 断开单个连接
)

/**
 * 一条连接。
 *
 * 字段全部是 String（端口也是），因为各后端返回的类型不一致：
 * mihomo 的 `metadata.destinationPort` 是字符串，别的后端可能是数字。
 * 统一成 String 之后前端不用管类型，直接显示。
 */
data class ConnectionInfo(
    val id: String,
    val host: String,
    val destinationIP: String,
    val destinationPort: String,
    val network: String,
    val type: String,
    val rule: String,
    val rulePayload: String,
    val chains: List<String>,
    val upload: Long,
    val download: Long,
    val start: String
)

/** 一条分流规则 */
data class RuleEntry(val type: String, val payload: String, val proxy: String)

/**
 * 一次连接查询的完整结果。
 *
 * 为什么不并进 [ProxyProvider.connections]：mihomo 的 `/connections` 响应自带
 * `downloadTotal` / `uploadTotal`（本机累计流量），但别的后端未必给得出这两个数。
 * 塞进统一接口等于逼每个后端编一个值；做成可选扩展（[ConnectionSnapshotProvider]），
 * 谁有谁实现，没有的后端走 [ProxyProvider.connections] 那条路就行。
 */
data class ConnectionSnapshot(
    val connections: List<ConnectionInfo>,
    val uploadTotal: Long,
    val downloadTotal: Long
)

/**
 * 代理后端的统一抽象。
 *
 * 设计取舍：
 *  - 返回值全部是「失败就给空值」而不是抛异常。调用方（Tile、通知、小组件、JS 桥）
 *    拿不到数据时只想显示「未知」，不想为每个后端写一遍 try/catch。
 *  - [version] 兼做探活：能拿到版本号就说明地址、端口、密钥三样都对。
 *  - 流式能力（[trafficFlow] / [logFlow]）用 Flow 而不是回调，
 *    原生侧可以直接 collect，桥接层也能用 `flow.collect { ... }` 转发。
 */
interface ProxyProvider {
    val backend: BackendType
    val capabilities: ProviderCapabilities

    /** 探活 + 版本号，失败返回 null */
    suspend fun version(): String?

    /** 策略组列表 */
    suspend fun groups(): List<ProxyGroup>

    /** 切节点 */
    suspend fun switchNode(group: String, node: String): Boolean

    /** 测延迟，返回毫秒；失败返回 null */
    suspend fun delay(node: String, timeoutMs: Int = 5000): Int?

    /** 当前连接 */
    suspend fun connections(): List<ConnectionInfo>

    /** 规则列表 */
    suspend fun rules(): List<RuleEntry>

    /** 断开全部连接 */
    suspend fun closeAllConnections(): Boolean
    /** 断开单条连接；后端不支持时返回 false */
    suspend fun closeConnection(id: String): Boolean = false

    /** 实时流量流 */
    fun trafficFlow(): Flow<Traffic>

    /** 实时日志流 */
    fun logFlow(level: String = "info"): Flow<LogEntry>

    /** 释放资源 */
    fun close()
}

/**
 * 可选扩展：能一次给出「连接列表 + 全局累计流量」的后端实现这个接口。
 *
 * 桥接层用法（拿不到就退回普通接口）：
 * ```
 * val snap = (provider as? ConnectionSnapshotProvider)?.connectionSnapshot()
 * val list = snap?.connections ?: provider.connections()
 * ```
 * 实现方保证 [connectionSnapshot] 只打一次网络请求，且 [ProxyProvider.connections]
 * 由它派生 —— 这样「只要列表」的调用方不会多花一次请求。
 */
interface ConnectionSnapshotProvider {
    suspend fun connectionSnapshot(): ConnectionSnapshot
}

/**
 * 按 [BackendType] 创建 provider。
 *
 * 只实现 MIHOMO。其余后端**直接抛异常**，不返回一个「能力位全 false 的假 provider」——
 * 后者会让调用方以为后端可用，然后每个接口都拿到空数据，排查起来非常痛苦。
 * 调用方（[AppConfigStore]）统一 try/catch 后降级成 null，表示「这个后端当前不可用」。
 */
object ProviderFactory {

    /** @throws UnsupportedOperationException 该后端本期未实现 */
    fun create(type: BackendType, host: String, port: String, secret: String): ProxyProvider =
        when (type) {
            BackendType.MIHOMO -> MihomoProvider(host, port, secret)
            BackendType.SINGBOX, BackendType.ADGUARD ->
                throw UnsupportedOperationException("该后端尚未实现：${type.displayName}")
        }

    /** 按 profile 里存的 backend 创建。 */
    fun create(profile: SecureStore.RouterProfile): ProxyProvider =
        create(BackendType.fromId(profile.backend), profile.host, profile.port, profile.apiSecret)
}
