# M5 路线图 —— 「不用记得」

> **基线**：`1dd4b6b`（Merge: v1.4.0）+ 工作区未提交改动（见 §0.6）
> **写于**：2026-12-26
> **本文档管什么**：M5（v1.5.x）的主题、功能清单、技术债排序、明确不做、交付节奏。
> **本文档不管什么**：具体实现步骤、子代理任务卡（那属于下一层的执行计划）。
> **上游文档**：`CREATIVE.md`（功能创意 + 排序）、`DESIGN.md`（交互痛点 + 该砍的）、
> `PLAN.md`（健康度 + M5 候选）、`RELEASE_PLAN.md`（v1.4.0 计划 + 推到 v1.5 的清单）。
> 本文档不重复它们，只做三件事：**校正事实、定主题、排优先级**。

---

## 0. 基线校正：先修四条错的事实

写路线图之前先把地基敲实。下面四条都是**已有文档写错、会直接导致 M5 排错优先级**的，
每条都给了可复跑的判据。不改，后面所有排序都建立在错的假设上。

### 0.1 `reply()` 漏斗**已经收口**了 —— ROADMAP 里那条待办是假的

`ROADMAP.md` 的「进行中 / 下一步」列着「`reply()` 漏斗剩余 3 处手拼回包」。**没有这 3 处。**

判据（`RELEASE_PLAN.md` 附录 C 自己给的那条命令）：

```bash
grep -c 'put("ok"' app/src/main/java/com/flykhan/openclash/MainActivity.kt   # → 3
```

**这个 3 是假阳性**：3 处命中里只有 `MainActivity.kt:343` 是可执行代码，而那一行就在漏斗内部
（`reply()` 拼信封的地方）；另外两处（`:401`、`:519`）是**注释**，内容恰恰是在解释「以前手拼、
现在不这么干了」。

真正的判据是「漏斗外部还有没有手拼信封」：

```bash
# 信封 id 的手拼（排除漏斗内部的 legacyIdField 别名和注释）
grep -n 'put("id"' app/src/main/java/com/flykhan/openclash/MainActivity.kt
# → :354  reply() 内部的 SSH 老协议别名（legacyIdField = true，设计如此）
#   :745  providerConnections 的连接 id —— 业务字段，不是信封
#   :961  profileToJson 的 profile id —— 业务字段，不是信封
```

结论：**`put("ok"` 收口判据 = 1（漏斗内部），手拼信封 = 0。这条待办划掉。**

顺带修一条判据本身：`RELEASE_PLAN.md` 附录 C 那条 `grep -c` 会数注释，**不能当验收判据用**。
换成：

```bash
grep -n 'put("ok"' app/src/main/java/com/flykhan/openclash/MainActivity.kt | grep -v '^\s*[0-9]*:\s*\*\|//'
```

### 0.2 「项目没引 appcompat」已经过时 —— 原生文案跟随 App 内语言的成本降了一档

`RELEASE_PLAN.md` §6.2 写着：

> **原生文案跟随 App 内语言切换** | **可行但成本 ≥1 天**，本版不做 | 需要 per-app language（API 33+）
> 或 AppCompat `setApplicationLocales`；**项目没引 appcompat**，minSdk 26 要自己重建 Context。

**项目引了，而且一直在用**：

```bash
grep -n 'appcompat' app/build.gradle.kts
# → implementation("androidx.appcompat:appcompat:1.7.1")
grep -n 'class MainActivity' app/src/main/java/com/flykhan/openclash/MainActivity.kt
# → class MainActivity : AppCompatActivity()
```

`AppCompatDelegate.setApplicationLocales()` 因此是**可用路径**，不用再手写 Context 重建。
剩下的成本只在服务侧（前台服务的 `getString` 不经过 AppCompat 的 base context，需要
`createConfigurationContext` 包一层），那是 0.5 天而不是 1 天。

**这条直接影响 §3.1 的 D1 怎么排**：先做「跟随系统语言」（0 新依赖、0 风险，工作区已在做），
再决定要不要做「跟随 App 内语言」。

### 0.3 README 说「翻译只做到四个地方」，实际五个页面都翻译完了

`README.md` 的 Known limitations 第一条：

> Done so far: the navigation, the top bar, the three-step guide and subscriptions.

`docs/releases/v1.4.0.md` 写的是「**Five pages are fully translated**」。实测站在 release notes 这边：

```bash
for f in app/src/main/assets/web/*.js; do echo "$(grep -o "t('[a-zA-Z0-9._]*'" $f | wc -l) $f"; done
#  17 app.js        32 onboarding.js   33 page-history.js   94 page-net.js
#  32 page-proxy.js 112 page-settings.js  110 page-sub.js
```

`page-net.js` 94 处、`page-settings.js` 112 处、`page-sub.js` 110 处 `t()` 调用 —— 这三个页面
（README 说「还没做」的）全都走 i18n 了。**README 那条 limitation 是旧的，该删。**

这不影响 M5 排期，但影响 §3.1 的 D1 范围：剩下的不是「前端页面没翻译」，而是
**原生侧 + 少数漏网的 key**（见 §3.1 D1 的证据）。

### 0.4 CREATIVE 说磁贴要自己反射 `startActivityAndCollapse` —— 实际有 androidx 兼容层

`CREATIVE.md` §1 把磁贴选择器最大的坑写成：

> `TileService.startActivityAndCollapse`……API 34 之前是 `Intent` 版本，34 起改成 `PendingIntent`……
> **必须走反射 + 降级**。

**不用了。** 项目已经在用 `androidx.core` 的兼容层，而且**已经在磁贴里跑了**：

```bash
grep -n 'TileServiceCompat\|PendingIntentActivityWrapper' \
  app/src/main/java/com/flykhan/openclash/tile/SwitchNodeTileService.kt
#  10: import androidx.core.service.quicksettings.PendingIntentActivityWrapper
#  11: import androidx.core.service.quicksettings.TileServiceCompat
# 257: TileServiceCompat.startActivityAndCollapse(
# 259:     PendingIntentActivityWrapper(this, REQUEST_PROXY_PAGE, proxyPageIntent(), 0, false)
```

`openProxyPage()`（`:255-262`）就是现成的样板。**磁贴选择器只需要照抄它，不需要新写反射。**

仍然需要反射的只有 `goAsync()`（`TileBridge.kt`，SDK 裁剪导致），那条 CREATIVE 说对了。

### 0.5 已核实修好的：编辑非激活路由器会覆盖激活路由器（DESIGN P0）

`DESIGN.md` §F 把这条列为 P0「正确性」，`RELEASE_PLAN.md` 的待办表里也有。**v1.4.0 已经修了**，
别重做：

- `page-settings.js:111` 有 `editingId`，保存时先按 `editingId` 找目标路由器（`:574-585`）；
  找不到时**宁可报错也不退回 `activeRouter()`**（`:576-582`，注释写明了为什么）。
- 原生侧 `saveProfile` 用 `existing` 回落密钥（`MainActivity.kt:563-565`），
  不会把 A 路由器的密钥写进 B。
- 新建路由器不再继承当前激活路由器的密钥（`page-settings.js:612-615`）。

### 0.6 工作区里**已经有并发的 M5 实现在跑**（本文档写作时的快照）

写这份文档时 `git status --short` 不是干净的。**这些改动不是本文档的作者做的**，
是并行的实现 agent 正在做 M5 的前两项。快照：

```
 M ROADMAP.md
 M app/src/main/assets/web/page-settings.js
 M app/src/main/java/com/flykhan/openclash/MainActivity.kt
 M app/src/main/java/com/flykhan/openclash/notify/NodeMonitorService.kt
 M app/src/main/java/com/flykhan/openclash/notify/NodeNotification.kt
 M app/src/main/java/com/flykhan/openclash/tile/SwitchNodeTileService.kt
 M app/src/main/res/values/strings.xml
?? app/src/main/java/com/flykhan/openclash/core/Diagnostics.kt      (667 行)
?? app/src/main/res/values-en/                                      (strings.xml + widget_strings.xml)
```

已经落地的（对照 §2 / §3）：

| 项 | 状态 | 证据 |
|---|---|---|
| **原生文案 i18n**（通知 / 磁贴 / 小组件） | 基本完成，待验证 | `values/strings.xml` +47 行、`values-en/` 新建；`NodeWidgetProvider.kt` 已有 17 处 `getString(R.string.…)`；`NodeNotification.ensureChannel` 改成每次重建渠道以跟随语言 |
| **一键诊断包** | 基本完成，待验证 | `core/Diagnostics.kt` 667 行（含 `maskHost` / `isPrivateHost` / `ssidHash` / `sha256Short`）；桥命令 `diagnostics`（`MainActivity.kt:871`）；设置页 `data-act="diagnostics"` + 复制按钮 |
| `onTimeout()` 静默停止 → 弹 Toast | 完成 | `NodeMonitorService.notifyTimeout()` |

