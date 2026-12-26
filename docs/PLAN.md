# 下一步规划（v1.3.0 之后）

写于 2026-12-26，基线 commit `bc96971`（`feat/polish` 分支，工作区另有 9 个文件的未提交改动 + 3 个未跟踪文件）。

这份文档只做两件事：把「哪些功能真的能用」说清楚，把「下一步做什么、怎么验收」排出来。
不重复 ROADMAP.md 里的里程碑定义。

---

## 0. 先纠正三件事（后面所有判断都依赖它们）

### 0.1 v1.2.0 的核心声明是错的

v1.2.0 的 Release 标题写着 **"secrets leave the JavaScript"**，正文写「Dashboard Secret 不再出现在 WebView 里」。
实际代码里四处还在泄漏，而且四处是同一个根因：**前端仍然把 `oc_cfg_v1` 当成配置源**。

| 泄漏点 | 位置 | 现状 |
|---|---|---|
| `profileToJson()` 回传密钥 | `MainActivity.kt:746-758` | `apiSecret` / `sshPassword` 明文进 `listProfiles` 回包，前端 `routers[]` 里躺着完整密钥 |
| `saveCfg()` 写明文 localStorage | `app.js:17-20`、`page-sub.js:649`、`onboarding.js:284` | `oc_cfg_v1` 里是 host + secret + sshPassword 全明文 |
| WebSocket URL 带 token | `app.js:233` | `ws://host:port/path?token=<secret>`，token 进 URL（日志、代理、崩溃栈都能看到） |
| `__ocInitConfig` 死代码 | `MainActivity.kt:181` | 原生 `evaluateJavascript` 调一个前端从未定义的函数 |

`__ocInitConfig` 用 `git log --all -S` 查过：只在 `caaf7ce` 的文档提交里出现过，**前端从来没有定义过它**。
这意味着 `loadSecureConfig()` 从 M1 写出来到现在，**一行都没生效过**。

### 0.2 这同时是个功能 bug，而且比「泄漏」更疼

`loadSecureConfig()` 失效 → 前端只能靠 `localStorage` 拿配置 → 于是：

1. 用户清了 App 数据 / 换机 / 重装，Keystore 里可能还有 profile（`allowBackup=false` 但 Keystore 项独立），前端拿不到；
2. `app.js:22` `let cfg = loadCfg()` 拿到 null → `view` 落到 `'settings'`，状态栏显示「未配置」；
3. `page-proxy.js:308` 有 `if (!window.OCApp.cfg) return` 守卫 → 代理页**不发任何请求**，表现为「列表空白」；
4. `page-sub.js:633` 有 `if (!cur || !cur.host)` → 保存 SSH 凭据直接 toast「请先在设置里填好路由器地址」，**即使原生侧早就有完整 profile**；
5. 设置页 `page-settings.js:55` 是 `const c = window.OCApp.cfg || {}` —— 它**只从 localStorage 读**，不从激活的 profile 读。

这五条串起来就是用户那句「每次都要重填」：原生侧明明有数据，前端却当它是新装。

**修好它不是加功能，是补一个 M1 就该有的洞。** 这也是 B 部分排第一的原因。

### 0.3 流量历史失败是架构决定的，不是参数没调好

- `HistoryRecorder.sample()` 只被 `NodeMonitorService.startHistorySampling()` 调用（`NodeMonitorService.kt:225-238`），循环体第一句是 `delay(60_000)`，**采样只在前台服务活着的时候发生**；
- 前台服务是 `foregroundServiceType="dataSync"`（`AndroidManifest.xml`）；
- Android 15（targetSdk 36 已覆盖）对 `dataSync` 前台服务有 **6 小时/24 小时硬上限**，超时被系统杀掉；用户手动划掉 App 时 `onTaskRemoved` 没有兜底。

12 小时 267 行 ≈ 服务实际只活了 3~4 小时（60 秒一条）。这不是「采样太疏」，是**这个功能在 Android 15+ 上拿不到时间**。
任何「加密采样、调间隔、加补算」的方案都要先过这一关。详见 C 部分。

---

## A. 当前健康度评估

