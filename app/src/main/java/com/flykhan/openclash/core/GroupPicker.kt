package com.flykhan.openclash.core

import java.util.Locale

/**
 * 「当前该看哪个策略组」的唯一算法。
 *
 * 为什么要有这个文件：以前这条算法有多份实现，而且**不一致** ——
 *  - `NodeNotification.pickPrimaryGroup`：取「成员最多的 Selector」
 *  - `NodeWidgetProvider.pickGroup`：取「含收藏最多的组」
 *
 * 多 Selector 配置下（比如一个「节点选择」+ 一个「流媒体解锁」），两者会选出
 * 不同的组：故障自愈在 A 组里切了节点，桌面小组件却显示 B 组的当前节点。
 * 用户看到的是「切了没反应」或者「切到了别的节点」。
 *
 * ## 为什么必须先看 mode
 *
 * mihomo 的 `/proxies` 里永远有一个 `GLOBAL` 组，而且它**通常成员最多**
 * （实测 59 个，真正的 `🔰 选择节点` 只有 47 个）。按「成员最多」选，
 * 一定会选中 `GLOBAL`。可 `GLOBAL` 只在 explicit `global` 模式下参与路由；
 * `rule` 模式（mihomo 的默认值，也是 OpenClash 的常态）下改它**不影响任何
 * 真实流量** —— 故障自愈切了也白切，通知和小组件显示的也不是用户真正在用的节点。
 *
 * 所以这里的第一条规则是：**`rule` / `direct` / mode 未知，一律排除 `GLOBAL`**。
 * 只有 explicit `global` 模式才优先用 `GLOBAL`。
 *
 * 这个对象是**纯函数**，不碰 Context、不碰 IO，通知 / 小组件 / 守卫 / Tile
 * 可以共用同一个算法而不用把 Context 传进来。
 */
object GroupPicker {

    /**
     * 内核的全局选择器。
     *
     * 只有 explicit `global` 模式下它才承载路由；其余模式下它是个「摆设」，
     * 选它当主组 = 故障自愈空转 + 显示错节点。
     */
    const val GLOBAL_GROUP = "GLOBAL"

    /** explicit global 模式下的 mode 值（`/configs` 返回的是小写） */
    const val MODE_GLOBAL = "global"

    /**
     * emoji / 装饰符号：`\p{So}` 覆盖旗帜（🇭🇰 是两个 Regional Indicator）、
     * 大多数表意符号；`\p{Sk}` 是修饰符号；`️`/`︎` 是变体选择符；
     * `⃣` 是键帽组合符。
     */
    private val NOISE = Regex("[\\p{So}\\p{Sk}\\uFE0F\\uFE0E\\u20E3]+")

    /** 空白：含全角空格与不换行空格 */
    private val WHITESPACE = Regex("[\\s\\u00A0\\u3000]+")

    /**
     * 选出「主策略组」。
     *
     * @param groups    内核 `/proxies` 里的全部组
     * @param favorites 当前路由器的收藏节点名。传空 = 调用方没有收藏信息，
     *                  退化成「只看 Selector / 成员数」的老行为。
     * @param mode      内核 `/configs` 的 `mode`（`rule` / `global` / `direct`）。
     *                  传 null（`mode()` 失败、或调用方拿不到）**按 rule 处理** ——
     *                  保守地排除 `GLOBAL`，因为 rule 是 mihomo 的默认模式，
     *                  而 `GLOBAL` 只在 explicit global 模式下才有意义。
     *
     * ## 收藏命中判定与 [resolveMemberName] 一致
     *
     * 「这个收藏算不算命中了这个组」走的是 [resolveMemberName] 的判定，
     * 而**不是**自己再数一遍「归一化后是否在成员集合里」。两者必须同源：
     * 命中数决定选哪个组，而真正切节点时用的是 [resolveFavorites] →
     * [resolveMemberName]。如果 pick 宽松、resolve 严格，就会出现
     * 「pick 认为命中 / resolveFavorites 返回空」的分裂，选了一个收藏
     * 其实切不过去的组（同组内有两个「去 emoji / 空白后同名」的成员时触发）。
     *
     * @return 选中的组；[groups] 为空时返回 null
     */
    fun pick(
        groups: List<ProxyGroup>,
        favorites: List<String> = emptyList(),
        mode: String? = null
    ): ProxyGroup? {
        if (groups.isEmpty()) return null

        // explicit global 模式：内核真的在全局路由，GLOBAL 就是主组。
        // 注意这里**先**判 mode 再判成员数 —— 否则 GLOBAL 会靠成员多赢下来。
        if (mode?.equals(MODE_GLOBAL, ignoreCase = true) == true) {
            groups.firstOrNull { it.name.equals(GLOBAL_GROUP, ignoreCase = true) }
                ?.let { return it }
        }

        // rule / direct / mode 未知：GLOBAL 不参与路由，从候选里剔除。
        // 剔除后一个都不剩（极端配置：整个内核只有 GLOBAL）时退回原列表，
        // 宁可显示 GLOBAL 也不要返回 null 让上层当成「连不上内核」。
        val pool = groups
            .filterNot { it.name.equals(GLOBAL_GROUP, ignoreCase = true) }
            .ifEmpty { groups }

        // 收藏名原样匹配，不做 trim：内核 `all` 里的名字和收藏里存的是同一份字符串，
        // 在这里 trim 反而会让「本来相等、但带空白」的名字匹配不上。
        // 匹配本身走 resolveMemberName（精确 + 归一化兜底），见 [normalizeNodeName]。
        val favs = favorites.filter { it.isNotBlank() }.distinct()

        if (favs.isNotEmpty()) {
            // 含收藏最多的组；命中数相同时取成员更多的那个（更像主组）。
            //
            // 命中判定**必须**和 [resolveMemberName] 完全一致 —— 它是故障自愈 / 磁贴
            // 真正切节点时用的那把尺子。以前这里自己数「归一化后是否在成员集合里」，
            // 少了 [resolveMemberName] 的「归一化歧义就判不可用」保护：
            // 同组里有两个「去 emoji / 空白后同名」的成员时，这里会认为收藏命中了，
            // 而 [resolveFavorites] 返回空列表 → 选了个收藏其实切不过去的组。
            // 代价是每次判定都要遍历一遍 `g.all`（纯内存操作，量级 = 组数 × 收藏数 ×
            // 成员数；调用频率是分钟级 —— 通知轮询 5min、小组件/磁贴/自愈都是用户动作，
            // 不在 render 热路径上，实测规模 12 组 × 2 收藏 × 59 成员 ≈ 1416 次，可接受）。
            val hits = pool
                .map { g -> g to favs.count { fav -> resolveMemberName(fav, g.all) != null } }
                .filter { (_, hit) -> hit > 0 }
            if (hits.isNotEmpty()) {
                return hits.maxWithOrNull(
                    compareBy<Pair<ProxyGroup, Int>> { it.second }
                        .thenBy { it.first.all.size }
                )?.first
            }
        }

        // 没有收藏命中：退回「成员最多的 Selector」，名字不写死，跟着内核配置走
        val selector = pool
            .filter { it.type.equals("Selector", ignoreCase = true) }
            .maxByOrNull { it.all.size }
        if (selector != null) return selector

        // 连 Selector 都没有：成员最多的组
        return pool.maxByOrNull { it.all.size } ?: pool.first()
    }