**所以 §2 的功能清单里，F1 和 F5 标成「收尾」而不是「新做」。** 下面的排期按这个前提算。

**⚠️ 一个已知的并发风险**：`ROADMAP.md` 也被并发改了，而且它新加的那条
「`reply()` 漏斗剩余 3 处手拼回包」正是 §0.1 里那条**假待办**。合并前请把这条删掉，
否则下一个人会去「修」一个不存在的问题。

---

## 1. M5 的主题和范围

### 1.1 主题：**「不用记得」**（Stop Making Me Remember）

M5 只做一件事：**把用户被迫记在脑子里的东西，搬到 App 里。**

用户现在被迫记住四件事，每一件都对应 M5 的一个功能：

| 用户被迫记住 | M5 功能 | 消除了什么 |
|---|---|---|
| 「我现在连的是公司 WiFi，该切到公司路由器」 | **F1 自动选路** | 记住 + 手动切 + 切完记得切回来 |
| 「切节点要先点代理 tab，再点组卡片展开」 | **F2 全局节点条 + 选择面板** | 两次纯导航 |
| 「刚才切的是哪个来着？切错了要重走四步」 | **F3 最近使用 + 撤销** | 回忆 + 重走流程 |
| 「在桌面上切节点得先打开 App」 | **F4 磁贴复用面板** | 打开 App 这个动作 |
| 「报 bug 时该给维护者哪些信息」 | **F5 一键诊断包收尾** | 记忆 + 来回问 |

主题**不覆盖**的东西，一律不进 M5 —— 哪怕它很有价值。判据在 §1.2。

### 1.2 一条范围判据（防止范围蔓延）

> **进 M5 的功能必须满足：用户不需要先做一次判断。**

这条判据会砍掉一批看起来很好的东西：

- 「延迟优先自动切换」（CREATIVE #7）—— 用户要先判断「我关心延迟还是稳定」→ 不进。
- 「死节点批量清理」（CREATIVE #6）—— 用户要先判断「哪些算死」→ 不进。
- 「规则匹配测试」（CREATIVE #8）—— 用户要先判断「该测哪个域名」→ 不进。
- 「多路由器总览」（CREATIVE #5）—— 用户要先判断「看哪台」→ 不进（但它是 F1 的自然延伸，M6 候选）。
- 「打开即测速」（DESIGN B.2）—— 见 §4 的专门说明，它不进 M5 是**因为要等 F2 落地**，不是因为判据。

反过来，F1–F5 全部满足：它们都是「App 替用户做判断」或「App 把判断结果摆到眼前」。

### 1.3 容量

按「一个人、有真机（HONOR ANN-AN00 / Android 15 / SDK 35）、没有自动化测试」估：

| 阶段 | 内容 | 估时 |
|---|---|---|
| v1.5.0 | F1 自动选路 + F5 诊断包收尾 + 还债 D3 | 2.0 天 |
| v1.5.1 | F2 全局节点条 + 面板 + F3 最近使用 / 撤销 + 还债 D4 | 2.5 天 |
| v1.5.2 | F4 磁贴复用面板 + 还债 D2（无障碍机械层） | 1.5 天 |
| **合计** | | **6.0 天** |

裁剪线（§5.3）按这个容量定。

---

## 2. M5 功能清单（5 个）

排序 = 依赖顺序，不是价值顺序。F2 是地基（F4 复用它、F1 的结果由它显示）。

---

### F1 · 自动选路：让「该用哪台路由器」自己收敛

> 来源：`CREATIVE.md` Top 1（原方案是「WiFi 感知」）。**本文档对原方案做了一处重要修正**，
> 见下面「MVP 范围」。

#### 解决什么问题

多路由器是这个用户群的核心场景（家里 / 公司 / 其他），但现在切换全靠手：

- 在公司连上公司 WiFi，App 还在用家里的路由器 → 「代理全超时」→ 用户以为节点挂了，
  实际是**地址不对**。
- 切回来之后又经常忘记切回去。

`README.md` 的 Known limitations 和 `DESIGN.md` P3 都记了这条路径（换路由器 4～5 步，
切完还停在设置页）。而「连不上 / 全超时」是用户报的最多的问题类型。

**关键事实：`AndroidManifest.xml` 里没有 `ACCESS_FINE_LOCATION`。**
Android 12+ 读 WiFi SSID 需要 `ACCESS_FINE_LOCATION` **且用户已开定位**，拿不到时返回
`<unknown ssid>`。CREATIVE §2 自己也承认要降级，但没说清代价：为了一个「自动切路由器」，
要给一个局域网工具 App 加定位权限 —— 这是**信任成本**，而且国产 ROM 上拒绝率会更高。

#### MVP 范围（本文档的修正版）

**MVP 用「可达性」代替「SSID」，零新权限。**

```
每 60 秒（复用前台服务已有的采样节拍）：
  激活路由器 MihomoClient.version() 通？
    → 通：什么都不做
    → 不通：按顺序探测其他已配置路由器（各 3 秒超时）
         → 恰好一台通：切过去 + 通知「已自动切到 公司路由器」+ 刷小组件
         → 多台都通：**不切**（可达性分不出该用哪台，保持现状，通知里说明）
         → 全不通：不切，通知「路由器都连不上」
  用户手动切过路由器？→ 30 分钟内不自动覆盖（尊重用户意图）
```

**为什么这个修正更好**：

1. **零权限**。不需要定位，不需要运行时申请，不会在国产 ROM 上被拒。
2. **它拦的正是最高频的翻车**：换 WiFi 之后旧路由器不可达 → 探测到不可达 → 自动切到可达的那台。
   这就是「连上公司 WiFi 后家里路由器连不上」这个场景。
3. **SSID 绑定不是废弃，是降级到 v1.5.3+**：只有「两台路由器同时可达」时才需要 SSID 来区分
   （例如两台在同一网段、或走了 VPN）。那时候再引入定位权限，需求已经被真实场景证明了。
4. **它顺便覆盖了一类 SSID 覆盖不到的场景**：路由器改名、换 AP、手机连的是访客 WiFi。

**不做**（写进 §4 或 M6）：BSSID 绑定、地理围栏、按时间段切换、`BroadcastReceiver` 实时监听
（Android 8+ 必须运行时注册，App 死了就收不到；而且前台服务已经有 6 小时上限，别再叠一个）。

#### 实现要点

| 改哪 | 怎么改 |
|---|---|
| `notify/NodeMonitorService.kt` | 新逻辑挂在 `startHistorySampling()` 那个 `while` 循环里（已有 60 秒节拍，`:247-249`）。**不要新起服务** —— `dataSync` 有 6 小时硬上限，v1.4.0 刚为这个崩过一次 |
| `core/AppConfigStore.kt` | 复用 `listProfiles()` / `activeProfile()` / `providerFor()`；不新增存储 |
| `SecureStore.kt:120` `RouterProfile` | **MVP 不加字段**（可达性不需要）。SSID 字段留到二期 |
| 开关存储 | 复用 `notify/FailoverPrefs.kt` 的模式（DataStore），加 `autoRouterEnabled` + `lastManualSwitchAt` |
| `notify/NodeNotification.kt` | 新文案 key：`notif_router_auto_switched` / `notif_router_all_down` / `notif_router_ambiguous`。**必须同时加进 `res/values/strings.xml` 和 `res/values-en/strings.xml`** |
| `widget/WidgetRefresher.kt` | 切换成功后必须刷小组件 —— `CODE_REVIEW.md` P1-1 就是「自动切换成功后没刷小组件」，别重犯 |
| `notify/FailoverGuard.kt` | **必须协调**：选路改的是「哪台路由器」，守卫改的是「哪个节点」。两者并发会互相探到对方的中间状态。建议：选路期间暂停守卫（`guard.stop()`），切完 `guard.start()` 并 `resetBaseline()` |
| `assets/web/page-settings.js` | `data-group="automation"` 组（`:465`）加一个开关；文案走 `t()`，**key 必须进 `i18n.js`** |

**手动切换保护怎么实现**：`setActive` 桥命令（`MainActivity.kt:595`）里顺手写一个
`lastManualSwitchAt`。注意 `setActive` 也会被自动选路自己调用 —— 需要一个内部入口绕过，
否则自动切换会把保护期刷新掉。

#### 验收标准

