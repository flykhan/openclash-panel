# 技术调研

> 调研对象：OpenClash Panel（Android App 控制路由器 OpenClash / mihomo 内核）
> 调研时间：2026-12-26
> 项目现状：`targetSdk = 36`、`compileSdk = 37`、`minSdk = 26`；已有 M3 流量历史（SQLite + 前台服务 60 秒采样）

**阅读约定**：每条结论都标注来源类型。

- 🟦 **官方文档** —— 上游仓库文档、Android 官方文档、源码
- 🟩 **社区实践** —— 开源项目、issue、PR、第三方博客
- 🟥 **推测** —— 我的推断，未经验证，需要真机验证

---

## 1. mihomo 的流量统计能力

### 结论（一句话）

**mihomo 没有原生的流量统计 / 历史接口**：唯一带累计值的字段是 `/connections` 的 `downloadTotal` / `uploadTotal`，而这两个值是**纯内存的原子计数器，内核重启即归零、不落盘**；`/traffic` 只给实时速率。想做历史统计，只能在客户端自己维护账本。

### 详细发现

#### 1.1 完整端点清单里没有统计端点 🟦

官方 API 文档（[meta-docs/docs/api/index.en.md](https://github.com/MetaCubeX/meta-docs/blob/main/docs/api/index.en.md)）列出的全部端点：

`/logs`、`/traffic`、`/memory`、`/version`、`/cache/fakeip/flush`、`/cache/dns/flush`、`/configs`、`/configs/geo`、`/restart`、`/upgrade`、`/upgrade/ui`、`/upgrade/geo`、`/group`、`/group/{name}`、`/group/{name}/delay`、`/proxies`、`/proxies/{name}`、`/proxies/{name}/delay`、`/providers/proxies`、`/providers/rules`、`/rules`、`/rules/disable`、`/connections`、`/connections/{id}`、`/dns/query`、`/storage/{key}`、`/debug/gc`、`/debug/pprof`

**没有任何** `/statistics`、`/traffic/history`、`/usage` 之类的端点。

#### 1.2 累计值是内存计数器，重启归零 🟦

源码证据（`Meta` 分支）：

- 路由目录下**没有** `traffic.go` / `statistics.go`。`hub/route/` 只有 `cache.go`、`common.go`、`configs.go`、`connections.go`、`ctxkeys.go`、`dns.go`、`doh.go`、`errors.go`、`external.go`、`groups.go`、`patch_android.go`、`provider.go`、`proxies.go`、`restart.go`、`rules.go`、`server.go`、`storage.go`、`upgrade.go`
- `hub/route/connections.go` 的 `GET /connections` 直接返回 `statistic.DefaultManager.Snapshot()`
- `tunnel/statistic/manager.go` 里：

```go
uploadTotal   atomic.Int64
downloadTotal atomic.Int64

func (m *Manager) Total() (up, down int64) {
	return m.uploadTotal.Load(), m.downloadTotal.Load()
}

func (m *Manager) ResetStatistic() {
	m.uploadTotal.Store(0)
	m.downloadTotal.Store(0)
}
```

`ResetStatistic()` 就是直接 `Store(0)`，没有任何持久化调用。**内核重启 / 配置热重载后累计值从 0 重新开始**。

> 这一点对项目很关键：`ROADMAP.md` 里记的「App 重启后 map 为空，第一批采样按新连接处理（增量偏大）」是 App 侧的问题；而**内核重启导致的累计值跳变**是 mihomo 侧的问题，两者叠加会让历史数据出现毛刺。

#### 1.3 `profile:` 段不管流量 🟦

`profile:` 段只有两个开关（[mihomo wiki](https://wiki.metacubex.one/config/general/)、[meow-config RawProfile](https://docs.rs/meow-config/latest/meow_config/raw/struct.RawProfile.html)）：

- `store-selected` —— 持久化策略组的手动选择
- `store-fake-ip` —— 持久化 fake-ip 映射

两者都写进 **`cache.db`（bbolt 格式）**，与流量统计无关。社区 issue 也印证了这一点：用户把 `store-selected` 当流量持久化开关用，结果只是节点选择被记住了（[openwrt-fchomo issue #53](https://github.com/fcshark-org/openwrt-fchomo/issues/53)）。

#### 1.4 `/storage/{key}` 理论可用，但不建议 🟦 + 🟥

`hub/route/storage.go` 暴露了一个通用 KV 存储：

- `GET` / `PUT` / `DELETE /storage/{key}`
- value 必须是合法 JSON，**单值上限 1MB**
- 底层是 `cachefile.Cache().GetStorage/SetStorage/DeleteStorage`，即同一个 `cache.db`

**理论**上 App 可以把聚合后的流量数据写进去。但 🟥 我推测这不可靠，理由：

1. `cache.db` 在 OpenClash 的「小闪存」模式下被搬到内存：OpenClash 会把 `cache.db` 等文件从 `/etc/openclash/` 软链到 tmpfs `/tmp/etc/openclash/`，**重启即丢**（[OpenClash issue #5249](https://github.com/vernesong/OpenClash/issues/5249)、[PR #5396](https://github.com/vernesong/OpenClash/pull/5396)）
2. bbolt 需要 `mmap`，jffs2 / ubifs 这类持久分区不支持 `MAP_SHARED`，所以 ShellCrash 干脆把 `cache.db` 软链到 tmpfs（[ShellCrash PR #1298](https://github.com/juewuy/ShellCrash/pull/1298)）
3. 这是 mihomo 自己的缓存库，App 往里写数据会和内核抢锁、被内核的写入逻辑影响

#### 1.5 社区方案：都是「客户端记账」 🟩

搜到的方案**无一例外**都是轮询 `/connections` 自己算增量：

| 项目 | 做法 | 状态 |
|------|------|------|
| [foru17/neko-master](https://github.com/foru17/neko-master) | 流量可视化面板，实时 + 30min/1h/24h 趋势，4.5k stars | 活跃（2026-12-14） |
| [Nick-LCY/ClashExporter](https://github.com/Nick-LCY/ClashExporter) | Prometheus exporter，5 秒轮询 `/connections`，增量归账到 `(device, site, proxy)` | 活跃（2026-10-28） |
| [qwqVictor/clash-traffic-monitor](https://github.com/qwqVictor/clash-traffic-monitor) | 同上，单二进制 Go 服务，只暴露 `/metrics` | 活跃（2026-11-30） |
| [bdliangxy/mihomo-traffic-monitor](https://github.com/bdliangxy/mihomo-traffic-monitor) | 终端工具，SQLite 持久化，按域名/进程/节点排行 | 活跃（2026-08-29） |
| [clash-nyanpasu PR #5477](https://github.com/libnyanpasu/clash-nyanpasu/pull/5477) / [PR #5518](https://github.com/libnyanpasu/clash-nyanpasu/pull/5518) | 客户端侧 redb 存储，按分钟/小时分桶记账，连接关闭时落账 | 已合并（2026-09/10） |

`Nick-LCY/ClashExporter` 的 README 把问题说得最直白：

> mihomo 的 `/connections` 接口只暴露**当前活跃连接**的列表……接口不提供任何历史累计值……exporter 必须在本地维护一份**有状态的账本**……**已知损失边界**：连接在最后一次轮询到连接关闭之间产生的流量不可观测，上限约为一个轮询间隔。

**这就是「有损采样」的固有边界，不是实现问题。**

### 对项目的建议

1. **放弃「让内核统计」的幻想，客户端记账是唯一正解**。项目现有的 `HistoryRecorder.computeDeltas()` 思路（连接 ID → 上次累计值 → 差值累加）与社区所有方案一致，方向是对的。
2. **必须处理内核重启导致的累计值跳变**。当前 `computeDeltas` 用 `coerceAtLeast(0L)` 把负数钳到 0，这在「内核重启后累计值变小」时能防住负增量，但**会丢掉内核重启前后那部分流量**。建议在采样里同时记录 `/connections` 的 `downloadTotal`/`uploadTotal` 作为「内核纪元」探针：一旦发现总值比上次小，就判定内核重启过，清空内存基线并打一条日志（而不是静默钳 0）。
3. **不要用 `/storage/{key}` 存流量**。理由见 1.4。
4. **采样间隔别太密**。60 秒一次对「15–60 分钟」的需求来说过密：连接频繁开关的短连接流量会丢（损失上限 = 一个轮询间隔），而长连接每 60 秒一条 SQLite 行，30 天保留期下数据量可观。建议采样间隔与业务需求对齐（如 5 分钟），并考虑对 `samples` 表做降采样归档。

---

## 2. OpenClash 的流量数据

### 结论（一句话）

**OpenClash 没有暴露任何流量统计数据**：UCI 里叫 `traffic_control` 的那一组是**分流控制**（哪些流量走内核），不是统计；LuCI 界面上显示的「流量」是**实时读 mihomo `/connections` 的 `uploadTotal`/`downloadTotal`**（进程内累计，重启归零）；既没有历史流量 API / CLI，`/etc/openclash/` 下也没有流量数据文件。

### 详细发现

#### 2.1 UCI 里的「流量」是分流控制，不是统计 🟦

`luci-app-openclash/luasrc/model/cbi/openclash/settings.lua` 里 `s:tab("traffic_control", ...)` 下的全部选项：

| UCI 项 | 含义 |
|--------|------|
| `router_self_proxy` | 路由器自身流量是否走代理 |
| `disable_udp_quic` | 禁用 QUIC |
| `skip_proxy_address` | 跳过代理的地址 |
| `common_ports` | 常用端口代理模式 |
| `china_ip_route` | 大陆 IP 路由 |
| `china_ip_route_domain_source` | 大陆域名来源 |
| `intranet_allowed` / `intranet_allowed_wan_name` | 仅允许内网 |
| `lan_interface_name` | LAN 接口 |
| `local_network_pass` / `chnroute_pass` | 绕过列表 |

**没有一项是流量统计 / 历史 / 限额。** 另有一个 `lan_ac_traffic` 段（`settings.lua:275`），是「指定端口的本地流量不过内核」，同样不是统计。

#### 2.2 LuCI 上的「流量」直接来自 mihomo `/connections` 🟦

`luci-app-openclash/luasrc/controller/openclash.lua` 的 `action_toolbar_show()`：

```lua
-- the totals are cumulative, the page turns two samples into the current rate
local connections_raw = core_api_get("/connections")
local connections = connections_raw and json.parse(connections_raw) or nil
if type(connections) == "table" and type(connections.uploadTotal) == "number"
    and type(connections.downloadTotal) == "number" ...
    connection = type(connections.connections) == "table" and #connections.connections or 0
    sample_valid = true
    up_total = connections.uploadTotal
    down_total = connections.downloadTotal
```

源码注释自己写明了：**总数是累计值，页面用两次采样算速率**。也就是说 LuCI 那个流量数字 = mihomo 内存计数器的原样转发，**重启归零、没有历史**。

`/toolbar_show` 的完整返回：`sample_valid`、`connections`、`up_total`、`down_total`、`mem`、`cpu_ticks`、`cpu_count`、`load_avg`（见 [OpenClash 官方用户指南 §15.1](https://github.com/vernesong/OpenClash/blob/dev/.github/skills/openclash-user-guide/15-api.md)）。

#### 2.3 逐设备流量走的是 conntrack，不是代理口径 🟦

`action_clients_stats()`：

```lua
local acct = fs.readfile("/proc/sys/net/netfilter/nf_conntrack_acct")
...
local file = io.open("/proc/net/nf_conntrack", "r")
```

它读的是 **`/proc/net/nf_conntrack`**，需要 `nf_conntrack_acct=1`。这是**内核连接跟踪口径**，不是代理口径：

- 统计的是「经过路由器的所有连接」，包括没走代理的直连
- conntrack 表项过期就没了，不是持久账本
- 全锥形 NAT 下这个数据会失真（社区插件 `luci-app-openclash-node-traffic` 明确说它是「nlbwmon 失效时的替代」）

#### 2.4 `/etc/openclash/` 下没有流量数据文件 🟦

`openclash_history_get.sh` 只做了两件事：`close_all_conection`（`DELETE /connections`）和配置切换。**没有任何流量读写逻辑。**

`/etc/openclash/` 下与数据相关的只有：

- `cache.db` —— mihomo 的 bbolt 缓存（`store-selected` / `store-fake-ip`），小闪存模式下软链到 tmpfs `/tmp/etc/openclash/`（[issue #5249](https://github.com/vernesong/OpenClash/issues/5249)）
- `rule_provider/` —— 规则集缓存
- 配置 YAML 本身

#### 2.5 官方没有流量 API / CLI 🟦

[OpenClash 官方用户指南 §15](https://github.com/vernesong/OpenClash/blob/dev/.github/skills/openclash-user-guide/15-api.md) 把 LuCI HTTP API 和 Mihomo 原生 API 都列全了：

- LuCI 侧（`/cgi-bin/luci/admin/services/openclash/...`）：`status`、`toolbar_show`、`clients_stats`、`action`、`switch_rule_mode`、`close_all_connection` 等 —— **没有任何历史流量端点**
- Mihomo 侧：`/configs`、`/proxies`、`/connections`、`/traffic`、`/version`、`/cache/*` —— 同上

官方文档里和「流量」沾边的只有 `sub_info_get`（订阅的剩余流量 / 到期时间，来自机场 API），跟本机用量统计无关。

#### 2.6 社区方案：都在路由器侧自己采 🟩

| 项目 | 做法 |
|------|------|
| [MavisTok/luci-app-openclash-node-traffic](https://github.com/MavisTok/luci-app-openclash-node-traffic) | procd 常驻服务，**每秒**读 `/connections`，内存累加、**每分钟**落 SQLite；按出口节点统计，支持独立月度账期；分钟明细留 180 天 |
| [ShiauweiZhao/luci-app-openclash-proxy-traffic](https://github.com/ShiauweiZhao/luci-app-openclash-proxy-traffic) | **每 5 秒**采样，按内网源 IP 累计，留 35 天日数据 + 13 个月月数据 |
| [xihu19870706/luci-app-oc-traffic](https://github.com/xihu19870706/luci-app-oc-traffic) | RRD 图表，自动采集 |

这三个项目验证了同一件事：**在路由器上跑一个采集进程是可行的，也是社区公认的正解**。而且 OpenWrt 有 `cron` + `procd`，路由器 7×24 在线，不存在 Android 那堆后台限制。

### 对项目的建议

1. **App 侧拿不到 OpenClash 的历史流量，不要指望 `/cgi-bin/luci/...` 或某个 UCI 项**。要历史数据只有两条路：App 自己采（现状），或路由器侧采。
2. **强烈建议把采样搬到路由器侧**。App 已经有 `SshRunner.exec()`，完全可以在首次配置时往路由器推一个采集脚本 + `cron`，之后 App 只做「读聚合结果」。这样：
   - 采样精度从「App 活着的时候」变成 7×24
   - **完全绕开 Android 15+ 的后台限制**（见第 3 节）
   - 多个客户端（App / 网页 / 其他设备）可以共享同一份数据
   - 代价：需要在路由器上装 SQLite 或写文件，小闪存设备要注意空间
3. **如果坚持 App 侧采样**，注意 OpenClash 的 `cache.db` 在 tmpfs 上这件事 —— 不要用 `/storage/{key}` 存数据（见 1.4）。
4. **逐设备流量（`clients_stats`）口径不对，别拿它当代理流量用**。它统计的是 conntrack 里的所有连接，直连流量也算进去了。

---

## 3. Android 后台定时方案

### 结论

**没有任何「无需 root 且可靠」的方案**。对 `targetSdk = 36` 的这个 App：

- **前台服务 + 60 秒循环在 Android 15+ 会撞 6 小时/24 小时硬上限**，超时后系统回调 `onTimeout()`，不 `stopSelf()` 就崩溃 —— 这是当前设计最紧迫的问题 🟦
- **AlarmManager 精确闹钟权限在 Android 14+ 默认被拒**，且 `setExactAndAllowWhileIdle` 在 Doze 下**每 App 9 分钟内最多触发一次** 🟦
- **WorkManager 最小 15 分钟，且受 Doze / 待机分桶 / 厂商限制**，15–60 分钟这个需求区间它「能用但不保证」 🟦
- **唯一能真正解决问题的架构是「路由器侧定时 + App 只读」** 🟥（我的推荐，基于第 2 节的证据）

### 各方案对比表

| 方案 | 最小间隔 | 可靠性 | 需要什么权限 | 国产 ROM 坑 |
|------|---------|--------|-------------|------------|
| **前台服务 + 循环**（现状） | 任意（代码控制） | 屏幕亮/插电时高；**Android 15+ 撞 6h/24h 硬上限**；国产 ROM 用户划掉就死 | `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_DATA_SYNC` + `POST_NOTIFICATIONS` | 小米需「自启动 + 省电无约束 + 锁定」；华为需关掉「自动管理」并手动开三个开关；用户划掉任务栈直接杀 |
| **WorkManager 周期任务** | **15 分钟**（`MIN_PERIODIC_INTERVAL_MILLIS`） | 中低。Doze 下推迟到维护窗口（可能数小时）；待机分桶 `rare` 时更严；Android 16 起即使配合 FGS 也受运行时配额 | 无特殊权限 | 小米/华为/OPPO/vivo 默认拦非白名单应用的后台任务；应用被杀死后任务可能不触发 |
| **WorkManager 加急任务** | 尽量快（秒级~分钟级） | 低。受配额限制，超配额会延迟或丢弃 | 无 | 同上，且配额比常规作业更严 |
| **AlarmManager 精确闹钟**<br>`setExactAndAllowWhileIdle` | 1 次（每次重设） | **中**。能穿透 Doze，但 **9 分钟内最多 1 次/App**；权限默认被拒 | `SCHEDULE_EXACT_ALARM`（**Android 14+ 默认 denied**，需引导用户手动开）<br>或 `USE_EXACT_ALARM`（仅日历/闹钟类应用，Play 审核受限） | 国产 ROM 额外拦截，权限开了也可能不触发 |
| **AlarmManager 非精确闹钟**<br>`setAndAllowWhileIdle` | 1 次（每次重设） | 低。Android 12+ 系统可在触发时间后 **1 小时内**任意时刻调用；Doze 下同样 9 分钟节流 | 无 | 同上 |
| **JobScheduler UIDT**<br>（用户发起的数据传输） | 用户触发时立即 | 中。可长时间运行、可并发；**但必须由用户发起**（App 可见时调度） | `RUN_USER_INITIATED_JOBS` | 国产 ROM 仍可能拦；不适合「定时自动」场景 |
| **FCM 推送** | 由服务端决定 | **高**（Google 推荐路径） | 无 | 国内无 Google 服务，**不可用** |
| **路由器侧定时 + App 只读** | 由路由器 `cron` 决定（分钟级） | **高**（路由器 7×24 在线，无 Android 限制） | App 侧只需 `INTERNET` + SSH | 无 |

#### 关键限制的官方原文

**前台服务 6 小时上限**（[Android 官方文档](https://developer.android.com/develop/background-work/services/fgs/timeout?hl=zh-cn)）：

> 如果应用以 Android 15 或更高版本为目标平台，系统会限制某些前台服务在应用处于后台时可以运行的时长。目前，此限制仅适用于 **dataSync** 和 **mediaProcessing** 前台服务类型。
> 系统允许 dataSync 和 mediaProcessing 前台服务在 **24 小时内总共运行 6 小时**，之后系统会调用正在运行的服务的 `Service.onTimeout(int, int)` 方法。
> 如果服务未调用 `Service.stopSelf()`，系统会抛出内部异常……`Fatal Exception: android.app.RemoteServiceException`
> 如果应用的 dataSync 前台服务在过去 24 小时内已运行 6 小时，则您无法启动其他 dataSync 前台服务，除非用户已将您的应用转到前台（这会重置计时器）。如果您尝试启动另一个 dataSync 前台服务，系统会抛出 `ForegroundServiceStartNotAllowedException`。

**Doze 9 分钟节流**（[Android 官方文档](https://developer.android.com/training/monitoring-device-state/doze-standby?hl=zh-cn)）：

> 对于每个应用，`setAndAllowWhileIdle()` 和 `setExactAndAllowWhileIdle()` 在 **9 分钟内触发闹钟的次数都不能超过一次**。

**精确闹钟权限默认被拒**（[Android 14 行为变更](https://developer.android.com/about/versions/14/changes/schedule-exact-alarms?hl=zh-cn)）：

> `SCHEDULE_EXACT_ALARM`……**不再预先授予**以 Android 13 和更高版本为目标平台的最新安装应用（默认情况下，设置为「拒绝」）。
> 日历和闹钟应用应声明 `USE_EXACT_ALARM`……系统将在安装时授予 `USE_EXACT_ALARM` 权限。

**WorkManager 15 分钟下限**（[Android 官方文档](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work?hl=zh-cn)）：

> 注意：可以定义的最短重复间隔是 **15 分钟**（与 JobScheduler API 相同）。

**Android 14 FGS 类型强制**（[Android 官方文档](https://developer.android.com/about/versions/14/changes/fgs-types-required?hl=zh-cn)）：

> 如果以 Android 14 为目标平台的应用未在清单中定义给定服务的类型，系统会在调用 `startForeground()` 时引发 `MissingForegroundServiceTypeException`。
> 如果调用 `startForeground()` 但未声明适当的前台服务类型权限，系统会抛出 `SecurityException`。

**Android 16 作业运行时配额**（[Android 官方文档](https://developer.android.com/about/versions/16/behavior-changes-all?hl=zh-cn)）：

> 如果作业在运行前台服务时执行：在 Android 16 中，与前台服务同时执行的作业将遵守作业运行时配额。
> 此变更会影响使用 WorkManager、JobScheduler 和 DownloadManager 调度的任务。

#### 国产 ROM 白名单要用户手动做什么 🟩

来源：[dontkillmyapp.com/xiaomi](https://dontkillmyapp.com/xiaomi)、[dontkillmyapp.com/huawei](https://dontkillmyapp.com/huawei)

**小米 / 红米（HyperOS / MIUI）** —— 评分 5 💩（最差）：

1. 最近任务里把 App **下拉锁定**（锁定后清后台不会被杀）
2. `设置 > 应用 > 本应用 > 权限 > 后台自启动` → 允许（MIUI 14+ 独立权限）
3. `安全中心 > 省电与电池 > 应用智能省电 > 本应用 > 无限制`
4. `设置 > 应用 > 本应用 > 电池 > 无限制`
5. 开发者选项里关掉 **MIUI 优化**（部分机型）
6. `安全中心 > 权限 > 自启动` → 打开本应用

**华为 / 荣耀（HarmonyOS / EMUI）** —— 评分 5 💩：

1. `设置 > 电池 > 应用启动管理` → **关掉「自动管理」**，手动打开「允许自启动」「允许后台活动」「允许关联启动」**三个开关**
2. `设置 > 电池 > 忽略电池优化` → 允许
3. 关掉系统管家里的「智能调度」
4. 部分 EMUI 9+ 机型有 `PowerGenie` 任务杀手，**用户级设置无法豁免**，只能 ADB 卸载（`adb shell pm uninstall -k --user 0 com.huawei.powergenie`）

> 🟥 推测：这个 App 的目标用户大概率是小米/华为机型（国内用户），**光靠代码无法保证后台存活**，必须做引导 UI。

### 推荐方案

#### 方案 A（首选）：把采样搬到路由器侧 🟥 推荐，但需要真机验证

**做法**：App 首次配置路由器时，通过已有的 `SshRunner.exec()` 推一个采集脚本（读 `/connections` → 算增量 → 写 SQLite/JSON），注册成 `cron`（每 5 分钟）或 `procd` 服务；App 只负责读聚合结果展示。

**为什么首选**：

- 路由器 7×24 在线，**不存在任何 Android 后台限制**
- 采样精度从「App 活着的时候」变成连续
- 多客户端共享一份数据
- 社区已验证可行（[MavisTok/luci-app-openclash-node-traffic](https://github.com/MavisTok/luci-app-openclash-node-traffic) 就是这么做的）

**代价 / 风险**：

- 小闪存路由器空间紧张，`cache.db` 都被搬到 tmpfs 了，SQLite 文件要放对位置
- 需要处理 SSH 失败、路由器断电、脚本被覆盖（OpenClash 更新时可能重置 `/etc/openclash/`）
- 🟥 未验证：OpenClash 升级是否会清掉自定义脚本

#### 方案 B（App 侧兜底）：不再常驻前台服务，改成「按需唤醒」

如果方案 A 短期做不了，**必须改掉当前的「前台服务 + 60 秒无限循环」**，否则 Android 15+ 上 6 小时后必然出事。

**做法**：

1. **采样间隔从 60 秒改成 15–30 分钟**，与业务需求对齐
2. **不再让前台服务常驻**。前台服务只在用户主动操作时启动（App 在前台 → 6 小时配额重置），采样完就 `stopSelf()`
3. **用 WorkManager 周期任务做兜底**（15 分钟下限，`flexInterval` 设 5 分钟），约束设为 `NetworkType.CONNECTED`
4. **用 `AlarmManager.setExactAndAllowWhileIdle` 做补充**，但要先 `canScheduleExactAlarms()` 检查，没权限就引导用户去开
5. **实现 `Service.onTimeout(int, int)`**，在里面 `stopSelf()`，避免崩溃
6. **做国产 ROM 引导页**：检测厂商 → 给出对应的设置路径 → 深链跳转（`ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS`、`ACTION_APPLICATION_DETAILS_SETTINGS`）

**预期效果**：能用，但**不保证**。小米/华为上可能几小时才跑一次。

#### 明确不推荐

- ❌ **`USE_EXACT_ALARM` 权限**：只给日历/闹钟类应用，Play 审核会拒
- ❌ **`specialUse` 前台服务换皮保活**：官方文档确实只对 `dataSync`/`mediaProcessing` 设了 6 小时限制，`specialUse` 不在其中（社区 [Ghost-Downloader-3 ADR](https://github.com/XiaoYouChR/Ghost-Downloader-3/blob/main/android/docs/adr/0002-android-background-keep-alive.md) 也确认了这点）。但 `specialUse` **必须在 manifest 里申报用途说明**，且 Play 会审。拿它换个「持续轮询」的用途，属于打擦边球，🟥 我不建议在正式发布的 App 上这么做。
- ❌ **双进程 / 互相拉活**：Android 12+ 后台启动限制让它基本失效，且国内 ROM 直接封杀
- ❌ **FCM 推送**：国内无 Google 服务

### 未验证的结论

以下结论**没有真机验证**，属于 🟥 推测或来自单一来源，落地前需要确认：

1. **`specialUse` 前台服务确实不受 6 小时限制** —— 官方文档只列了 `dataSync`/`mediaProcessing`，社区 ADR 确认了豁免，但我没有找到 Google 的明确正面声明
2. **国产 ROM 的具体拦截行为** —— dontkillmyapp 的评分是社区众包，且针对的是较老的 MIUI/EMUI 版本；HyperOS / HarmonyOS NEXT 的行为我没有一手资料
3. **OpenClash 升级是否会清掉路由器侧自定义脚本** —— 未验证
4. **路由器侧 SQLite 在小闪存设备上的空间是否够** —— 未验证
5. **`HistoryRecorder` 在内核重启后的实际表现** —— 代码里用 `coerceAtLeast(0L)` 钳 0，理论上会丢数据，但没有实测
6. **`setExactAndAllowWhileIdle` 的 9 分钟节流在 Android 12+ 是否仍然生效** —— 官方文档仍这么写，但 Android 12 之后精确闹钟改成了「权限 + 配额」双轨制，实际节流值我没有实测

---

## 附：来源清单

**mihomo**

- [meta-docs/docs/api/index.en.md](https://github.com/MetaCubeX/meta-docs/blob/main/docs/api/index.en.md) —— 完整 API 端点
- [mihomo/tunnel/statistic/manager.go](https://github.com/MetaCubeX/mihomo/blob/Meta/tunnel/statistic/manager.go) —— 内存计数器 + `ResetStatistic()`
- [mihomo/hub/route/storage.go](https://github.com/MetaCubeX/mihomo/blob/Meta/hub/route/storage.go) —— `/storage/{key}` 实现
- [mihomo wiki: 缓存 / profile](https://wiki.metacubex.one/config/general/)
- [ShellCrash PR #1298](https://github.com/juewuy/ShellCrash/pull/1298) —— cache.db 跑 tmpfs 的原因
- [openwrt-fchomo issue #53](https://github.com/fcshark-org/openwrt-fchomo/issues/53) —— `store-selected` 与 cache.db

**OpenClash**

- [官方用户指南 §15 API](https://github.com/vernesong/OpenClash/blob/dev/.github/skills/openclash-user-guide/15-api.md) —— LuCI / Mihomo 全部端点
- [官方用户指南 §14 诊断](https://github.com/vernesong/OpenClash/blob/dev/.github/skills/openclash-user-guide/14-diagnostics.md) —— 诊断命令
- [luci controller/openclash.lua](https://github.com/vernesong/OpenClash/blob/dev/luci-app-openclash/luasrc/controller/openclash.lua) —— `action_toolbar_show` / `action_clients_stats`
- [cbi/openclash/settings.lua](https://github.com/vernesong/OpenClash/blob/dev/luci-app-openclash/luasrc/model/cbi/openclash/settings.lua) —— UCI 配置项
- [OpenClash issue #5249](https://github.com/vernesong/OpenClash/issues/5249) / [PR #5396](https://github.com/vernesong/OpenClash/pull/5396) —— 小闪存 tmpfs

**Android**

- [前台服务超时](https://developer.android.com/develop/background-work/services/fgs/timeout?hl=zh-cn) —— 6 小时/24 小时
- [Optimize for Doze and App Standby](https://developer.android.com/training/monitoring-device-state/doze-standby?hl=zh-cn) —— 9 分钟节流
- [Schedule exact alarms are denied by default](https://developer.android.com/about/versions/14/changes/schedule-exact-alarms?hl=zh-cn) —— `SCHEDULE_EXACT_ALARM` / `USE_EXACT_ALARM`
- [Foreground service types are required](https://developer.android.com/about/versions/14/changes/fgs-types-required?hl=zh-cn) —— 类型与权限
- [Behavior changes: Android 16](https://developer.android.com/about/versions/16/behavior-changes-all?hl=zh-cn) —— 作业运行时配额
- [Define work / PeriodicWorkRequest](https://developer.android.com/develop/background-work/background-tasks/persistent/getting-started/define-work?hl=zh-cn) —— 15 分钟下限、flex
- [Power management resource limits](https://developer.android.com/topic/performance/power/power-details?hl=zh-cn) —— 待机分桶
- [dontkillmyapp.com](https://dontkillmyapp.com/) / [Xiaomi](https://dontkillmyapp.com/xiaomi) / [Huawei](https://dontkillmyapp.com/huawei) —— 国产 ROM 白名单
- [Ghost-Downloader-3 ADR 0002](https://github.com/XiaoYouChR/Ghost-Downloader-3/blob/main/android/docs/adr/0002-android-background-keep-alive.md) —— `specialUse` 豁免（社区）

**社区流量统计方案**

- [foru17/neko-master](https://github.com/foru17/neko-master) —— 4.5k stars 流量面板
- [Nick-LCY/ClashExporter](https://github.com/Nick-LCY/ClashExporter) —— Prometheus exporter
- [qwqVictor/clash-traffic-monitor](https://github.com/qwqVictor/clash-traffic-monitor) —— Go exporter
- [bdliangxy/mihomo-traffic-monitor](https://github.com/bdliangxy/mihomo-traffic-monitor) —— SQLite 终端工具
- [clash-nyanpasu PR #5477](https://github.com/libnyanpasu/clash-nyanpasu/pull/5477) / [#5518](https://github.com/libnyanpasu/clash-nyanpasu/pull/5518) —— redb 记账
- [MavisTok/luci-app-openclash-node-traffic](https://github.com/MavisTok/luci-app-openclash-node-traffic) —— 路由器侧按节点统计
- [ShiauweiZhao/luci-app-openclash-proxy-traffic](https://github.com/ShiauweiZhao/luci-app-openclash-proxy-traffic) —— 路由器侧按源 IP 统计
- [xihu19870706/luci-app-oc-traffic](https://github.com/xihu19870706/luci-app-oc-traffic) —— RRD 图表