判据：**有没有真机证据**。项目没有自动化测试（`app/src/test`、`app/src/androidTest` 都不存在），
`tools/e2e-test.sh` 测的是路由器侧接口（9 项，含真的切一次节点再切回），**不覆盖 App 本身**。
所以下表「证据」一列写的是文档里能查到的验证记录，没有记录的一律标 ⚠️。

### A.1 真能用的

| 功能 | 状态 | 证据 |
|---|---|---|
| 节点切换（App 内） | ✅ 能用 | M2 桥接 + M4 切换动画；`ROADMAP.md:150` 记录真机验证过代理页 |
| 多路由器列表 / 切换 / 收藏持久化 | ✅ 能用 | `ROADMAP.md:150` 明确写「多路由器列表、收藏持久化、历史采样均已验证」 |
| 设置保存到 Keystore（加密落盘） | ✅ 能用 | `SecureStore` AES-GCM；`AppConfigStore.saveProfile` 有调用链，用户日常在用 |
| 订阅页（SSH 通道读 uci / 配置文件） | ✅ 能用 | `e2e-test.sh` 第 8、9 项覆盖同一条 SSH 命令路径 |
| 首次引导三步 | ✅ 能用 | v1.3.0 Release 有完整设计说明，`onboarding.js` 474 行 |
| 配置加密导入导出 | ✅ 能用 | PBKDF2 + AES-GCM，Release 说明里给了 626 字节样例；`ConfigCipher` 独立可测 |
| Material You 强调色注入 | ✅ 能用 | `injectThemeColors()` 只注入 `--accent`，`ROADMAP.md:247` 记录真机验证过「不注入 colorSurface」这个决定 |
| 延迟测试 | ✅ 能用（修过） | `752b11a fix: URL-encode path segments with %20, not '+'` |
| 删除路由器 / 切激活 | ✅ 能用（修过） | `43edb61 fix(bridge): envelope id was overwritten by payload business id` |

### A.2 声称完成但实际有问题

| 功能 | 状态 | 证据 |
|---|---|---|
| 「密钥不进 WebView」（v1.2.0 核心卖点） | ❌ 坏 | 四处泄漏，见 0.1。README:225 自己也承认了 localStorage 那条，但 Release 标题没改 |
| 配置恢复（换机 / 清数据后自动填回） | ❌ 坏 | `loadSecureConfig()` 调不存在的 `__ocInitConfig`；设置页只读 localStorage |
| 流量历史 | ❌ 坏 | 用户原话「这他妈的是一个没用的东西」；`dataSync` 前台服务 6 小时上限；12h/267 行 |
| 节点故障自愈（FailoverGuard） | ⚠️ 可疑 | 355 行状态机写得认真（预算只在探测成功 2 次后清零，这个口径是对的），但**零验证**：没跑过、没真机记录、没测试 |
| 小组件轮询 | ⚠️ 可疑 | `WidgetRefresher` 只是「切完节点主动刷一次」，不是轮询；`updatePeriodMillis` 下限 30 分钟，README:229 自己写着「widget does not poll」 |
| QS Tile 点击 | ⚠️ 可疑 | `ROADMAP.md:150` 原文：「Tile 和小组件的点击需要用户手动确认（adb 无法模拟荣耀分页控制中心）」——**至今没有确认记录** |
| 节点故障自愈开关的前端联动 | ⚠️ 可疑 | 依赖 `FailoverPrefs` + 服务在跑；`page-settings.js` 有完整的状态文案，但同样没验证记录 |
| 代理页 / 状态页在「原生有配置但 localStorage 空」时 | ❌ 坏 | `page-proxy.js:308`、`page-sub.js:633` 的守卫会把用户挡在门外，见 0.2 |
| 桥接未覆盖路径降级 fetch | ⚠️ 可疑 | `app.js:223-225` 对未映射路径 `console.warn` 后走 `apiDirect`，**带 `Bearer secret` 直连**。目前 `mapToBridge` 覆盖了主要路径，但这是条后门：以后加功能忘了映射就会静默泄漏密钥 |

### A.3 评估结论

一句话：**v1.3.0 的「体验」是真的，「安全」是纸糊的，「数据」是空的。**