1. 把激活路由器的 host 改成 `192.168.255.254`（不可达），另一台可达 →
   60 秒内自动切到可达那台；通知出现；`adb shell` 回读小组件节点名已变。
2. 手动切回原路由器 → 30 分钟内不再自动切走（用 `adb shell` 改时间或把保护期调短来测）。
3. 两台都可达 → **不切**，通知说明「两台都可达，保持当前」。
4. 全部不可达 → 不切，通知「都连不上」，**进程不崩**（`adb shell cat …/crash.log` 为空）。
5. 服务被系统 6 小时时限收走（`onTimeout`）后重启 → 自动选路仍然工作，不重复通知。
6. `bash tools/bridge-contract-test.sh` 通过（若新增了桥命令，必须先加进 `__CMDS_PLACEHOLDER__`）。

#### 风险

| 风险 | 后果 | 缓解 |
|---|---|---|
| **两个自动切换器打架** | 选路和故障自愈互相探到中间状态，切了又切回 | 选路期间停守卫；切换是单写入者 |
| **误切** | 用户正在用的路由器只是**暂时**不可达（路由器在重启），App 切走了 | 连续 2 次探测失败才动作（120 秒窗口）；手动保护期 30 分钟 |
| **Doze / 国产 ROM 冻结** | 协程被挂起，切换不实时 | 只能保证「醒来后收敛」。**写进 release notes 的「未验证」**，不要承诺实时 |
| **可达性 ≠ 正确** | 两台都通时切错 | MVP 明确「多台都通就不切」 |

---

### F2 · 全局节点条 + 节点选择面板

> **实现偏差（2026-12-26）**：MVP 实际**包含了打开即自动测速**，与本文档「不做 B.2」的决定相反。
> 原因：`coder-nodebar` 把它实现在 `app.js`（`testGroupNodes` + 30 秒 TTL），**没有动 `page-proxy.js` 的 `load()`**，
> 所以没有违反「一个文件一个写者」。收益是节点条打开时就能看到延迟，不用再点「测」。
> **结论：保留这个偏差，把 B.2 从未做清单里划掉。** 但记下：如果以后 `page-proxy.js` 的
> `load()` 要改，两处测速逻辑要合并。

> 来源：`DESIGN.md` B.1。`RELEASE_PLAN.md` §6.1 已经把它定为 **v1.5 的地基**
> （「B.2/B.3 都挂在上面」）。**这是 M5 的中心项**，理由见 §6。

#### 解决什么问题

`DESIGN.md` 的痛点表把账算得很清楚：

- **P1**：App 内切一个节点 = 4 步 + 2 次等待（点图标 → 点代理 tab → 点组卡片展开 → 点节点）。
  第 3 步是**纯导航**，不承载任何决策信息。
- **P4**：顶栏只有 host + 一个绿点，而绿点的条件是 `cfg` 存在（**「配过地址」不是「连得上」**）。
  路由器关机、密钥写错、不在局域网，点照样是绿的。
- **P6**：节点多了只能滚，没有搜索、没有最近使用。

而 App 外那三个入口（tile / 通知 / 小组件）已经证明「一次点击切节点」是这个 App 最自然的形态。
**一个控制类 App 的最快入口在壳外面，说明核心动作被埋了。**

#### MVP 范围

**做**：

- 顶栏状态条：`🇭🇰 香港01 · 42ms ▾`（点它拉起面板）。数据来自 `/proxies`，缓存 30 秒
  （照抄 `NodeNotification.groupsCached` 的模式，`DESIGN.md` B.1 明确要求）。
- 面板：`#app` **外面**一个固定 `div`（参考 `onboarding.js` 的做法 —— 引导层挂在 `#app` 外，
  `render()` 重建页面冲不掉它）。
- 面板内容：**收藏置顶 + 最近 5 个 + 当前节点打勾**，顶部一个搜索框（解 P6）。
- 点节点即切，面板自己收起。
- 面板底部一个「测」按钮 → 复用现有 `providerDelay`，**不做自动测速**（见下）。

**不做**（明确写下来）：

- **不做打开即自动测速**（DESIGN B.2）。理由：它要动 `page-proxy.js` 的 `load()`，
  而 B.1 已经要动同一个文件的模块级状态（`proxies` / `delays` / `epoch`）；
  `RELEASE_PLAN.md` §3.1 的铁律是「一个文件同一时间只有一个写者」。
  **B.2 推到 M6。**
- **不做延迟排序**（DESIGN B.2 提到「点表头排序」）。重排会让用户正在看的行跳走，
  和连接列表每 3 秒重排是同一类问题。M6 再议。
- **不做分组切换**（面板只显示主策略组，和 tile / 通知 / 小组件保持一致）。

**关于延迟的一个折中决定**：面板**显示当前会话内已测过的延迟值**（复用 `page-proxy.js`
现有的 `delays` 对象，零新存储），跨会话为空时显示「—」+ 一个「测」按钮。
这比 CREATIVE §1 的「面板不显示延迟」好，且成本为零；又比 B.2 的「打开即测速」便宜得多。

#### 实现要点

| 改哪 | 怎么改 |
|---|---|
| `assets/web/app.js` | 状态条加进 `render()` 的 header；**把 `switchNode()` 从 `page-proxy.js:353` 提到 `app.js`**，顺手把 `proxies` / `delays` / `epoch` 三个模块级状态一起搬 —— 不搬就会出现两份延迟数据（`DESIGN.md` B.1 明确警告过） |
| `assets/web/panel-node.js` | **新文件**。面板的渲染 + 交互。挂在 `#app` 外 |
| `assets/web/index.html` | 加 `<script src="panel-node.js">`。注意 `onboarding.js` 排在 `app.js` 之前，新文件的位置要按依赖排 |
| `assets/web/style.css` | 面板样式。**新颜色一律用 `var(--…)`**，不要往 81 处硬编码里再加 |
| `assets/web/i18n.js` | 新增 key（面板标题、搜索占位、测按钮、空态）。**zh-CN 和 en 必须成对**（`i18n.js` 头部约定第 4 条） |
| `page-proxy.js` | `switchNode` 搬走后，页面内调用改成 `window.OCApp.switchNode(...)` |

**不碰 Kotlin。** 切换走的是 `window.OCApp.api('/proxies/:group', {method:'PUT'})`，
`app.js:302` 的 `api()` 会自动经 `mapToBridge` 路由到 `providerSwitch` 桥命令。

#### 验收标准

1. **步数判据**：从桌面算起，切一次节点 = **2 步**（点图标 → 点状态条 → 点节点，其中第 1 步本来就要做）。
   截图 + 操作录屏。
2. 状态条在**四个 tab 下都在**，且显示的节点名与代理页的 ✓ 一致。
3. 状态条显示的是**真实连通性**：把路由器 host 改错 → 状态条变红/变灰，不再是无脑绿点（P4）。
4. 面板里搜「日本」→ 只显示含「日本」的节点；点一个 → 面板收起，节点切换成功。
5. 语言切成 English → 面板文案跟着变（`app.js:834` 的 `oc:langchange` 会整页重绘，面板在 `#app` 外，**需要自己监听**）。
6. 主题切成「纯黑」/「柔和」→ 面板跟着变（`getComputedStyle` 读回实际值 + 截图）。
7. 100+ 节点的订阅下，面板打开 < 300ms（搜索不卡）。

#### 风险

| 风险 | 后果 | 缓解 |
|---|---|---|
| **搬 `switchNode` 时出现两份 `delays`** | 代理页和面板显示不同延迟，用户以为有一个是错的 | 一次搬完 `proxies` / `delays` / `epoch` 三个；搬完 grep 确认 `page-proxy.js` 里不再有 `delays` 的定义 |
| **`/proxies` 100+ 节点 JSON 不小** | 面板打开变慢 | 30 秒缓存（DESIGN B.1 已给方案）；面板只渲染收藏 + 最近 + 搜索结果，不全量渲染 |
| **面板挂在 `#app` 外，语言/主题切换不跟随** | 切了语言面板还是中文 | 面板自己监听 `oc:langchange` 和主题变化事件 |
| **顶栏变高挤掉内容** | 小屏上首屏少一张卡片 | 状态条高度控制在 40dp 内；英文更长，必须真机验证 390px 宽度（v1.4.0 已经在这上面踩过一次） |

---

### F3 · 最近使用 + 撤销

> 来源：`CREATIVE.md` #4。`CREATIVE.md` 的排期表把它排在**第 1 位**（「无依赖，0.5 天」），
> 因为它是 F4（磁贴选择器）的数据依赖。

#### 解决什么问题

`DESIGN.md` P5：切错节点没有退路。切到 `REJECT`、切到一台已经挂了的节点、手滑切到邻居的节点，
都只能重新走一遍 4 步流程切回去 —— 而且「刚才那个节点」在 100+ 节点的列表里不好找。

