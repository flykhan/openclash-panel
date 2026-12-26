# v1.4.0 发布计划

写于 2026-12-26，分支 `feat/polish`，基线 commit `9e621a7`。

输入材料：`PLAN.md`(400) / `CODE_REVIEW.md`(440) / `POSTMORTEM.md`(912) / `DESIGN.md`(413) /
`RESEARCH.md`(383)，合计 2548 行；外加用户新提的 6 条产品需求 + 1 条流程要求（不要问用户，自己干）。
本文件只做一件事：把上面这些**收敛成一个能一天干完的范围**，并且每条都带验收标准。

> **两份在飞文档的状态**：`docs/SETTINGS_UX.md`、`docs/UI_RESEARCH.md` 在本文件动笔时**尚未落地**
> （对应 agent 仍在跑）。本文档不依赖它们：设置页分组按现有 `page-settings.js` 的 7 张卡片推导，
> 主题方案按已落地的 `docs/VISUAL.md` + `style.css` 的 token 体系推导。
> 若它们在 Step 2 之前落地，以它们的一级分组/色板为准，本文的对应小节按「待替换」处理。

---

## 0. 一页结论

**版本主题**：`清理 + 国际化 + 视觉`。不是功能版本。

**范围**：9 组交付、38 项任务（对应待办表 48 条）。其中 4 项是用户点名要的
（i18n / 设置页树级 / 多主题 / 按钮风格），5 项是稳定性与正确性
（前台服务、桥接漏斗、小组件鉴权、路由器编辑覆盖、版本号），其余是清理、工程判据和文档勘误。

**工作量实话**：按 §2.1.1 的估算，v1.4.0 剩余 **≈9.5 人日**（原估 10.3，并行 agent 已落地 1.35）；
一天 8 个 agent 并行 ≈ **8 人日**容量。**不执行 §5.3 的裁剪线，一天做不完**。
裁剪线不是可选项，是计划的一部分。

**执行顺序**（详见 §3）：

```
Step 0  冻结约定 + 提交在飞改动 + 定历史功能去留        [主代理, 30min]
  │
Step 1  四条并行线（互不碰同一文件）
  ├── A  Kotlin 稳定性（startForeground 前置 + 超时提示 + 竞态）[子代理]
  ├── B  MainActivity 回包漏斗 + 版本号 + build-check       [子代理]
  ├── C  小组件 now 兜底 + 缓存 key（鉴权已落地，只验）      [子代理]
  └── D  前端 4 页全量翻译 + 视觉主题/按钮风格              [5 子代理]
  │
Step 2  主代理独占集成：app.js + page-settings.js（树级 + 语言 UI + BUG-1）
  │
Step 3  三条并行线：原生文案 i18n / 桥接契约测试 / 清理与文档
  │
Step 4  集成验证：全量审计脚本 + 真机矩阵 + 构建 + release notes + tag
```

**三个最大风险**：设置页重构回归（配置保存是主路径）、i18n 英文变长导致布局溢出、
并行 agent 抢 gradle 互踩产物。缓解见 §4。

**明确不做**：29 项（17 项推到后续版本 + 12 项技术上不可行/不建议），见 §6。
最重要的一条：**顶栏节点条 + 节点面板（DESIGN B.1）不进 v1.4.0**，
它是 v1.5.0 的地基，塞进来会把这一版从「清理」变成「重写」。

---

## 1. 待办清单

### 1.1 已完成（算 v1.4.0 done，只进 release notes，不再排期）

这几项用户已确认完成，我在代码里逐条核对过落地位置：

| 项 | 落地证据 |
|---|---|
| URL 编码 bug（延迟测试全超时） | `MihomoClient.encodeSegment()` 用 `%20` 而非 `+`（commit `752b11a`） |
| 桥信封 id 被业务 id 覆盖（删除路由器无反应） | commit `43edb61`，信封 id 走 `__ocId` |
| 添加路由器产生垃圾数据 | `page-settings.js` `add-router` 分支重置 `creatingNew` 与全部字段 |
| Material You 白屏 | `injectThemeColors()` 只注入 `--accent`，`--bg/--card/--text` 保持 CSS 深色值 |
| 密钥不落 localStorage | commit `b0c75ba`，`persistCfg()` 只写非敏感字段 |
| `profileToJson` 不回传密钥 | `MainActivity.kt:783-795` 只回 `hasSecret` / `hasSshPassword` |
| `__ocInitConfig` 补上 + 竞态修复 | `MainActivity.kt:86-100` 在 `onPageFinished` 补注入；`app.js:649` 按 `host\|port` 去重 |
| `dbg()` 不泄漏密钥 | `MainActivity.kt:922-929` 加 `FLAG_DEBUGGABLE` 门禁 |
| `onTimeout()` 崩溃修复 | `NodeMonitorService.kt:285-292` 两个重载都 `stopSelf()` |
| WS token 编码 | `MihomoClient.kt:60/175/200` 走 `encodeQueryValue()` |

**但这批修复留下三个已知残留**，必须写进 README 的「已知限制」，否则又是「Release 说安全、代码里泄漏」：

1. 前端内存里**仍然持有** `secret` / `sshPassword`（`__ocInitConfig` 注入完整配置，WS/SSH/fetch 降级都靠它）；
2. 前端 `ws()` 拼的 URL **仍然带 `token=`**（`app.js:259`，注释自己承认了）；
3. `apiDirect()` 桥未覆盖时**仍然带 `Bearer` 直连 9090**（`app.js:220-249`）。

### 1.1.1 并行 agent 已落地、待验证（未提交，动笔时被我发现）

写这份计划的过程中，`coder-fix` / `i18n-builder` / `visual-designer` 三个 agent 已经把下面 7 项改进了工作区。
**它们没提交、没真机验证**，所以不算「已完成」，但**不能再派一遍活**：

| 项 | 落地证据（我核对过代码） | 还差什么 |
|---|---|---|
| BUG-1 路由器编辑覆盖 | `page-settings.js` 新增模块级 `editingId`，`edit-router` 记 id、保存写该 id、`render()` 时清空；`MainActivity.saveProfile` 侧同步改成「密钥留空 = 不修改」+ 按 id 回落已存值 | 真机：编辑 B 保存，A 不变 |
| BUG-3 选组算法不一致 | 新增 `core/GroupPicker.kt`，`NodeNotification` / `FailoverGuard` / `SwitchNodeTileService` / `NodeWidgetProvider` 四处共用 | 真机：多 Selector 配置下三处组名一致 |
| STB-2 初始化被打断 | `NodeMonitorService` 新增独立 `initJob`，`ACTION_SWITCH`/`ACTION_SPEEDTEST` 只取消 `actionJob` | 真机：启动 5 秒内点通知按钮，流量仍在跑 |
| STB-3 守卫不刷小组件 | `onFailoverSwitched()` 里加了 `WidgetRefresher.refreshAll(this)` | 真机：自动切换后 3 秒内小组件更新 |
| SEC-3 小组件鉴权 | **方案变了**：不用 `PendingIntent.getService`，改成 128 位随机 token 存 `MODE_PRIVATE` SharedPreferences，广播带 token、接收侧比对 | 真机：无 token 的广播切不动；小组件点击仍能切 |
| FEAT-1 i18n 基础设施 | `i18n.js` 187 行，zh-CN/en 各 30 key，`missing()`/`count()`/`oc:langchange` 齐全 | 批量翻译（FEAT-2） |
| FEAT-4 语言切换（部分） | `page-settings.js` 加了语言卡片 + `#f-lang` change 处理 | 主题/按钮选择器还没加 |

> **SEC-3 的方案变更要特别注意**：`PendingIntent.getCreatorPackage()` 在 `onReceive` 里拿不到
> （收到的是 `Intent` 不是 `PendingIntent`），所以 token 方案是合理的替代。
> 但它的前提是「token 不泄露」——**必须确认 token 不进 `debug.log`、不进通知、不进任何回包**。
> 这条要加进 D3 的验收。

### 1.2 全量待办表

价值/成本口径：价值 = 对用户或代码库的实际收益；成本 = 一人日（极小 <0.25，小 ≈0.5，中 ≈1，大 ≥2）。

#### 安全

| # | 项 | 来源 | 类型 | 价值 | 成本 | 建议版本 |
|---|---|---|---|---|---|---|
| SEC-1 | 桥接回包无统一漏斗：15 处手拼 `JSONObject().put("ok")`，13 处带 id，2 处漏（含 `ssh()` 必然触发） | POSTMORTEM 问题2 P0 | 安全/重构 | 高 | 中 | **v1.4.0** |
| SEC-2 | `bridgeCall()` 无超时（`ssh()` 有 30s），回包丢失 → Promise 永久挂起 | POSTMORTEM 问题2 P0 | 安全/体验 | 高 | 极小 | **v1.4.0** |
| SEC-3 | 小组件 `exported="true"` + `ACTION_PICK` 无鉴权，任意 App 可切用户节点 | CODE_REVIEW P1-4 | 安全 | 高 | 小 | 已修（待验证） |
| SEC-4 | `apiDirect()` 桥未覆盖路径带 `Bearer` 直连，是条后门 | PLAN B1-7 | 安全 | 中 | 极小 | **v1.4.0** |
| SEC-5 | 前端 WS URL 明文带 token（mihomo 只支持 query 传 token） | PLAN B1-5 | 安全 | 中 | 大 | v1.5.0 |
| SEC-6 | JS 内存持密钥（架构性残留，无法在现有 WS/SSH 方案下消除） | 本文 §1.1 | 安全/文档 | 中 | 极小 | **v1.4.0**（写进已知限制） |

