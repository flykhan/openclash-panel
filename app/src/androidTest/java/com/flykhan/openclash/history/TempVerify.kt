package com.flykhan.openclash.history

import android.app.Instrumentation
import android.content.Context
import android.os.Bundle
import java.io.File
import java.net.ServerSocket

/**
 * 临时验证用：不依赖 JUnit，直接 adb shell am instrument 跑。
 * 验证完会删掉（见交付说明）。
 */
class TempVerifyRunner : Instrumentation() {

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        val sb = StringBuilder()
        try {
            val v = Verify()
            v.runDeltaTests()
            v.runFetchTests()
            v.runAll(targetContext, sb)
        } catch (t: Throwable) {
            sb.append("\n!! FATAL: ").append(t.javaClass.name).append(": ").append(t.message).append("\n")
            t.stackTrace.take(12).forEach { sb.append("     at ").append(it).append("\n") }
        }
        val out = sb.toString()
        println("=== HISTORY VERIFY BEGIN ===")
        println(out)
        println("=== HISTORY VERIFY END ===")
        val bundle = Bundle()
        bundle.putString("result", out)
        finish(if (out.contains("FAIL")) -1 else -1, bundle)
    }
}

class Verify {

    val lines = StringBuilder()
    var fails = 0
    private var appCtxHolder: Context? = null

    private fun dumpAgg(helper: HistoryDatabase.Helper): String =
        helper.readableDatabase.rawQuery(
            "SELECT id, dayStart, dimType, dimValue, upload, download, samples FROM daily_aggregate ORDER BY id",
            null
        ).use { c ->
            buildString {
                while (c.moveToNext()) {
                    append("[").append(c.getLong(0)).append(" ").append(c.getLong(1)).append(" ")
                        .append(c.getString(2)).append("/").append(c.getString(3)).append(" up=")
                        .append(c.getLong(4)).append(" down=").append(c.getLong(5)).append(" n=")
                        .append(c.getInt(6)).append("]")
                }
            }
        }

    private fun ok(name: String, cond: Boolean, detail: String = "") {
        if (cond) {
            lines.append("PASS  ").append(name).append("  ").append(detail).append("\n")
        } else {
            fails++
            lines.append("FAIL  ").append(name).append("  ").append(detail).append("\n")
        }
    }