技术上这是白送的：`switchNode()` 里本来就知道前一个 `now`。

#### MVP 范围

**做**：

1. **最近使用**：本地存最近 5 个切换过的节点，**按路由器隔离**，去重，按时间倒序。
   代理页顶部一行 chip（进 F2 的面板里也显示这一行）。
2. **撤销**：切节点成功后，toast 里带一个「撤销」按钮，5 秒内可点，点一下切回切换前的节点。

**不做**：跨路由器共享最近列表、最近使用的持久化加密（节点名不是隐私）、
「撤销」超过 5 秒（要做就做成「最近使用」chip，那是同一份数据）。

**与 `DESIGN.md` §E.3 的冲突怎么解**：E.3 说「行内『已生效 ✓』+ toast 说同一件事，留一处」。
折中：**只在需要给撤销按钮时才弹 toast，且文案与行内不重复** —— 行内显示「已生效 ✓」，
toast 只显示「撤销」两个字 + 倒计时。行内反馈保留（它贴着动作发生的位置）。

#### 实现要点

| 改哪 | 怎么改 |
|---|---|
| `assets/web/app.js` | 新模块级 `recentNodes`（`{ [profileId]: [node, …] }`）+ `localStorage` 持久化。**不需要新桥命令** —— 切换成功时前端已经拿到了新节点名 |
| `assets/web/app.js` 的 `toast()` | 支持 action 按钮（`DESIGN.md` §C.4 也提过这个改造：失败操作带「重试」）。**一处改造，两处受益** |
| `assets/web/panel-node.js`（F2） | 面板顶部渲染最近 chip 行 |
| `page-proxy.js` | 代理页顶部渲染同一行 chip（复用同一个渲染函数） |
| `assets/web/i18n.js` | 新 key：`common.undo` / `proxy.recent` / `proxy.undoDone` / `proxy.undoFailed` |

#### 验收标准

1. 切 5 次不同节点 → 最近列表 5 条、无重复、倒序。
2. 切第 6 个 → 最早那条被挤掉。
3. 切到路由器 B → 最近列表**不包含**路由器 A 的节点（隔离）。
4. 切换成功后 5 秒内点「撤销」→ 切回前一个节点，行内 ✓ 跟着变；toast 消失。
5. 撤销时目标节点已经不在组内 → toast 说清原因（不是静默失败）。
6. 杀掉 App 重开 → 最近列表还在。

#### 风险

| 风险 | 后果 | 缓解 |
|---|---|---|
| **和 F2 抢 `app.js`** | 两个功能同时改 `switchNode` 会冲突 | 必须同一个写者、同一批提交。**F2 和 F3 不能并行** |
| **toast 加 action 后挡住列表** | `DESIGN.md` §C.2 已经抱怨 toast 位置挡内容 | 顺手把 `.toast` 从屏幕正中挪到底部导航栏上方（`style.css:376`，现在是 `top: 50%`），8px 上滑淡入 |
| **撤销窗口内节点已被切换** | 撤销把用户切到一个他刚离开的节点 | 撤销前校验当前节点 === 切换后的节点；不一致就提示「节点已被切换」 |

---

### F4 · 磁贴复用同一个面板

> 来源：`CREATIVE.md` Top 3。**注意 §0.4：反射那条风险不存在了。**

#### 解决什么问题

`CREATIVE.md` §1 的诊断很准：**App 外最快的入口只能盲切。**

现在下拉控制中心点磁贴，只会在收藏节点之间**循环**。收藏超过 3 个，循环就变成了猜。
场景：在地铁上、手机在口袋里，只想切到「日本 02」—— 现在的路径是
解锁 → 开 App → 等 `/proxies` → 展开组 → 滚到那一行 → 点。

M1.5 用「只在收藏间循环」缓解了，但没有根治。

#### MVP 范围

**做**：单击磁贴 → 从底部升起一个半屏列表（收藏 + 最近 5 个 + 当前节点打勾）→ 点一行切换 →
面板自己收起 → 磁贴图标变成新节点名。顶部显示路由器名。

**不做**：搜索框、全量节点列表（100+ 节点在磁贴面板里没法滚）、分组切换、
**实时延迟**（要额外测速，面板打开会变慢 —— 和 F2 一样，显示会话内已测值）。

**顺带做一个减法**：通知里的「切换」动作（`NodeNotification.switchToNext()`，
`NodeNotification.kt` 的 `nextNode()`）现在在**主策略组里顺序切下一个**，
和磁贴的「在收藏间循环」是两套语义。`DESIGN.md` §E.4 和 `CREATIVE.md` 反功能 3 都建议处理它。
**F4 上线后，通知里的盲切是唯一「不可预期」的入口，留着会和新入口语义冲突。**
建议砍掉这个动作，只留「测速」和「停止」。成本：一行 `builder.addAction`。

#### 实现要点

| 改哪 | 怎么改 |
|---|---|
| `tile/SwitchNodeTileService.kt` | `onClick()` 从「循环」改成 `openTilePicker()`。**照抄 `openProxyPage()`（`:255-262`）**：`TileServiceCompat.startActivityAndCollapse(this, PendingIntentActivityWrapper(...))` |
| `tile/TilePickerActivity.kt` | **新文件**。`Theme.Translucent.NoTitleBar` + `BottomSheetDialog`，`exported="false"` |
| `AndroidManifest.xml` | 注册这个 Activity（`exported="false"`） |
| `res/layout/activity_tile_picker.xml` | 列表布局。**文案走 `strings.xml`**（`values/` + `values-en/`） |
| 数据源 | **复用 `SwitchNodeTileService` 里已有的 `groupsCached` + `GroupPicker.pickPrimaryGroup`**。不要新写一套主策略组选择算法 —— `CODE_REVIEW.md` P2-2 已经记了两套算法不一致的坑 |
| 降级 | `startActivityAndCollapse` 抛异常 → `startActivity(Intent)` 直接拉（不收起控制中心，体验差一点但功能在），并 `Log.w` |

**注意**：`goAsync()` 仍然要过 `TileBridge` 反射（SDK 裁剪），这条不变。

#### 验收标准

1. 点磁贴 → 面板出现，列出收藏，当前节点有 ✓。
2. 点一行 → 切换成功 → 面板收起 → 磁贴 subtitle 变成新节点名（`dumpsys` 或截图）。
3. 切换失败 → 面板**不关**，那一行标红并给出原因（超时 / 拒绝 / 不在组内）。
4. 收藏为空 → 打开 App 代理页（保持现状，`TileResult.openApp = true`）。
5. 降级路径：`TileBridge.goAsync` 返回 null 时（SDK 裁剪）仍能打开面板。
6. 语言切成 English → 面板文案是英文（`values-en/`）。

#### 风险

| 风险 | 后果 | 缓解 |
|---|---|---|
| **范围** | 新 Activity + 新布局 + 新数据流，1.5 天是紧的 | 超支就降级：**只做面板壳 + 收藏列表**，不做最近使用和路由器切换器 |
| **Android 14+ 后台启动 Activity 限制** | 降级路径 `startActivity` 在部分 ROM 被拦 | 主路径走 `startActivityAndCollapse`（系统允许）；降级失败就保持现在的循环行为 |
| **国产 ROM 对 QS 面板内 Activity 的兼容性** | 面板不弹出 | **只有一台荣耀设备，无法验证其他厂商。必须写进 release notes 的「未验证」** |
| **和通知盲切语义冲突** | 两个入口行为不一致 | 按上面的建议砍掉通知盲切 |

---

### F5 · 一键诊断包收尾

> 来源：`CREATIVE.md` Top 2。**工作区已经实现了 90%（§0.6），这里只剩验收 + 两个缺口。**

#### 解决什么问题

用户在 GitHub 上报「连不上」「全超时」，维护者要反复问：App 哪个版本、路由器什么型号、
密钥对不对、9090 通不通、SSH 通不通、当前节点延迟多少。来回三四轮才能定位，
而用户自己也不知道该提供什么。

**这是五个功能里唯一一个「做了之后维护成本下降」的**，而且它同时是用户自助工具：
跑一遍，八成能自己发现是密钥错了还是路由器没开机。

#### 已实现的部分（工作区，待验证）

- `core/Diagnostics.kt`（667 行）：`AppInfo` / `DeviceInfo` / `NetworkInfo` / `ConfigInfo` /
  `ConnectivityCheck` / `Report` 六个数据类；脱敏有 `maskHost()`、`isPrivateHost()`（RFC1918 +
  loopback + link-local + 常见本地域名）、`ssidHash()`、`sha256Short()`。
