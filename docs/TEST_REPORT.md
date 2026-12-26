# 真机测试报告

测试日期：2026-12-26
设备：荣耀 ANN-AN00 / Android 15 / API 35（序列号 `AGQVVB2B21000212`）
APK：`versionName=1.3.0`（`dumpsys package` 读取，安装时间 `2026-12-26 11:29:26`）

> **关于 APK 版本的重要说明（影响结论适用范围）**
> 任务给出的 APK 路径是 `app/build/outputs/apk/debug/app-debug.apk`，本会话开始时（11:24）我读到设备上装的是 **`versionName=1.0 / versionCode=1`，lastUpdateTime 11:20:10**。
> 测试进行中（**11:29:26**）设备上的包被替换成了 **1.3.0**（`adb install` 重装，工作区里同时存在 `OpenClashPanel-1.3.0.apk`，11:07 生成；`app-debug.apk` 在 11:37 又被重新构建了一次）。
> 因此：11:24–11:29 的观察针对 1.0；**11:29 之后的全部结论针对设备上实际运行的 1.3.0**，而不是任务指定的那个 `app-debug.apk`。
> 重装期间还观察到一个副作用：重装后 App 的 Web 层状态没有恢复，页面出现「未配置」（见 3.3、1.5）。我后来用 bridge `setActive` 把原 profile 重新设为活跃（id 未变，`a06e067c-…`），配置本身没有丢失。

## 测试环境

| 项 | 值 |
|---|---|
| 路由器 | `192.168.66.1:9090`，mihomo `v1.19.35` |
| 路由模式 | `mode=rule`（**关键**，见 1.4），TUN `enable=false` |
| 主策略组 | 见下方「关于主策略组的发现」 |
| 当前节点 | `GLOBAL.now` = `🔰 选择节点.now` = `🇭🇰 香港S02 | IEPL`（测试前后一致，已恢复） |
| 节点健康 | 47 个节点里 38 个测得出延迟，9 个全超时（`🇯🇵 免费-日本1..7`、`🇯🇵 日本S05/S06 | 下载专用`） |
| 收藏节点 | 2 个：`["日本S01 | IEPL", "🇭🇰 香港S02 | IEPL"]`，**第一个是失效收藏**（见 1.6） |
| 网络 | 手机与路由器同局域网，App 直连 9090，全程未出现控制面不通 |
| 常驻通知权限 | `POST_NOTIFICATIONS: granted=true` |

### 关于「主策略组」的发现（本次最重要的环境事实）

mihomo 的 `/proxies` 里有两个大 Selector：

```
 59 成员  'GLOBAL'         now='🇭🇰 香港S02 | IEPL'
 47 成员  '🔰 选择节点'     now='🇭🇰 香港S02 | IEPL'
```

App 的 `NodeNotification.pickPrimaryGroup()` 规则是「第一个 `type == Selector` 里成员最多的组」（`NodeNotification.kt:109-115`），`MihomoClient.groups()` 没有过滤 `GLOBAL`（`MihomoClient.kt:92-118`）。实测 App 侧看到的组列表前两名就是 `GLOBAL(59)`、`🔰 选择节点(47)`，因此 **App 认定的「主策略组」是 `GLOBAL`，不是用户以为的 `🔰 选择节点`**。

而路由器工作在 `rule` 模式：`GLOBAL` 这个选择器只在 `global` 模式才参与路由，**在 rule 模式下改了它不影响任何真实流量**。这一条直接决定了第 1 项功能的实际效果，也是本次最严重问题的根因。

交叉证据：小组件持久化状态里 `group=GLOBAL`（见 2.2）。

### 并发操作说明

测试期间确认过有其它 agent 在同一台设备上操作（logcat 里出现非我注入的 `[PROBE] onPageFinished …` 脚本日志、我的 `am start` 被投递到已存在实例、11:29 的 APK 重装）。11:30 之后 lead 协调为独占设备，第 1 项（需要 ~100 秒安静窗口）与第 2、3 项均在此之前/之后各自独立完成，结论未受影响。

---

## 1. 节点故障自愈

### 结果：⚠️ 部分通过