    /**
     * 节点名归一化，**只用于「收藏名 vs 内核成员名」的兜底匹配**。
     *
     * 只做三件事：去掉 emoji / 装饰符号、去掉所有空白、转小写。
     *
     * 为什么需要：用户收藏的 `日本S01 | IEPL` 少了 `🇯🇵` 前缀，而内核里的
     * 真名是 `🇯🇵 日本S01 | IEPL`。精确匹配不上 → 故障自愈会误判
     * 「收藏里没有可用备用节点」直接放弃，磁贴会说「收藏节点不在组内」。
     *
     * **刻意不做**的事（否则会过度宽松）：
     *  - 不做前缀 / 包含匹配 —— `香港01` 和 `香港010` 必须保持不同
     *  - 不去掉 `|` 后面的后缀 —— `日本S01 | A` 和 `日本S01 | B` 是两个节点
     *  - 不截断
     */
    fun normalizeNodeName(raw: String): String =
        raw.replace(NOISE, "").replace(WHITESPACE, "").lowercase(Locale.ROOT)

    /**
     * 两个节点名是否指同一个节点：精确相等，或者归一化后相等。
     *
     * 归一化后是空串（整个名字只有 emoji）时不参与兜底匹配，
     * 否则所有「纯 emoji 名」会互相命中。
     */
    fun sameNodeName(a: String, b: String): Boolean {
        if (a == b) return true
        val na = normalizeNodeName(a)
        return na.isNotEmpty() && na == normalizeNodeName(b)
    }

    /**
     * 把收藏名解析成 [all] 里真实存在的成员名。
     *
     * 两级匹配：先精确（保持原来的行为），失败后用 [normalizeNodeName] 兜底。
     * 兜底**只在归一化后唯一命中**时生效 —— 命中多个说明这组里有两个
     * 「去掉 emoji 后一样」的名字，猜错会切到别的节点，宁可判为不可用。
     *
     * @return 真实成员名；匹配不上返回 null
     */
    fun resolveMemberName(node: String, all: List<String>): String? {
        if (node in all) return node
        val target = normalizeNodeName(node)
        if (target.isEmpty()) return null
        val matches = all.filter { normalizeNodeName(it) == target }
        return matches.singleOrNull()
    }

    /**
     * 收藏名 -> 该组里真实存在的成员名，保持收藏声明顺序、去重。
     * 匹配不上的收藏不会出现在结果里（长度可能小于入参）。
     *
     * 调用方（故障自愈、磁贴）用它来回答「收藏里哪些节点真的能切过去」，
     * 返回值是**内核里的真名**，可以直接拿去 `switchNode` / 和 `now` 比较。
     */
    fun resolveFavorites(favorites: List<String>, all: List<String>): List<String> =
        favorites
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .distinct()
            .mapNotNull { resolveMemberName(it, all) }
            .distinct()
}