- 真正被用户反复用到的（切节点、切路由器、收藏、订阅）都验证过，稳定；
- 三个「对外宣称」里有两条站不住：密钥不进 JS（假）、流量历史有记忆（假）；
- 未提交的 FailoverGuard / 小组件刷新是**没有验证证据的新代码**，不该直接进 v1.4.0 的卖点。

---

## B. 立刻要做的（1–2 周）

排序原则：**先止血（安全 + 配置恢复），再砍掉负资产（历史），最后才谈新功能。**
B1–B3 是同一个改动的三个面，建议一起做，一次验证。

### B1. 密钥彻底移出 WebView（含配置恢复）

**做什么**

1. **给前端一个不含密钥的配置源**：新增桥接命令 `getBootstrap`，返回
   `{ host, port, backend, name, favorites, hasSecret, hasSshPassword }` —— **没有 `apiSecret`，没有 `sshPassword`**。
2. **前端 `cfg` 改成从 `getBootstrap` 来**，启动时 `refreshRouters()` 之后立刻拉一次，填进内存里的 `cfg`（只含非敏感字段 + `hasSecret` 布尔）。
3. **`profileToJson()` 去掉 `apiSecret` / `sshPassword`**，换成 `hasApiSecret: Boolean` / `hasSshPassword: Boolean`。
   设置页表单的密钥输入框改成「留空 = 不修改」的占位提示（`page-settings.js:195` 的合并逻辑已经支持留空不覆盖，只需改文案和初值）。
4. **`saveCfg()` 不再写 `localStorage`**。改为调 `saveConfig`（已有）→ 写 Keystore；localStorage 只留 `{ host, port, name }` 这种展示用的东西，或者干脆删掉。
5. **WebSocket 改走原生**：新增 `providerTrafficStream` / `providerLogStream`，原生 `MihomoClient` 已经有 `trafficFlow()` / `logFlow()`（`MihomoClient.kt:165/188`），把它们通过桥接事件推给前端。
   短期兜底方案：至少把 `app.js:233` 的 `token=` 去掉，改成先 `POST /providerWsTicket` 换一次性 ticket 再连 —— 但**推荐直接走原生**，因为 mihomo 的 WS 本来就只支持 token 查询参数，前端怎么拼都躲不掉。
6. **删掉 `loadSecureConfig()` 和 `window.__ocInitConfig`**（死代码），或者按 B1-2 重写成真的。**推荐删**：配置源统一走 `getBootstrap`，不需要注入式初始化。
7. **顺手关掉 `apiDirect` 后门**：`app.js:223-225` 的 fetch 降级只在 `window.location.protocol === 'file:'`（浏览器调试）时允许，真机 WebView 里 `bridgeAvailable()` 为 true 就必须报错，不能静默降级。

**为什么现在做**

- 这是 v1.2.0 打出去的核心卖点，现在是假的。开源项目里「Release 说安全、代码里泄漏」是最伤信誉的一类问题，比功能缺失严重。
- 修它的同时把「每次要重填」一起解决（0.2 的五条），一石二鸟。
- 改动面收敛：4 个文件 + 2 个新命令，不动 Provider 抽象层，不动 Tile/小组件。

**预计改动范围**

| 文件 | 改什么 |
|---|---|
| `MainActivity.kt` | `profileToJson` 去密钥；加 `getBootstrap` 命令；删 `loadSecureConfig()`；`saveConfig` 保持 |
| `app/src/main/assets/web/app.js` | `cfg` 来源改 `getBootstrap`；删 `saveCfg` 的 localStorage 写；`ws()` 改原生；`apiDirect` 加环境守卫 |
| `app/src/main/assets/web/page-settings.js` | 表单初值从 `getBootstrap` 来；密钥框改「留空不修改」；`page-settings.js:502` 的 `localStorage.removeItem` 改成调 `clearConfig` |
| `app/src/main/assets/web/page-sub.js` | `page-sub.js:633` 的守卫改成读 `hasSshPassword`；`page-sub.js:649` 删 localStorage 写 |
| `app/src/main/assets/web/onboarding.js` | `onboarding.js:284` 删 localStorage 写；`hasConfig()` 改读 `getBootstrap` |
| `core/MihomoClient.kt` | 不加新东西，只暴露已有的 `trafficFlow` / `logFlow` 给桥接（若走原生 WS 方案） |
| `README.md` / `docs/releases/v1.2.0.md` | 修正声明；v1.2.0 的 Release 正文加一条勘误 |