#### bug（正确性）

| # | 项 | 来源 | 类型 | 价值 | 成本 | 建议版本 |
|---|---|---|---|---|---|---|
| BUG-1 | **编辑非激活路由器 → 保存写到了激活路由器**（多路由器用户改错配置，下次连不上才发现） | DESIGN P3 | bug | 极高 | 小 | 已修（待验证） |
| BUG-2 | `group.now` 不在 `all` 里时用 `all.first()` 冒充当前节点，还画 ✓ | CODE_REVIEW P2-1 | bug | 中 | 小 | **v1.4.0** |
| BUG-3 | 两套「主策略组」算法不一致（通知/守卫用成员最多，小组件用收藏最多） | CODE_REVIEW P2-2 | bug | 中 | 小 | 已修（待验证） |
| BUG-4 | `groupsCached` 30 秒缓存不按路由器区分，换路由器后白抬 failureCount | CODE_REVIEW P2-3 | bug | 低 | 极小 | **v1.4.0** |
| BUG-5 | `versionCode = 1` 恒不变（装 v1.3.0 的包，设备报 1.0）→ 侧载升级会失败 | PLAN E2 / POSTMORTEM 问题3 | bug | 高 | 极小 | **v1.4.0** |
| BUG-6 | 顶栏绿点只表示「配过地址」，路由器关机也是绿的 | DESIGN C.1-1 | bug/体验 | 中 | 小 | **v1.4.0** |
| BUG-7 | 历史页数据不可信：真机 12h 只有 9 次采样（覆盖率 1.3%），总量只捕捉 0.026% | POSTMORTEM 问题1 | bug | 高 | 极小 | **v1.4.0**（砍 tab） |
| BUG-8 | 设置页只从 localStorage 读配置 → 「每次都要重填」 | PLAN 0.2 | bug | 高 | — | 已修（`__ocInitConfig`） |

#### 稳定性

| # | 项 | 来源 | 类型 | 价值 | 成本 | 建议版本 |
|---|---|---|---|---|---|---|
| STB-1 | `startForeground()` 被 `currentNode()` 网络请求阻塞（最坏 23s），且失败被 `runCatching` 静默吞 → 真机崩过 `ForegroundServiceDidNotStartInTimeException` | CODE_REVIEW P1-3 / POSTMORTEM | 稳定性 | 极高 | 小 | **v1.4.0** |
| STB-2 | `actionJob` 被「首次启动」和「切换/测速」共用，启动后 20 秒内点通知按钮 → 守卫/流量订阅静默不启动 | CODE_REVIEW P1-2 | 稳定性 | 高 | 小 | 已修（待验证） |
| STB-3 | 守卫自动切换成功后不刷小组件 → 最长 30 分钟显示旧节点并高亮错位置 | CODE_REVIEW P1-1 | 稳定性 | 中 | 极小 | 已修（待验证） |
| STB-4 | `dataSync` 6 小时上限到点后服务停，用户看到的是「自愈莫名失效」，无任何提示 | RESEARCH §3 / CODE_REVIEW P0-1 | 稳定性/体验 | 中 | 极小 | **v1.4.0** |
| STB-5 | `stop()` 与在飞 `tick()` 竞态，`catch (Throwable)` 把 `CancellationException` 当失败 | CODE_REVIEW P2-7 | 稳定性 | 低 | 小 | **v1.4.0** |
| STB-6 | 每次探测新建 `OkHttpClient` 再 `shutdown()`，线程池/连接池反复创建销毁 | CODE_REVIEW P2-8 | 重构/性能 | 低 | 小 | v1.5.0 |
| STB-7 | 每个小组件实例各跑一遍 `groups()+delay()`，共用同一个 10s 预算 | CODE_REVIEW P2-5 | 性能 | 低 | 小 | v1.5.0 |
| STB-8 | `withTimeoutOrNull(10s)` 给 `goAsync()` 兜底的注释是错的（真实上限 23s） | CODE_REVIEW P2-4 | 文档 | 极低 | 极小 | **v1.4.0** |
| STB-9 | 国产 ROM 后台查杀（小米/华为需 5~6 步手动白名单） | RESEARCH §3 | 体验 | 中 | 中 | v1.5.0 |

#### 重构 / 测试

| # | 项 | 来源 | 类型 | 价值 | 成本 | 建议版本 |
|---|---|---|---|---|---|---|
| REF-1 | 桥接契约测试：27 个命令 × 正常/错误回包，断言 id 一致（历史 bug 的回归网） | PLAN B2 / POSTMORTEM | 重构/测试 | 高 | 中 | **v1.4.0**（精简版） |
| REF-2 | `ConfigCipher` 纯 JVM 单测（往返 / 错密码 / 篡改密文） | PLAN E3-3 | 测试 | 中 | 小 | **v1.4.0** |
| REF-3 | `computeDeltas` 单测 | POSTMORTEM 问题1 P2 | 测试 | 中 | 小 | backlog（随 C2 删历史一起消失） |
| REF-4 | `CancellationException` 重抛（`FailoverGuard` / `NodeMonitorService` / `NodeWidgetProvider` / `MihomoClient`） | CODE_REVIEW P3-2 | 重构 | 低 | 极小 | **v1.4.0** |
| REF-5 | `isFailingOver` 死代码（KDoc 说在用，无读取点） | CODE_REVIEW P3-4 | 重构 | 极低 | 极小 | v1.5.0 |
| REF-6 | `NodeWidgetProvider` 773 行拆「渲染 / 刷新」 | PLAN D2 | 重构 | 低 | 中 | backlog |
| REF-7 | `encodeSegment` KDoc 补「入参必须是原始未编码串」（当前不幂等但无二次编码路径） | CODE_REVIEW P3-1 | 文档 | 极低 | 极小 | **v1.4.0** |
| REF-8 | 三处注释口径修正（5min vs 7min、「连续 3 次失败」实际口径、`updatePeriodMillis` 措辞） | CODE_REVIEW P3-3/3-5/3-6 | 文档 | 极低 | 极小 | **v1.4.0** |

#### 新功能（用户点名）

| # | 项 | 来源 | 类型 | 价值 | 成本 | 建议版本 |
|---|---|---|---|---|---|---|
| FEAT-1 | i18n 基础设施（`i18n.js`：点号 key、`{0}` 插值、`missing()`、`oc:langchange`） | 用户#1 | 新功能 | 极高 | 中 | **v1.4.0**（已落地，待提交） |
| FEAT-2 | 前端全量翻译：376 处中文字面量（去重 341），覆盖 7 个 js 文件 | 用户#1 | 新功能 | 极高 | 大 | **v1.4.0** |
| FEAT-3 | 原生文案 i18n：83 处 Kotlin 字面量 + 19 条小组件 string → `values-en` | 用户#1 | 新功能 | 高 | 中 | **v1.4.0** |
| FEAT-4 | 语言切换 UI + 持久化 + 跟随系统（`#f-lang` 已有雏形） | 用户#1 | 体验 | 高 | 极小 | **v1.4.0** |
| FEAT-5 | 设置页树级导航：7 张平铺卡片 → 6 个一级分组 + 二级卡片 | 用户#2 | 新功能/体验 | 高 | 中 | **v1.4.0** |
| FEAT-6 | 多套主题：深色 / 浅色 / AMOLED / 跟随系统 | 用户#3 | 新功能 | 高 | 中 | **v1.4.0** |
| FEAT-7 | 按钮风格可切换：实心 / 描边 / 柔和 / 极简（4 种，CSS 类切换） | 用户#4 | 新功能 | 中 | 小 | **v1.4.0** |
| FEAT-8 | 触觉反馈 + 开关（切节点 CONFIRM、收藏 TICK、破坏性动作 WARNING） | DESIGN C.3 | 体验 | 中 | 小 | v1.5.0 |
| FEAT-9 | 顶栏「当前节点条」+ 底部节点面板（解 P1/P4/P6 三个痛点） | DESIGN B.1 | 新功能 | 高 | 大 | v1.5.0 |
| FEAT-10 | 打开代理页自动测当前组延迟 + 「X 分钟前测」 | DESIGN B.2 | 新功能 | 高 | 小 | v1.5.0 |
| FEAT-11 | 切节点「撤销」（5 秒内可点，白送：`switchNode` 已知前一个 `now`） | DESIGN P5 | 体验 | 中 | 极小 | v1.5.0 |
| FEAT-12 | 一键体检（6 项检查 + 一个行动按钮） | DESIGN B.3 | 新功能 | 中 | 中 | v1.5.0 |
| FEAT-13 | 换路由器后自动跳回代理页（现在切完还停在设置页） | DESIGN P3 | 体验 | 中 | 极小 | **v1.4.0** |
| FEAT-14 | 订阅更新后自动 `providerReload` + 开关（默认关） | PLAN D4 | 新功能 | 中 | 小 | v1.5.0 |
| FEAT-15 | 网络诊断工具（端口/密钥/DNS/延迟/出口 IP） | PLAN D5 | 新功能 | 中 | 中 | backlog |
| FEAT-16 | 无障碍 TalkBack（M4 承诺过顺延到下一版） | PLAN D1 | 体验 | 中 | 大 | v1.5.0 |
| FEAT-17 | 小组件真轮询 + 长按进设置 + 点收藏直接切 | PLAN D2 | 新功能 | 中 | 大 | v1.5.0 |
| FEAT-18 | ubus 直连（不依赖 SSH 密码） | PLAN D3 | 新功能 | 低 | 大 | backlog |
| FEAT-19 | 路由器侧流量采样（cron + SQLite，绕开 Android 后台限制） | RESEARCH 方案A | 新功能 | 中 | 大 | backlog |
| FEAT-20 | 事件时间线（切节点/自愈/订阅更新/内核重启，替代流量历史） | DESIGN E.1 | 新功能 | 中 | 中 | v1.5.0 候选 |
| CRE-1 | 诊断快照一键复制（版本/地址/节点/延迟/错误 → 一段可贴 issue 的文本） | 本文（创意） | 新功能 | 中 | 极小 | **v1.4.0**（可裁） |
| CRE-2 | 主题按时段自动切换（跟随系统 / 日间 / 夜间 / 自定义时段） | 本文（创意） | 新功能 | 中 | 小 | **v1.4.0**（可裁） |

