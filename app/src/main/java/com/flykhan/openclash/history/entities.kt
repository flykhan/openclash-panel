package com.flykhan.openclash.history

/**
 * 流量历史记录的数据结构。
 *
 * 两条表：
 *  - [ConnectionSample]：原始采样，一次采样一条连接一行，所有聚合查询都从它算。
 *  - [DailyAggregate]：按天预聚合的汇总，给趋势图做缓存用（可选，[HistoryRecorder] 顺手写）。
 *
 * 时间戳统一用 `System.currentTimeMillis()`（毫秒），按天分组时在 SQL 里换算到本地时区。
 */

/** 一条连接的一次采样。表名 `samples`。 */
data class ConnectionSample(
    /** 自增主键，插入时留 0 */
    val id: Long = 0,
    /** 采样时间戳（毫秒） */
    val sampledAt: Long,
    /** 哪台路由器（RouterProfile.id） */
    val routerId: String,
    /** 连接 ID，对应 mihomo `/connections` 的 `connections[].id` */
    val connectionId: String,
    /** 域名，可能为空（纯 IP 连接、或客户端没给 SNI） */
    val host: String,
    /** 目标 IP */
    val destinationIP: String,
    /** 命中的规则类型，如 `DOMAIN-SUFFIX` / `MATCH` / `GEOIP` */
    val rule: String,
    /** 规则内容，如 `google.com` */
    val rulePayload: String,
    /** `chains[0]`，实际走的节点名；直连为 `DIRECT` */
    val chainHead: String,
    /** 相对上次采样的上传增量（字节） */
    val uploadDelta: Long,
    /** 相对上次采样的下载增量（字节） */
    val downloadDelta: Long
) {
    /** 这条采样的总流量（上 + 下），聚合时常用 */
    val total: Long get() = uploadDelta + downloadDelta
}

/**
 * 按天预聚合的一行。表名 `daily_aggregate`。
 *
 * 维度是（路由器 × 天 × 维度类型 × 维度值）：
 * `dimType = "node"` 时 `dimValue` 是节点名，`"host"` 时是域名，`"all"` 时是 `"*"`（当天总量）。
 */
data class DailyAggregate(
    val id: Long = 0,
    /** 当天 0 点的时间戳（毫秒，本地时区） */
    val dayStart: Long,
    val routerId: String,
    /** `node` / `host` / `all` */
    val dimType: String,
    /** 节点名 / 域名 / `*` */
    val dimValue: String,
    val upload: Long,
    val download: Long,
    /** 这一格里有多少条采样（不是连接数） */
    val samples: Int
)

/** 维度类型常量，避免散落的字符串 */
object AggDim {
    const val NODE = "node"
    const val HOST = "host"
    const val ALL = "all"
    const val ALL_VALUE = "*"
}