- 桥命令 `diagnostics`（`MainActivity.kt:871`）：只回 `markdown` + `summary`，
  **不回 `Report` 对象本身**（少一条出口）。
- 设置页 `data-group="app"` 里的「生成诊断报告」按钮 + 只读 textarea + 复制 / 关闭。

#### MVP 范围（剩下的）

**做**：

1. **补 `ACTION_SEND` 分享**：CREATIVE §3 要求「直接进系统分享面板」。现在只有「复制」。
   在 Kotlin 侧做（少一条桥命令），或者前端 `window.OCApp.share(text)` 桥命令。
2. **把 `settings.diag*` 系列 key 加进 `i18n.js`**：现在它们走 `tf(key, fallback)` 兜底
   （`page-settings.js:35-38`），**`i18n.js` 里 `diag` 的命中数是 0** →
   英文界面下这一整块会显示中文。这是 v1.4.0 i18n 的漏项。
3. **验证脱敏**：确认报告正文里没有 `apiSecret` / `sshPassword` / 完整 IP / SSID 原文。
4. **SSH 可达性要能区分「密码错」和「网络不通」**（CREATIVE §3 说「诊断里最有用的就是这一条」）。
   确认 `Diagnostics.collect` 的 SSH 检查真的区分了这两种，而不是都写成「失败」。

**不做**：完整日志导出（隐私风险大）、zip 附件、上传到任何服务器、路由器 `/proc` 信息。

#### 实现要点

| 改哪 | 怎么改 |
|---|---|
| `assets/web/i18n.js` | 加 `settings.diagTitle` / `diagHint` / `diagGenerate` / `diagGenerating` / `diagCopy` / `diagClose` / `diagEmpty`（中英成对） |
| `MainActivity.kt` 或新桥命令 | `share` 命令（`ACTION_SEND` + `text/plain`），或直接在 `diagnostics` 分支里带一个分享按钮的原生路径 |
| `assets/web/page-settings.js` | 加「分享」按钮；`diagBody` 已有结构 |
| `README.md` | Known limitations 里加一句「诊断报告里的节点名会保留（不是隐私），SSID 只留哈希」 |

#### 验收标准

1. **四种场景输出可区分**：正常 / 密钥错（401）/ 路由器不可达（超时）/ SSH 密码错。
   每种跑一次，报告里的「连通性」段必须四种不同。
2. **脱敏判据**（可机判）：
   ```bash
   # 报告正文里不能出现密钥字段名
   grep -c 'apiSecret\|sshPassword' <报告文件>   # → 0
   # IP 必须是打码形式
   grep -oE '([0-9]{1,3}\.){3}[0-9]{1,3}' <报告文件> | grep -v 'x\.x'   # → 空
   ```
3. 英文界面下生成报告 → 按钮文案是英文（`i18n.js` 补齐后）。
4. 点「分享」→ 系统分享面板出现，内容是 markdown 文本。
5. 报告里的节点名**保留**（这是设计决定，不是 bug），但要在 UI 上写一句提示。

#### 风险

| 风险 | 后果 | 缓解 |
|---|---|---|
| **诊断自己泄漏密钥** | 这是**安全回归**，比原来四个泄漏更糟（因为它主动生成一份可分享文本） | 上面第 2 条的可机判判据；`toMarkdown()` 是「唯一会变成公开文本的地方」（代码注释自己写了这句），逐字段复核 |
| **SSH 探测阻塞** | 3 秒超时被拉长，按钮一直转 | 统一 3 秒超时；前端 `bridgeCall('diagnostics', {}, 60000)` 已经给了 60 秒，够 |
| **用户把报告贴到公开 issue** | 节点名 + 路由器型号暴露 | 在生成结果的 UI 上写一句提示；SSID 已经是哈希 |
| **并发修改** | 工作区已有一份实现，另一个 agent 可能还在改 | **先确认工作区那份的最终状态，再动**。这是 §0.6 的并发风险 |

---

## 3. 技术债清单

分三档。**判据**：不还就影响「已发布功能的正确性 / 安全 / 已作出的承诺」= 必须还；
影响一致性但不阻塞 = 值得还；有触发条件才需要 = 先欠着。

### 3.1 必须还（4 项，占 v1.5.0 和 v1.5.2 的一部分）

#### D1 · 原生文案 i18n —— **进行中（§0.6），剩两段**

**证据**：

```bash
# 通知 / 磁贴 / 小组件的中文字面量（工作区已改成 getString，剩这些）
for f in $(find app/src/main/java -name "*.kt"); do \
  n=$(grep -o '"[^"]*[一-龥][^"]*"' $f | wc -l); [ "$n" -gt 0 ] && echo "$n $f"; done | sort -rn
#  13 MainActivity.kt      ← 原生错误串，会透到前端 toast
#   8 core/Diagnostics.kt  ← 新文件，报告正文里的中文
#   3 SecureStore.kt
#   3 core/ConfigCipher.kt ← 「密码错误」这类，会进 settings.importFailed
#   2 history/HistoryRecorder.kt
#   1 tile/TileBridge.kt   ← Log 用，不算用户可见
#   1 history/entities.kt
```

`res/values/strings.xml`（4 行 → 51 行）和 `res/values-en/` 已经在工作区建好，
`NodeWidgetProvider.kt` 已有 17 处 `getString(R.string.…)`。

**为什么必须还**：`README.md` 和 `v1.4.0.md` 都把它写成已知限制。它是「App 内切换语言」
这个 v1.4.0 主打功能的最后一公里 —— 用户切了 English，通知还是中文。

**MVP 范围**：

- 档 1（**必做**）：`MainActivity.kt` 的 13 处 + `ConfigCipher.kt` 的 3 处 → `strings.xml`。
  这些是**用户可见的错误文案**，且不依赖任何新机制。
- 档 2（**值得还**，见 §3.2 D6）：原生跟随 App 内语言（`AppCompatDelegate.setApplicationLocales`，
  §0.2 已确认可行）。
- 不做：`history/` 的 3 处（历史功能已下线，等 §3.3 D12 一起删）。

**验收**：

```bash
# 系统语言切英文后，通知 / 磁贴 / 小组件都是英文
adb shell "setprop persist.sys.locale en-US; setprop ctl.restart zygote"   # 或直接改设置
# 报告正文里没有中文
grep -c '[一-龥]' <诊断报告>   # → 0
```

#### D2 · 无障碍（TalkBack）机械层 —— **这是违约，不是可选项**

`ROADMAP.md:261` 的 M4 清单里「无障碍：TalkBack 标签、点击区域」**没有打勾**，
`RELEASE_PLAN.md` §6.1 写得很重：

> 无障碍 TalkBack 全量（PLAN D1） | v1.5.0 | 2~3 天，且要逐页改模板；
> **M4 承诺过顺延，必须在 v1.5.0 排进去，不能继续跳票**

**证据**（全仓库统计）：

```bash
grep -c 'aria-label\|role=' app/src/main/assets/web/*.js    # → 全 0
grep -c 'tabindex\|onClick' app/src/main/assets/web/app.js  # → 0
```

一个 `aria-label` 都没有。`navBtn(key, icon, label)` 已经有 `label` 参数，只是没渲染进
`aria-label`（`PLAN.md` D1 原话）。

**MVP 范围（拆两半，M5 只做机械的那半）**：

- **M5 做**：底部 4 个 tab、节点卡片、收藏星标、设置页每个按钮 → `aria-label` + `role` +
  点击区域 ≥ 48dp（`DESIGN.md` §C.1 第 3 条已经指出 ⚡ 的命中区只有约 26×18dp）。
  这是**机械劳动**，`PLAN.md` 说成本 2~3 天，机械那半约 1 天。
- **M6 做**：`page-net.js` 的实时表格改语义化列表（要改 DOM 结构，风险大）。

**为什么拆**：`PLAN.md` D1 把「表格改语义化列表」和「加 aria-label」写成一件事，
但前者是重构、后者是补属性。混在一起做，2~3 天会变成 4 天，然后继续跳票。

**验收**：TalkBack 打开后，底部 4 个 tab、节点卡片、收藏星标、设置页每个按钮都能读出
**「做什么」**，不是「按钮」或「⚡」。截图 + TalkBack 朗读文字记录。

#### D3 · 引导层语言切换 —— **0.2 天，v1.4.0 i18n 的漏项**

`v1.4.0.md` 的 Known limitations 自己写了这条：

> **The onboarding overlay does not re-render on language change** (it lives outside `#app`).

