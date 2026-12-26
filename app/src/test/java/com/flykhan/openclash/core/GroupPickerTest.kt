package com.flykhan.openclash.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * `GroupPicker` 的回归网。
 *
 * 为什么这个文件必须存在：v1.4.0 的 P0（策略组选错 / 切了没反应）就是这条算法
 * 没有测试、且历史上存在多份不一致实现导致的。这里锁住的行为按重要性排序：
 *
 *  1. `GLOBAL` 只在 explicit `global` 模式下才是主组。rule（mihomo 默认）/ direct /
 *     mode 未知时一律排除 —— 否则「成员最多」会让 `GLOBAL`（实测 59 个成员）
 *     赢过真正的 `🔰 选择节点`（47 个），故障自愈切了不影响任何流量。
 *  2. 收藏命中优先于成员数：用户收藏的节点在哪个组，哪个组就是主组。
 *  3. 命中数相同时取成员更多的组。
 *  4. 没有任何收藏信息时退回「成员最多的 Selector」。
 *  5. 名字归一化（去 emoji / 去空白 / 转小写）只用于兜底匹配，且**不是**子串匹配。
 *  6. `pick()` 的收藏命中判定与 `resolveMemberName()` 同源：归一化歧义的收藏
 *     **不**计入命中。否则 pick 会选中一个「收藏其实切不过去」的组
 *     （[resolveFavorites] 对同一个组返回空列表）。
 */
class GroupPickerTest {

    // ---------------------------------------------------------------- 测试装置

    private fun selector(name: String, members: List<String>) =
        ProxyGroup(name = name, type = "Selector", now = members.firstOrNull() ?: "", all = members)

    private fun group(name: String, type: String, members: List<String>) =
        ProxyGroup(name = name, type = type, now = members.firstOrNull() ?: "", all = members)

    private fun members(prefix: String, count: Int): List<String> = List(count) { "$prefix-$it" }

    /** 真机（v1.4.0 出问题那台）的 /proxies 规模：GLOBAL 59、选择节点 47、OneDrive 31 */
    private fun realDeviceGroups(): List<ProxyGroup> {
        val pickerMembers = mutableListOf(
            "🇯🇵 日本S01 | IEPL",
            "🇭🇰 香港S02 | IEPL",
            "🇸🇬 新加坡S03 | IEPL"
        )
        pickerMembers += members("🇭🇰 香港节点", 44)
        val onedriveMembers = mutableListOf("🇺🇸 美国S01 | IEPL")
        onedriveMembers += members("☁️ OneDrive 节点", 30)
        // 真机上 GLOBAL 是「所有代理」的汇总组，成员数比任何一个 Selector 都多
        val globalMembers = members("🌍 全局节点", 59)

        return listOf(
            selector("GLOBAL", globalMembers),
            selector("🔰 选择节点", pickerMembers),
            selector("☁️ OneDrive", onedriveMembers)
        )
    }

    // ------------------------------------------------------- 1. mode 与 GLOBAL

    @Test
    fun `rule mode excludes GLOBAL`() {
        val global = selector("GLOBAL", members("g", 59))
        val picker = selector("🔰 选择节点", members("n", 47))

        val picked = GroupPicker.pick(listOf(global, picker), mode = "rule")

        assertEquals("rule 模式下必须排除 GLOBAL（它不参与路由）", "🔰 选择节点", picked?.name)
    }

    @Test
    fun `global mode prefers GLOBAL`() {
        // 故意让 GLOBAL 成员最少：证明它是**靠 mode** 赢的，不是靠成员数
        val global = selector("GLOBAL", listOf("DIRECT", "REJECT"))
        val picker = selector("🔰 选择节点", members("n", 47))

        val picked = GroupPicker.pick(listOf(global, picker), mode = "global")

        assertEquals("explicit global 模式下 GLOBAL 就是主组", "GLOBAL", picked?.name)
    }

    @Test
    fun `global mode is case insensitive`() {
        val global = selector("GLOBAL", listOf("DIRECT"))
        val picker = selector("🔰 选择节点", members("n", 10))

        assertEquals("GLOBAL", GroupPicker.pick(listOf(global, picker), mode = "Global")?.name)
        assertEquals("GLOBAL", GroupPicker.pick(listOf(global, picker), mode = "GLOBAL")?.name)
    }