#### 体验 / 减法

| # | 项 | 来源 | 类型 | 价值 | 成本 | 建议版本 |
|---|---|---|---|---|---|---|
| UX-1 | 砍历史 tab（5 tab → 4），桥接命令保留，设置页加一句「历史已下线，数据保留在本地」 | PLAN C1 / DESIGN E.1 | 体验/减法 | 高 | 极小 | **v1.4.0** |
| UX-2 | 砍「后端类型」下拉（3 个选项 2 个灰着，半成品信号） | DESIGN E.2 | 减法 | 中 | 极小 | **v1.4.0** |
| UX-3 | 去重复 toast（行内「已生效 ✓」+ toast「已切换到 X」说同一件事） | DESIGN E.3 | 减法 | 低 | 极小 | **v1.4.0** |
| UX-4 | 通知「切换」动作语义（顺序切下一个 vs 切收藏，和 Tile 不一致） | DESIGN E.4 | 体验 | 中 | 小 | v1.5.0 |
| UX-5 | 砍连接页「列表内合计」（自造指标，和「本机累计」口径混在一起） | DESIGN E.5 | 减法 | 低 | 极小 | **v1.4.0** |
| UX-6 | 引导第 1 步纯说明文字 → 直接进表单 | DESIGN E.6 | 体验 | 中 | 小 | v1.5.0 |
| UX-7 | 错误态按原因分流（401 → 改密钥；超时 → 查局域网；后端不可用 → 换内核） | DESIGN C.4 | 体验 | 中 | 中 | v1.5.0 |
| UX-8 | 日志/流量页断线状态条 + 指数退避重连（现在永远停在「等待日志…」） | DESIGN C.4 | 体验 | 中 | 小 | v1.5.0 |
| UX-9 | 收藏为空引导（解释收藏驱动 tile/小组件/自愈） | DESIGN C.4 | 体验 | 低 | 极小 | v1.5.0 |
| UX-10 | 失败操作带「重试」按钮（toast 支持 action） | DESIGN C.4 | 体验 | 中 | 小 | v1.5.0 |
| UX-11 | 加载态改骨架屏 / 保留旧内容 + 顶部进度条 | DESIGN C.4 | 体验 | 中 | 小 | v1.5.0 |
| UX-12 | toast 从屏幕正中挪到底部导航上方 | DESIGN C.2 | 体验 | 低 | 极小 | **v1.4.0** |
| UX-13 | 动画：tab 淡入 140ms / 收藏 scale / 延迟数字淡入 | DESIGN C.2 | 体验 | 低 | 小 | v1.5.0 |
| UX-14 | 组卡片 ⚡ 命中区 26×18dp → ≥44dp（截图里最容易误点） | DESIGN C.1-3 | 体验 | 中 | 极小 | **v1.4.0** |
| UX-15 | 连接页四个数字标口径（「自内核启动」） | DESIGN C.1-5 | 体验 | 低 | 极小 | **v1.4.0** |
| UX-16 | 编辑路由器改卡片内联展开（现在表单在 4 张卡片之外，一屏半） | DESIGN C.1-6 | 体验 | 中 | 小 | **v1.4.0**（与 BUG-1 同批） |
| UX-17 | VISUAL.md 的 P0/P1：主按钮层级、`--accent` 当文字色 4.06:1、实心按钮 4.47:1、标题错位 2px、卡片间隙 < 内边距、卡片描边 1.23:1、输入框 1.13:1 | VISUAL.md | 体验 | 高 | 小 | **v1.4.0** |

#### 文档

| # | 项 | 来源 | 类型 | 价值 | 成本 | 建议版本 |
|---|---|---|---|---|---|---|
| DOC-1 | v1.2.0 release 勘误 + README 修正「密钥不进 WebView」声明 | PLAN B4 | 文档 | 高 | 极小 | **v1.4.0** |
| DOC-2 | ROADMAP M1/M2 验收项里「JS 侧不再持有密钥明文」标未达成 | PLAN B4 | 文档 | 中 | 极小 | **v1.4.0** |
| DOC-3 | README 补三条已知限制（JS 内存持密钥 / WS URL 带 token / dataSync 6h） | 本文 §1.1 | 文档 | 高 | 极小 | **v1.4.0** |
| DOC-4 | v1.4.0 release notes（含「历史功能已下线」） | PLAN C1 | 文档 | 高 | 小 | **v1.4.0** |

#### 工程

| # | 项 | 来源 | 类型 | 价值 | 成本 | 建议版本 |
|---|---|---|---|---|---|---|
| ENG-1 | `build-check.sh` 判据 3 换成**本 App 自己的类**（现在查的是 `androidx.startup.R$string`，抓不到真崩溃） | POSTMORTEM 问题3 P0 | 工程 | 高 | 小 | **v1.4.0** |
| ENG-2 | 装机冒烟：`adb install` → 启动 → 读 `crash.log`，非空即失败 | POSTMORTEM 问题3 P0 | 工程 | 高 | 小 | **v1.4.0** |
| ENG-3 | 版本号跟 tag 走 + APK 文件名由脚本生成（禁止手改） | POSTMORTEM 问题3 P0 | 工程 | 高 | 小 | **v1.4.0** |
| ENG-4 | `flock` 替代 `pgrep` 轮询；默认不 `clean`（脚本自己就是互踩源） | POSTMORTEM 问题3 P1 | 工程 | 中 | 小 | **v1.4.0** |
| ENG-5 | 产物/设备 md5 一致性校验 | POSTMORTEM 问题3 P1 | 工程 | 中 | 小 | v1.5.0 |
| ENG-6 | `tools/setup-env.sh` 探测 SDK 候选路径 | POSTMORTEM 问题3 P2 | 工程 | 低 | 小 | backlog |
| ENG-7 | i18n 完整性检查脚本（`missing('en')` 必须为空 + 前端无硬编码中文残留） | 本文（i18n 回归网） | 工程 | 高 | 小 | **v1.4.0** |
| ENG-8 | 主题计算样式断言（`getComputedStyle` 读回 `--bg/--text/--card`） | POSTMORTEM 问题4 P1 | 工程 | 中 | 小 | **v1.4.0** |
| ENG-9 | GitHub Actions：`assembleDebug` + `build-check.sh` | PLAN E3-5 | 工程 | 中 | 中 | v1.5.0 |
| ENG-10 | 未提交改动先单独 commit（否则 B1 的 diff 会混进 FailoverGuard 代码，review 不了） | PLAN E4 | 工程 | 高 | 极小 | **v1.4.0**（Step 0） |

### 1.3 统计

待办表共 **84 行** = 78 条待办 + 6 条已修记录（BUG-8 + §1.1.1 的 5 项）。

| 建议版本 | 条数 | 占比 |
|---|---|---|
| v1.4.0 | **48** | 62% |
| v1.5.0 | 24 | 31% |
| backlog | 6 | 8% |
| 已修（待验证） | 6 | — |

v1.4.0 的 48 条按类别：安全 4、bug 5、稳定性 4、重构/测试 5、新功能 8、创意 2、体验 9、文档 4、工程 7。

**成本分布**（这就是为什么必须裁剪）：

| 成本 | 条数 | 按条累加 | 说明 |
|---|---|---|---|
| 极小（<2h） | 25 | 6.25 人日 | 单条便宜，但 25 条加起来是最大的一块 |
| 小（≈0.5 人日） | 16 | 8.0 人日 | |
| 中（≈1 人日） | 6 | 6.0 人日 | SEC-1 / REF-1 / FEAT-1 / FEAT-3 / FEAT-5 / FEAT-6 |
| 大（≥2 人日） | 1 | 2.0 人日 | FEAT-2 前端全量翻译 |
| **合计** | **48** | **≈22.3 人日** | 悲观口径 |

> **两个口径别混**：22.3 是「每条都算独立上下文切换」的悲观累加；
> 批量做（同一批小项由一个 agent 连续处理）约 **9.5 人日**，见 §2.1.1。
> 无论哪个口径，结论一样：**v1.4.0 是 9~10 人日级别的活，一天干不完，必须裁剪**。

文案总量：前端 **376 处 / 去重 341**，原生 **83 处 / 去重 73**，小组件 **19 条**。

---

## 2. v1.4.0 的范围

### 2.1 范围原则

