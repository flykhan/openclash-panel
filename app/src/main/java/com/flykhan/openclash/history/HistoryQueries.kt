package com.flykhan.openclash.history

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 给 UI 用的查询封装。
 *
 * 两种入口，按手上有什么挑一个：
 *  - [HistoryQueries]：传 [HistoryDatabase]（已经持有 db 的页面 / ViewModel）
 *  - [HistoryQueriesFor]：传 [Context]（随手调用，内部自己拿单例）
 *
 * 所有方法都在 IO 线程池上跑，调用方直接从主线程协程调就行。
 */

/** 按节点聚合的流量 */
data class NodeTraffic(
    /** 节点名，直连是 `DIRECT` */
    val node: String,
    val upload: Long,
    val download: Long,
    /** 这个节点被采样到的次数（≈ 活跃连接·采样数），不是连接数 */
    val samples: Int
) {
    val total: Long get() = upload + download
}

/** 按域名聚合的流量 */
data class HostTraffic(
    val host: String,
    val upload: Long,
    val download: Long,
    val samples: Int
) {
    val total: Long get() = upload + download
}

/** 按天聚合的流量 */
data class DayTraffic(
    /** 当天 0 点的时间戳（本地时区，毫秒） */
    val dayStart: Long,
    val upload: Long,
    val download: Long
) {
    val total: Long get() = upload + download
}

/** 传 db 的查询入口 */
object HistoryQueries {

    /** 按节点聚合的流量（指定时间范围，[since] 含、[until] 不含），已按总流量倒序 */
    suspend fun byNode(db: HistoryDatabase, routerId: String, since: Long, until: Long): List<NodeTraffic> =
        withContext(Dispatchers.IO) { db.dao().trafficByNode(routerId, since, until) }

    /** 按域名聚合的流量 Top N，已按总流量倒序；空域名归到 `(IP 直连)` */
    suspend fun byHost(
        db: HistoryDatabase,
        routerId: String,
        since: Long,
        until: Long,
        limit: Int = 20
    ): List<HostTraffic> = withContext(Dispatchers.IO) { db.dao().trafficByHost(routerId, since, until, limit) }

    /** 按天聚合的总量（画趋势图用），返回最近 [days] 天、按天升序 */
    suspend fun byDay(db: HistoryDatabase, routerId: String, days: Int): List<DayTraffic> {
        val n = if (days <= 0) 1 else days
        val since = dayStartOf(System.currentTimeMillis()) - (n - 1) * DAY_MS
        return withContext(Dispatchers.IO) { db.dao().trafficByDay(routerId, since) }
    }

    /** 某天的总流量（[s] 含、[e] 不含） */
    suspend fun totalForDay(db: HistoryDatabase, routerId: String, dayStart: Long): Pair<Long, Long> {
        val dayEnd = dayStart + DAY_MS
        return withContext(Dispatchers.IO) { db.dao().totalForDay(routerId, dayStart, dayEnd) }
    }

    /** 最早的采样时间（用来判断有多少天数据）；没数据返回 null */
    suspend fun earliestSample(db: HistoryDatabase): Long? =
        withContext(Dispatchers.IO) { db.dao().earliestSample() }

    /** 最晚的采样时间；没数据返回 null */
    suspend fun latestSample(db: HistoryDatabase): Long? =
        withContext(Dispatchers.IO) { db.dao().latestSample() }

    /** 有数据的天数（含今天），0 表示还没有任何采样 */
    suspend fun daysWithData(db: HistoryDatabase): Int {
        val earliest = earliestSample(db) ?: return 0
        val firstDay = dayStartOf(earliest)
        val today = dayStartOf(System.currentTimeMillis())
        return ((today - firstDay) / DAY_MS).toInt() + 1
    }

    /** 原始采样明细，排查「数字对不上」时用 */
    suspend fun samples(db: HistoryDatabase, routerId: String, since: Long, until: Long): List<ConnectionSample> =
        withContext(Dispatchers.IO) { db.dao().samplesBetween(routerId, since, until) }
}

/** 传 Context 的查询入口，内部自己拿 [HistoryDatabase] 单例 */
object HistoryQueriesFor {

    suspend fun byNode(context: Context, routerId: String, since: Long, until: Long): List<NodeTraffic> =
        HistoryQueries.byNode(HistoryDatabase.get(context), routerId, since, until)

    suspend fun byHost(
        context: Context,
        routerId: String,
        since: Long,
        until: Long,
        limit: Int = 20
    ): List<HostTraffic> = HistoryQueries.byHost(HistoryDatabase.get(context), routerId, since, until, limit)

    suspend fun byDay(context: Context, routerId: String, days: Int): List<DayTraffic> =
        HistoryQueries.byDay(HistoryDatabase.get(context), routerId, days)

    suspend fun totalForDay(context: Context, routerId: String, dayStart: Long): Pair<Long, Long> =
        HistoryQueries.totalForDay(HistoryDatabase.get(context), routerId, dayStart)

    suspend fun earliestSample(context: Context): Long? =
        HistoryQueries.earliestSample(HistoryDatabase.get(context))

    suspend fun latestSample(context: Context): Long? =
        HistoryQueries.latestSample(HistoryDatabase.get(context))

    suspend fun daysWithData(context: Context): Int =
        HistoryQueries.daysWithData(HistoryDatabase.get(context))

    suspend fun samples(context: Context, routerId: String, since: Long, until: Long): List<ConnectionSample> =
        HistoryQueries.samples(HistoryDatabase.get(context), routerId, since, until)
}

/* ---------------- 时间工具 ---------------- */

const val DAY_MS: Long = 86_400_000L

/** 本地时区某天的 0 点 */
fun dayStartOf(ts: Long): Long {
    val offset = java.util.TimeZone.getDefault().getOffset(ts).toLong()
    return ((ts + offset) / DAY_MS) * DAY_MS - offset
}

/** 本地时区「今天 0 点」 */
fun todayStart(): Long = dayStartOf(System.currentTimeMillis())

/** 本地时区「N 天前 0 点」，N=0 就是今天 */
fun daysAgoStart(days: Int): Long = todayStart() - days * DAY_MS