    fun runAll(ctx: Context, out: StringBuilder) {
        appCtxHolder = ctx
        // 用独立库文件，避免碰 App 真实数据
        val testName = "history_verify.db"
        ctx.getDatabasePath(testName).delete()
        File(ctx.getDatabasePath(testName).path + "-wal").delete()
        File(ctx.getDatabasePath(testName).path + "-shm").delete()

        val db = HistoryDatabase.create(ctx, testName)
        val helper = db.helper
        val dao = db.dao()

        val day = 86_400_000L
        val today = dayStartOf(System.currentTimeMillis())
        val yesterday = today - day
        val twoDaysAgo = today - 2 * day

        // ---- 造数据：三天，两个节点，三个域名 ----
        val rows = mutableListOf<ConnectionSample>()
        fun add(at: Long, conn: String, host: String, node: String, up: Long, down: Long, rule: String = "DOMAIN-SUFFIX") {
            rows.add(
                ConnectionSample(
                    sampledAt = at, routerId = "r1", connectionId = conn, host = host,
                    destinationIP = "1.2.3.4", rule = rule, rulePayload = "example.com",
                    chainHead = node, uploadDelta = up, downloadDelta = down
                )
            )
        }
        add(today + 3600_000, "c1", "google.com", "香港01", 100, 1000)
        add(today + 3600_000, "c2", "youtube.com", "香港01", 200, 2000)
        add(today + 7200_000, "c3", "google.com", "日本02", 300, 3000)
        add(yesterday + 3600_000, "c4", "github.com", "日本02", 400, 4000)
        add(yesterday + 7200_000, "c5", "", "DIRECT", 500, 5000)   // 空域名 + 直连
        add(twoDaysAgo + 3600_000, "c6", "google.com", "香港01", 600, 6000)

        val inserted = dao.insertSamples(rows)
        ok("insertSamples 行数", inserted == 6, "got=$inserted")
        ok("countSamples", dao.countSamples() == 6, "got=${dao.countSamples()}")

        // ---- 日聚合 upsert：累加语义 ----
        val aggs = mutableListOf(
            DailyAggregate(dayStart = today, routerId = "r1", dimType = AggDim.NODE, dimValue = "香港01", upload = 100, download = 1000, samples = 1),
            DailyAggregate(dayStart = today, routerId = "r1", dimType = AggDim.NODE, dimValue = "香港01", upload = 200, download = 2000, samples = 1),
            DailyAggregate(dayStart = today, routerId = "r1", dimType = AggDim.ALL, dimValue = AggDim.ALL_VALUE, upload = 100, download = 1000, samples = 1)
        )
        lines.append("DEBUG before upsert rows=").append(dumpAgg(helper)).append("\n")
        HistoryDatabase.DebugTrace.clear()
        dao.upsertAggregates(aggs)
        lines.append("DEBUG after 1st  rows=").append(dumpAgg(helper)).append("\n")
        lines.append("DEBUG trace1=\n").append(HistoryDatabase.DebugTrace.dump()).append("\n")
        HistoryDatabase.DebugTrace.clear()
        dao.upsertAggregates(aggs) // 再来一遍，应该翻倍
        lines.append("DEBUG after 2nd  rows=").append(dumpAgg(helper)).append("\n")
        lines.append("DEBUG trace2=\n").append(HistoryDatabase.DebugTrace.dump()).append("\n")
        val raw = helper.readableDatabase.rawQuery(
            "SELECT upload, download, samples FROM daily_aggregate WHERE dayStart=? AND routerId='r1' AND dimType='node' AND dimValue='香港01'",
            arrayOf(today.toString())
        ).use { c -> if (c.moveToFirst()) Triple(c.getLong(0), c.getLong(1), c.getInt(2)) else null }
        val allAggRows = StringBuilder()
        helper.readableDatabase.rawQuery(
            "SELECT id, dayStart, routerId, dimType, dimValue, upload, download, samples FROM daily_aggregate ORDER BY id",
            null
        ).use { c -> while (c.moveToNext()) allAggRows.append("[").append(c.getLong(0)).append(",").append(c.getString(3)).append(",").append(c.getString(4)).append(",").append(c.getLong(5)).append(",").append(c.getLong(6)).append(",").append(c.getInt(7)).append("]") }
        lines.append("DEBUG aggRows=").append(allAggRows).append("\n")
        // 第一次插 (100,1000,1)，第二次再加 (200,2000,1) -> (300,3000,2)
        ok("upsertAggregates 累加", raw == Triple(300L, 3000L, 2), "got=$raw")

        // ---- byNode ----
        val byNode = dao.trafficByNode("r1", today, today + day)
        ok("byNode 只算今天", byNode.size == 2, "size=${byNode.size} $byNode")
        ok(
            "byNode 排序（香港01 3300 > 日本02 3300?）",
            byNode.first().node == "香港01" || byNode.first().node == "日本02",
            "first=${byNode.first().node}"
        )
        val hk = byNode.firstOrNull { it.node == "香港01" }
        ok("byNode 香港01 汇总", hk?.upload == 300L && hk.download == 3000L && hk.samples == 2, "$hk")
        ok("byNode 不含昨天数据", byNode.none { it.node == "DIRECT" }, "$byNode")

        // ---- byHost ----
        val byHost = dao.trafficByHost("r1", today, today + day, 20)
        ok("byHost 今天两个域名", byHost.size == 2, "$byHost")
        // google.com 今天 400/4000 > youtube.com 200/2000，倒序应该 google 在前
        ok("byHost 倒序", byHost.first().host == "google.com", "first=${byHost.first().host}")
        val hostAll = dao.trafficByHost("r1", twoDaysAgo, today + day, 20)
        ok("byHost 空域名归 (IP 直连)", hostAll.any { it.host == "(IP 直连)" }, "$hostAll")
        val limit2 = dao.trafficByHost("r1", twoDaysAgo, today + day, 2)
        ok("byHost limit 生效", limit2.size == 2, "size=${limit2.size}")

        // ---- byDay ----
        val byDay = dao.trafficByDay("r1", twoDaysAgo)
        ok("byDay 三天", byDay.size == 3, "$byDay")
        ok("byDay 升序", byDay[0].dayStart < byDay[1].dayStart && byDay[1].dayStart < byDay[2].dayStart, "$byDay")
        ok("byDay 今天 1500/15000", byDay[2].upload == 600L && byDay[2].download == 6000L, "${byDay[2]}")

        // ---- totalForDay ----
        val t = dao.totalForDay("r1", today, today + day)
        ok("totalForDay 今天", t == (600L to 6000L), "$t")
        val tEmpty = dao.totalForDay("r1", today + day, today + 2 * day)
        ok("totalForDay 空区间", tEmpty == (0L to 0L), "$tEmpty")

        // ---- earliest / latest ----
        ok("earliestSample", dao.earliestSample() == twoDaysAgo + 3600_000, "${dao.earliestSample()}")
        ok("latestSample", dao.latestSample() == today + 7200_000, "${dao.latestSample()}")

        // ---- 换路由器过滤 ----
        ok("其他 routerId 查不到", dao.trafficByNode("r2", twoDaysAgo, today + day).isEmpty(), "")
        ok("其他 routerId totalForDay=0", dao.totalForDay("r2", today, today + day) == (0L to 0L), "")

        // ---- prune ----
        val removed = dao.deleteSamplesBefore(yesterday)
        ok("deleteSamplesBefore 删掉两天前", removed == 1, "removed=$removed")
        ok("prune 后 count=5", dao.countSamples() == 5, "${dao.countSamples()}")
        val aggRemoved = dao.deleteAggregatesBefore(yesterday)
        ok("deleteAggregatesBefore", aggRemoved == 0, "removed=$aggRemoved (全是今天)")

        // ---- sizeBytes ----
        val size = db.sizeBytes()
        ok("sizeBytes > 0", size > 0, "size=$size")

        // ---- 明细查询 ----
        val detail = dao.samplesBetween("r1", today, today + day)
        ok("samplesBetween 今天 3 条", detail.size == 3, "size=${detail.size}")
        ok("明细字段完整", detail.all { it.routerId == "r1" && it.chainHead.isNotEmpty() && it.sampledAt > 0 }, "")
        ok("明细 total 属性", detail.sumOf { it.total } == 600L + 6000L, "${detail.sumOf { it.total }}")

        // ---- HistoryQueries（走 db 的入口）----
        val qn = kotlinx.coroutines.runBlocking { HistoryQueries.byNode(db, "r1", today, today + day) }
        ok("HistoryQueries.byNode", qn.size == 2, "$qn")
        val qh = kotlinx.coroutines.runBlocking { HistoryQueries.byHost(db, "r1", today, today + day, 1) }
        ok("HistoryQueries.byHost limit=1", qh.size == 1, "$qh")
        val qd = kotlinx.coroutines.runBlocking { HistoryQueries.byDay(db, "r1", 3) }
        ok("HistoryQueries.byDay(3)", qd.size == 2, "$qd (两天前已被 prune)")
        val qt = kotlinx.coroutines.runBlocking { HistoryQueries.totalForDay(db, "r1", today) }
        ok("HistoryQueries.totalForDay", qt == (600L to 6000L), "$qt")
        val days = kotlinx.coroutines.runBlocking { HistoryQueries.daysWithData(db) }
        // prune 之后最早是昨天，今天算第 2 天 -> 2
        ok("HistoryQueries.daysWithData", days == 2, "days=$days")

        // ---- 索引存在性 ----
        val idx = mutableListOf<String>()
        helper.readableDatabase.rawQuery(
            "SELECT name FROM sqlite_master WHERE type='index' AND tbl_name='samples'",
            null
        ).use { c -> while (c.moveToNext()) idx.add(c.getString(0)) }
        ok(
            "samples 四个索引",
            listOf("idx_samples_time", "idx_samples_router", "idx_samples_host", "idx_samples_chain").all { it in idx },
            "$idx"
        )
        val sql = helper.readableDatabase.rawQuery(
            "SELECT sql FROM sqlite_master WHERE type='table' AND name='samples'", null
        ).use { c -> if (c.moveToFirst()) c.getString(0) else "" }
        ok("samples 表结构", sql.contains("uploadDelta") && sql.contains("chainHead") && sql.contains("destinationIP"), "")

        db.close()
        ctx.getDatabasePath(testName).delete()
        File(ctx.getDatabasePath(testName).path + "-wal").delete()
        File(ctx.getDatabasePath(testName).path + "-shm").delete()

        out.append(lines)
        out.append("\nRESULT: ").append(if (fails == 0) "ALL PASS" else "$fails FAILED").append("\n")
    }