1. **bug 和安全优先于新功能**：SEC-1/2/3、BUG-1、STB-1/2 这六项任何一项没修完，都不发版。
2. **用户点名的四项必须进**：i18n、设置页树级、多主题、按钮风格。这四项是这一版的「面子」。
3. **不加新入口**：v1.4.0 不新增页面、不新增 tab、不新增桥接命令
   （语言/主题/按钮风格全部走 `localStorage` + `data-*` 属性，不需要原生参与）。
   DESIGN 的 B.1/B.2/B.3 全部推到 v1.5.0。
4. **减法算交付**：砍历史 tab、砍后端下拉、砍重复 toast、砍列表内合计，四条都是「用户眼前变干净」。
5. **每条都要能机判或能截图**：不接受「加强测试」「优化体验」这种判据。

### 2.1.1 工作量与容量（为什么必须裁剪）

按「一人日 = 一个 agent 干满一天」估算，v1.4.0 剩余的 48 条：

| 批次 | 内容 | 人日 | 能否并行 |
|---|---|---|---|
| 翻译 | FEAT-2 前端 376 处 + FEAT-3 原生 83 处 | 1.25 | 能，4 个文件 + res 目录，5 个 agent 并行 |
| 设置页 | FEAT-5 树级 + UX-16 + FEAT-4（BUG-1 已落地） | 0.85 | **不能**，单文件单写者 |
| 视觉 | FEAT-6 主题 + FEAT-7 按钮 + UX-17 | 1.25 | 能，`style.css` 单写者 |
| 桥接 | SEC-1 漏斗 + REF-1 契约测试 | 1.0 | 串行（先漏斗后测试） |
| 稳定性 | STB-1/4/5 + REF-4（STB-2/3 已落地） | 0.70 | 能，与上面全不冲突 |
| 小组件 | BUG-2/4（SEC-3/BUG-3 已落地） | 0.35 | 能，单文件单写者 |
| 工程 | ENG-1/2/3/4/7/8 | 1.5 | 能，`tools/` 单写者 |
| 清理文档 | UX-1/2/3/5/12/14/15 + DOC-1/2/3/4 | 0.90 | 能，md + 2 处 js |
| 杂项 | SEC-2/4/6、BUG-5/6、FEAT-13、CRE-1/2、REF-7/8、STB-8、ENG-10 | 1.15 | 能，零散 |
| 验证已落地 5 项 | §1.1.1 的 BUG-1/3、STB-2/3、SEC-3 | 0.50 | 主代理，真机 |
| **合计** | | **≈9.45** | |

一天的实际容量：**8 个 agent × 8 小时 ≈ 8 人日**，且受文件所有权约束（§3.1），
真正能并行的只有 5~6 条线。**所以 v1.4.0 必须按 §5.3 砍掉约 1.5 人日**，否则就是「计划很美，晚上十点还在改」。

**关键路径**（决定最早几点能发版）：

```
i18n 基础设施（已落地）→ 前端翻译 1.5h → 设置页树级 3h → 集成 2h → 真机验证 2h ≈ 8.5h
```

这条链上没有任何可以并行的余地，**设置页是单点**。如果设置页 15:00 还没改完，按 §5.3 降级。

### 2.2 交付清单（9 组 38 项，每条带验收标准）

#### D1 · 前台服务不再崩、不再半残（STB-1 / STB-4 + 验证 STB-2/3）

**改哪里**：`notify/NodeMonitorService.kt`（唯一所有者，见 §3.1）。

> **进度**：STB-2（`initJob` 拆分）和 STB-3（`WidgetRefresher.refreshAll`）**已由并行 agent 落地**，
> 本组只剩 STB-1 和 STB-4 要写，另外 3 条验收要补做。

1. **STB-1（唯一还没动的，也是真机崩过的那条）**：`onStartCommand` 进来到第一条语句就
   `startForeground()` 一个「连接中…」通知，把 `AppConfigStore.load()` / `currentNode()` 挪到它之后。
   现在 `currentNode()` 在 `pushNotification()` 之前（`NodeMonitorService.kt:154-155`），
   面板不可达时最坏 23 秒才前台化，越过 10 秒 ANR 线。
2. **STB-4**：`onTimeout()` 里除了 `stopSelf()`，写一条一次性通知「后台服务已达系统时限，自动停止」；
   `getFailoverStatus` 回包加 `stoppedBySystem: Boolean`。

**验收**：
- [ ] 真机 `adb logcat` 抓不到 `ForegroundServiceDidNotStartInTimeException` / `RemoteServiceException`（冷启动 3 次，其中 1 次把 host 改成不可达地址）
- [ ] 面板不可达时，**10 秒内**通知栏出现常驻通知（现在是 23 秒才轮到 `startForeground`）
- [ ] 服务启动后 5 秒内点通知「切换」：通知栏速度**仍在更新**（证明 `observeTraffic` 没被 `actionJob.cancel()` 杀掉）
- [ ] 打开自愈 → 断网 → 90 秒后自动切换 → **3 秒内**桌面小组件节点名变化（截图前后对比）
- [ ] 手动 `adb shell am stopservice` 模拟回收后，设置页显示「后台服务已停止」，不是「运行中」

#### D2 · 桥接可靠性（SEC-1 / SEC-2 / REF-1）

**改哪里**：`MainActivity.kt`（回包漏斗）、`app.js`（超时，主代理独占）、新增 `tools/bridge-contract-test.sh`。

1. 新增唯一漏斗 `private fun reply(id: String, ok: Boolean, error: String? = null, body: JSONObject = JSONObject())`，签名强制带 id；删掉全部 15 处手拼。
2. `ssh()` 的 catch 补 id（这是当前唯一确认仍在漏的 live 路径）。
3. 前端 `bridgeCall()` 加 30 秒超时（与 `ssh()` 对齐），超时 `reject(new Error('桥接超时: ' + cmd))`；`__ocBridgeReply` 遇到无人认领的 id 打 `console.warn`。
4. 契约测试：27 个命令（PLAN 里写的 24 已过期）× 正常/错误两条断言。

**验收**：
- [ ] `grep -c 'put("ok"' MainActivity.kt` == `grep -c 'reply(' MainActivity.kt`（当前 15 vs 0）
- [ ] 故意让 SSH 密码错：错误提示是「密码错/连接被拒」，**不是**「SSH 超时」（当前会被吞成超时）
- [ ] `bash tools/bridge-contract-test.sh` 输出 27 行，每行含「请求 id == 回包 id」且 `ok` 字段存在
- [ ] 人为让某命令不回调：30 秒后前端 reject 并打印 `桥接超时: <cmd>`，按钮不再无限转圈

#### D3 · 小组件鉴权（SEC-3，**方案已定，只剩验证**）

**改哪里**：`widget/NodeWidgetProvider.kt`（已改）、`AndroidManifest.xml`（不动）。

> **方案变更**：原计划用 `PendingIntent.getService` 到 `exported="false"` 的 Service，
> 但 `onReceive` 拿到的是 `Intent` 不是 `PendingIntent`，`getCreatorPackage()` 拿不到创建者身份。
> 并行 agent 改成了**应用层 token**：128 位随机值存 `MODE_PRIVATE` SharedPreferences，
> 小组件发广播时带 `EXTRA_TOKEN`，接收侧 `isTrustedAction()` 比对，对不上就当没收到。
> 这个方案成立的前提是「token 不泄露」，所以验收里加了两条日志审计。

**验收**：
- [ ] `adb shell am broadcast -a com.flykhan.openclash.widget.ACTION_PICK -n com.flykhan.openclash/.widget.NodeWidgetProvider --es node <某节点>` → 节点**不变**，logcat 无切换记录
- [ ] 桌面小组件点节点 chip → 仍然能切（带 token 的广播走通）
- [ ] 小组件点 ↻ → 仍然能刷新
- [ ] `grep -rn "action_token\|EXTRA_TOKEN" app/src/main/assets/web/ app/src/main/java/` 确认 token **不进** `debug.log`、不进通知、不进任何桥接回包
- [ ] 卸载重装后 token 重新生成，旧 token 失效（`KEY_ACTION_TOKEN` 不存在时生成新的）
- [ ] `aapt2 dump xmltree` 确认 receiver 上**没有** `permission` 属性（加了会连 `APPWIDGET_UPDATE` 一起挡掉）

#### D4 · 正确性与诚实（BUG-2/4/5/6 + 验证 BUG-1/3）

**改哪里**：`NodeWidgetProvider.kt`（BUG-2/4）、`app/build.gradle.kts`（BUG-5）、`app.js`（BUG-6，主代理）。

> **进度**：BUG-1（`editingId`）和 BUG-3（`GroupPicker`）**已由并行 agent 落地**，本组只剩 4 项要写。

1. **BUG-2**：`now` 不在 `all` 里时显示「未知」占位，不画 ✓，不写缓存。
   现在还是 `?: group.all.firstOrNull().orEmpty()`（`NodeWidgetProvider.kt:193-194`）。
2. **BUG-4**：`groupsCached` 的缓存 key 加 `host:port`，或 `profileId` 变化时一并 `invalidateCache()`。
   现在缓存是全局 `AtomicReference`，key 里只有时间戳（`NodeNotification.kt:92-104`）。
3. **BUG-5**：`versionCode` / `versionName` 从 `git describe --tags` 或环境变量读（现在还是 `1` / `"1.3.0"`）。
4. **BUG-6**：顶栏状态点改成一次 `/version` 探测结果（3 秒超时），失败显示灰点 + 「连不上」。