自愈机制的**代码路径是通的**（探测 → 连续 3 次失败 → 切到收藏节点 → 通知），在任务指定的模拟场景下**实测成功**；但**它监控的策略组是错的**（`GLOBAL` 而不是 `🔰 选择节点`），对真实流量**无效**，属严重缺陷。

### 测试步骤与观察

| # | 步骤 | 观察 | 结论 |
|---|---|---|---|
| 1 | 打开设置页 | 「节点故障自愈」卡片存在，标题、说明、复选框「自动切换到备用节点」齐全 | ✅ |
| 2 | 检查收藏 | 设置页显示「2 个收藏」；bridge 读出 `["日本S01 | IEPL","🇭🇰 香港S02 | IEPL"]` | ⚠️ 见 1.6 |
| 3 | 复选框默认值 | `getFailoverStatus` → `enabled=false`，DOM 上 `checked=false` | ✅ 默认关闭 |
| 4 | 打开复选框（常驻通知**未**启动） | toast：`已保存，开启常驻通知后生效`；`enabled=true, running=false` | ✅ 文案如实 |
| 5 | 启动常驻通知，再打开复选框 | toast：`已开启自动切换`；`enabled=true, running=true`；hint 变成 `已开启：每 30 秒探测一次当前节点，连续约 90 秒不可用就自动切到收藏的备用节点。` | ✅ |
| 6 | **模拟故障**（任务给的原命令：`GLOBAL → REJECT`） | 11:31:23 注入，**11:32:37 自动切回** `🇭🇰 香港S02 | IEPL`（74 秒）；日志 `failover REJECT -> 🇭🇰 香港S02 | IEPL (group=GLOBAL), attempt 1/3`；通知文案 `节点 REJECT 不可用，已切到 🇭🇰 香港S02 | IEPL` | ✅ 自愈链路成立 |
| 7 | **反向验证**：把 `🔰 选择节点` 切到死节点 `🇯🇵 免费-日本7-Ver.2` | 观察 110 秒：守卫**毫无动作**（`FailoverGuard` 日志为空），`🔰 选择节点.now` 一直是死节点，通知还停在「已切到 香港S02」 | ❌ 真实故障检不出来 |

**步骤 6 的时间线（路由器侧 curl 每 10 秒采样，未做任何人工干预）**

```
11:31:23 注入前      GLOBAL.now = 🇭🇰 香港S02 | IEPL
11:31:23 PUT → 204   GLOBAL.now = REJECT
[+10s..+70s]         GLOBAL.now = REJECT        ← 守卫在计数
[+80s]               GLOBAL.now = 🇭🇰 香港S02 | IEPL   ← 已自动切回
```

对应 logcat（唯一一行，后续 130 秒内没有第二次切换）：

```
12-26 11:32:37.894 I FailoverGuard: failover REJECT -> 🇭🇰 香港S02 | IEPL (group=GLOBAL), attempt 1/3
```

通知栏截图（`/tmp/test-12-shade-failover.png`）里显示：

```
OC 面板 · ↑ 0 B/s ↓ 0 B/s
OC 面板
已自动切换：REJECT → 🇭🇰 香港S02 | IEPL
[切换] [测速] [停止]
```

**步骤 7 的采样（说明为什么这条是硬伤）**

```
[+10s..+110s] GLOBAL.now=🇭🇰 香港S02 | IEPL   选择节点.now=🇯🇵 免费-日本7-Ver.2
FailoverGuard 日志：空
```

`REJECT` 的延迟探测确实会失败，这点我单独验过（`GET /proxies/REJECT/delay?...` → `HTTP 503 {"message":"An error occurred in the delay test"}`），所以步骤 7 里守卫「没反应」不是探测能力问题，而是**它根本不去探 `🔰 选择节点`**。

### 发现的问题