    @Test
    fun `null mode treated as rule`() {
        val global = selector("GLOBAL", members("g", 59))
        val picker = selector("🔰 选择节点", members("n", 47))

        // mode 拿不到（/configs 失败）时必须保守地排除 GLOBAL
        val picked = GroupPicker.pick(listOf(global, picker), favorites = emptyList(), mode = null)

        assertEquals("mode=null 按 rule 处理", "🔰 选择节点", picked?.name)
    }

    @Test
    fun `direct mode excludes GLOBAL`() {
        val global = selector("GLOBAL", members("g", 59))
        val picker = selector("🔰 选择节点", members("n", 47))

        assertEquals("🔰 选择节点", GroupPicker.pick(listOf(global, picker), mode = "direct")?.name)
    }

    @Test
    fun `GLOBAL exclusion is case insensitive`() {
        val global = selector("global", members("g", 59))
        val picker = selector("🔰 选择节点", members("n", 47))

        assertEquals("内核返回的名字大小写不该影响剔除", "🔰 选择节点", GroupPicker.pick(listOf(global, picker), mode = "rule")?.name)
    }

    @Test
    fun `favorites inside GLOBAL do not rescue it in rule mode`() {
        // 用户收藏恰好在 GLOBAL 里 —— rule 模式下这仍然是「切了没用」
        val global = selector("GLOBAL", listOf("🇯🇵 日本S01", "🇭🇰 香港S02"))
        val picker = selector("🔰 选择节点", members("n", 47))

        val picked = GroupPicker.pick(
            listOf(global, picker),
            favorites = listOf("🇯🇵 日本S01"),
            mode = "rule"
        )

        assertEquals("🔰 选择节点", picked?.name)
    }

    // ------------------------------------------------------------ 2. 收藏命中

    @Test
    fun `prefers group with most favorite hits`() {
        // A 组成员更多但只命中 1 个收藏；B 组只命中 2 个 → 命中数优先
        val a = selector("A 组", listOf("A1", "x", "y", "z"))
        val b = selector("B 组", listOf("A2", "A3"))

        val picked = GroupPicker.pick(listOf(a, b), favorites = listOf("A1", "A2", "A3"))

        assertEquals("收藏命中多的组才是主组", "B 组", picked?.name)
    }

    @Test
    fun `ties break on member count`() {
        val a = selector("A 组", listOf("A1", "x"))
        val b = selector("B 组", listOf("A2", "y", "z"))

        val picked = GroupPicker.pick(listOf(a, b), favorites = listOf("A1", "A2"))

        assertEquals("命中数相同取成员更多的", "B 组", picked?.name)
    }

    @Test
    fun `favorite hit beats selector preference`() {
        // 命中收藏的 URLTest 组 vs 一个没有任何命中的大 Selector
        val urlTest = group("🚀 自动选择", "URLTest", listOf("🇯🇵 日本S01"))
        val bigSelector = selector("🔰 选择节点", members("n", 50))

        val picked = GroupPicker.pick(listOf(bigSelector, urlTest), favorites = listOf("🇯🇵 日本S01"))

        assertEquals("收藏命中优先于「必须是 Selector」", "🚀 自动选择", picked?.name)
    }

    @Test
    fun `blank favorites are ignored`() {
        val picker = selector("🔰 选择节点", members("n", 47))
        val other = selector("☁️ OneDrive", members("o", 31))

        val picked = GroupPicker.pick(listOf(other, picker), favorites = listOf("", "   ", "\t"))

        assertEquals("全是空白的收藏等于没有收藏", "🔰 选择节点", picked?.name)
    }

    // ------------------------------------------------ 3. 归一化（emoji / 大小写）