**验收**：
- [ ] 真机：两台路由器 A（激活）/ B（非激活），编辑 B 的 host 保存 → `listProfiles` 里 **A 的 host/secret 完全不变**，B 的变了
- [ ] 保存后 toast 文案含目标路由器名
- [ ] 构造 `now` 不在 `all` 的配置 → 小组件显示「未知」，无 ✓ 高亮
- [ ] 多个 Selector 的配置下，通知栏/守卫/小组件选中的是**同一个组**（打印三处 group 名比对）
- [ ] 换激活路由器后 30 秒内，守卫不再拿旧路由器的组名去探测（`debug.log` 无 404）
- [ ] `adb shell dumpsys package com.flykhan.openclash | grep versionName` == `1.4.0`，`versionCode` ≥ 4
- [ ] 路由器关机时顶栏是灰点 + 「连不上」；开机后 3 秒内变绿

#### D5 · i18n 全量（FEAT-1/2/3/4 + ENG-7）

**改哪里**：`i18n.js`（已落地）、7 个页面 js、`res/values/strings.xml` + 新增 `res/values-en/`、`page-settings.js` 语言卡片。

**方案取舍（重要，必须写进 release notes）**：
- **WebView 侧**：`i18n.js` 全量，语言可独立切换、持久化到 `localStorage.oc_lang`、首次跟随 `navigator.language`。
- **原生侧**：只翻 `values-en`，**跟随系统语言**，不跟随 App 内切换。
  原因：让原生文案跟着 App 内语言走需要 per-app language（API 33+ `LocaleManager`）或 AppCompat 的
  `setApplicationLocales`，而项目没引 appcompat、minSdk 26 还要自己重建 Context。
  成本 ≥1 天，收益是「通知栏语言跟 App 内一致」——v1.4.0 不值得。**这是取舍，不是遗漏。**

**验收**：
- [ ] `node tools/i18n-check.js` 输出 `missing(en) = 0`、`missing(zh-CN) = 0`，`i18n.js` key 总数 ≥ 340（前端去重 341）
- [ ] 前端 7 个 js 文件里，除 `i18n.js` 的语言包外，**没有**含中文的字符串字面量（脚本白名单机制，见 ENG-7）
- [ ] 切到 English：底部 4 个 tab、5 个页面、设置页全部卡片、所有 toast、所有错误提示都是英文
- [ ] 切回中文：全部恢复；`localStorage.oc_lang` 持久化，冷启动后保持
- [ ] 首次安装（无 `oc_lang`）：系统语言 en → 英文；zh → 中文
- [ ] 通知栏文案、小组件文案在系统语言 en 时是英文（`values-en` 生效）
- [ ] 英文下 5 个页面**无文字溢出/截断/按钮换行错位**（截图逐页检查，英文比中文长 30~50%）

#### D6 · 设置页树级导航（FEAT-5 + UX-16）

**改哪里**：`page-settings.js`（主代理独占，561 行）。

> **`docs/SETTINGS_UX.md` 已落地（568 行）**，本文按它的**方案 A（折叠分组树）**执行，
> 不另起一套。它比我的初稿多考虑了三件事：默认展开条件、折叠状态持久化、`grid-template-rows` 动画。

**结构**（6 个一级分组，原地折叠，不做子页面跳转）：

```
设置
├── 当前连接      后端类型 + 名称/API/端口/Secret + 保存 + 测试连接
├── 路由器        列表 / 切换 / 编辑（内联）/ 删除 / 添加
├── 自动化        节点故障自愈 + 常驻通知（代码里已写明前者依赖后者）
├── SSH 订阅管理  SSH 用户名/端口/密码
├── 备份与迁移    配置导入 / 导出
└── App 设置      语言 / 主题 / 按钮风格 / 帮助（重新引导）/ 清除全部配置 / 版本号 / 诊断快照（CRE-1）
```

**默认展开条件**（SETTINGS_UX §3.1，照抄）：

| 分组 | 默认展开 | 理由 |
|---|---|---|
| 当前连接 | `!(cfg.host && cfg.secret)` | 没配完必须看见，否则新用户卡住 |
| SSH 订阅管理 | `!cfg.sshPassword` | 同上，且文案本来就标「可以不开」 |
| 路由器 | 路由器数量 > 1 | 只有一台时是纯展示，折叠不损失信息 |
| 自动化 / 备份与迁移 / App 设置 | 一律折叠 | 低频，折叠后仍有摘要可判断状态 |

**动画**：用 `grid-template-rows: 0fr → 1fr`（SETTINGS_UX §3.3 推荐），不用 `max-height`。

**验收**：
- [ ] 首屏可见 6 个一级分组标题，不用再滚 4 屏找「SSH 密码」
- [ ] 现有 **14 个 `data-act`** + 1 个 checkbox（`#f-failover`）全部仍可点通（逐个回归，清单见附录 B）
- [ ] 编辑路由器：点「编辑」后表单在**该卡片内**展开（不再是一屏半之外），保存写对 id（BUG-1 已落地，此项是复验）
- [ ] 每个分组标题走 `t()`，切换语言后分组名跟着变
- [ ] 分组展开状态在 `reload()` 后保持（切节点后回来不会全部折叠）
- [ ] 折叠动画用 `grid-template-rows`，展开/折叠 200ms 内完成，长内容（hint 换行）不被裁切
- [ ] 设置页在 360dp 宽屏幕上无横向滚动

#### D7 · 主题 + 按钮风格（FEAT-6 / FEAT-7 / UX-17 / CRE-2）

**改哪里**：`style.css`（视觉代理独占）、`app.js`（初始化，主代理）、`page-settings.js`（外观分组）。

**约定**（Step 0 冻结，所有人遵守）：
- 主题：`<html data-theme="dark|light|amoled|auto">`，`auto` 走 `prefers-color-scheme`。
- 按钮：`<html data-btn="solid|outline|soft|minimal">`。
- 两者都持久化到 `localStorage.oc_theme` / `localStorage.oc_btn`，`app.js` 在 `render()` 前应用。

**验收**：
- [ ] 4 套主题 × 5 个页面 = 20 张截图，无白屏、无不可读文字、无深色 header 配浅色 body
- [ ] 每套主题下 `getComputedStyle(document.body).backgroundColor` 与 `--bg` 一致（ENG-8 脚本断言）
- [ ] 正文对比度 ≥ 4.5:1、大字号 ≥ 3:1（脚本算，含 VISUAL.md 点名的 4 处：`--accent` 文字 4.06、实心按钮 4.47、卡片描边 1.23、输入框 1.13）
- [ ] 4 种按钮风格切换**即时生效**（不重启、不刷新），且刷新后保持
- [ ] 按钮风格 × 主题组合下，主按钮与次按钮仍有明确层级差（截图比对）
- [ ] 浅色主题下底部导航、toast、下拉刷新指示器、节点卡片 ✓ 标记都可见
- [ ] `auto` 模式下切换系统深浅色，App 内 1 秒内跟随（`matchMedia` 监听）

#### D8 · 清理与减法（UX-1/2/3/5/12/14/15 + DOC-1/2/3/4）

**改哪里**：`app.js`（nav 白名单，主代理）、`page-net.js`、`page-settings.js`、`README.md`、`ROADMAP.md`、`docs/releases/v1.2.0.md`、新增 `docs/releases/v1.4.0.md`。

**验收**：
- [ ] 底部导航 4 个 tab，`history` 不在里面
- [ ] `window.__ocNav('history')` 返回后仍是原页面
- [ ] `grep -rn "historyByNode\|historyByHost\|historyByDay\|historySample\|historyInfo" app/src/main/assets/web/` 无结果（桥接命令保留但无前端调用）
- [ ] 设置页「数据」分组有一句「历史功能已下线，数据保留在本地」
- [ ] `grep -rn "不再出现在 WebView\|secrets leave the JavaScript"` 的每一处都有对应勘误说明
- [ ] README 已知限制含三条：JS 内存持密钥 / WS URL 带 token / dataSync 6 小时上限
- [ ] 连接页「列表内合计」已删，「本机累计」标注「自内核启动」
- [ ] toast 出现在底部导航上方，不遮列表

#### D9 · 工程判据（ENG-1/2/3/4/7/8 + ENG-10）

**改哪里**：`tools/build-check.sh`、新增 `tools/i18n-check.js`、`tools/ui-assert.sh`、`app/build.gradle.kts`。

**验收**：
- [ ] 故意从 `REQUIRED` 清单里删掉一个类（如 `core/AppConfigStore`）→ `build-check.sh` **失败**并打印缺哪个类
- [ ] 装机冒烟：`crash.log` 非空 → `build-check.sh` 失败（当前两个真机崩溃都能被这条抓住）
- [ ] `build-check.sh` 用 `flock` 持锁，默认不带 `clean`；两个脚本同时跑不会互删产物
- [ ] APK 文件名由脚本生成（`OpenClashPanel-<versionName>.apk`），`grep -rn "OpenClashPanel-" tools/` 有结果
- [ ] `bash tools/build-check.sh` 完整输出贴进 release notes 的「验证记录」一节

### 2.3 验收判据总表（可机判 / 需截图 / 需人点）

