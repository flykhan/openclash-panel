package com.flykhan.openclash.history

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.io.File

/**
 * 流量历史库。
 *
 * 为什么不是 Room：见 `HistoryDao` 的注释和本次交付说明。这里用 [SQLiteOpenHelper] 手写，
 * 不引入 kapt/ksp 插件，构建链路和项目现有的「AGP 9 内置 Kotlin」完全兼容。
 *
 * 用法：
 * ```
 * val db = HistoryDatabase.get(context)     // 进程内单例
 * val dao = db.dao()
 * ```
 */
class HistoryDatabase internal constructor(
    private val appContext: Context,
    internal val helper: Helper
) {

    /** 临时调试用：DAO 内部的执行轨迹（设备上看不到 logcat 时用） */
    internal object DebugTrace {
        private val buf = StringBuilder()
        @Synchronized fun add(s: String) { buf.append(s).append('\n') }
        @Synchronized fun dump(): String = buf.toString()
        @Synchronized fun clear() { buf.setLength(0) }
    }

    /** 拿 DAO。所有方法都自带 `Dispatchers.IO` 的调用方约束（见 [HistoryRecorder]）。 */
    fun dao(): HistoryDao = Dao(helper)

    /** 库文件（含 -wal / -shm）占用的磁盘字节数，排查「记录会不会把存储撑爆」用。 */
    fun sizeBytes(): Long {
        val base: File = appContext.getDatabasePath(helper.databaseName ?: DB_NAME)
        var total = base.length()
        total += File(base.path + "-wal").length()
        total += File(base.path + "-shm").length()
        return total
    }

    /** 关闭并清空单例，测试 / 退出登录时用 */
    fun close() {
        helper.close()
        synchronized(LOCK) {
            if (instance?.helper === helper) instance = null
        }
    }

    companion object {
        const val DB_NAME = "history.db"
        const val DB_VERSION = 1

        private val LOCK = Any()

        @Volatile
        private var instance: HistoryDatabase? = null

        /** 进程内单例；首次调用会建库建表。 */
        fun get(context: Context): HistoryDatabase {
            instance?.let { return it }
            return synchronized(LOCK) {
                instance ?: HistoryDatabase(context.applicationContext, Helper(context.applicationContext))
                    .also { instance = it }
            }
        }

        /**
         * 指定库文件名单独开一个实例（不进单例缓存）。
         * 给测试用：可以建 `history_verify.db` 这种临时库，不碰正式的 `history.db`。
         */
        fun create(context: Context, name: String): HistoryDatabase =
            HistoryDatabase(context.applicationContext, Helper(context.applicationContext, name))
    }

    /* ---------------- SQLiteOpenHelper ---------------- */

    internal class Helper(context: Context, name: String = DB_NAME) :
        SQLiteOpenHelper(context, name, null, DB_VERSION) {

        override fun onConfigure(db: SQLiteDatabase) {
            // 外键暂时没用上，但先打开，以后加约束不至于改行为
            db.setForeignKeyConstraintsEnabled(true)
        }

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS samples (
                    id             INTEGER PRIMARY KEY AUTOINCREMENT,
                    sampledAt      INTEGER NOT NULL,
                    routerId       TEXT    NOT NULL,
                    connectionId   TEXT    NOT NULL,
                    host           TEXT    NOT NULL DEFAULT '',
                    destinationIP  TEXT    NOT NULL DEFAULT '',
                    rule           TEXT    NOT NULL DEFAULT '',
                    rulePayload    TEXT    NOT NULL DEFAULT '',
                    chainHead      TEXT    NOT NULL DEFAULT '',
                    uploadDelta    INTEGER NOT NULL DEFAULT 0,
                    downloadDelta  INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_samples_time ON samples (sampledAt)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_samples_router ON samples (routerId, sampledAt)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_samples_host ON samples (host)")
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_samples_chain ON samples (chainHead)")

            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS daily_aggregate (
                    id         INTEGER PRIMARY KEY AUTOINCREMENT,
                    dayStart   INTEGER NOT NULL,
                    routerId   TEXT    NOT NULL,
                    dimType    TEXT    NOT NULL,
                    dimValue   TEXT    NOT NULL,
                    upload     INTEGER NOT NULL DEFAULT 0,
                    download   INTEGER NOT NULL DEFAULT 0,
                    samples    INTEGER NOT NULL DEFAULT 0
                )
                """.trimIndent()
            )
            db.execSQL(
                "CREATE UNIQUE INDEX IF NOT EXISTS idx_daily_unique " +
                    "ON daily_aggregate (dayStart, routerId, dimType, dimValue)"
            )
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            // v1 是第一版；以后加字段就在这里按 oldVersion 逐段迁移，别 drop。
            if (oldVersion < 1) onCreate(db)
        }
    }

    /* ---------------- DAO 实现 ---------------- */

    private class Dao(private val helper: Helper) : HistoryDao {

        override fun insertSamples(rows: List<ConnectionSample>): Int {
            if (rows.isEmpty()) return 0
            val db = helper.writableDatabase
            var inserted = 0
            db.beginTransaction()
            try {
                for (r in rows) {
                    DebugTrace.add(">> r=$r")
                    val cv = ContentValues()
                    cv.put("sampledAt", r.sampledAt)
                    cv.put("routerId", r.routerId)
                    cv.put("connectionId", r.connectionId)
                    cv.put("host", r.host)
                    cv.put("destinationIP", r.destinationIP)
                    cv.put("rule", r.rule)
                    cv.put("rulePayload", r.rulePayload)
                    cv.put("chainHead", r.chainHead)
                    cv.put("uploadDelta", r.uploadDelta)
                    cv.put("downloadDelta", r.downloadDelta)
                    // 用 insertOrThrow：主键冲突说明逻辑有 bug，不该静默吞掉
                    db.insertOrThrow("samples", null, cv)
                    inserted++
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
            return inserted
        }

        override fun upsertAggregates(rows: List<DailyAggregate>) {
            if (rows.isEmpty()) return
            val db = helper.writableDatabase
            db.beginTransaction()
            try {
                for (r in rows) {
                    val cv = ContentValues()
                    cv.put("dayStart", r.dayStart)
                    cv.put("routerId", r.routerId)
                    cv.put("dimType", r.dimType)
                    cv.put("dimValue", r.dimValue)
                    cv.put("upload", r.upload)
                    cv.put("download", r.download)
                    cv.put("samples", r.samples)
                    db.insertWithOnConflict("daily_aggregate", null, cv, SQLiteDatabase.CONFLICT_IGNORE)
                    DebugTrace.add("   inserted cv=$cv")
                    val dbg1 = db.rawQuery(
                        "SELECT id, upload, download, samples FROM daily_aggregate WHERE dayStart=? AND routerId=? AND dimType=? AND dimValue=?",
                        arrayOf(r.dayStart.toString(), r.routerId, r.dimType, r.dimValue)
                    ).use { c -> buildString { while (c.moveToNext()) append("[").append(c.getLong(0)).append(",").append(c.getLong(1)).append(",").append(c.getLong(2)).append(",").append(c.getInt(3)).append("]") } }
                    // 已存在就累加（SQLite 3.24+ 的 upsert 语法在 Android 26 上不可用，所以手写 UPDATE）
                    db.execSQL(
                        """
                        UPDATE daily_aggregate
                           SET upload   = upload   + ?,
                               download = download + ?,
                               samples  = samples  + ?
                         WHERE dayStart = ? AND routerId = ? AND dimType = ? AND dimValue = ?
                        """.trimIndent(),
                        arrayOf(
                            r.upload, r.download, r.samples,
                            r.dayStart, r.routerId, r.dimType, r.dimValue
                        )
                    )
                    val dbg2 = db.rawQuery(
                        "SELECT id, upload, download, samples FROM daily_aggregate WHERE dayStart=? AND routerId=? AND dimType=? AND dimValue=?",
                        arrayOf(r.dayStart.toString(), r.routerId, r.dimType, r.dimValue)
                    ).use { c -> buildString { while (c.moveToNext()) append("[").append(c.getLong(0)).append(",").append(c.getLong(1)).append(",").append(c.getLong(2)).append(",").append(c.getInt(3)).append("]") } }
                    DebugTrace.add("dim=${r.dimType}/${r.dimValue} in=${r.upload},${r.download},${r.samples} afterInsert=$dbg1 afterUpdate=$dbg2")
                }
                db.setTransactionSuccessful()
            } finally {
                db.endTransaction()
            }
        }

        override fun deleteSamplesBefore(before: Long): Int =
            helper.writableDatabase.delete("samples", "sampledAt < ?", arrayOf(before.toString()))

        override fun deleteAggregatesBefore(before: Long): Int =
            helper.writableDatabase.delete("daily_aggregate", "dayStart < ?", arrayOf(before.toString()))

        override fun countSamples(): Int =
            helper.readableDatabase.rawQuery("SELECT COUNT(*) FROM samples", null).use { c ->
                if (c.moveToFirst()) c.getLong(0).toInt() else 0
            }

        override fun samplesBetween(routerId: String, since: Long, until: Long): List<ConnectionSample> =
            helper.readableDatabase.rawQuery(
                """
                SELECT id, sampledAt, routerId, connectionId, host, destinationIP,
                       rule, rulePayload, chainHead, uploadDelta, downloadDelta
                  FROM samples
                 WHERE routerId = ? AND sampledAt >= ? AND sampledAt < ?
                 ORDER BY sampledAt ASC
                """.trimIndent(),
                arrayOf(routerId, since.toString(), until.toString())
            ).use { c ->
                val out = ArrayList<ConnectionSample>(c.count)
                while (c.moveToNext()) out.add(c.toSample())
                out
            }

        override fun trafficByNode(routerId: String, since: Long, until: Long): List<NodeTraffic> =
            helper.readableDatabase.rawQuery(
                """
                SELECT chainHead,
                       SUM(uploadDelta)   AS up,
                       SUM(downloadDelta) AS down,
                       COUNT(*)           AS n
                  FROM samples
                 WHERE routerId = ? AND sampledAt >= ? AND sampledAt < ?
                 GROUP BY chainHead
                 ORDER BY (COALESCE(SUM(uploadDelta), 0) + COALESCE(SUM(downloadDelta), 0)) DESC
                """.trimIndent(),
                arrayOf(routerId, since.toString(), until.toString())
            ).use { c ->
                val out = ArrayList<NodeTraffic>(c.count)
                while (c.moveToNext()) {
                    out.add(
                        NodeTraffic(
                            node = c.getString(0) ?: "",
                            upload = c.getLong(1),
                            download = c.getLong(2),
                            samples = c.getInt(3)
                        )
                    )
                }
                out
            }

        override fun trafficByHost(routerId: String, since: Long, until: Long, limit: Int): List<HostTraffic> {
            // 域名空的归到「(IP 直连)」，不然 Top N 会被一堆空字符串占掉
            val safeLimit = if (limit <= 0) 20 else limit
            return helper.readableDatabase.rawQuery(
                """
                SELECT CASE WHEN host = '' THEN '(IP 直连)' ELSE host END AS h,
                       SUM(uploadDelta)   AS up,
                       SUM(downloadDelta) AS down,
                       COUNT(*)           AS n
                  FROM samples
                 WHERE routerId = ? AND sampledAt >= ? AND sampledAt < ?
                 GROUP BY h
                 ORDER BY (COALESCE(SUM(uploadDelta), 0) + COALESCE(SUM(downloadDelta), 0)) DESC
                 LIMIT ?
                """.trimIndent(),
                arrayOf(routerId, since.toString(), until.toString(), safeLimit.toString())
            ).use { c ->
                val out = ArrayList<HostTraffic>(c.count)
                while (c.moveToNext()) {
                    out.add(
                        HostTraffic(
                            host = c.getString(0) ?: "",
                            upload = c.getLong(1),
                            download = c.getLong(2),
                            samples = c.getInt(3)
                        )
                    )
                }
                out
            }
        }

        override fun trafficByDay(routerId: String, since: Long): List<DayTraffic> {
            // 切天要在本地时区做：SQLite 的 date() 用 UTC，北京时间 08:00 之前会被算到前一天
            val tz = java.util.TimeZone.getDefault()
            val offset = tz.getOffset(System.currentTimeMillis()).toLong()
            return helper.readableDatabase.rawQuery(
                """
                SELECT ((sampledAt + ?) / 86400000) * 86400000 - ? AS dayStart,
                       SUM(uploadDelta)   AS up,
                       SUM(downloadDelta) AS down
                  FROM samples
                 WHERE routerId = ? AND sampledAt >= ?
                 GROUP BY dayStart
                 ORDER BY dayStart ASC
                """.trimIndent(),
                arrayOf(offset.toString(), offset.toString(), routerId, since.toString())
            ).use { c ->
                val out = ArrayList<DayTraffic>(c.count)
                while (c.moveToNext()) {
                    out.add(DayTraffic(c.getLong(0), c.getLong(1), c.getLong(2)))
                }
                out
            }
        }

        override fun totalForDay(routerId: String, dayStart: Long, dayEnd: Long): Pair<Long, Long> =
            helper.readableDatabase.rawQuery(
                """
                SELECT COALESCE(SUM(uploadDelta), 0), COALESCE(SUM(downloadDelta), 0)
                  FROM samples
                 WHERE routerId = ? AND sampledAt >= ? AND sampledAt < ?
                """.trimIndent(),
                arrayOf(routerId, dayStart.toString(), dayEnd.toString())
            ).use { c ->
                val result: Pair<Long, Long> = if (c.moveToFirst()) {
                    c.getLong(0) to c.getLong(1)
                } else {
                    0L to 0L
                }
                result
            }

        override fun earliestSample(): Long? =
            helper.readableDatabase.rawQuery("SELECT MIN(sampledAt) FROM samples", null).use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
            }

        override fun latestSample(): Long? =
            helper.readableDatabase.rawQuery("SELECT MAX(sampledAt) FROM samples", null).use { c ->
                if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
            }

        private fun Cursor.toSample() = ConnectionSample(
            id = getLong(0),
            sampledAt = getLong(1),
            routerId = getString(2) ?: "",
            connectionId = getString(3) ?: "",
            host = getString(4) ?: "",
            destinationIP = getString(5) ?: "",
            rule = getString(6) ?: "",
            rulePayload = getString(7) ?: "",
            chainHead = getString(8) ?: "",
            uploadDelta = getLong(9),
            downloadDelta = getLong(10)
        )
    }
}