**验收标准**

- [ ] `grep -rn "apiSecret\|sshPassword" app/src/main/assets/web/` 只出现在「表单字段名」里，不出现任何 `localStorage.setItem` 路径
- [ ] 清空 WebView 数据（`adb shell pm clear com.flykhan.openclash` 不行，那会连 Keystore 一起清；用 `chrome://inspect` 里 `localStorage.clear()`）后冷启动：代理页能正常列出策略组、设置页表单能回填 host/port、状态栏不再显示「未配置」
- [ ] `chrome://inspect` 里 `Object.keys(window.OCApp.cfg)` 不含 `secret` / `sshPassword`
- [ ] `adb logcat` 里抓不到 `token=` 形式的 URL
- [ ] 真机：设置页密钥框留空保存 → 原密钥仍然有效（`providerVersion` 能通）
- [ ] 现有功能不回归：切节点、切路由器、收藏、订阅页 SSH 读写

### B2. 桥接命令补测试（不是单元测试，是契约测试）

**做什么**

写 `tools/bridge-contract-test.sh`：起一个假 WebView 侧（`tools/mock-server.py` 已有假 mihomo），
用 `adb` 驱动真机 App 执行 `window.OCApp.bridgeCall('<cmd>', {})`，断言回包形状。

**为什么现在做**

- 已经踩过两次「回包丢 `id` 导致 Promise 永久挂起」（`43edb61`、`importFailure` 的注释里专门写了）；
- 桥接命令已经 24 个（`MainActivity.kt:348-742`），加一个漏一个就是「点了没反应」；
- 没有单测环境（KSP 版本对不上，见 ROADMAP M3 备注），契约测试是当前唯一能自动化的层面。

**预计改动范围**：新增 `tools/bridge-contract-test.sh`，不改 App 代码。

**验收标准**

- [ ] 24 个命令每个都有「正常回包 / 错误回包」两条断言
- [ ] 错误回包一定带 `id`（这是历史 bug 的回归用例）
- [ ] 在 `build-check.sh` 之后能一条命令跑完

### B3. 把未提交的 FailoverGuard 补上验证再发布

**做什么**

- 用 `adb shell am start ... --es js`（`MainActivity.kt:87-99` 的调试通道）驱动「打开自愈 → 手动断网/改错密钥 → 观察 90 秒后是否切换」；
- 断言通知文案、`FailoverPrefs` 落盘、切换后 `WidgetRefresher` 被调用；
- 补一条「备用节点全挂 → 放弃并提示」的路径。

**为什么现在做**

- 355 行状态机 + 2 个未跟踪文件已经在工作区躺了，不验证就发出去，等于把「声称完成但实际有问题」的清单再加两条；
- 它的触发条件（连续 3 次失败）在真机上很难自然复现，必须靠注入。

**预计改动范围**：不改 App 代码，只加验证脚本 + 一份 `docs/releases/v1.4.0.md` 的验证记录。

**验收标准**

- [ ] 三个状态迁移都有真机日志：正常 → 连续失败 → 切换成功 → 探测成功清零
- [ ] 「切换成功但新节点也挂」时预算不清零（这是注释里强调的设计意图，必须有证据）
- [ ] 备用节点全挂时通知文案正确，且不会无限横跳

### B4. 文档与 Release 勘误（半天，别拖）

**做什么**：`docs/releases/v1.2.0.md` 和 `README.md:225` 加勘误；`ROADMAP.md` 的 M1/M2 验收项里「JS 侧不再持有密钥明文」标成未达成。

**为什么现在做**：开源项目里文档和代码不一致，下一个 contributor 会照着错的声明改代码。

**验收标准**：`grep -rn "不再出现在 WebView\|secrets leave the JavaScript"` 的每一处都有对应的勘误说明。

---

## C. 流量历史的处置