| 判据类型 | 条数 | 例子 |
|---|---|---|
| 可机判（grep / 脚本 / adb 回读） | 18 | `grep -c 'put("ok"'` == `grep -c 'reply('`；`i18n-check.js` missing=0；`dumpsys versionName` |
| 需截图 | 9 | 4 主题 × 5 页；英文布局；小组件切换前后 |
| 需人点（真机交互） | 11 | 14 个 `data-act` 回归；编辑路由器写对 id；通知按钮打断初始化 |

---

## 3. 依赖关系与排期

### 3.1 文件所有权（防冲突，一条铁律：一个文件同一时间只有一个写者）

| 文件 | 所有者 | 任务 |
|---|---|---|
| `notify/NodeMonitorService.kt` | 子代理 A | D1 |
| `notify/FailoverGuard.kt` | 子代理 A（与 D1 串行，不并行） | STB-5 / REF-4 |
| `MainActivity.kt` | 子代理 B | D2 漏斗、BUG-5 |
| `tools/build-check.sh`、`tools/*.js`、`tools/*.sh` | 子代理 B | D9 |
| `widget/NodeWidgetProvider.kt`、`core/GroupPicker.kt` | **已被 `coder-fix` 占用**（工作区已改） | D3 已落地；只剩 BUG-2/4 要补 |
| `notify/NodeNotification.kt`、`tile/SwitchNodeTileService.kt` | **已被 `coder-fix` 占用**（工作区已改） | BUG-3 已落地 |
| `app.js` | **主代理独占** | SEC-2 前端、BUG-6、UX-1 nav、主题初始化、i18n 集成 |
| `page-settings.js` | **主代理独占** | D6、BUG-1、FEAT-4、UX-2/16 |
| `page-proxy.js` / `page-net.js` / `page-sub.js` / `onboarding.js` | 子代理 D1/D2/D3/D4（一人一文件） | FEAT-2 翻译 |
| `i18n.js` | i18n-builder（在飞）→ 之后主代理 | FEAT-1 |
| `style.css` | 视觉代理独占 | D7、UX-17 |
| `res/values*/strings.xml` | 子代理 E | FEAT-3 |
| `README.md` / `ROADMAP.md` / `docs/releases/*` | 主代理 | D8 文档 |

**已知冲突点**：
- `app.js` 是最大热点（i18n 在飞 + SEC-2 + BUG-6 + UX-1 + 主题初始化）。**必须等 i18n-builder 落地后，由主代理一次性改完**，不允许并行写。
- `page-settings.js` 同时要放语言卡片、主题/按钮选择器、树级分组 → 主代理一次做完，不拆给子代理。
  **注意：`coder-fix` 已经在这个文件里加了 `editingId` 和语言卡片**，主代理要基于它改，不要回退。
- `NodeWidgetProvider.kt` / `NodeNotification.kt` / `SwitchNodeTileService.kt` / `FailoverGuard.kt` /
  `NodeMonitorService.kt` **都已被 `coder-fix` 改过且未提交**。新任务必须基于工作区当前状态，
  **先 `git diff` 看清它改了什么，再动手**；否则会把它的修复覆盖掉。
- `NodeMonitorService.kt` 被 D1（STB-1/4）和 STB-5 同时改 → 子代理 A 串行做。

### 3.2 依赖图

```
FEAT-1 i18n 基础设施（在飞）
   ├──> FEAT-2 前端翻译（4 页并行，互不依赖）
   ├──> D6 设置页树级（新分组名要先有 key）
   └──> ENG-7 i18n 检查脚本（依赖 key 全集）

style.css token 体系（在飞，VISUAL.md 已落地）
   ├──> D7 主题（依赖 --bg/--card/--text/--border 已 token 化）
   └──> D7 按钮风格（依赖 .btn 变体）

D2 回包漏斗
   └──> REF-1 契约测试（先有漏斗，测试才有稳定断言对象）
        └──> 回归验证（27 命令）

D1 STB-1（startForeground 前置）
   └──> D4 BUG-2/4（小组件口径，另一个文件，可并行）

（STB-2/3、BUG-1/3、SEC-3 已由并行 agent 落地，只剩验证，不在关键路径上）

BUG-5 版本号
   └──> ENG-3 APK 文件名（依赖 versionName 可推导）
        └──> D9 构建 + release notes
```

**必须串行**：
1. i18n 基础设施 → 前端翻译 → 设置页树级 → i18n 检查（这条是**关键路径**，约 4 小时）
2. 回包漏斗 → 契约测试（先重构再测，否则测试断言的是旧行为）
3. 服务启动修复 → 小组件口径（同文件，串行）
4. 版本号 → APK 文件名 → 构建 → release notes

**可以并行**：前端 4 页翻译（4 个文件）、主题/按钮（style.css）、小组件鉴权与口径（另一个 kt 文件）、
原生 strings（res 目录）、清理与文档（md 文件）。

### 3.3 执行顺序（标注谁能干）

| 步 | 任务 | 谁 | 预计 | 产出 |
|---|---|---|---|---|
| **0** | 冻结约定（i18n key 规范 / `data-theme` / `data-btn`）+ 提交在飞改动 + 定历史去留 | **主代理** | 30min | 一份 `docs/CONVENTIONS.md`（或直接写进本文件附录）+ 2~3 个 commit |
| **1A** | D1 的 STB-1（`startForeground` 前置）+ STB-4（超时提示）+ STB-5 | 子代理 | 1.5h | Kotlin 改动 + 真机日志 |
| **1B** | D2 漏斗 + SEC-2 前端 + BUG-5 + D9 工具链 | 子代理 | 2h | `reply()` 漏斗 + `bridge-contract-test.sh` + `build-check.sh` 升级 |
| **1C** | BUG-2/4（小组件 `now` 兜底 + 缓存 key）；D3 只做验证 | 子代理 | 1h | `NodeWidgetProvider.kt` 两处小改 + 鉴权验证报告 |
| **1D** | FEAT-2 前端翻译（page-proxy / page-net / page-sub / onboarding 各一人） | 4 子代理 | 2h | 4 个文件全量 `t()` |
| **1E** | D7 主题 + 按钮风格 + UX-17 | 子代理（视觉） | 2h | `style.css` + 20 张截图 |
| **2** | `app.js` 集成（SEC-2 / BUG-6 / UX-1 / 主题初始化 / i18n 收尾）+ D6 设置页树级 + BUG-1 + FEAT-4（CRE-1/2 时间够再做） | **主代理** | 3h | `app.js`、`page-settings.js` |
| **3A** | FEAT-3 原生文案 `values-en` | 子代理 | 1h | `res/values-en/` |
| **3B** | REF-1 契约测试补全 + REF-2 ConfigCipher 单测 | 子代理 | 1h | `app/src/test/` |
| **3C** | D8 清理与文档（砍 tab / 减法 / 勘误 / release notes 初稿） | 子代理 | 1h | md + 2 处 js |
| **4** | 集成验证：全量审计 + 真机矩阵 + 构建 + tag + 截图 | **主代理** | 2h | v1.4.0 APK + release notes |

**总关键路径**：Step 0 → 1D/1E（2h）→ Step 2（3h）→ Step 4（2h）≈ **7.5 小时**。
Step 1A/1B/1C 与 1D/1E 并行，不占关键路径。

### 3.4 并行批次（同一时刻最多 8 个子代理）

| 批次 | 并行任务 | 文件是否重叠 |
|---|---|---|
| 批 1（Step 1） | 1A Kotlin 服务 / 1B MainActivity+tools / 1C 小组件 / 1D-4 翻译 / 1E 视觉 | **无重叠**（1B 与 1D 都碰 app.js？→ 1B 只碰 `bridgeCall` 那 20 行，1D 不碰 app.js，**不冲突**） |
| 批 2（Step 3） | 3A strings / 3B 测试 / 3C 文档 | 无重叠 |

> 注意：1B 会改 `app.js` 的 `bridgeCall()`，而 Step 2 主代理也要改 `app.js`。
> **约定：1B 只改 `bridgeCall` 函数体 + `__ocBridgeReply`，改完立刻提交；主代理在 Step 2 基于最新 HEAD 改其余部分。**

---

## 4. 风险

### 4.1 回归风险（按可能性 × 影响排序）

| # | 风险 | 可能性 | 影响 | 缓解 |
|---|---|---|---|---|
| R1 | **设置页重构把配置保存改坏**（主路径，用户会丢配置） | 高 | 极高 | 14 个 `data-act` + 1 个 checkbox 逐个回归清单（附录 B）；保存前后 `listProfiles` 比对；BUG-1 的验收本身就是「改 B 不动 A」 |
| R2 | **i18n 英文变长导致布局溢出**（按钮换行、卡片撑破、toast 截断） | 高 | 中 | 英文 5 页截图逐页看；`.btn` 加 `min-width:0` + `white-space:nowrap` 或允许换行；设置页 360dp 无横向滚动 |
| R3 | **浅色主题下仍有硬编码深色**（`header`、`nav`、`.toast`、节点卡片 ✓） | 高 | 中 | `grep -n "#0a0a0f\|#15151d\|rgba(10,10,15"` 全量审计；ENG-8 计算样式断言；20 张截图 |
| R4 | **并行 agent 抢 gradle / `clean` 互踩**（已经发生过，产物被删） | 高 | 中 | ENG-4 `flock` + 默认不 `clean`；构建只由主代理在 Step 4 做一次 |
| R5 | **回包漏斗重构动 27 个命令，漏一个就是「点了没反应」** | 中 | 高 | 先写契约测试（REF-1）再重构；`grep -c` 判据；真机逐个点 |
| R6 | **服务启动改动引入新竞态**（`initJob` 与 `actionJob` 的取消边界） | 中 | 高 | 真机 4 个场景（冷启动/不可达/启动后点按钮/超时回收）；`debug.log` 看 `observeTraffic` 是否起 |
| R7 | **小组件改 `PendingIntent.getService` 后点击失效**（厂商 ROM 对 PendingIntent 的限制） | 中 | 中 | 真机点 3 次；保留 `ACTION_REFRESH` 广播兜底；失败则回退到「加 `android:permission` 只挡 `ACTION_PICK`」的次优方案 |
| R8 | **主题 + 按钮 4×4 组合爆炸** | 中 | 低 | 只验 4 主题 × 默认按钮 + 1 主题 × 4 按钮 = 8 组，其余抽样 |
| R9 | **`versionCode` 改动导致签名/升级问题** | 低 | 中 | 只改 gradle 读数，不动签名；真机 `adb install -r` 验证覆盖安装 |
| R10 | **砍历史 tab 后用户找不到「数据」入口** | 低 | 低 | 设置页「数据」分组留一句说明；release notes 写清楚 |