**P0-1｜自愈监控的是 `GLOBAL`，不是真正承载流量的 `🔰 选择节点`**
- 证据链：`pickPrimaryGroup()` 规则 + `groups()` 不过滤 `GLOBAL` → App 侧组列表 `GLOBAL(59)` 最大；`failover … (group=GLOBAL)` 日志；小组件状态 `group=GLOBAL`。
- 后果一（漏报）：`🔰 选择节点` 挂掉时守卫探的是健康的 `GLOBAL`，**永远不触发**（步骤 7 实测 110 秒无动作）。
- 后果二（空转）：即使触发了（步骤 6），切的是 `GLOBAL`。路由器是 `mode=rule`，`GLOBAL` 不参与路由 → **切了也白切，用户流量仍然走死节点**。
- 同一个错组问题也存在于常驻通知显示的「当前节点」和小组件（都读 `GLOBAL.now`），只是这两个组当前值恰好相同，平时看不出来。

**P1-2｜失效收藏：`日本S01 | IEPL` 缺 `🇯🇵` 前缀，不是任何策略组成员**
- 收藏是精确字符串匹配（`FailoverGuard.pickTarget`：`group.all.contains(it)`）。`GROUP.all` 里只有 `🇯🇵 日本S01 | IEPL`。
- 后果：实际可用的备用节点只有 1 个（`🇭🇰 香港S02 | IEPL`），而它正好是当前节点。按 `pickTarget` 逻辑，**当前节点就是它时 `candidates` 为空 → 返回 null → 直接 `giveUp`**，即「备用节点也不可用」。也就是说当前配置下自愈只能在「故障节点不是香港S02」时救一次。
- 这条是**代码 + 数据推断**，没有实测（需要构造「香港S02 自身挂掉」的场景，超出本次时间预算）。

**P2-3｜首次进入设置页时，提示文案在「开关关闭」时也写「已保存…」**
`failoverHint()` 的判断顺序是「没收藏 → 服务没跑 → 已开启 → 已关闭」，服务没跑时先命中「已保存。开启下面的「常驻通知」后才会生效…」。截图 `/tmp/test-01-settings.png`：开关明明是关的，提示却说「已保存」。首次打开会让人以为已经存了什么。

**P2-4｜从设置页启动常驻通知后，自愈提示不刷新**
启动服务后 `getFailoverStatus` 已是 `running=true`，但 hint 还停在「已保存…」（`start-monitor` 的点击处理没有调用 `updateFailoverUi()`），必须退出页面重进才更新。证据：`/tmp/test-09-monitor-on.png` + console `OC_FOSTATUS_AFTER={"enabled":false,"running":true}` 与 `OC_HINT="已保存。…"` 同时出现。

**P3-5｜自愈通知 24 小时内不消失**
`failoverMessage` 有 24h TTL。步骤 7 期间节点真的挂了、没自愈，通知栏却还挂着「已切到 🇭🇰 香港S02 | IEPL」——用户会以为一切正常。

### 截图证据

| 文件 | 内容 |
|---|---|
| `/tmp/test-01-settings.png` | 设置页「节点故障自愈」卡片（1.0 包，11:24） |
| `/tmp/test-04-settings-card.png` | 同上，1.3.0 包（11:27），开关关闭 |
| `/tmp/test-07-toast-off.png` | 关闭时 toast「已关闭自动切换」 |
| `/tmp/test-10-failover-on.png` | 开关已勾选 + hint「已开启：每 30 秒探测一次…」 |
| `/tmp/test-11-notify-failover.png` | 自愈后通知（折叠态） |
| `/tmp/test-12-shade-failover.png` | 通知栏展开：「已自动切换：REJECT → 🇭🇰 香港S02 | IEPL」 |

---

## 2. 小组件轮询

### 结果：⚠️ 部分通过

轮询周期与「切节点主动刷新」两条都拿到了硬证据；**桌面小组件上的「↻」刷新按钮没测到**（找不到小组件在桌面的可见位置）。

### 2.1 `updatePeriodMillis` 是否真的是 30 分钟：✅ 是

两个独立来源，都不是看源码猜的：

1. **APK 内实际打包值**（`aapt2 dump xmltree` 直接读 APK 里的 `res/xml/widget_node_info.xml`）：