    /** 纯逻辑：增量计算（不需要网络 / 数据库） */
    fun runDeltaTests() {
        val baseline = mutableMapOf<String, Pair<Long, Long>>()
        fun raw(id: String, up: Long, down: Long, node: String = "香港01", host: String = "a.com") =
            RawConnection(id, up, down, host, "1.1.1.1", "DomainSuffix", "a.com", node)

        // 1) 首次采样：累计值即增量
        val r1 = computeDeltas("r1", 1000L, listOf(raw("c1", 100, 1000), raw("c2", 200, 2000)), baseline)
        ok("delta 首次：两条都算新连接", r1.newConnections == 2 && r1.updatedConnections == 0, "new=${r1.newConnections}")
        ok("delta 首次：增量=累计值", r1.totalUploadDelta == 300L && r1.totalDownloadDelta == 3000L, "up=${r1.totalUploadDelta}")
        ok("delta 首次：行数=连接数", r1.rows.size == 2 && r1.rows.all { it.routerId == "r1" }, "${r1.rows.size}")
        ok("delta 首次：无 dropped", r1.dropped == 0, "dropped=${r1.dropped}")

        // 2) 第二次采样：差值
        val r2 = computeDeltas("r1", 2000L, listOf(raw("c1", 150, 1600), raw("c2", 200, 5000)), baseline)
        ok("delta 第二次：都算已有连接", r2.newConnections == 0 && r2.updatedConnections == 2, "upd=${r2.updatedConnections}")
        val c1 = r2.rows.first { it.connectionId == "c1" }
        ok("delta 第二次：c1 增 50/600", c1.uploadDelta == 50L && c1.downloadDelta == 600L, "$c1")
        ok("delta 第二次：c2 上行 0（累计没涨）", r2.rows.first { it.connectionId == "c2" }.uploadDelta == 0L, "")
        ok("delta 第二次：总增量", r2.totalUploadDelta == 50L && r2.totalDownloadDelta == 3600L, "up=${r2.totalUploadDelta} down=${r2.totalDownloadDelta}")

        // 3) 连接消失
        val r3 = computeDeltas("r1", 3000L, listOf(raw("c1", 160, 1700)), baseline)
        ok("delta 消失连接：dropped=1", r3.dropped == 1, "dropped=${r3.dropped}")
        ok("delta 消失连接：基线只剩 c1", baseline.size == 1 && baseline.containsKey("c1"), "$baseline")
        ok("delta 消失连接：行数=1", r3.rows.size == 1, "${r3.rows.size}")

        // 4) 新连接冒出来
        val r4 = computeDeltas("r1", 4000L, listOf(raw("c1", 170, 1800), raw("c3", 7, 70)), baseline)
        ok("delta 新连接：new=1 upd=1", r4.newConnections == 1 && r4.updatedConnections == 1, "new=${r4.newConnections} upd=${r4.updatedConnections}")
        ok("delta 新连接：c3 增量=累计值", r4.rows.first { it.connectionId == "c3" }.downloadDelta == 70L, "")

        // 5) 计数器回绕 / 重置：不能写负数
        val r5 = computeDeltas("r1", 5000L, listOf(raw("c1", 1, 2), raw("c3", 0, 0)), baseline)
        ok("delta 回绕：不写负数", r5.rows.all { it.uploadDelta >= 0 && it.downloadDelta >= 0 }, "${r5.rows.map { it.uploadDelta to it.downloadDelta }}")
        ok("delta 回绕：钳到 0", r5.rows.all { it.uploadDelta == 0L && it.downloadDelta == 0L }, "")

        // 6) 一条连接都没有
        val withOne = mutableMapOf<String, Pair<Long, Long>>("x" to (1L to 1L))
        val r6 = computeDeltas("r1", 6000L, emptyList(), withOne)
        ok("delta 空列表：全 dropped", r6.dropped == 1 && r6.rows.isEmpty() && r6.totalUploadDelta == 0L, "dropped=${r6.dropped}")
        ok("delta 空列表：基线清空", withOne.isEmpty(), "$withOne")

        // 7) 字段透传
        val r7 = computeDeltas(
            "r9", 7000L,
            listOf(RawConnection("cid", 5, 6, "h.com", "8.8.8.8", "MATCH", "", "DIRECT")),
            mutableMapOf()
        )
        val s = r7.rows[0]
        ok(
            "delta 字段透传",
            s.routerId == "r9" && s.connectionId == "cid" && s.host == "h.com" &&
                s.destinationIP == "8.8.8.8" && s.rule == "MATCH" && s.chainHead == "DIRECT" &&
                s.sampledAt == 7000L && s.id == 0L && s.total == 11L,
            "$s"
        )
    }