### 4.2 没法验证的（必须写进 release notes 的「未验证」一节）

1. **Android 15 `dataSync` 6 小时超时的真实触发时刻**：要连续跑 6 小时才能验，一天内做不到。
   只能验「`onTimeout` 被调用时不会崩」——用 `adb shell am stopservice` 模拟不了系统回调，
   只能靠代码审查 + 官方文档。**这条是本版最大的未验证项。**
2. **国产 ROM 的后台查杀行为**：只有一台 HONOR ANN-AN00（Android 15），没有小米/OPPO/vivo。
   「自愈在后台能活多久」在所有非荣耀机型上都是未知数。
3. **Doze 下的行为**：需要 `adb shell dumpsys deviceidle force-idle` + 长时间观察，一天内只能做冒烟。
4. **`updatePeriodMillis` 小于 30 分钟时系统是抬到 30 分钟还是不轮询**（CODE_REVIEW P3-6 标为推测）：
   本版不改这个值，所以不影响，但注释修正也只能标「按官方文档措辞改，未实测」。
5. **mihomo 对 `%20` 编码的真实响应**：没有起 mock server 验证（CODE_REVIEW 自己标的）。
6. **主题在 Android 12 以下（无 DynamicColors）的表现**：minSdk 26，手上只有 Android 15 设备。
7. **英文翻译的准确性**：机翻 + 人工过一遍，没有母语审校。release notes 里标「英文为初版，欢迎 PR」。
8. **并行 agent 已落地的 5 项（§1.1.1）没有真机验证**：它们只过了代码审查，
   `coder-fix` 的改动还在工作区、没提交。**发版前必须逐条跑 §4.3 的 V3/V4/V5/V6**，
   否则就是「声称完成但实际有问题」的第七次重演。

### 4.3 真机验证清单（HONOR ANN-AN00 / Android 15 / SDK 35，设备已在线）

**必做（阻塞发版）**

| # | 场景 | 怎么验 | 通过标准 |
|---|---|---|---|
| V1 | 冷启动 × 3 | `am force-stop` → `am start` | 无 `crash.log` 新增；3 次都能进代理页 |
| V2 | 面板不可达启动 | host 改成 `192.168.66.99`（不存在）→ 启动 | 10 秒内出现常驻通知；无 FGS 超时崩溃 |
| V3 | 启动后立刻点通知「切换」 | 服务起来 5 秒内点 | 通知栏速度仍在更新（`observeTraffic` 没死） |
| V4 | 自愈全链路 | 开自愈 → 断网 → 等 90 秒 | 自动切换；小组件 3 秒内更新；通知文案正确 |
| V5 | 编辑非激活路由器 | 两台路由器，编辑 B 保存 | A 的配置完全不变；toast 含 B 的名字 |
| V6 | 小组件鉴权 | `adb shell am broadcast` 发 `ACTION_PICK` | 节点不变；小组件点击仍能切 |
| V7 | 桥接 27 命令 | `bash tools/bridge-contract-test.sh` | 27 行全绿，id 全一致 |
| V8 | SSH 失败提示 | 改错 SSH 密码 → 点订阅更新 | 提示「密码错/连接被拒」，不是「SSH 超时」 |
| V9 | 语言切换 | 设置 → 外观 → English | 5 页全英文；冷启动保持（若 FEAT-3 被砍，通知/小组件仍为中文，属预期） |
| V10 | 主题 4 套 | 逐套切，每套截 5 页 | 无白屏/不可读；`--bg` 与计算样式一致 |
| V11 | 按钮 4 种 | 逐种切 | 即时生效；刷新后保持；主次层级仍在 |
| V12 | 设置页 14 个 action + failover 开关 | 逐个点 | 全部有响应，无「点了没反应」 |
| V13 | 版本号 | `dumpsys package` | `versionName=1.4.0`，`versionCode≥4` |
| V14 | 回归：切节点/切路由器/收藏/订阅 SSH 读写/导入导出 | 手动 | 与 v1.3.0 行为一致 |

**可做（有时间就做）**：Doze 冒烟、`am stopservice` 模拟回收、360dp 小屏、横屏。

---

## 5. 分阶段交付节奏（一天版）

### 5.1 时间盒

| 时间 | 阶段 | 产出 | 门禁 |
|---|---|---|---|
| 09:00–09:30 | **P0 冻结** | 约定文档 + 在飞改动提交 + 历史去留定案 | `git status` 干净；`docs/CONVENTIONS.md` 存在 |
| 09:30–11:30 | **P1 并行开发** | 1A/1B/1C/1D/1E 五个分支的改动 | 各自自测通过（Kotlin 编译过、翻译 missing=0、CSS 截图无白屏）；**动手前先 `git diff` 确认没覆盖 `coder-fix` 的改动** |
| 11:30–12:30 | **P2 主代理集成** | `app.js` + `page-settings.js` 改完 | 14 个 action + failover 开关能点；语言/主题切换生效 |
| 12:30–13:30 | **P3 收尾并行** | 原生 strings / 契约测试 / 文档 | `i18n-check` missing=0；契约测试 27 行绿 |
| 13:30–15:30 | **P4 集成验证** | 真机矩阵 V1–V14 + 修 bug | V1–V14 全过（允许 2 项带已知问题发版，需记录） |
| 15:30–16:30 | **P5 发布** | APK + release notes + tag + 截图 | `build-check.sh` 三判据全绿；`dumpsys` 版本号对 |

### 5.2 每阶段产出什么

- **P0**：`docs/CONVENTIONS.md`（i18n key 命名、`data-theme`/`data-btn` 取值、提交规范）；
  2~3 个 commit（`i18n.js` + `style.css` + `VISUAL.md` 分开提，别混）。
- **P1**：5 份「我验证了什么 / 我没验证什么」的报告（POSTMORTEM 问题4 的模板，强制两栏）。
- **P2**：`app.js` 的 5 处改动 + `page-settings.js` 的树级重构（一个 commit，方便回滚）。
- **P3**：`res/values-en/`、`app/src/test/`、`docs/releases/v1.4.0.md` 初稿。
- **P4**：`docs/releases/v1.4.0.md` 的「验证记录」一节（贴命令输出，不写形容词）。
- **P5**：`OpenClashPanel-1.4.0.apk` + git tag `v1.4.0` + 4~6 张新截图。

### 5.3 裁剪线（按顺序砍，砍到 7.9 人日为止）

目标：从 9.45 人日砍到 **≤8 人日**（一天 8 并行的容量）。每刀标了能省多少人日。

| 刀 | 砍什么 | 省 | 累计 | 去向 |
|---|---|---|---|---|
| 1 | CRE-1 诊断快照 + CRE-2 主题按时段 | 0.35 | 0.35 | v1.4.1 |
| 2 | FEAT-3 原生文案（通知/小组件保持中文） | 0.50 | 0.85 | v1.4.1 |
| 3 | REF-2 ConfigCipher 单测 | 0.25 | 1.10 | v1.5.0 |
| 4 | BUG-6 顶栏状态点 + STB-5 守卫竞态 | 0.50 | 1.60 | v1.5.0 |
| 5 | BUG-2/4 小组件节点口径剩余两件 | 0.35 | 1.95 | v1.5.0 |
| 6 | D7 的浅色主题（只留深色 / AMOLED 两套） | 0.25 | 2.20 | v1.4.1 |

**砍到 4 刀就够**（1.60 人日 → 7.85 人日）。第 5、6 刀是保险，不到万不得已不动。

**每一刀的代价必须写进 release notes**，特别是第 2 刀：
「App 内已支持中英文；通知栏与小组件暂随系统语言，不跟随 App 内切换」。
第 5 刀要写：「小组件在 `now` 非法 / 换路由器后 30 秒内可能显示不准确，v1.5.0 修」。

**绝不砍**（这 9 项是 v1.4.0 存在的理由）：
D1 稳定性四件、D2 桥接漏斗 + 超时、D3 小组件鉴权、BUG-1 路由器编辑覆盖、BUG-5 版本号、
UX-1 砍历史 tab、FEAT-2 前端翻译、FEAT-5 设置页树级、ENG-1/2 构建判据。

**如果 P4 结束时 V1–V14 还有 3 项以上不过** → 不发 v1.4.0，改发 `v1.4.0-rc1` 给自己用，
问题修完再正式发。宁可晚一天，也不要把「声称完成但实际有问题」的清单再加几条。