    @Test
    fun `normalizes emoji prefix`() {
        // 收藏里少了 🇯🇵 前缀，内核里的真名带前缀
        val picker = selector("🔰 选择节点", listOf("🇯🇵 日本S01 | IEPL", "🇭🇰 香港S02 | IEPL"))
        val onedrive = selector("☁️ OneDrive", members("o", 31))

        val picked = GroupPicker.pick(
            listOf(onedrive, picker),
            favorites = listOf("日本S01 | IEPL"),
            mode = "rule"
        )

        assertEquals("缺 emoji 前缀的收藏也要能命中", "🔰 选择节点", picked?.name)
        assertEquals("🇯🇵 日本S01 | IEPL", GroupPicker.resolveMemberName("日本S01 | IEPL", picker.all))
    }

    @Test
    fun `case insensitive match`() {
        val picker = selector("🔰 选择节点", listOf("JapanS01 | IEPL"))

        assertTrue(GroupPicker.sameNodeName("JapanS01 | IEPL", "japans01 | iEPL"))
        assertEquals("JapanS01 | IEPL", GroupPicker.resolveMemberName("japans01 | iepl", picker.all))
        assertEquals(
            "大小写不同也要算命中",
            "🔰 选择节点",
            GroupPicker.pick(listOf(picker), favorites = listOf("japans01 | iepl"))?.name
        )
    }

    @Test
    fun `normalization is not substring match`() {
        // 归一化只做「去符号 + 去空白 + 小写」，不做包含 / 前缀匹配
        assertNotEquals(GroupPicker.normalizeNodeName("香港01"), GroupPicker.normalizeNodeName("香港010"))
        assertFalse(GroupPicker.sameNodeName("香港01", "香港010"))
        assertFalse(GroupPicker.sameNodeName("香港01", "香港01 备用"))
        assertNull(GroupPicker.resolveMemberName("香港01", listOf("香港010")))
        assertNull(GroupPicker.resolveMemberName("香港01", listOf("香港01 备用")))
    }

    @Test
    fun `normalization only on unique match`() {
        // 两个成员去掉 emoji / 空白后一模一样 → 猜哪个都可能切错，判为不可用
        val all = listOf("🇯🇵 日本S01", "日本S01 ")

        assertNull(
            "归一化歧义时不能随便挑一个",
            GroupPicker.resolveMemberName("日本S01", all)
        )
    }

    @Test
    fun `ambiguous normalization declines`() {
        val all = listOf("🇯🇵 日本S01", "日本S01 ")
        val group = selector("🔰 选择节点", all)

        assertTrue("resolveFavorites 也不该给出任何结果", GroupPicker.resolveFavorites(listOf("日本S01"), group.all).isEmpty())
        // 唯一命中时仍然正常返回真名
        assertEquals("🇯🇵 日本S01", GroupPicker.resolveMemberName("日本S01", listOf("🇯🇵 日本S01")))
    }

    @Test
    fun `pick declines favorites that normalize ambiguously`() {
        // 同组里有两个「去 emoji / 去空白后同名」的成员，收藏名却不是精确成员名
        val ambiguous = selector("G", listOf("🇭🇰 香港01", "🇭🇰香港01", "🇺🇸 美国01"))
        val clean = selector("H", listOf("🇯🇵 日本S01", "🇸🇬 新加坡S02"))

        // 装置自检：这个收藏在 ambiguous 里确实是「归一化歧义」
        assertNull(GroupPicker.resolveMemberName("香港01", ambiguous.all))
        assertTrue(GroupPicker.resolveFavorites(listOf("香港01"), ambiguous.all).isEmpty())

        // 改之前：ambiguous 会把歧义的香港01 算作命中（1）与 clean 的 日本S01（1）打平，
        // 再靠成员多（3 > 2）赢下来 —— 选了个收藏其实切不过去的组。
        // 改之后：歧义不计命中，ambiguous 是 0 命中，被过滤掉。
        val picked = GroupPicker.pick(
            listOf(ambiguous, clean),
            favorites = listOf("香港01", "日本S01"),
            mode = "rule"
        )
        assertEquals("收藏归一化歧义的组不该被计为命中", "H", picked?.name)

        // 兜底路径不受影响：没有任何组能命中收藏时，仍然退回成员最多的 Selector，
        // 不会因为「收藏有歧义」就把这个组整个判死
        assertEquals(
            "歧义收藏不计命中，但组本身仍可被兜底选中",
            "G",
            GroupPicker.pick(listOf(ambiguous, clean), favorites = listOf("香港01"), mode = "rule")?.name
        )
    }