先把结论摆前面：**推荐「轻量」——导航栏去掉「历史」tab，代码留着，但明确标记为弃用，并在下一个大版本删。**

### 三个选项

#### C1. 轻量：去掉 tab，代码留着

- **做法**：`app.js:556` 的 `navBtn('history', ...)` 删掉；`index.html` 的 `page-history.js` 引用保留（`app.js:27` 的 `view` 白名单里 `history` 也去掉）；桥接命令保留。
- **利**：改动 5 行；用户再也看不到这个坏功能；以后想重启（换 `specialUse` 前台服务类型、或改成「用户点一次采一次」）不用重写。
- **弊**：`history/` 654 行 + `page-history.js` 586 行 + 5 个桥接命令继续占维护成本；`HistoryRecorder` 里的 `computeDeltas` 逻辑没人验证；新 contributor 会以为这是个在用的功能。
- **成本**：0.5 天。

#### C2. 彻底：连数据层一起删

- **做法**：删 `history/`（`entities.kt` / `HistoryDao.kt` / `HistoryDatabase.kt` / `HistoryQueries.kt` / `HistoryRecorder.kt`，共 1060 行）、`page-history.js`（586 行）、`MainActivity.kt:596-656` 的 5 个命令、`NodeMonitorService.startHistorySampling()`、`index.html` 的 script 标签。
- **利**：净删约 1700 行；前台服务少一个 60 秒循环（省电）；`daily_aggregate` 那套聚合 bug 的维护负担归零；代码库诚实。
- **弊**：以后想再做「有记忆」要从零开始（但 C3 的方案本来也要重写数据层）；用户升级后 SQLite 文件留在设备里（可以在 `onCreate` 里删库，或者不管，反正 30 天清理逻辑也一起删了）。
- **成本**：1 天（含回归验证）。

#### C3. 中间：保留采集，改成「后台自动 + 累计值补算」

- **做法**：放弃前台服务，改用 `WorkManager` 周期任务（15 分钟最小间隔）+ 读 mihomo 的**全局累计值**（`/traffic` 的 `downloadTotal` / `uploadTotal`，或者 `/connections` 的 `downloadTotal`）做差值补算。
- **利**：不依赖前台服务存活，不受 `dataSync` 6 小时限制；数据粒度从「每 60 秒一条连接」变成「每 15 分钟一个总量」，行数降两个数量级，正好匹配「趋势图」的需求。
- **弊**：
  - **mihomo 没有全局累计值**。`/traffic` 是 WebSocket 流式推送的瞬时速率，`/connections` 的 `downloadTotal` 是**当前连接列表的累计和**，连接断开就丢。要补算必须有持久化的全局计数器 —— 得自己攒（App 每次启动读一次、存下来、下次做差值），但 App 被杀期间的数据永远补不回来。这跟「流量历史」的初衷（回溯）是矛盾的。
  - WorkManager 最小 15 分钟，Doze 下还会延后，12 小时大概只有 30~40 个点，画趋势图勉强，做「节点使用时长排行」完全不够。
  - 需要重写 `history/` 的数据模型（从「连接级」变「时间点级」），工作量 3~5 天，且**没有任何用户证据说有人需要这个**。
- **成本**：3~5 天，且做完仍然是个「勉强能用」的功能。

### 推荐：C1，并在 v1.4.0 发布说明里写清楚「历史功能已下线」

理由：

1. **用户已经明确说不要了**。原话带脏话，这不是「优化一下就好」的信号，是「别再让我看见它」的信号。
2. **C3 的前提不成立**。它需要 mihomo 提供全局累计值，而 mihomo 不提供；自己攒的累计值在 App 被杀期间必然断档，补算出来的曲线会在每次重启处出现假谷值 —— 这比没有数据更误导。
3. **C2 的收益是「代码库干净」，C1 的收益是「用户眼前干净」**。当前阶段用户眼前干净更值钱，而 C2 可以等到 v1.5 一起做（那时如果确定不做「有记忆」，删起来更彻底，连迁移都不用考虑）。
4. **成本对比**：C1 是 0.5 天，C2 是 1 天，C3 是 3~5 天且价值存疑。B 部分已经排满了，没有预算给 C3。