---

## 6. 明确不做（v1.4.0 范围外）

### 6.1 推到后续版本

| 项 | 去向 | 为什么现在不做 |
|---|---|---|
| 顶栏「当前节点条」+ 节点面板（DESIGN B.1） | v1.5.0 | 它是 v1.5 的地基（B.2/B.3 都挂在上面），塞进 v1.4.0 会把「清理版」变成「重写版」；且要动 `page-proxy.js` 的模块级状态，与 i18n 翻译同一批文件，冲突面太大 |
| 打开即测速 + 上次测速时间（B.2） | v1.5.0 | 依赖 B.1 的面板；单独做会让代理页多一次自动请求，与「打开即加载」的现有行为冲突 |
| 一键体检（B.3） | v1.5.0 | 独立产品点，6 项检查 + 结论卡片，1 天做不完 |
| 无障碍 TalkBack 全量（PLAN D1） | v1.5.0 | 2~3 天，且要逐页改模板；M4 承诺过顺延，必须在 v1.5.0 排进去，不能继续跳票 |
| 小组件真轮询 + 长按进设置（PLAN D2） | v1.5.0 | 要引 WorkManager + 拆 773 行，与 D3 鉴权同一文件，串行会拖死关键路径 |
| 触觉反馈（DESIGN C.3） | v1.5.0 | 要加桥接命令 + 设置开关，与「不新增桥接命令」的范围原则冲突 |
| 订阅更新后自动 reload（PLAN D4） | v1.5.0 | 低频高价值，但不属于「清理 + 国际化 + 视觉」 |
| 网络诊断工具（PLAN D5） | backlog | 与 DESIGN B.3 体检重叠，等 B.3 一起做 |
| 通知「切换」动作语义统一（DESIGN E.4） | v1.5.0 | 要改 `NodeNotification.switchToNext()` 的语义，影响面比看起来大 |
| 国产 ROM 后台白名单引导页（RESEARCH §3） | v1.5.0 | 要厂商检测 + 深链跳转 + 文案，0.5~1 天；且只有一台荣耀设备无法验证其他厂商 |
| 事件时间线（DESIGN E.1 替代方案） | v1.5.0 候选 | 是「历史功能」的替代品，等砍完 tab 看用户反馈再决定 |
| 删历史代码（PLAN C2） | v1.5.0 | v1.4.0 只砍 tab（5 行），代码留着；C2 触发条件：v1.5 前没人提「想要历史」 |
| `OkHttpClient` 单例化（CODE_REVIEW P2-8） | v1.5.0 | 性能项，不影响正确性；且要动 `MihomoClient` 的构造契约 |
| 小组件多实例复用请求（P2-5） | v1.5.0 | 同上，且要改 `onUpdate` 的并发模型 |
| `isFailingOver` 死代码清理（P3-4） | v1.5.0 | 要么删要么接上，接上要改 `ACTION_SWITCH` 逻辑，风险大于收益 |
| 产物/设备 md5 校验（ENG-5） | v1.5.0 | 有 ENG-2 装机冒烟兜底，md5 是锦上添花 |
| GitHub Actions CI（PLAN E3-5） | v1.5.0 | 要配 runner + 签名，1 天；本版用本地 `build-check.sh` 够用 |

### 6.2 技术上不可行 / 不建议做（直说）

| 项 | 结论 | 依据 |
|---|---|---|
| **「有记忆的流量历史」** | **架构上不可行**，不要承诺 | mihomo 没有全局累计值（`/connections` 的 `downloadTotal` 是内存计数器，内核重启归零）；`/traffic` 只有瞬时速率；App 侧采样受 `dataSync` 6 小时硬上限约束。社区所有方案都是「客户端记账 + 有损采样」，损失上限 = 一个轮询间隔。**除非把采样搬到路由器侧（FEAT-19，backlog）** |
| **突破 Android 15 的 6 小时限制** | **不可行**（不换服务类型的前提下） | 系统硬限制，代码只能「不崩 + 诚实提示」。换 `specialUse` 理论上豁免，但要在 manifest 申报用途、Play 会审，属于打擦边球，**RESEARCH 明确不推荐** |
| **原生文案跟随 App 内语言切换** | **可行但成本 ≥1 天**，本版不做 | 需要 per-app language（API 33+）或 AppCompat `setApplicationLocales`；项目没引 appcompat，minSdk 26 要自己重建 Context。取舍：原生侧跟随系统语言 |
| **设置页做 3 层以上树** | **不建议** | 移动端窄屏，3 层要「返回」栈，比平铺更难用。v1.4.0 做 2 层（6 分组 + 卡片） |
| **玻璃拟态 / 新拟态按钮风格** | **不建议** | `backdrop-filter` 在部分国产 ROM 的 WebView 上掉帧；且与「4 种风格」的简洁目标冲突。做实心/描边/柔和/极简四种纯 CSS 变体 |
| **Tile 长按** | **不可行** | 裁剪过的 SDK 里 `TileService.onLongClick()` 被剥掉，靠反射不稳定（ROADMAP:122 已记录） |
| **sing-box / AdGuard 后端** | **不做** | 没有第二个后端可验证，写了就是「声称完成但实际有问题」的典型 |
| **多设备协同 / 云账号** | **不做** | 需要中继或局域网发现，属于自建基础设施；加密导入导出已覆盖「换机」需求 |
| **节点延迟趋势图** | **不做** | 依赖历史数据，而历史数据已被判定不可靠；等 C2 删完再说 |
| **规则可视化** | **不做** | `/rules` 2MB+，大数据量渲染；现有「前 100 条 + 加载更多」够用 |
| **FCM 推送保活** | **不可行** | 国内无 Google 服务 |
| **双进程互相拉活** | **不可行** | Android 12+ 后台启动限制 + 国产 ROM 直接封杀 |

---

## 附录 A：子代理任务卡模板（强制两栏，防「报完成但有 bug」）

每个子代理的 prompt 必须包含这三节，缺一不发：

```
## 任务
<一句话说清改什么文件、改成什么样>

## 验收判据（可执行，不是形容词）
- [ ] <命令> 输出 <期望值>
- [ ] <adb 命令> 回读 <字段> == <期望值>
- [ ] 截图 <路径>，<页面> 无 <具体现象>

## 交付格式（两栏，不许留空）
### 我验证了什么
- <命令 + 实际输出>
### 我没验证什么
- <逐条列出，例如「没有真机，无法验证 X」>
```

**判据类型必须与失败模式匹配**（POSTMORTEM 问题4 的教训）：

| 改动类型 | 必须提供的判据 |
|---|---|
| UI / 主题 | `evaluateJavascript` 读回 `getComputedStyle` 的实际值 + 截图 |
| 桥接 | 契约测试输出，列出每个 cmd 的请求 id 与回包 id |
| 构建 | `build-check.sh` 完整输出 + `ls -l` 产物 + `dumpsys versionName` |
| 翻译 | `i18n-check.js` 的 missing 计数 + 英文页面截图 |
| Kotlin 服务 | 真机 `debug.log` / `logcat` 片段 + 通知栏截图 |

## 附录 B：回归清单（14 个 `data-act` + 1 个 checkbox，D6 验收用）

从 `page-settings.js` 提取（`grep -o 'data-act="[a-z-]*"' | sort -u`），逐个点，每个都要有响应：

```
save / test / clear / add-router / edit-router / switch-router / del-router
toggle-export / do-export / toggle-import / do-import
start-monitor / stop-monitor / restart-onboarding
（failover 开关走 #f-failover change 事件）
```

加上其他页面的关键路径：

```
代理页：组展开 / 组级测速 / 单节点切换 / 收藏 ☆ / 全部测速 / 刷新 / 下拉刷新
状态页：4 个 tab（连接/规则/日志/流量）/ 断开单条 / 断开全部
订阅页：更新订阅 / 切换配置 / 保存 SSH 凭据
导航：4 个 tab 切换 / 语言切换 / 主题切换 / 按钮风格切换
```

## 附录 C：命令速查

```bash
# 构建 + 三判据 + 装机冒烟
bash tools/build-check.sh

# i18n 完整性
node tools/i18n-check.js

# 桥接契约
bash tools/bridge-contract-test.sh

# 主题计算样式断言（真机）
adb shell am start -n com.flykhan.openclash/.MainActivity \
  --es js "document.documentElement.dataset.theme='light';document.body.offsetHeight" 
adb shell am start -n com.flykhan.openclash/.MainActivity \
  --es js "JSON.stringify([getComputedStyle(document.body).backgroundColor,getComputedStyle(document.documentElement).getPropertyValue('--bg')])"

# 版本号
adb shell dumpsys package com.flykhan.openclash | grep -i version

# 崩溃 / 调试日志
adb shell cat /sdcard/Android/data/com.flykhan.openclash/files/crash.log
adb shell cat /sdcard/Android/data/com.flykhan.openclash/files/debug.log

# 回包站点审计
grep -c 'put("ok"' app/src/main/java/com/flykhan/openclash/MainActivity.kt
grep -c 'reply('   app/src/main/java/com/flykhan/openclash/MainActivity.kt

# 硬编码深色审计（浅色主题用）
grep -rn "#0a0a0f\|#15151d\|rgba(10,10,15" app/src/main/assets/web/

# 前端硬编码中文审计（i18n 用）
node tools/i18n-check.js --scan
```