```
A: …:minWidth(0x0101013f)=250.000000dp
A: …:minHeight(0x01010140)=110.000000dp
A: …:updatePeriodMillis(0x01010250)=1800000
A: …:resizeMode(0x01010363)=0x00000003
A: …:minResizeWidth(0x01010395)=200.000000dp
A: …:minResizeHeight(0x01010396)=110.000000dp
A: …:targetCellWidth(0x01010634)=4
A: …:targetCellHeight(0x01010635)=2
```

2. **系统是否真的接受了这个值**（`dumpsys appwidget`，AppWidgetService 里登记的 provider）：

```
[199] provider … ComponentInfo{com.flykhan.openclash/com.flykhan.openclash.widget.NodeWidgetProvider}
  min=(64001x28161)  minResize=(51201x28161) updatePeriodMillis=1800000 resizeMode=3 widgetCategory=1 zombie=false
```

`64001/256 = 250dp`、`51201/256 = 200dp`，与 XML 一致；`updatePeriodMillis=1800000` 说明系统**没有**把它当非法值丢掉。这是「30 分钟轮询确实生效」最有力的证据。

### 2.2 切节点后小组件主动刷新：✅ 生效

小组件会把渲染结果落到 `SharedPreferences`（`widget_node_state_v2`，键 `node / group / delay / lastUpdate`），这是**不依赖肉眼**的证据通道。切换前后各读一次：

```
基线   11:41:20  node=🇭🇰 香港S02 | IEPL   delay=47   lastUpdate=1798255768285  group=GLOBAL
切换   11:41:29  bridge providerSwitch(GLOBAL → 🇯🇵 日本S01 | IEPL) → {"switched":true} (136ms)
切换后 11:41:29  node=🇯🇵 日本S01 | IEPL   delay=134  lastUpdate=1798256487675  group=GLOBAL
恢复   11:42:07  node=🇭🇰 香港S02 | IEPL   delay=48   lastUpdate=1798256524845  group=GLOBAL
```

- `lastUpdate` 从 `…768285` 变成 `…487675`，差 719,390 ms ≈ 12 分钟 —— **距上一次轮询不足 30 分钟**，系统轮询不可能在这时候触发，只能是 `WidgetRefresher` 的事件驱动刷新。
- 刷新不只换了节点名，还重新测了延迟（47 → 134 → 48），说明走的是完整重渲染。
- 三次切换、三次 `lastUpdate` 都跟着变，可重复。

### 2.3 桌面「↻」刷新按钮：❓ 未测到

- 小组件实例确实存在且已绑定到桌面：`Widgets: [0] id=29 … HostId{… pkg:com.hihonor.android.launcher}`，且有实时 RemoteViews（`views=android.widget.RemoteViews@d82a11c`）。
- 但我在桌面上找不到它：按 HOME 进的是荣耀的**应用抽屉**（`/tmp/test-08-home-1.png`、`/tmp/test-17-home-p2.png`、`/tmp/test-18-home-p2b.png`、`/tmp/test-19-home-p3.png` 都是抽屉/应用页，没有小组件）。抽屉式桌面下我没法把小组件滚到可见位置。
- 因此「点 ↻ 是否刷新」**未验证**，不做结论。

### 发现的问题

**P1-6｜小组件读的也是 `GLOBAL`**（`group=GLOBAL`，见 2.2）——与 P0-1 同源。小组件显示的节点/延迟是 `GLOBAL.now` 的，不是用户实际在用的 `🔰 选择节点`。

### 截图证据

`/tmp/test-08-home-1.png`、`/tmp/test-17-home-p2.png`、`/tmp/test-18-home-p2b.png`、`/tmp/test-19-home-p3.png`（证明桌面可到达的页面里都没有小组件，用于说明「↻ 未测」的原因）。

---

## 3. 延迟测试（回归验证）

### 结果：✅ 通过（桥/原生层）；UI 层未验证（被「未配置」挡住，见 3.3）

之前「全部超时」的根因是节点名没做 URL 编码，修法是 `MihomoClient.encodeSegment()`（`URLEncoder.encode(...).replace("+","%20")`，`MihomoClient.kt:49-50`、`137-149`）。回归结果：

### 3.1 桥层：6 个节点，5 个出数字，死节点正确超时