**C1 的具体验收**：

- [ ] 底部导航只剩 4 个 tab，`history` 不在里面
- [ ] `window.__ocNav('history')` 返回后仍是原页面（白名单去掉）
- [ ] 桥接命令保留但不再被任何前端代码调用（`grep -rn "historyByNode\|historyByHost\|historyByDay\|historySample\|historyInfo" app/src/main/assets/web/` 无结果）
- [ ] 设置页加一句「历史功能已下线，数据保留在本地」，避免用户以为数据丢了

**C2 的触发条件**（写下来，避免以后反复纠结）：如果 v1.5 之前没有人提「想要历史」，就按 C2 删干净。

---

## D. 下一批功能（M5）

从清单里选 5 个，排序依据是「**解决用户已经抱怨过的问题 > 扩展新能力**」。

### D1. 无障碍（TalkBack）—— 必做

**做什么**：给所有可点击元素加 `aria-label` / `role`；把纯图标按钮（`navBtn` 的 emoji、节点卡片的 ☆、小组件的刷新）补上文字标签；点击区域最小 48dp；`page-net.js` 的实时表格改成语义化列表。

**为什么**：

- ROADMAP 里 M4 明确把无障碍顺延到下一版（`ROADMAP.md:241`），这是**承诺过的**；
- 开源项目里无障碍是「有没有认真做」的分水岭，而且成本极低（纯前端 + 少量原生 `contentDescription`）；
- 现在的代码里 `navBtn(key, icon, label)` 已经有 `label` 参数，只是没渲染进 `aria-label`，改起来是机械劳动。

**验收**：TalkBack 打开后，底部 4 个 tab、节点卡片、收藏星标、设置页每个按钮都能读出「做什么」，不是「按钮」或「⚡」。

**成本**：2~3 天。

### D2. 小组件深度交互 + 真轮询 —— 必做

**做什么**：

- 加 `WorkManager` 周期任务（30 分钟，`updatePeriodMillis` 已经覆盖，但 WorkManager 能保证 Doze 后补跑）；
- 小组件加「长按 → 打开设置页」和「点击收藏节点 → 直接切换」；
- `NodeWidgetProvider.kt`（773 行）拆成「渲染」和「刷新」两块。

**为什么**：

- 用户 M1.5 的原话是 Tile 和小组件「没什么用」（`ROADMAP.md:129`），M1.5 用「收藏」修正了一部分，但**轮询至今没做**（README:229 自己承认）；
- 一个显示「当前节点」的小组件如果永远不更新，就是假的 —— 这跟流量历史是同一类问题（声称有、实际没有）；
- `WidgetRefresher` 已经解决了「切完立刻刷」，缺的是「用户没切、节点自己变了」的场景。

**验收**：不打开 App，等 30 分钟（或手动触发 WorkManager）后小组件显示新节点；长按能进设置页。

**成本**：3 天。

### D3. ubus 直连（不依赖 SSH 密码）—— 值得做，但放 D4 之后

**做什么**：OpenClash 在 OpenWrt 上通过 ubus 暴露 `openclash` object（`uci` 读写、`service` 启停），走 `ubus call` 需要 root shell 或 `rpcd` 的 ubus HTTP 接口。
先做**探测**：SSH 通道已经能跑 `ubus call openclash status`（`page-sub.js` 已经在跑 `uci show openclash`），先确认目标路由器上 ubus 可用，再决定要不要换通道。

**为什么**：

- 现在 SSH 密码明文存 Keystore、每次开新 session（README:232 承认没有连接复用），ubus over HTTP 可以复用连接、且不依赖 SSH；
- 但**它不是「更安全」**：ubus 的 HTTP 接口同样需要认证，而且 OpenWrt 默认不开 `rpcd` 的 ubus HTTP。先探测再投入。

**验收**：写一个 `tools/ubus-probe.sh`，在真机路由器上跑，输出「ubus 是否可用 / 需要认证吗 / 能读到什么」。

**成本**：探测 0.5 天；真做 3~5 天。

### D4. 订阅更新后自动重载配置 —— 值得做