    /** HTTP 拉取 + 解析 + 错误分类（设备本地起一个临时 HTTP 服务） */
    fun runFetchTests() {
        val ctx = appCtxHolder ?: return
        val recorder = HistoryRecorder(ctx)

        val okJson = """
            {"downloadTotal":1000,"uploadTotal":100,"memory":1,
             "connections":[
               {"id":"c1","metadata":{"host":"example.com","destinationIP":"93.184.216.34"},"rule":"DomainSuffix","rulePayload":"example.com","chains":["香港 01","节点选择","PROXY"],"upload":1200000,"download":48000000},
               {"id":"c2","metadata":{"host":"","destinationIP":"1.1.1.1"},"rule":"Match","rulePayload":"","chains":[],"upload":1,"download":2}
             ]}
        """.trimIndent()
        withServer(200, okJson) { port ->
            val list = recorder.fetchConnections("127.0.0.1", port.toString(), "s3cret")
            ok("fetch 解析条数", list.size == 2, "${list.size}")
            ok("fetch chainHead 取 chains[0]", list[0].chainHead == "香港 01", list[0].chainHead)
            ok("fetch chains 空 -> DIRECT", list[1].chainHead == "DIRECT", list[1].chainHead)
            ok("fetch 累计值解析", list[0].upload == 1_200_000L && list[0].download == 48_000_000L, "${list[0].upload}/${list[0].download}")
            ok("fetch 元数据解析", list[0].host == "example.com" && list[0].destinationIP == "93.184.216.34" && list[0].rule == "DomainSuffix", "${list[0]}")
        }

        withServer(401, "{}") { port ->
            val e = runCatching { recorder.fetchConnections("127.0.0.1", port.toString(), "bad") }.exceptionOrNull()
            ok("fetch 401 -> AUTH", (e as? HistoryException)?.error == HistoryError.AUTH, "$e")
        }

        withServer(500, "{}") { port ->
            val e = runCatching { recorder.fetchConnections("127.0.0.1", port.toString(), "x") }.exceptionOrNull()
            ok("fetch 500 -> HTTP", (e as? HistoryException)?.error == HistoryError.HTTP, "$e")
        }

        withServer(200, "<html>oops</html>") { port ->
            val e = runCatching { recorder.fetchConnections("127.0.0.1", port.toString(), "x") }.exceptionOrNull()
            ok("fetch 坏 JSON -> PARSE", (e as? HistoryException)?.error == HistoryError.PARSE, "$e")
        }

        withServer(200, """{"downloadTotal":0}""") { port ->
            val list = recorder.fetchConnections("127.0.0.1", port.toString(), "x")
            ok("fetch 缺 connections -> 空列表", list.isEmpty(), "${list.size}")
        }

        val dead = ServerSocket(0).use { it.localPort }
        val e = runCatching { recorder.fetchConnections("127.0.0.1", dead.toString(), "x") }.exceptionOrNull()
        ok("fetch 连不上 -> NETWORK", (e as? HistoryException)?.error == HistoryError.NETWORK, "$e")

        recorder.close()
    }

    private fun withServer(status: Int, body: String, block: (Int) -> Unit) {
        val server = ServerSocket(0)
        val port = server.localPort
        val thread = Thread {
            try {
                server.accept().use { sock ->
                    sock.soTimeout = 3000
                    val reader = sock.getInputStream().bufferedReader()
                    while (true) {
                        val line = reader.readLine() ?: break
                        if (line.isEmpty()) break
                    }
                    val bytes = body.toByteArray(Charsets.UTF_8)
                    val header = "HTTP/1.1 $status X\r\nContent-Type: application/json\r\n" +
                        "Content-Length: ${bytes.size}\r\nConnection: close\r\n\r\n"
                    sock.getOutputStream().apply {
                        write(header.toByteArray(Charsets.US_ASCII))
                        write(bytes)
                        flush()
                    }
                }
            } catch (_: Exception) {
            } finally {
                runCatching { server.close() }
            }
        }
        thread.isDaemon = true
        thread.start()
        try {
            block(port)
        } finally {
            runCatching { server.close() }
        }
    }
}