走的是 App 真实代码路径（`bridgeCall("providerDelay")` → `MihomoProvider.delay` → `MihomoClient.delay`）：

| 节点名 | 返回 | 耗时 |
|---|---|---|
| `🇭🇰 香港S01` | `delay=39` | 254 ms |
| `🇭🇰 香港S02 \| IEPL` | `delay=67` | 270 ms |
| `🇯🇵 日本S01 \| IEPL` | `delay=90` | 305 ms |
| `🇸🇬 新加坡S03 \| IEPL \| x2` | `delay=45` | 204 ms |
| `DIRECT` | `delay=74` | 312 ms |
| `🇯🇵 免费-日本7-Ver.2`（已知死节点） | `delay=null, message="超时或请求失败"` | 5137 ms（=5s 超时，符合预期） |

带 emoji、空格、`|`（含两个 `|`）、纯 ASCII 的名字全部正常 → **URL 编码问题确认已修**。同一时刻用 curl 直连路由器对照，数值同量级（curl 47ms / App 67ms，属正常抖动）。

### 3.2 小组件/通知里的测速：✅

2.2 里小组件延迟值随切换变化（47 → 134 → 48），说明小组件侧的测速也在工作。

### 3.3 UI 层（点开节点延迟 / 组头 ⚡ / 全部测速）：❓ 未验证

代理页在 1.3.0 包上**一直显示「还没配置路由器」**，节点行、`.delay` 元素、`.group-test`（⚡）、`[data-act="test-all"]` 全都渲染不出来（DOM 查询结果全是 0）：

```
OC_UI_DELAY_SPAN=false            ← 页面上没有 .delay 元素
OC_UI_GROUP_TEST_BTNS=0           ← 没有 ⚡ 按钮
OC_UI_ALL_BTN=false               ← 没有「全部测速」按钮
```

而**同一时刻原生侧完全正常**（App 自己的 `debug.log` 里就在打这些）：

```
onCreate view=proxy
bridge listProfiles -> {"ok":true,"profiles":[{"id":"a06e067c-…","name":"默认","host":"192.168.66.1","port":"9090","favorites":["日本S01 | IEPL","🇭🇰 香港S02 | IEPL"]}],"activeId":"a0…"}
```

截图 `/tmp/test-13-delay-single.png`、`/tmp/test-14-delay-group.png`、`/tmp/test-15-delay-all.png`：整页「还没配置路由器 / 去设置」。

**结论**：这不是「App 读不到配置」（原生 `listProfiles`/`providerGroups`/`providerDelay` 全部成功），而是 **Web 层首帧渲染在配置异步到达之前完成、之后没有重绘**，导致代理页永久停在「未配置」。我没能在 UI 上点到延迟区域，所以**任务要求的第 3 项 UI 回归属于未验证**——桥层验证不能替代 UI 验证，但至少证明修的那段代码是好的。

### 发现的问题

**P1-7｜Web 层「未配置」状态与原生状态不一致，且不自愈**
- 代理页：原生有活跃 profile，页面仍显示「还没配置路由器」（连续 3 次启动、11:36 / 11:38 / 11:41 都复现）。
- 设置页头部状态点也错了：`/tmp/test-10-failover-on.png` 里头部是红点「未配置」，但下面的路由器卡片同时显示「默认 / 当前 / 2 个收藏」。同一份 state 两处结论相反。
- 另一处相关现象：给 MainActivity 传 `--es js_b64` 时，如果 Activity 已在运行（`am start` 被投递到 top 实例），**注入的 JS 不会执行**——MainActivity 没有 `onNewIntent()` 处理，`js_b64` 只在 `onPageFinished` 里读一次。测试时必须先 `force-stop`（或先 BACK 让 Activity 销毁、进程保留）再启动，否则会静默失败。这会让手工/自动化测试出现「看起来没反应」的假故障，建议补 `onNewIntent`。

---

## 附：工作区里新出现的 `GroupPicker.kt` 是否能修掉 P0-1？（实测推演，重要）

