package com.flykhan.openclash.core

import com.flykhan.openclash.SecureStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `RouterProber.decide()` 的回归网（M5 F1 自动选路）。
 *
 * 为什么必须有这个文件：**真机上只有 1 台路由器**（实测：`默认 / 192.168.66.1:9090`），
 * 而 F1 的核心分支恰恰是「多台」。设备覆盖不到的部分只能靠这里的纯函数测试 +
 * `tools/sim-autoroute.py`（同一套决策树的推演器）兜住。
 *
 * 锁住的行为，按重要性排序：
 *
 *  1. **多台都可达 → 不切**。可达性分不出该用哪台，切就是瞎猜，而且会在两台之间
 *     来回跳。这是整个功能最关键的约束。
 *  2. 只有 1 台路由器 → 不动作（没有「另一台」可切）。
 *  3. 当前可达 → 不动作，哪怕别的也可达。
 *  4. 当前不可达 + 恰好一台别的可达 → 切过去。
 *  5. 全不可达 → 不动作。
 *  6. 探测结果顺序与路由器列表一致（调用方靠 `routerId` 对齐）。
 */
class RouterProberTest {

    // ---------------------------------------------------------------- 测试装置

    private fun router(id: String, name: String, host: String = "192.168.1.1") =
        SecureStore.RouterProfile(id = id, name = name, host = host, port = "9090")

    private val home = router("home", "家里", "192.168.66.1")
    private val office = router("office", "公司", "192.168.1.1")
    private val lab = router("lab", "实验室", "192.168.2.1")

    /** 造一条探测结果；reachable=false 时 version / latency 按真实实现给 null */
    private fun result(id: String, name: String, reachable: Boolean) = RouterProber.Result(
        routerId = id,
        routerName = name,
        reachable = reachable,
        version = if (reachable) "v1.18.0" else null,
        latencyMs = if (reachable) 12L else null
    )

    private fun decide(
        profiles: List<SecureStore.RouterProfile>,
        reachableIds: Set<String>,
        active: SecureStore.RouterProfile?
    ): RouterProber.PickOutcome {
        val results = profiles.map { result(it.id, it.name, it.id in reachableIds) }
        return RouterProber.decide(profiles, results, active)
    }

    // ---------------------------------------------------------------- 1. 多台都可达 → 不切

    @Test
    fun `当前不可达且两台别的都可达 —— 不切`() {
        val out = decide(listOf(home, office, lab), setOf("office", "lab"), home)

        assertNull("可达性分不出该用哪台，必须保持现状", out.pick)
        assertNotNull("但探测明细要带出来，否则分不清为什么不动", out.results)
        assertEquals(3, out.results.size)
    }

    @Test
    fun `当前不可达且两台别的都可达 —— 连续多轮也一律不切（防来回跳）`() {
        // 这是「来回跳」的根：如果多台可达时随便挑一台，下一轮它又可能被判成
        // 「不是当前那台」而切回去。
        repeat(5) {
            val out = decide(listOf(home, office, lab), setOf("office", "lab"), home)
            assertNull("第 ${it + 1} 轮仍然不该切", out.pick)
        }
    }

    @Test
    fun `当前可达且别的也可达 —— 不切`() {
        val out = decide(listOf(home, office), setOf("home", "office"), home)

        assertNull("当前这台答话就不动", out.pick)
        assertEquals(home.id, out.active?.id)
    }

    @Test
    fun `没有激活路由器且两台都可达 —— 不切`() {
        val out = decide(listOf(home, office), setOf("home", "office"), null)

        assertNull(out.pick)
    }

    // ---------------------------------------------------------------- 2. 单路由器

    @Test
    fun `只有一台路由器 —— 不动作`() {
        // 真机就是这个状态（默认 / 192.168.66.1:9090）。功能完全不动作是正确行为。
        val out = decide(listOf(home), setOf("home"), home)
        assertNull(out.pick)

        val down = decide(listOf(home), emptySet(), home)
        assertNull("唯一一台不可达也没有别的可切", down.pick)
    }

    @Test
    fun `只有一台路由器且没激活 —— 不动作`() {
        val out = decide(listOf(home), setOf("home"), null)
        assertNull(out.pick)
    }

    // ---------------------------------------------------------------- 3. 该切的时候