**做什么**：订阅页拉完新配置后，自动调 `providerReload`（mihomo 的 `PUT /configs?force=true`）；加「更新后是否自动生效」开关，默认关。

**为什么**：

- 现在的流程是「更新订阅 → 手动去代理页看有没有生效 → 可能还要重启内核」，中间任何一步失败用户都不知道；
- 这是**低频但高价值**的操作，一次做好能省掉每次更新订阅的 3~4 次点击；
- 改动小：`page-sub.js` 加一个桥接调用 + 一个开关。

**验收**：更新订阅后自动 reload，代理页节点列表出现新节点；失败时 toast 说清原因。

**成本**：1~2 天。

### D5. 网络诊断工具（DNS 检测 + 连通性测试）—— 值得做

**做什么**：设置页加「诊断」入口，跑一串检查并输出可读结论：

1. 路由器 9090 端口通不通（TCP 握手）
2. 密钥对不对（`GET /version`）
3. DNS 解析是否正常（`nslookup` 一个域名，走 SSH）
4. 当前节点延迟（`providerDelay`）
5. 出口 IP 是否真的是代理出口（SSH 跑 `curl -s ipinfo.io/ip`，对比直连）

**为什么**：

- 用户报的 bug 里，「连不上」「全超时」占了大部分，现在全靠猜；
- 诊断结果可以直接贴进 issue，降低维护成本；
- 全部复用现有通道（桥接 + SSH），不需要新权限。

**验收**：断网 / 错密钥 / 错端口 / 正常 四种情况，诊断输出能区分开。

**成本**：2 天。

### 没选的，以及为什么

| 方向 | 不选的理由 |
|---|---|
| 多设备协同（手机间共享配置） | 需要中继或局域网发现，属于「自建基础设施」，ROADMAP「不在范围内」明确排除了云端账号体系；而且加密导入导出已经覆盖了「换机」这个真实需求 |
| 节点延迟趋势图 | **依赖历史数据**，而历史数据已被判定为不可靠（C 部分）。等 C2 删完再说 |
| 按时间段自动切节点 | 需要常驻调度，而 `dataSync` 前台服务已经有 6 小时上限（0.3）。做之前得先解决调度问题，优先级低于 D2 |
| 导流规则可视化 | `/rules` 有 2MB+（README:235），可视化要处理大数据量渲染；且「看规则」是低频需求，现有「前 100 条 + 加载更多」够用 |
| Tile 长按 | `TileService.onLongClick` 在裁剪过的 SDK 里被剥掉了（ROADMAP:122），靠反射绕过不稳定，收益小于风险 |
| sing-box / AdGuard Provider | 没有第二个后端可以验证，写了也是「声称完成但实际有问题」的典型。等有真实用户环境再做 |

---

## E. 工程健康

### E1. 测试现状：几乎没有

- **没有单元测试**：`app/src/test` 和 `app/src/androidTest` 都不存在。
- **没有 instrumentation 测试**：`build.gradle.kts` 里连 `testInstrumentationRunner` 都没配。
- **`tools/e2e-test.sh`（16KB）测的是路由器，不是 App**：9 个测试项，全部通过 `curl` / `ssh` 直连路由器，验证的是「mihomo API 和 SSH 通道通不通」。它确实会真的切一次节点再切回（第 4 项），但**完全不碰 App 代码**。
- **`tools/mock-server.py`**：假 mihomo，用于截图和 UI 调试，不是测试。
- **`tools/build-check.sh`**：构建验证（三判据），不是功能测试。
- 唯一的「逻辑测试」痕迹是 `HistoryRecorder.kt:330` 注释里提到的「脱离网络 / 数据库做验证」—— 但那个验证脚本不在仓库里。

**结论**：项目目前是**零自动化测试**，所有质量保障靠人肉真机验证，而真机验证的记录只散落在 ROADMAP 的几行备注里。

### E2. 构建流程的坑