我写这份报告时（11:44），工作区里刚出现 `app/src/main/java/com/flykhan/openclash/core/GroupPicker.kt`（未跟踪新文件，应是 `coder` 在修「多 Selector 下自愈/小组件选组不一致」）。它的新算法是「**含收藏最多的组**，命中数相同取成员更多的」。

**用路由器实时数据推演这个新算法，结论是：在当前收藏下它仍然会选中 `GLOBAL`，P0-1 不会被修掉。**

```
GroupPicker 新算法排序（命中收藏数, 成员数, 组名）—— 前 5：
  hits=1 members=59  'GLOBAL'
  hits=1 members=47  '🔰 选择节点'
  hits=1 members=31  '☁️ OneDrive'
  hits=1 members=13  '🌏 爱奇艺&哔哩哔哩'
  hits=0 members=6   '🎮 Steam 商店/社区'
→ 新算法会选: GLOBAL
```

原因：用户收藏里的 `日本S01 | IEPL` 是**失效收藏**（缺 `🇯🇵`，P1-2），对任何组都是 0 命中；唯一有效的收藏 `🇭🇰 香港S02 | IEPL` 同时存在于 `GLOBAL`、`🔰 选择节点`、`OneDrive`、`爱奇艺&哔哩哔哩` 里，四者都是 1 命中 → 平分后按成员数取大 → `GLOBAL(59)` 赢。

要让 P0-1 真正被修掉，需要三者之一（**测试建议，不是我的改动**）：
1. 候选组里**排除 `GLOBAL`**（它是内核的全局选择器，rule 模式下不承载路由，任何「主组」算法都不该选它）；
2. 修掉失效收藏后，「命中收藏数」才可能拉开差距——但即便如此，只要收藏同时落进 `GLOBAL` 和真实组，平分逻辑还是会选 `GLOBAL`；
3. 平局时优先**非 `GLOBAL`** 的组。

另外 `GroupPicker` 的注释里说旧实现有两份且不一致（`NodeNotification.pickPrimaryGroup` 取成员最多、`NodeWidgetProvider.pickGroup` 取含收藏最多）——我这边的实测支持这个判断：测试中小组件状态 `group=GLOBAL`、守卫日志 `group=GLOBAL`，两者恰好一致是因为当前配置下两种算法都落到 `GLOBAL`，**不一致的问题被当前配置掩盖了**，换个收藏分布就会暴露。

---

## 未测试的部分（及原因）

| 项 | 原因 |
|---|---|
| 自愈「备用节点全挂 → 放弃」分支（`onGiveUp` 通知） | 需要连续构造 3 次切换失败 + 冷却 120 秒，超出本次时间预算；P1-2 已用代码+数据推断其触发条件 |
| 自愈在「当前节点就是唯一有效收藏」时的行为 | 同上（属 P1-2 的推断，未实测） |
| 30 分钟轮询的真实周期效果 | 等不了 30 分钟；已用 `aapt2` + `dumpsys appwidget` 证明系统接受了 `1800000`，属间接证据 |
| 小组件「↻」按钮点击 | 荣耀抽屉式桌面下找不到小组件可见位置（实例存在、有 RemoteViews，但可到达的桌面页面里没有它） |
| 延迟测试的 UI 路径（点节点延迟 / 组 ⚡ / 全部测速） | 被 P1-7「代理页永久未配置」挡住，渲染不出可点的元素 |
| `adb input tap` 真机点击（任务提示的坐标偏移问题） | 因上一条，用 JS 直接 `element.click()` 驱动 DOM 也拿不到元素，未进入「点得准不准」的阶段 |
| 任务指定的 `app-debug.apk`（1.0）上的复测 | 11:29 设备上被换成 1.3.0，之后没有回装；1.0 上的结论只有 11:24–11:29 那几条（设置页卡片存在） |

---

## 总体结论

