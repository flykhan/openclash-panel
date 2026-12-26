# 路线图

最后更新：2026-12-26（v1.4.0）

## 当前状态

已发布 **v1.4.0** → https://github.com/flykhan/openclash-panel/releases/tag/v1.4.0

已完成：
- M0 清理与开源
- M1 原生外壳（MihomoClient / QS Tile / 常驻通知 / 小组件 / 加密配置）
- M1.5 多路由器 + 收藏（Tile v2 / 小组件 v2）
- M2 通用化（ProxyProvider 抽象 + JS 改走原生桥接）
- M3 流量历史（**v1.4.0 已下线**：mihomo 不提供历史接口，采样受 dataSync 6 小时上限限制，12 小时只攒到 267 行）
- M4 体验打磨（Material You / 切换动画 / 首次引导 / 加密配置导入导出）
- **v1.4.0 清理版**：修四个真 bug + 密钥泄漏 + 崩溃，加中英双语、三主题、四按钮风格、设置页六分组

### v1.4.0 修了什么（四个都会静默出错）

1. **策略组选择错误**：`pickPrimaryGroup()` 取「成员最多的 Selector」，mihomo 的 `GLOBAL` 有 59 个成员赢了，但路由器是 `mode=rule`，`GLOBAL` 根本不参与路由。导致故障自愈检不出真故障、通知和小组件显示错节点。
2. **配置从未从 Keystore 恢复**：`window.__ocInitConfig` 前端从来没定义过（`git log -S` 证实），而且注入在 `onCreate` 的 IO 线程跑，`evaluateJavascript` 打在 `about:blank` 上被丢弃。这是「每次要重填」的真因。
3. **密钥泄漏四处**：`profileToJson` 回传明文、`saveCfg` 写 localStorage、WS URL 带 `token=`、`dbg()` 把含密钥的回包写进 `/sdcard` 全局可读文件（release 也写）。
4. **dataSync 六小时崩溃**：Android 15+ 上限到点调 `onTimeout()`，AOSP 默认实现是空方法体，不 `stopSelf()` 抛 `RemoteServiceException`。

### 一个方法论教训

`docs/POSTMORTEM.md` 的结论：**四次失败都是因为「成功」被定义成「没有报错」，而不是「一个可证伪的机器判据」**。四个问题同时命中两条：验证信号与真实结果脱钩（267 行像 12 小时数据、`BUILD SUCCESSFUL` 像产物完整），以及失败被静默吞掉（空 catch、`if (!data.id) return`、管道吞退出码）。

这条现在变成了工作规范：每个子代理的报告必须区分「验证过的」和「未验证的」。

进行中 / 下一步：
- **M5**：见 `docs/ROADMAP_M5.md`（规划中）
- 原生文案 i18n（通知/小组件 → `strings.xml`，进行中）
- 一键诊断包（进行中）
- 无障碍：TalkBack 标签、点击区域
- 81 处 JS 硬编码颜色 → CSS 变量
- 引导层语言切换
- M2 的后端落地：sing-box / AdGuard Provider（接口与能力位已就绪）
- 单测（项目目前零测试）
- Tile 长按、小组件轮询等 ROM 相关体验

## 总体目标

把现在这个「WebView 套壳 + 两条通道（9090 API / SSH）」的 App，
逐步演化成一个**原生优先、后端可插拔、有记忆**的家庭网络控制工具。

写这份路线图时（v1.0）的形态：所有逻辑在 JS 里，Kotlin 只负责 WebView 和一个 SSH 桥。
目标形态：核心能力在 Kotlin，JS 只做展示；后端可替换；数据有历史。

（M2 / M3 之后，代理 API 调用已经下沉到 Kotlin，数据也有历史了；剩下的差距见「当前状态」。）

---

## 分支策略

```
main			  稳定，只接受来自 dev 的合并
 └── dev		  集成分支，日常开发基线
      ├── feat/native-core	  M1
      ├── feat/qs-tile		  M1
      ├── feat/notification	  M1
      ├── feat/provider-layer	  M2
      ├── feat/traffic-history  M3
      └── feat/ux-polish		  M4
```