**根因**（代码级）：`onboarding.js` 头部注释第 2 条说明引导层挂在 body 下、`#app` 之外；
`app.js:834` 的 `oc:langchange` 监听只重建 `#app`。引导层自己用 `t()` 取词（32 处），
但**没有监听语言变化**，所以不重绘。

**修法**：在 `onboarding.js` 里加一个 `oc:langchange` 监听，重绘当前 step（`render()` 已有）。
**成本 0.2 天。**

**为什么必须还而不是值得还**：它是 v1.4.0 **刚做的功能的一个洞**，不是历史遗留。
0.2 天换掉一条 README 已知限制，性价比最高。

**验收**：引导层打开时切换语言 → 当前 step 文案立刻变，且停留在同一步（不跳回第 1 步）。

#### D4 · `GroupPicker` + `ConfigCipher` 单测 —— 项目零测试，先还这两处

`PLAN.md` §E1 的结论：**项目目前是零自动化测试**（`app/src/test` 和 `app/src/androidTest`
都不存在，`build.gradle.kts` 连 `testInstrumentationRunner` 都没配）。

**M5 只还两个纯函数**，理由：

1. **`GroupPicker`**：v1.4.0 最大的那个 P0（策略组选择错误，一直在看 GLOBAL）的震源。
   **它没有回归测试就一定会再犯。** 9 个调用点已经统一到它，是天然的收敛点。
   覆盖：`mode=rule` / `global` / `direct` / 未知 mode × 有 GLOBAL / 无 GLOBAL。
2. **`ConfigCipher`**：PBKDF2 + AES-GCM 是安全相关代码。
   覆盖：加解密往返、错误密码、篡改密文三条。

两个都不需要 Android 运行时，`testImplementation(junit)` 即可（`PLAN.md` E3-3 已经给过这个建议）。

**验收**：`./gradlew test` 绿；`GroupPicker` 的用例覆盖上面 6 种组合。

### 3.2 值得还（4 项）

#### D5 · 81 处硬编码颜色 → CSS 变量（**先做 `page-net.js` 的 53 处**）

**精确口径**（本文档重新数过，和 README 一致）：

```bash
grep -o '#[0-9a-fA-F]\{3,6\}\|rgba\?(' app/src/main/assets/web/*.js | cut -d: -f1 | sort | uniq -c
#  53 page-net.js   17 page-sub.js    9 page-proxy.js
#   1 page-history.js    1 page-settings.js      = 81
```

`style.css` 已有 82 行 `--` 变量定义，**变量体系是齐的**，缺的只是把 JS 里那 81 处换掉。

**为什么「值得还」而不是「必须还」**：它是视觉一致性，不阻塞功能。但它是 README 三条
已知限制里**最容易量化**的一条，而且**每加一个新页面就多一批**（F2 的面板就是新页面）。

**建议范围**：M5 只做 `page-net.js` 的 53 处（占 2/3，且是状态页流量图 / 日志面板，最刺眼），
其余跟随新页面顺带改。

**验收**：`grep -o '#[0-9a-fA-F]\{3,6\}\|rgba\?(' app/src/main/assets/web/page-net.js | wc -l`
从 53 → 0；三套主题下状态页截图对比。

**风险**：`page-net.js` 里有些是**语义色**（上传绿 / 下载蓝），直接换 `var(--green)` 可能撞主题。
要先在 `style.css` 补 `--chart-up` / `--chart-down` 语义变量。

#### D6 · 原生语言跟随 App 内语言

`RELEASE_PLAN.md` §6.2 说成本 ≥1 天且「项目没引 appcompat」—— **§0.2 已校正：appcompat 1.7.1
在依赖里，`MainActivity : AppCompatActivity()`。**

**做法**：`AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(lang))`。
Activity 侧自动生效；**服务侧**（前台服务的 `getString`）需要 `createConfigurationContext`
包一层，这是剩下那 0.5 天。

**为什么「值得还」而不是「必须还」**：档 1（跟随系统语言）已经能满足大部分用户 ——
手机系统语言是英文的人，App 内语言通常也是英文。跟随 App 内语言是「更一致」，不是「能用/不能用」。

**验收**：App 内切 English（系统语言仍是中文）→ 通知 / 磁贴 / 小组件变英文。

#### D7 · 小组件真轮询 + `NodeWidgetProvider.kt` 拆分

`PLAN.md` D2（3 天）、`RELEASE_PLAN.md` §6.1（推到 v1.5.0）。现状：
`updatePeriodMillis = 1800000`（30 分钟，Android 允许的最小值），`WidgetRefresher` 解决了
「切完立刻刷」，缺的是「用户没切、节点自己变了」的场景。

**为什么推到 M6**：它要引 WorkManager + 拆 853 行的 `NodeWidgetProvider.kt`，
而 v1.4.0 刚证明这个文件里的逻辑（多实例各跑一遍、共用 10 秒预算，`CODE_REVIEW.md` P2-5）
本身就有问题。**先修对，再加轮询** —— 顺序反了会把新问题叠在旧问题上。

#### D8 · 契约测试纳入新命令 + 补 `tools/i18n-check.js`

两个具体的缺口：

1. **`tools/i18n-check.js` 不存在**。`RELEASE_PLAN.md` 附录 C 写着 `node tools/i18n-check.js`，
   `tools/` 目录里没有这个文件。`v1.4.0.md` 说翻译是「checked programmatically for key parity」——
   那个脚本不在仓库里，**别人无法复跑这个判据**。
2. **新命令必须进契约测试**。`tools/bridge-contract-test.js:25` 有 `var cmds = __CMDS_PLACEHOLDER__;`，
   M5 新增 `diagnostics` 之后，这个列表要更新，否则新命令没有回包 id 的回归保护。

**为什么「值得还」**：D8-1 是**可复现性**问题（判据存在但别人跑不了），D8-2 是回归保护。
都不影响功能正确性。

**验收**：`node tools/i18n-check.js` 在干净 clone 上能跑；`bash tools/bridge-contract-test.sh`
覆盖 27 个命令（含 `diagnostics`）。

### 3.3 先欠着（有触发条件才做）

| # | 项 | 触发条件 | 依据 |
|---|---|---|---|
| D9 | `OkHttpClient` 单例化（`CODE_REVIEW.md` P2-8） | 出现「探测慢」的用户反馈 | 每次探测新建 client 再 shutdown；性能项，不影响正确性；要动 `MihomoClient` 的构造契约 |
| D10 | 小组件多实例共用请求（P2-5） | 有用户装第二个小组件 | 和 D7 同文件，等 D7 一起做 |
| D11 | 设置页「后端类型」下拉（`CREATIVE.md` 反功能 2） | **sing-box 真做完** | 只有 1/3 可用的下拉框是「半成品信号」，比没有更伤信任。`RouterProfile.backend` 字段保留，只是不在 UI 上暴露 |
| D12 | 删历史代码（`PLAN.md` C2，约 1700 行） | **v1.5 前没人提「想要历史」** | v1.4.0 只砍了 tab（5 行），代码留着。删它是减法，不是功能 |
| D13 | 国产 ROM 后台白名单引导页 | 收到第二台不同厂商设备的反馈 | 要厂商检测 + 深链 + 文案；**只有一台荣耀设备，无法验证其他厂商** |
| D14 | 事件时间线（替代流量历史） | F2/F3 上线后看用户反馈 | `DESIGN.md` §E.1 的替代方案。是「新产品点」，不属于「不用记得」主题 |
| D15 | 死代码 `isFailingOver`（P3-4）/ `catch` 吞 `CancellationException`（P3-2） | 顺手 | 要么删要么接上；接上要改 `ACTION_SWITCH` 逻辑，风险大于收益 |

---

## 4. 明确不做（防止范围蔓延）

这一节是本文档最重要的部分。项目已经堆了很多，M5 的价值来自**它没做什么**。

### 4.1 主题判据砍掉的（§1.2）

| 方向 | 为什么不做 | 去哪 |
|---|---|---|
| 延迟优先自动切换（CREATIVE #7） | 用户要先判断「我关心延迟还是稳定」→ 违反 §1.2 | M6 |
| 死节点批量清理（CREATIVE #6） | 用户要先判断「哪些算死」 | M6 |
| 规则匹配测试（CREATIVE #8） | 用户要先判断「该测哪个域名」 | M6 |
| 多路由器总览（CREATIVE #5） | 用户要先判断「看哪台」 | M6（F1 的自然延伸） |
| 全局设置速改（CREATIVE #10） | 改错端口 = 把自己锁在门外，手机上没有回滚路径 | backlog |

### 4.2 架构上不可行 / 不该做的