    @Test
    fun `pick and resolveMemberName agree on ambiguous favorites`() {
        // 歧义收藏 + 唯一命中的收藏混在同一个组里：歧义的那个**不能**增加命中数
        val mixed = selector("D", listOf("🇭🇰香港01", "香港01 ", "🇯🇵 日本S01"))
        // 两个干净命中的组，命中数 2
        val clean2 = selector("F", listOf("A", "B"))
        val favorites = listOf("香港01", "日本S01", "A", "B")

        // 装置自检：mixed 只该有 1 个命中（日本S01），香港01 是歧义
        assertNull(GroupPicker.resolveMemberName("香港01", mixed.all))
        assertEquals(1, listOf("香港01", "日本S01").count { GroupPicker.resolveMemberName(it, mixed.all) != null })

        // 改之前 mixed 会拿到 2 个命中（歧义的香港01 也被算上），与 F 打平后
        // 靠成员多（3 > 2）赢下来；改之后 F 的 2 个干净命中获胜。
        assertEquals(
            "pick 的命中判定必须与 resolveMemberName 同源",
            "F",
            GroupPicker.pick(listOf(mixed, clean2), favorites = favorites, mode = "rule")?.name
        )

        // 一致性总检：pick 是否把某个收藏算作命中 ≡ resolveMemberName 能否解析出真名。
        // 对手 Z 有 10 个成员但一个收藏都对不上 —— 于是「谁有命中谁赢」是唯一解释。
        val rival = selector("Z", members("z", 10))
        val scenarios = listOf(
            selector("A", listOf("🇭🇰 香港01")) to listOf("香港01"),
            selector("B", listOf("🇭🇰香港01")) to listOf("香港01"),
            selector("C", listOf("🇭🇰 香港 01", "🇭🇰香港01")) to listOf("香港01"),
            selector("E", listOf("🇯🇵 日本S01 | IEPL")) to listOf("日本S01 | IEPL")
        )
        scenarios.forEach { (g, favs) ->
            val credited = favs.count { GroupPicker.resolveMemberName(it, g.all) != null }
            val expected = if (credited > 0) g.name else "Z"
            assertEquals(
                "${g.name}: resolveMemberName 可解析 $credited 个收藏 → pick 该选 $expected",
                expected,
                GroupPicker.pick(listOf(g, rival), favs, mode = "rule")?.name
            )
        }

        // 收紧是**单向**的：resolveMemberName 非 null ⇒ 精确命中或归一化唯一命中
        // ⇒ 旧判定（归一化后在成员集合里）也命中。所以新判定只会「少算命中」，
        // 不会凭空多选组。代价是下面这类病态配置里会少算：组内存在重复的同名成员
        // （旧判定只看归一化集合里有没有，重复不算歧义）。
        val duplicated = selector("Q", listOf("🇭🇰香港01", "香港01", "香港01"))
        assertNull(
            "组内有重复同名成员时，归一化兜底同样判不可用",
            GroupPicker.resolveMemberName("香港01 ", duplicated.all)
        )
    }

    @Test
    fun `pure emoji names do not match each other`() {
        // 归一化后是空串的名字不参与兜底匹配
        assertFalse(GroupPicker.sameNodeName("🔰", "🎯"))
        assertEquals("", GroupPicker.normalizeNodeName("🔰"))
        assertNull(GroupPicker.resolveMemberName("🔰", listOf("🎯")))
    }

    @Test
    fun `normalize strips whitespace and full width space`() {
        assertEquals("日本s01|iepl", GroupPicker.normalizeNodeName("  🇯🇵 日本 S01 | IEPL  "))
        assertEquals("日本s01", GroupPicker.normalizeNodeName("日本　S01")) // 全角空格
        assertEquals("日本s01", GroupPicker.normalizeNodeName("日本\u00A0S01")) // NBSP
    }

    // ------------------------------------------------------------ 4. 兜底行为