规则：
- 每个功能一个分支，从 `dev` 切出，完成后合回 `dev`
- `main` 只在里程碑验收后从 `dev` 合并，打 tag
- 不直接在 `main` 上提交
- 提交信息用 conventional commits（`feat:` / `fix:` / `refactor:` / `docs:`）

---

## 发布规范（每个里程碑都要做）

每个里程碑验收后：

1. 从 `dev` 合并到 `main`
2. 打 tag：`v<主版本>.<里程碑号>.<补丁号>`，比如 M1 完成 → `v1.1.0`
3. 创建 GitHub Release，正文包含：
   - **一句话说明这个版本解决了什么**
   - **新增功能**（分条，每条说清用户能得到什么）
   - **已知限制**
   - **升级注意事项**（如果有破坏性变更）
   - **APK 下载链接**
4. Release 用英文写，中文放后面作为对照

---

## 文档规范

- README 以**英文为主**，中文作为对照放在后面（或者用 `README.zh-CN.md`）
- 所有面向用户的文档都要双语
- 功能演示图放 `docs/images/`，用 **mock 数据**截图，不暴露真实环境

---

## M0 · 清理与开源（已完成）

**目标**：把项目变成可以公开的东西。

内容：
- [ ] 脱敏：路由器 IP、订阅名、设备型号、主机名、密钥、密码
- [ ] 补 LICENSE（MIT）
- [ ] 补 .gitignore（keystore、local.properties、build 产物）
- [ ] 写 ROADMAP.md（本文件）
- [ ] README 重写：去掉私有环境描述，改成通用说明
- [ ] git init + 首次提交
- [ ] 创建 GitHub 仓库并推送

**验收**：仓库公开可访问，clone 下来能构建，代码里搜不到任何私有信息。

---

## M1 · 原生外壳（已完成）

**目标**：把高频操作从「开 App → 等加载 → 找节点」压缩成「下拉 → 点一下」。

内容：
- [x] `MihomoClient`：把 9090 API 调用从 JS 下沉到 Kotlin
- [x] `AppConfigStore`：配置读写统一入口
- [x] `SecureStore` 接线：MainActivity 启动时注入配置，前端保存时同步到 Keystore
- [x] QS Tile：下拉通知栏一键切到常用节点
- [x] 常驻通知：显示当前节点 + 实时速度，展开可快速切换
- [x] 小组件（App Widget）：主屏显示当前节点，点击进入 App
- [ ] 桥接层完全收敛：JS 侧仍有 fetch 9090 的残留（下一步清理）
- [ ] 真机验证（设备暂时不可用）

**验收**：
- 不开 App，从通知栏能切节点并看到生效
- QS Tile 点击后状态正确刷新
- 配置在 Keystore 加密存储，重启 App 不用重填
- JS 侧不再持有密钥明文

**风险**：
- 原生侧要重写一套 API 客户端，跟 JS 侧会短暂重复
- TileService 在部分 ROM 上被限制后台启动

**实现备注**：
- 本机的 `android-37.0` SDK 被裁剪过（只有 6443 个 class，完整 SDK 约 2 万+），`TileService` 只剩 3301 字节，`goAsync()` / `PendingResult` / `onLongClick()` 全被剥掉。`TileBridge.kt` 用反射绕过，运行时在真机上仍能正常工作。
- 通知权限（`POST_NOTIFICATIONS`）已在 `MainActivity` 里运行时申请。

---

## M1.5 · 多路由器 + 收藏（用户实测后的修正）

**背景**：M1 做完后用户实测，评价 Tile 和小组件「没什么用」。

**问题诊断**：
- Tile 点击是「在策略组节点列表里盲切」，用户不知道会切到哪个
- 小组件的「上一个/下一个」同理
- 用户有多台路由器（家里 / 公司 / 其他），需要切换