- **延迟测试（刚修的 bug）：✅ 通过。** 桥层 5/5 有效节点都出数字（含 emoji/`|`/空格），死节点正确返回超时。修复确认有效。UI 路径因另一个 bug 未能验证。
- **小组件轮询：⚠️ 部分通过。** 30 分钟周期有双重硬证据；「切节点 → 主动刷新」实测生效（`lastUpdate` 在切换后 9 秒内变化，且距上次轮询仅 12 分钟，排除系统轮询）。「↻」按钮未测到。
- **节点故障自愈：⚠️ 部分通过，且有一个 P0。** 机制能跑通（实测 74 秒自动切回 + 通知），但它监控的是 `GLOBAL` 而不是承载流量的 `🔰 选择节点`：真实故障**检不出来**（110 秒无动作），检出来也**切了没用**（rule 模式下 `GLOBAL` 不参与路由）。**在修掉 P0-1 之前，这个功能对用户没有实际保护作用。**

### 发现的问题清单（按严重度）

| 级别 | 问题 | 位置 | 实测？ |
|---|---|---|---|
| P0-1 | 自愈/通知/小组件都监控 `GLOBAL`，而非真实路由组 `🔰 选择节点` → 漏报 + 切了无效 | `NodeNotification.pickPrimaryGroup()`、`MihomoClient.groups()` 不过滤 `GLOBAL` | ✅ 实测（步骤 6/7） |
| P1-2 | 收藏 `日本S01 | IEPL` 缺 `🇯🇵` 前缀 → 实际只有 1 个可用备用，且当前节点就是它时直接放弃 | `FailoverGuard.pickTarget` + 用户数据 | ⚠️ 推断 |
| P1-7 | Web 层「未配置」与原生不一致且不自愈（代理页永久「还没配置路由器」，设置页头部红点与卡片矛盾） | 前端配置加载/重绘时序 | ✅ 实测 |
| P2-3 | 开关关闭时提示仍写「已保存…」 | `page-settings.js:33-35` | ✅ 实测 |
| P2-4 | 启动常驻通知后自愈提示不刷新 | `page-settings.js:428-440` 未调用 `updateFailoverUi()` | ✅ 实测 |
| P3-5 | 自愈通知 24h 内不消失，真实故障未自愈时会造成误导 | `NodeMonitorService` notice TTL | ✅ 实测 |

### 测试后的现场恢复（全部已核验）

| 项 | 恢复结果 |
|---|---|
| `GLOBAL.now` | `🇭🇰 香港S02 | IEPL` ✅ |
| `🔰 选择节点.now` | `🇭🇰 香港S02 | IEPL` ✅ |
| 自愈开关 | 恢复为 **关闭**（原始默认值，`setFailoverEnabled(false)` → `enabled=false`） |
| 常驻通知服务 | **未运行**（与测试前一致；测试中启动过，测试结束前已随进程结束） |
| 收藏节点 | 保持原样 2 个（含失效的那个），未增删 |
| profile | 保持原样 1 个（原 id `a06e067c-…`；测试中为绕过 P1-7 曾误建一个副本，已 `deleteProfile` 删除并 `setActive` 回原 profile） |
| 代码 | **未修改任何代码**（`git status` 里那些 `M`/`??` 是其它 agent 的改动，不是我改的） |

### 证据清单

- 截图：`/tmp/test-01-settings.png`、`test-03-inject-check.png`、`test-04-settings-card.png`、`test-05-toggle-on.png`、`test-06-checked-visual.png`、`test-07-toast-off.png`、`test-09-monitor-on.png`、`test-10-failover-on.png`、`test-11-notify-failover.png`、`test-12-shade-failover.png`、`test-13-delay-single.png`、`test-14-delay-group.png`、`test-15-delay-all.png`、`test-16/17/18/19-home*.png`
- 关键日志：`logcat` 中 `FailoverGuard: failover REJECT -> 🇭🇰 香港S02 | IEPL (group=GLOBAL), attempt 1/3`（11:32:37.894）
- App 自身调试日志：`/sdcard/Android/data/com.flykhan.openclash/files/debug.log`
- 小组件状态：`/data/data/com.flykhan.openclash/shared_prefs/widget_node_state_v2.xml`
- 系统侧：`dumpsys appwidget`（provider `[199]`，`updatePeriodMillis=1800000`）、`dumpsys notification --noredact`
- APK 元数据：`aapt2 dump xmltree app/build/outputs/apk/debug/app-debug.apk --file res/xml/widget_node_info.xml`