| 方向 | 结论 | 依据 |
|---|---|---|
| **有记忆的流量历史 / 事件时间线** | **M5 不做** | mihomo 没有全局累计值（`/connections` 的 `downloadTotal` 是内存计数器，内核重启归零）；`/traffic` 只有瞬时速率；采样受 `dataSync` 6 小时硬上限。**除非把采样搬到路由器侧**。事件时间线虽然可行，但它是新产品点，不是「不用记得」 |
| **突破 Android 15 的 6 小时限制** | 不可行 | 系统硬限制。换 `specialUse` 要在 manifest 申报用途、Play 会审，属于打擦边球 |
| **Tile 长按** | 不可行 | 裁剪过的 SDK 里 `TileService.onLongClick()` 被剥掉（`ROADMAP.md:122`），靠反射不稳定。**M1.5 已经试过并放弃了** |
| **sing-box / AdGuard 后端** | 不做 | 没有第二个后端可验证。写了就是「声称完成但实际有问题」的典型 |
| **TUN 模式开关** | 不做 | OpenClash 里 TUN 由 UCI 控制，改 mihomo 运行时配置会被下次重载覆盖；**TUN 开错会断网**。低价值 + 高风险 |
| **路由器配置写入（UCI / YAML 编辑）** | 不做 | 手机上改路由器配置，改错没有回滚路径，会把自己锁在门外。**SSH 通道能写，但能写不等于该写**。诊断和只读展示是安全的 |
| **按时间段的定时切节点** | 不做 | 需要常驻调度，而 `dataSync` 有 6 小时上限。**在解决调度问题之前，任何定时功能都是假的** |
| **下载测速（真实吞吐）** | 不做 | 会**消耗用户流量**（机场按量计费的比比皆是），测试文件可能被墙、可能触发机场异常流量检测。收益（一个数字）小于代价 |
| **完整规则引擎模拟（客户端解析 `/rules`）** | 不做 | 2MB 规则 + GEOIP 数据库 + RULE-SET 下载，3 天以上，正确性难保证 |
| **AI 助手 / 智能推荐节点** | 不做 | 需要 API（违反「不要后端」）或本地模型（体积和电量都不允许）。需求已被「延迟测试 + 收藏」覆盖 |
| **云端账号 / 多设备同步** | 不做 | `ROADMAP.md` 明确排除。加密导入导出已经覆盖「换机」这个真实需求 |
| **订阅链接在线转换（subconverter）** | 不做 | 需要后端，`ROADMAP.md` 明确排除 |
| **节点延迟趋势图** | 不做 | 依赖历史数据，而历史数据已被判定不可靠 |
| **小组件深度定制（多尺寸 / 多组 / 图表）** | 不做 | `updatePeriodMillis` 下限 30 分钟，小组件本来就刷新不动。加更多内容只会让每次刷新更慢。**先把轮询做对（D7），再谈定制** |
| **Wear OS / 手表控制** | 不做 | 用户画像里没有手表场景，要单独维护一套 UI。磁贴 + 通知已经覆盖「快速切」 |
| **FCM 推送保活 / 双进程互相拉活** | 不可行 | 国内无 Google 服务；Android 12+ 后台启动限制 + 国产 ROM 直接封杀 |
| **BSSID 绑定 / 地理围栏 / 按时间段切换** | M5 不做 | 见 F1。SSID 绑定本身是 F1 的二期，BSSID 和地理围栏连二期都不排 |

### 4.3 M5 内部砍掉的（重要，容易漏）

| 项 | 为什么砍 | 备注 |
|---|---|---|
| **打开即测速（DESIGN B.2）** | 依赖 F2 的面板，且要动 `page-proxy.js` 的 `load()` —— 和 F2 抢同一个文件 | **M6 第一个做**。F2 落地后它约 30 行 JS（`DESIGN.md` B.2 自己给的估算） |
| **延迟排序（DESIGN B.2 的表头排序）** | 重排会让用户正在看的行跳走 | 和连接列表每 3 秒重排是同一类问题 |
| **面板里的分组切换** | 磁贴 / 通知 / 小组件都只显示主策略组，面板保持一致 | 一致性 > 功能 |
| **最近使用的跨路由器共享** | 语义上是错的（A 路由器的节点在 B 上可能不存在） | F3 明确按路由器隔离 |
| **无障碍的表格语义化（`page-net.js`）** | 要改 DOM 结构，风险大 | D2 拆两半，这半进 M6 |
| **诊断包的完整日志导出 / zip / 上传** | 隐私风险大，且没有后端 | F5 明确不做 |
| **通知里的盲切动作** | F4 上线后它是唯一「不可预期」的入口 | **建议砍掉**，只留「测速」和「停止」（`DESIGN.md` §E.4 的两个选项之一） |
| **触觉反馈（DESIGN C.3）** | 要加桥命令 + 设置开关，和「不新增桥接命令」的范围原则冲突 | `RELEASE_PLAN.md` §6.1 已推到 v1.5.0，M5 继续推 |
| **错误态按原因分流（DESIGN C.4）** | 中等成本，属于打磨不是主题 | M6 |
| **换路由器后自动回代理页（DESIGN P3）** | 极小，但和 F2 抢 `page-settings.js` | 顺手做，不单独排 |

---

## 5. 分阶段交付节奏

### 5.1 文件所有权（一条铁律：一个文件同一时间只有一个写者）

沿用 `RELEASE_PLAN.md` §3.1 的规则。M5 的文件归属：

| 阶段 | 独占文件 | 说明 |
|---|---|---|
| **v1.5.0** | `notify/NodeMonitorService.kt`、`notify/NodeNotification.kt`、`core/AppConfigStore.kt`、`SecureStore.kt`、`res/values*/strings.xml`、`assets/web/i18n.js`、`assets/web/onboarding.js` | 原生侧 + 设置页开关。**不碰 `app.js` / `page-proxy.js`**，和 v1.5.1 完全隔离 |
| **v1.5.1** | `assets/web/app.js`、`assets/web/page-proxy.js`、`assets/web/panel-node.js`（新）、`assets/web/style.css`、`assets/web/index.html`、`assets/web/i18n.js` | **纯前端**。`i18n.js` 在两个阶段都改，所以 v1.5.0 的 i18n 改动必须先提交 |
| **v1.5.2** | `tile/SwitchNodeTileService.kt`、`tile/TilePickerActivity.kt`（新）、`AndroidManifest.xml`、`res/layout/activity_tile_picker.xml`、`res/values*/strings.xml` | 磁贴侧。和 v1.5.1 共享 `i18n.js`（面板文案），但 v1.5.1 已提交 |

**`i18n.js` 是唯一跨阶段的文件** —— 这是 v1.5.0 必须先提交的原因。

### 5.2 每阶段交付什么

#### v1.5.0（2.0 天）—— 「先让它自己选对」

- [ ] **F1 自动选路**（可达性优先，零权限）
- [ ] **F5 诊断包收尾**（分享 intent + `i18n.js` 补 key + 脱敏判据）
- [ ] **还债 D3** 引导层语言切换（0.2 天）
- [ ] **还债 D1 档 1**：`MainActivity.kt` 13 处 + `ConfigCipher.kt` 3 处中文 → `strings.xml`
- [ ] 版本号：`versionCode` 1 → 2，`versionName` → `1.5.0`
      （`app/build.gradle.kts` 现在还是 `versionCode = 1`，`PLAN.md` E2 说这是**真 bug**：
      versionCode 不变会导致侧载升级失败。**这个必须在 v1.5.0 修掉**）

**发版判据**：F1 的 6 条验收 + F5 的 5 条验收 + D3 的 1 条。

#### v1.5.1（2.5 天）—— 「打开就能切」

- [ ] **F2 全局节点条 + 选择面板**（含搜索、收藏置顶、最近、✓、会话内延迟、「测」按钮）
- [ ] **F3 最近使用 + 撤销**（同一批文件，同一批提交）
- [ ] **还债 D4**：`GroupPicker` + `ConfigCipher` 单测 + `./gradlew test` 进构建流程
- [ ] **顺手**：`.toast` 挪到底部导航栏上方（`style.css:376`）

**发版判据**：F2 的 7 条 + F3 的 6 条。**核心数字：切一次节点 4 步 → 2 步。**

#### v1.5.2（1.5 天）—— 「把面板接到最快入口」

- [ ] **F4 磁贴复用面板**（新 `TilePickerActivity` + 照抄 `openProxyPage`）
- [ ] **减法**：砍掉通知里的盲切动作
- [ ] **还债 D2**：无障碍机械层（4 tab + 节点卡片 + 星标 + 设置页按钮）

**发版判据**：F4 的 6 条 + D2 的 TalkBack 朗读记录。

### 5.3 裁剪线（按顺序砍）