| 坑 | 现状 | 建议 |
|---|---|---|
| SDK 路径变过两次 | `local.properties` 指向 `/home/lsl/.local/opt/android-sdk`，`build-check.sh` 已经改成以它为准（第 46-52 行） | 把 `local.properties` 的生成写进 README 的「首次构建」一节 |
| 并发构建互踩 | `build-check.sh` 用 `pgrep` 等别人让出，最多等 5 分钟 | 保留；但 `pgrep` 自匹配的过滤逻辑（`grep -v "bash -c"`）脆弱，建议换成 `--` 显式匹配 |
| SDK 被裁剪 | `android-37.0` 只有 6443 个 class，`TileService` 只剩 3301 字节，`goAsync()` / `PendingResult` / `onLongClick()` 全被剥掉 | **这是最大的隐患**：`TileBridge.kt` 靠反射绕过，升级 SDK 或换机器就可能炸。建议在 README 写清楚，并在 CI 里加一条 `dexdump` 检查（`build-check.sh` 判据 3 已经是这个思路） |
| 版本号没跟着走 | `app/build.gradle.kts` 里 `versionCode = 1`、`versionName = "1.0"`，但 APK 已经发到 v1.3.0 | **这是个真 bug**：`versionCode` 不变会导致应用商店/侧载升级失败。建议每个里程碑更新 |
| 没有 CI | 全部靠本地 `build-check.sh` | 加 GitHub Actions：`./gradlew assembleDebug` + `bash tools/build-check.sh` |
| release 没混淆 | `isMinifyEnabled = false` | 开源项目可以接受，但应该写进 README 的已知限制（已经写了） |
| keystore.properties 权限 | `-rw-------`，正确 | 保持；确认 `.gitignore` 覆盖 |

### E3. 建议补什么（按优先级）

1. **桥接契约测试**（B2）：24 个命令 × 正常/错误两条断言，用 `adb` 驱动真机。这是当前唯一能自动化的层面，且历史上已经踩过两次坑。
2. **`computeDeltas` 的纯函数单测**：这个函数是 `HistoryRecorder.kt:334` 里唯一「脱离网络和数据库」的逻辑，加个 `testImplementation(junit)` 就能测（不需要 KSP，不需要 Android 运行时）。**但如果按 C2 删掉历史，这条就不用做了。**
3. **`ConfigCipher` 的单测**：PBKDF2 + AES-GCM 是安全相关代码，加解密往返、错误密码、篡改密文三条用例，纯 JVM 可测。
4. **`FailoverGuard` 的状态机单测**：把 `delay` 换成 `TestCoroutineDispatcher`，用假时钟跑「连续失败 3 次 → 切换 → 探测成功 → 清零」。这是 355 行状态机最值得测的部分。
5. **CI**：GitHub Actions 跑 `build-check.sh` + 契约测试（契约测试需要真机，可以先只做构建）。
6. **`versionCode` / `versionName` 自动化**：从 `git tag` 或 `ROADMAP.md` 读，避免再次出现「APK 是 1.3.0、versionCode 还是 1」。

### E4. 一个流程建议

`git status` 显示当前工作区有 **9 个文件修改 + 3 个未跟踪文件**，全部是「小组件轮询 + FailoverGuard」。
这些改动没有对应的 commit，也没有验证记录。建议：

- 先把 B1–B3 做完（它们会动 `MainActivity.kt`、`page-settings.js`、`NodeMonitorService.kt` —— 正好和未提交改动重叠）；
- **合并前先把未提交的改动单独 commit 到 `feat/polish`**，否则 B1 的 diff 会混进 FailoverGuard 的代码，review 不了。

---

## 附：两周排期建议

| 天 | 做什么 |
|---|---|
| D1 | 未提交改动先 commit；B4 文档勘误 |
| D2–D4 | B1 密钥移出 WebView + 配置恢复（含真机验证） |
| D5 | B2 桥接契约测试（24 个命令） |
| D6 | B3 FailoverGuard 验证 |
| D7 | C1 去掉历史 tab + 回归 |
| D8–D10 | D1 无障碍 |
| D11–D13 | D2 小组件轮询 |
| D14 | D4 订阅自动 reload（如果还有时间）；发 v1.4.0 |

v1.4.0 的 Release 主题建议：**"Secrets out of the WebView, config that survives a reinstall"**。
不把 FailoverGuard 和小组件轮询写进主题 —— 等 B3/D2 验证完再说。
