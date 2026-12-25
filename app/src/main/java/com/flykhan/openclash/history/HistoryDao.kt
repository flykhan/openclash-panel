package com.flykhan.openclash.history

/**
 * 流量历史的增删查。
 *
 * 刻意写成「只有 SQL、不碰连接」的接口，实现是 [HistoryDatabase] 里的 [android.database.sqlite.SQLiteOpenHelper]。
 * 以后要换 Room 的话，这张接口基本可以原样照抄成 `@Dao` 接口。
 *
 * 所有方法都可能抛 [android.database.SQLException]；调用方（[HistoryRecorder] / [HistoryQueries]）自己兜底。
 */
interface HistoryDao {

    /* ---------- 写 ---------- */

    /** 批量插入采样，返回实际插入行数 */
    fun insertSamples(rows: List<ConnectionSample>): Int

    /** 读写日聚合：按 (dayStart, routerId, dimType, dimValue) 做累加（存在则 +=，不存在则插入） */
    fun upsertAggregates(rows: List<DailyAggregate>)

    /** 删除 `sampledAt < before` 的采样，返回删掉的行数 */
    fun deleteSamplesBefore(before: Long): Int

    /** 删除 `dayStart < before` 的日聚合，返回删掉的行数 */
    fun deleteAggregatesBefore(before: Long): Int

    /** 采样表总行数，排查用 */
    fun countSamples(): Int

    /* ---------- 读：明细 ---------- */

    /** 时间范围内的采样，按时间升序 */
    fun samplesBetween(routerId: String, since: Long, until: Long): List<ConnectionSample>

    /* ---------- 读：聚合 ---------- */

    /** 按节点聚合。`samples` 是采样条数，不是连接数。 */
    fun trafficByNode(routerId: String, since: Long, until: Long): List<NodeTraffic>

    /** 按域名聚合，已按总流量倒序，取前 [limit] 条 */
    fun trafficByHost(routerId: String, since: Long, until: Long, limit: Int): List<HostTraffic>

    /** 按天聚合，用于画趋势图；`sampledAt` 用本地时区切天 */
    fun trafficByDay(routerId: String, since: Long): List<DayTraffic>

    /** 某天的上/下行总量（本地时区切天） */
    fun totalForDay(routerId: String, dayStart: Long, dayEnd: Long): Pair<Long, Long>

    /** 最早的采样时间；没数据返回 null */
    fun earliestSample(): Long?

    /** 最晚的采样时间；没数据返回 null */
    fun latestSample(): Long?
}