    @Test
    fun `当前不可达且恰好一台可达 —— 切过去`() {
        val out = decide(listOf(home, office), setOf("office"), home)

        val pick = out.pick
        assertNotNull("这是唯一该切的场景", pick)
        assertEquals("office", pick!!.to.id)
        assertEquals("公司", pick.to.name)
        assertEquals("home", pick.from?.id)
        assertEquals("家里 不可达，公司 可达", pick.reason)
    }

    @Test
    fun `没有激活路由器且恰好一台可达 —— 切过去并说明原因`() {
        val out = decide(listOf(home, office), setOf("office"), null)

        val pick = out.pick
        assertNotNull(pick)
        assertEquals("office", pick!!.to.id)
        assertNull("from 为 null：切换前没有激活的路由器", pick.from)
        assertEquals("没有激活的路由器，公司 可达", pick.reason)
    }

    @Test
    fun `三台里激活的是中间那台 —— 选中唯一可达的那台`() {
        val out = decide(listOf(home, lab, office), setOf("home"), lab)

        assertEquals("home", out.pick?.to?.id)
        assertEquals("实验室 不可达，家里 可达", out.pick?.reason)
    }

    // ---------------------------------------------------------------- 4. 全不可达

    @Test
    fun `全部不可达 —— 不动作`() {
        val out = decide(listOf(home, office), emptySet(), home)

        assertNull("没有可切的目标", out.pick)
        // 明细里每台都必须是「不可达 + 没有版本号 + 没有延迟」，
        // 否则调用方会把「密钥填错」当成「路由器挂了」
        out.results.forEach {
            assertFalse("${it.routerName} 应该判成不可达", it.reachable)
            assertNull(it.version)
            assertNull(it.latencyMs)
        }
    }

    @Test
    fun `只有一台别的可达但它是激活的那台 —— 不动作`() {
        // 边界：可达集合里只有激活的那台，等价于「当前可达」
        val out = decide(listOf(home, office), setOf("home"), home)
        assertNull(out.pick)
    }

    // ---------------------------------------------------------------- 5. 探测明细

    @Test
    fun `探测结果顺序与路由器列表一致`() {
        val out = decide(listOf(home, lab, office), setOf("home"), lab)

        assertEquals(listOf("家里", "实验室", "公司"), out.results.map { it.routerName })
        assertEquals(listOf("home", "lab", "office"), out.results.map { it.routerId })
    }

    @Test
    fun `可达的结果带版本号和延迟，不可达的不带`() {
        val out = decide(listOf(home, office), setOf("office"), home)

        val homeResult = out.results.first { it.routerId == "home" }
        val officeResult = out.results.first { it.routerId == "office" }
        assertFalse(homeResult.reachable)
        assertNull(homeResult.version)
        assertNull(homeResult.latencyMs)
        assertTrue(officeResult.reachable)
        assertEquals("v1.18.0", officeResult.version)
        assertTrue(officeResult.latencyMs!! >= 0L)
    }

    @Test
    fun `结果按 routerId 对齐 —— 顺序乱了也不会切错`() {
        // 调用方（NodeMonitorService）是靠 routerId 找「激活那台的探测结果」的，
        // 这里确认 pick 的判定不依赖下标。
        val results = listOf(
            result("office", "公司", reachable = true),
            result("home", "家里", reachable = false)
        )
        val out = RouterProber.decide(listOf(home, office), results, home)

        assertEquals("office", out.pick?.to?.id)
    }

    // ---------------------------------------------------------------- 6. 常量与窗口

    @Test
    fun `防抖窗口是 30 分钟手动保护 + 10 分钟自动间隔`() {
        assertEquals(30L * 60 * 1000, AutoRoutePrefs.MANUAL_PROTECT_MS)
        assertEquals(10L * 60 * 1000, AutoRoutePrefs.MIN_AUTO_GAP_MS)
    }

    @Test
    fun `单台探测超时是 3 秒`() {
        assertEquals(3_000L, RouterProber.PROBE_TIMEOUT_MS)
    }

    // ---------------------------------------------------------------- 7. 开关默认值语义

    @Test
    fun `没有激活路由器且没有可达目标 —— pick 为 null 且 active 为 null`() {
        val out = decide(listOf(home, office), emptySet(), null)

        assertNull(out.active)
        assertNull(out.pick)
    }
}