**修正方案**：
- 引入 `RouterProfile`：每台路由器一条记录（名字、地址、密钥、SSH、收藏列表）
- 引入 `favorites`：用户收藏的节点，Tile 和小组件只在收藏之间切
- Tile v2：点击在收藏节点间循环，收藏为空时打开 App 引导
- 小组件 v2：显示路由器名 + 当前节点 + 最多 4 个收藏快捷按钮

内容：
- [x] `SecureStore.RouterProfile` + 加密存储 + 旧配置自动迁移
- [x] `AppConfigStore` 多路由器接口
- [x] `MainActivity` 统一异步桥接（`call(cmd)` + `__ocBridgeReply`）
- [x] 设置页：路由器列表（切换 / 编辑 / 删除 / 添加）
- [x] 代理页：节点收藏（☆/★ 切换）
- [x] Tile v2：收藏节点间循环
- [x] 小组件 v2：收藏快捷按钮
- [x] 真机验证：多路由器列表、收藏持久化、历史采样均已验证；Tile 和小组件的点击需要用户手动确认（adb 无法模拟荣耀分页控制中心）

---

## M2 · 通用化（后端可插拔）

**目标**：从「OpenClash 遥控器」变成「代理面板遥控器」。

**设计**：

```
ProxyProvider (接口)
├── MihomoProvider      ← 本期实现，覆盖 OpenClash / PassWall / 独立 mihomo
├── SingBoxProvider     ← 预留
└── AdGuardProvider     ← 预留

ProviderCapabilities: 能力位（groups / switchNode / delay / connections / rules / traffic / logs）
前端按能力位决定显示什么功能
```

**关键点**：JS 侧不再直连 9090，改走原生桥接。这样密钥不进 WebView，后端也可以替换。

内容：
- [x] `ProxyProvider` 接口 + `ProviderCapabilities` + `ConnectionInfo` / `RuleEntry`
- [x] `MihomoProvider`（组合 `MihomoClient` + 新增 `connections()` / `rules()` / `closeConnection()`）
- [x] `ProviderFactory`（按 `RouterProfile.backend` 创建，未实现的后端抛异常并降级）
- [x] `RouterProfile.backend` 字段（默认 `"mihomo"`）
- [x] `AppConfigStore.providerFor()` / `providerForActive()`
- [x] 桥接命令：`providerVersion` / `providerGroups` / `providerSwitch` / `providerDelay` / `providerConnections` / `providerRules` / `providerCloseAll` / `providerCloseOne` / `providerCapabilities`
- [x] JS `api()` 改走桥接（保留 fetch 降级，方便浏览器调试）
- [x] 设置页加「后端类型」选择（sing-box / AdGuard 灰掉）
- [x] 前端按 `capabilities` 显示/隐藏功能

**实现备注**：
- `MihomoClient` 一行没动 —— Tile / 通知 / 小组件 / 历史采样依赖它，签名不能变。`MihomoProvider` 组合它。
- 未实现的后端 `ProviderFactory` 直接抛异常（不返回「能力位全 false 的假 provider」），`AppConfigStore` 兜成 null。
- JS 侧保留 fetch 降级（浏览器调试用），真机上走桥接。
- **顺带修了一个存在很久的 bug**：桥信封 id 用 `id` 字段，被 payload 的业务 id 覆盖，导致 `deleteProfile` / `setActive` 的 Promise 永久挂起（点了没反应还不报错）。信封改用保留字段 `__ocId`。
- 同时修了 `MainActivity` 缺 `WebChromeClient` 导致 `confirm()` 不弹框的问题。

**验收**：
- 换一个同样跑 mihomo 的路由器（比如 PassWall），填地址密钥就能用，不需要改代码
- JS 侧不再持有密钥明文
- 现有功能（代理页/状态页/订阅页）不回归

**风险**：
- JS 侧改造面较大（`api()` 被三个页面调用），返回形状必须兼容
- 桥接命令一次性加 7 个，Native 和 JS 两侧要同步

---

## M3 · 流量历史（有记忆）

**目标**：回答「为什么卡」这类需要回溯的问题。