如果只有 4 天：

1. **先砍 F4**（v1.5.2 整段）→ 磁贴保持现在的循环行为，release notes 写明
   「磁贴选择器推迟」。F2 的面板已经让 App 内变成 2 步，**核心体验已经到位**。
2. **再砍 F3 的撤销**（保留最近使用 chip）→ 撤销是「退路」，最近使用是「不用记」。
   后者价值更高。
3. **再砍 D1 档 1**（原生错误串 i18n）→ 通知 / 磁贴 / 小组件已经英文化（工作区），
   错误串透出中文是可接受的降级。

**绝对不能砍的**：D2 无障碍（违约）、D3 引导层（0.2 天）、`versionCode` 修正（真 bug）。

---

## 6. 如果只能做一件事

### 推荐：**F2 · 全局节点条 + 节点选择面板**

不是 CREATIVE 说的「WiFi 自动切换」，也不是 DESIGN 说的「顶栏节点条」——
是**同一个东西，但我给出不同的理由**。

#### 为什么是它

**1）它是 M5 另外两个功能的地基，不是并列项。**

- **F4（磁贴选择器）复用它**：磁贴面板和 App 内面板是同一个组件、同一份数据、同一套交互。
  先做磁贴 = 把同一套 UI 写两遍。
- **F1（自动选路）的显示器是它**：路由器自动切了，**用户必须看得见**。
  否则「自动切换」就变成了「静默地换了一台路由器」—— 而这正是这个项目反复踩的坑
  （`PLAN.md` §0.1：v1.2.0 声称密钥离开了 JavaScript，实际四处泄漏；
  `ROADMAP.md` 的 M1.5：Tile 盲切「没什么用」）。
  **状态条就是自动选路的可信度来源。** 没有它，F1 反而更危险。

**2）它解三个痛点，其他功能只解一个。**

`DESIGN.md` §D 已经算过：P1（切节点 4 步）、P4（不知道当前节点）、P6（节点多找不到）。
F1 只解「换路由器」，F3 只解「切错了」，F4 只解「在桌面上」。

**3）它修的是产品定位的倒挂，不是加功能。**

`DESIGN.md` §D 的原话：现在 App 外（tile / 通知 / 小组件）能一步切节点，App 内要四步。
**一个控制类 App 最快入口在外壳外面，说明核心动作被埋了。**
这不是新功能，是把已有功能挪到它该在的位置。

**4）它风险最低，且可度量。**

- 纯 WebView，**不动 Kotlin、不动网络层**（`DESIGN.md` §D 第 3 条）。
- 判据是硬的：**切一次节点的步数 4 → 2**。能写进 release notes 的数字。
- 对比 F1：F1 有「静默切错路由器」的风险，而且它的正确性依赖「可达性 ≠ 正确」这个假设。

**5）`RELEASE_PLAN.md` 已经把它定为 v1.5 的地基**（§6.1：「B.2/B.3 都挂在上面」）。
本文档只是把「地基」和「主题」对上。

#### 为什么不是 CREATIVE 的 Top 1（自动切换）

CREATIVE 的理由是「它是十个功能里唯一消除动作的」。**这句话是对的，但不够。**

「消除动作」如果不附带「让用户知道发生了什么」，就变成了「静默地替用户做决定」。
这个项目已经因为「静默地做错事」付过四次代价（`ROADMAP.md` 新增的「v1.4.0 修了什么」：
策略组选错、配置没恢复、密钥泄漏、6 小时崩溃 —— **四个都是静默的**）。

所以正确的顺序是：**先有显示器（F2），再有自动行为（F1）。**

#### 如果只能做两件

**F2 + F1**。一个让用户 2 步切节点，一个让「该用哪台路由器」不用用户管。
两个合起来才是完整的「不用记得」。

#### 如果只能做一件，且必须包含原生侧

**F1 自动选路**（而不是 F2）—— 但前提是**同时**把状态条做了最小版
（顶栏显示「当前路由器 + 当前节点」，只读，不拉起面板，约 20 行 JS）。
没有这个显示器，F1 不该单独上线。

---

## 附录 A：验收命令速查

```bash
# ── 构建与产物 ──
bash tools/build-check.sh
adb shell dumpsys package com.flykhan.openclash | grep -i version   # versionCode / versionName

# ── 崩溃与日志 ──
adb shell cat /sdcard/Android/data/com.flykhan.openclash/files/crash.log
adb shell cat /sdcard/Android/data/com.flykhan.openclash/files/debug.log

# ── i18n ──
node tools/i18n-check.js                 # ⚠️ 该文件当前不在仓库里，见 D8
node tools/i18n-check.js --scan

# ── 桥接契约 ──
bash tools/bridge-contract-test.sh

# ── §0.1 的 reply() 判据（注意：RELEASE_PLAN 附录 C 那条会数注释，是假阳性）──
grep -n 'put("ok"' app/src/main/java/com/flykhan/openclash/MainActivity.kt | grep -v '^\s*[0-9]*:\s*\*\|//'

# ── §3.1 D1 的原生中文残留 ──
for f in $(find app/src/main/java -name "*.kt"); do \
  n=$(grep -o '"[^"]*[一-龥][^"]*"' $f | wc -l); [ "$n" -gt 0 ] && echo "$n $f"; done | sort -rn

# ── §3.1 D2 的无障碍基线（当前应全为 0）──
grep -c 'aria-label\|role=' app/src/main/assets/web/*.js

# ── §3.2 D5 的硬编码颜色 ──
grep -o '#[0-9a-fA-F]\{3,6\}\|rgba\?(' app/src/main/assets/web/*.js | cut -d: -f1 | sort | uniq -c

# ── §2 F5 的脱敏判据 ──
grep -c 'apiSecret\|sshPassword' <诊断报告文件>                                  # → 0
grep -oE '([0-9]{1,3}\.){3}[0-9]{1,3}' <诊断报告文件> | grep -v 'x\.x'          # → 空

# ── 主题计算样式断言（真机）──
adb shell am start -n com.flykhan.openclash/.MainActivity \
  --es js "JSON.stringify([getComputedStyle(document.body).backgroundColor,getComputedStyle(document.documentElement).getPropertyValue('--bg')])"
```

## 附录 B：本文档引用的证据（可复跑）

| 结论 | 判据 |
|---|---|
| `reply()` 漏斗已收口 | `grep -n 'put("ok"' MainActivity.kt` → 3 处，1 处代码（`:343` 漏斗内）+ 2 处注释（`:401`/`:519`） |
| appcompat 已引且在用 | `grep -n appcompat app/build.gradle.kts` → `1.7.1`；`MainActivity : AppCompatActivity()` |
| 五个页面前端已翻译 | `grep -o "t('…'" page-net.js` → 94；`page-settings.js` → 112；`page-sub.js` → 110 |
| 磁贴不需要自己反射 | `SwitchNodeTileService.kt:257` 已在用 `TileServiceCompat.startActivityAndCollapse` |
| 编辑非激活路由器已修 | `page-settings.js:111` `editingId`；`:574-585` 保存目标选择；`:576-582` 找不到时宁可报错 |
| 无障碍基线为 0 | `grep -c 'aria-label\|role=' assets/web/*.js` → 全 0 |
| 硬编码颜色 81 处 | `grep -o '#[0-9a-f]\{3,6\}\|rgba\?(' assets/web/*.js \| wc -l` → 81（page-net 53） |
| 原生文案 i18n 已在飞 | `git status --short` → `values/strings.xml` M、`values-en/` ??、`NodeNotification.kt` M |
| 诊断包已在飞 | `core/Diagnostics.kt` 667 行（untracked）；`MainActivity.kt:871` `"diagnostics"` 分支 |
| 诊断 key 未进 i18n | `grep -c diag assets/web/i18n.js` → 0；`page-settings.js:35` 的 `tf()` 兜底 |
| manifest 无定位权限 | `AndroidManifest.xml` 只有 INTERNET / ACCESS_NETWORK_STATE / FOREGROUND_SERVICE / FOREGROUND_SERVICE_DATA_SYNC / POST_NOTIFICATIONS |
| 小组件轮询 30 分钟 | `res/xml/widget_node_info.xml` → `updatePeriodMillis="1800000"` |
| 引导层不跟随语言 | `app.js:834` `oc:langchange` 只重建 `#app`；`onboarding.js` 头部注释第 2 条 |
| 零自动化测试 | `app/src/test`、`app/src/androidTest` 均不存在；`build.gradle.kts` 无 `testInstrumentationRunner` |
| `versionCode` 仍是 1 | `app/build.gradle.kts` → `versionCode = 1`、`versionName = "1.4.0"` |