    @Test
    fun `falls back to largest selector`() {
        val small = selector("🔰 选择节点", members("n", 10))
        val large = selector("☁️ OneDrive", members("o", 31))

        val picked = GroupPicker.pick(listOf(small, large), favorites = emptyList())

        assertEquals("没有收藏信息时取成员最多的 Selector", "☁️ OneDrive", picked?.name)
    }

    @Test
    fun `falls back to largest group when no selector exists`() {
        val a = group("🚀 自动选择", "URLTest", members("a", 5))
        val b = group("🛡️ 故障转移", "Fallback", members("b", 12))

        val picked = GroupPicker.pick(listOf(a, b))

        assertEquals("连 Selector 都没有时取成员最多的组", "🛡️ 故障转移", picked?.name)
    }

    @Test
    fun `empty groups return null`() {
        assertNull(GroupPicker.pick(emptyList()))
        assertNull(GroupPicker.pick(emptyList(), favorites = listOf("任意"), mode = "global"))
    }

    @Test
    fun `empty after exclusion falls back`() {
        // 极端配置：内核只有 GLOBAL。剔除后为空 → 退回原列表，宁可显示 GLOBAL
        // 也不要返回 null（上层会把 null 当成「连不上内核」）
        val global = selector("GLOBAL", members("g", 3))

        val picked = GroupPicker.pick(listOf(global), mode = "rule")

        assertEquals("只有 GLOBAL 时退回它本身", "GLOBAL", picked?.name)
    }

    // ------------------------------------------------------ 5. 真机数据回归

    @Test
    fun `real device data picks the right group`() {
        val groups = realDeviceGroups()

        // 先确认装置本身是「GLOBAL 成员最多」的真实情形，否则这个用例没意义
        assertEquals(59, groups.first { it.name == "GLOBAL" }.all.size)
        assertEquals(47, groups.first { it.name == "🔰 选择节点" }.all.size)
        assertEquals(31, groups.first { it.name == "☁️ OneDrive" }.all.size)

        val favorites = listOf("日本S01 | IEPL", "🇭🇰 香港S02 | IEPL")

        val picked = GroupPicker.pick(groups, favorites, mode = "rule")

        assertEquals(
            "真机数据 + rule 模式必须选中「🔰 选择节点」，而不是成员更多的 GLOBAL",
            "🔰 选择节点",
            picked?.name
        )
    }

    @Test
    fun `real device data in global mode picks GLOBAL`() {
        val picked = GroupPicker.pick(realDeviceGroups(), emptyList(), mode = "global")

        assertEquals("GLOBAL", picked?.name)
    }

    @Test
    fun `real device data without favorites avoids GLOBAL`() {
        // 这条是 P0 的本体：用户还没收藏任何节点（或收藏读不到）时，
        // 老实现按「成员最多」选，59 个成员的 GLOBAL 会赢过 47 个成员的选择节点
        val picked = GroupPicker.pick(realDeviceGroups(), favorites = emptyList(), mode = "rule")

        assertEquals(
            "没有收藏信息时也不能退回 GLOBAL",
            "🔰 选择节点",
            picked?.name
        )
    }

    // ------------------------------------------------ 6. resolveFavorites

    @Test
    fun `resolveFavorites trims dedupes and returns real names`() {
        val all = listOf("🇯🇵 日本S01 | IEPL", "🇭🇰 香港S02 | IEPL")

        val resolved = GroupPicker.resolveFavorites(
            listOf("  日本S01 | IEPL  ", "日本S01 | IEPL", "🇭🇰 香港S02 | IEPL", "不存在的节点", "  "),
            all
        )

        assertEquals(
            listOf("🇯🇵 日本S01 | IEPL", "🇭🇰 香港S02 | IEPL"),
            resolved
        )
    }

    @Test
    fun `resolveFavorites keeps declaration order`() {
        val all = listOf("A", "B", "C")

        assertEquals(listOf("C", "A"), GroupPicker.resolveFavorites(listOf("C", "A"), all))
    }

    @Test
    fun `resolveFavorites returns empty when nothing matches`() {
        assertTrue(GroupPicker.resolveFavorites(listOf("X", "Y"), listOf("A", "B")).isEmpty())
        assertTrue(GroupPicker.resolveFavorites(emptyList(), listOf("A")).isEmpty())
    }
}