内容：
- [ ] 本地 SQLite：`(时间, 域名, 节点, 上行, 下行)` 聚合
- [ ] 采样策略：连接列表每次刷新时累加增量，按天归档
- [ ] 图表页：节点使用时长排行、域名流量 Top20、按天趋势
- [ ] 存储上限：默认保留 30 天，可配置

**实现拆分**：
- [x] `history/` 数据层（SQLiteOpenHelper + 采样 + 查询）
- [x] `page-history.js` 前端页（时间范围、节点排行、域名 Top20、趋势）
- [x] 桥接接口：`historyByNode` / `historyByHost` / `historyByDay` / `historySample` / `historyInfo`
- [x] 采样触发点：前台服务里每 60 秒定时采样

**实现备注**：
- 用 `SQLiteOpenHelper` 而不是 Room：项目是 AGP 9.5.3 内置 Kotlin 2.2.10，KSP 版本对不上，按降级方案走零依赖。
- 增量计算：内存里维护 `Map<connectionId, Pair<up, down>>`。App 重启后 map 为空，第一批采样按「新连接」处理（增量 = 当前累计值，会偏大）。
- 网络失败自动重试一次（App 刚启动时 WiFi 可能还没就绪）。
- 修了一个聚合 bug：`upsertAggregates` 原来每行都「INSERT IGNORE + 无条件 UPDATE」，新行被算两遍。改成只有插入被唯一索引忽略时才 UPDATE。

**验收**：能查出「昨天下午 3 点走的是哪个节点、当时延迟多少」。

**风险**：采样太密会吃存储和电量，太疏会失真。

---

## M4 · 体验打磨

**目标**：把「能用」变成「好用」。

**状态**：已完成并随 v1.3.0 发布（无障碍一项顺延到下一版）。

内容：
- [x] Material You 动态取色（`dynamicColor` + Material3 + 把取色结果注入 CSS 变量）
- [x] 节点收藏：星标常用节点（已在 M1.5 完成）
- [x] 切换动画：「切换中 → 已生效」的明确反馈
- [x] 首次引导：三步（欢迎 → 填地址密钥 → 测连通）
- [x] 配置导入/导出：PBKDF2 + AES-GCM 加密，换手机不用重填
- [ ] 无障碍：TalkBack 标签、点击区域

**实现备注**：
- Material You 只影响原生 UI（状态栏/导航栏），前端是 WebView CSS，需要把取色结果通过 `evaluateJavascript` 注入 CSS 变量
- 配置导出用 PBKDF2WithHmacSHA256（120000 次迭代）+ AES/GCM/NoPadding（256 位密钥）
- 导入时 `id` 重新生成（避免冲突），`active` 用名字匹配
- 取色**只注入强调色** `--accent`：App 的 CSS 是硬深色设计，注入浅色系统主题的 `colorSurface` 会变成白底深字不可读，真机验证后改掉
- 引导层挂在 `#app` 外面，`render()` 重建页面不会把它冲掉；第 2 步先落盘再测连通
- 切换动画只改节点行的 class / textContent，不整页重绘；1.5 秒后统一 reload 一次
- 导入仅支持粘贴 JSON 文本（文件选择器未做），导出落在 App 外部私有目录

**验收**：新用户拿到 APK，不看文档能在 1 分钟内完成配置并切一次节点。

---

## 不在范围内

- iOS 版本
- 云端账号体系 / 多设备同步
- 自建中继服务器（外网访问走 Tailscale/WireGuard，不自己造）
- 节点订阅的在线转换（subconverter 那套）

---

## 版本记录

| 版本 | 里程碑 | 一句话 |
|---|---|---|
| v1.0 | M0 | 脱敏开源，能切节点 / 看状态 / 管订阅 |
| v1.1.0 | M1 + M1.5 + M3 | 原生外壳、多路由器 + 收藏、流量历史 |
| v1.2.0 | M2 | 后端可插拔，代理调用改走原生桥接 |
| v1.3.0 | M4 | 切换反馈、首次引导、加密导入导出、Material You |

发布规范见上文「发布规范」一节。
