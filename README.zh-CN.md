# OpenClash Panel

[![License: MIT](https://img.shields.io/badge/License-MIT-6366f1.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3ddc84.svg)]()
[![Mihomo](https://img.shields.io/badge/Mihomo-v1.19%2B-blue.svg)]()
[![Version](https://img.shields.io/badge/version-1.4.0-8b5cf6.svg)]()

一个安卓 App，用来在手机上管理路由器上的 [OpenClash](https://github.com/vernesong/OpenClash)（Mihomo / Clash Meta 内核）。

**不用每次重新登录** —— 配置存本机，一次填好，之后打开就能用。

[English](README.md)

---

## 为什么不用 LuCI 网页

OpenClash 的网页管理界面（LuCI）有两个问题：

1. **会话会过期。** LuCI 的登录态是 rpcd 进程内存里的一个会话，默认 3600 秒滑动过期，路由器重启全部失效。套壳网页的话，用户会反复遇到「Cookie 掉了，请重新登录」。
2. **LuCI 里根本没有「切换节点」这个功能。** 节点选择发生在 Mihomo 内核的 RESTful API 上，LuCI 只负责配置和模式。

所以这个 App 走的是另一条路：

- **代理相关**（切节点、连接、规则、日志、流量）→ 直连 Mihomo 的 9090 端口，走原生 API 客户端
- **订阅相关**（更新订阅、切换配置、查用量）→ SSH 执行 OpenClash 的脚本

9090 的认证是一个**静态密钥**，不失效、不轮换，所以不存在「登录过期」这回事。

---

## 截图

<table>
<tr>
<td align="center"><b>策略组</b><br><img src="docs/images/proxy-groups.png" width="260"></td>
<td align="center"><b>展开 + 延迟</b><br><img src="docs/images/proxy-expanded.png" width="260"></td>
<td align="center"><b>连接</b><br><img src="docs/images/connections.png" width="260"></td>
</tr>
<tr>
<td align="center"><b>路由器</b><br><img src="docs/images/settings-routers.png" width="260"></td>
<td align="center"><b>首次引导</b><br><img src="docs/images/onboarding.png" width="260"></td>
</tr>
</table>

> 截图由 `tools/mock-server.py` 生成，数据全部是示例，里面没有真实的路由器、节点名或域名。

---

## 功能

### 代理
- 策略组列表、展开节点、点击切换
- 单节点测速（点延迟数字）、组级一键测速（⚡）、全部测速
- 测速并发限 5，按延迟着色：绿 < 100ms、黄 < 300ms、橙 ≥ 300ms、灰 = 超时
- **切换反馈**：发请求前就显示「切换中…」，之后是「已生效 ✓」/「失败 ✗」；动画播完才整页刷新，连点合并成一次刷新
- **节点收藏**：点节点行上的 ☆ 收藏（★ 表示已收藏）。收藏按路由器分开存，磁贴、小组件、自动切换都只在这批节点里动作

### 状态
- 连接列表（3 秒刷新），可断开单条或全部
- 规则查询，支持搜索 —— 返回体可能很大，所以一次渲染 100 条 + 加载更多
- 实时日志（WebSocket），可按级别过滤
- 流量曲线（WebSocket + canvas）

### 原生入口
- **快捷设置磁贴**：在**收藏节点**之间循环，不盲切；副标题显示当前节点；还没有收藏时打开 App
- **常驻通知**：显示当前节点 + 实时速度，按钮有**切换 / 测速 / 停止**；同时是流量历史采样的宿主（采样还在跑，但展示它的 tab 已经下线了）
- **自动切换备用节点**（可选，默认关闭）：跑在常驻通知服务里，每 30 秒探测一次当前节点，连续约 90 秒不可用就切到收藏的备用节点，并在通知里说明
- **桌面小组件**：路由器名、策略组、当前节点，最多 4 个收藏快捷按钮，点哪个切哪个

### 订阅 *（需要 SSH）*
- 订阅列表、新增 / 编辑 / 删除
- 触发更新、查用量与到期
- 切换已下载的配置文件

### 多路由器
- 每台路由器一条独立配置：名称、地址、端口、Dashboard Secret、SSH 凭据、收藏、后端类型
- 设置页列出全部路由器：切换、编辑、删除、添加，当前使用的那台有标记
- 老版本单配置在首次启动时自动迁移成一台路由器
- 配置存在 Android Keystore 里（AES-GCM），每台设备一个加密存储

### 可携带
- 加密的配置导入 / 导出，换手机不用重填密钥
- `PBKDF2WithHmacSHA256`（120000 次迭代，16 字节 salt）→ AES-GCM（256 位密钥，12 字节 IV，128 位 tag）
- 每次导出都用新的 salt 和 IV；profile 的 id **不导出**，导入时重新生成，当前路由器按名字匹配
- 导出密码（至少 8 位）是唯一的钥匙 —— 忘了就打不开这个文件

### 可插拔后端
```
ProxyProvider（接口）
├── MihomoProvider      ← 已实现（OpenClash / PassWall / 独立 mihomo）
├── SingBoxProvider     ← 预留
└── AdGuardProvider     ← 预留
```
- `ProviderCapabilities` 声明后端支持哪些能力，前端照着显示，不靠猜
- 设置页有**后端类型**选择；目前只有 mihomo 可选
- 代理 API 调用被映射成原生桥接命令，密钥由原生侧使用，页面脚本不参与（浏览器调试用的 fetch 降级仍保留）

### 设置与体验
- 移动端优先布局、下拉刷新
- 崩溃日志落盘（针对限制 `adb logcat` 的国产 ROM）

### 主题与外观
- **三套主题**，在 **设置 → App → 外观** 里切换：`深色`（默认）、`纯黑`（`#000000`，OLED 屏适用）、`柔和`（低对比，适合长时间看）
- **四套按钮风格** —— 填充 / 描边 / 柔和 / 幽灵，可以独立于主题单独切换
- 选择会跨重启保持，并且在 `<head>` 里、样式表加载**之前**由一段内联脚本应用，所以首帧不会先画错主题再跳一下
- 三套主题全部通过 WCAG AA：**每套 16 项对比度检查（3 × 16）**，正文 ≥ 4.5:1，UI 组件边界 ≥ 3:1
- 声明了 `color-scheme: dark`，表单控件和首帧画布不会闪一下白
- Android 12+ 的 **Material You** 仍然生效，但只在默认主题上 —— 强调色跟随壁纸。`纯黑` 和 `柔和` 自己覆盖了强调色，壁纸色到不了它们

### 国际化
- **中英双语**，在 **设置 → App → 语言** 里切换
- 选择会保存并在冷启动时重新应用；全新安装时跟随系统语言（`zh*` → 中文，其他 → 英文）
- 切换后当前页面原地重绘，不用重启
- **覆盖不全，还在铺。** 语言包里中英各 376 个 key，切换能用。已翻完：底部导航、顶栏、三步引导、订阅页。剩下的页面正在一页一页转 —— 待办清单在 `docs/I18N_INVENTORY.md`，「已知限制」里有细节

### 设置页分组
- 设置页现在是 **6 个可折叠分组**，不再是 7 张平铺卡片：当前连接、路由器、自动化、SSH 订阅管理、备份与迁移、App 设置
- 每个组头有一行摘要，折叠着也能看出状态（哪台路由器、哪个后端、哪种语言）
- 默认展开状态由配置推导：地址或密钥没填完时「当前连接」展开，没填 SSH 密码时「SSH 订阅管理」展开，只有一台路由器时「路由器」展开，其余默认折叠
- 你的选择在本次会话内保持；折叠的分组会从 Tab 序列和无障碍树里摘掉，组头是真按钮，带 `aria-expanded`

### v1.4.0 的改动
- **策略组选组**：故障自愈、通知、小组件之前一直在操作 `GLOBAL` —— 一个不承载流量的组 —— 所以「自愈成功」了但什么都没变，两个入口还显示了一个根本没在用的节点。现在选组统一走一个算法（`core/GroupPicker.kt`），跳过 `GLOBAL`；通知、自愈守卫、磁贴、小组件都调它
- **重启后配置不恢复**：`__ocInitConfig` 从 M1 起就没生效过，App 起来是空的，得重新从存储里读配置。现在补上了，同时修了页面侧的竞态
- **Dashboard Secret**：不再落 localStorage、不再回传设置页表单、不再写进共享存储的调试日志
- **Android 15+ 上 `dataSync` 崩溃**：`dataSync` 前台服务每天累计最多跑 6 小时，到点系统会调 `onTimeout()`，默认实现是空方法体，会把进程带走。现在两个重载都调 `stopSelf()`
- **带空格的节点名测速 404**：`URLEncoder` 把空格编成 `+`，mihomo 当成真的加号，所以名字里带空格的节点全部 404。现在原生客户端和页面都用 `%20`
- **历史 tab 下线**：底部导航只剩 4 个 tab，`?view=history`（以及原生调试入口）一律重定向到状态页。页面和 SQLite 那层代码都还在，前台服务的 60 秒采样也照跑，但没有任何界面展示结果 —— 见「已知限制」

---

## 安装

从 [Releases](https://github.com/flykhan/openclash-panel/releases) 下载 `OpenClashPanel-*.apk`，允许安装未知来源。

要求 Android 8.0（API 26）及以上。

---

## 配置

首次打开会走一遍三步引导：

1. **欢迎** —— 这是什么，以及它不做的事（不用每次登录 LuCI）
2. **填地址和密钥** —— 高亮那两个输入框，并写明密钥在哪找
3. **测连通** —— 探一次 API，告诉你 mihomo 版本，或者为什么连不上

随时可以在 **设置 → App 设置 → 重新查看引导** 再走一遍。

### 1. Mihomo API 地址与密钥

- **地址**：路由器的局域网 IP
- **端口**：默认 `9090`
- **Dashboard Secret**：
  LuCI → `服务` → `OpenClash` → `插件设置` → `外部控制` 标签页
  （英文界面叫 `Dashboard Settings`）

### 2. SSH 凭据（可选）

只有要用「订阅管理」才需要：

- 用户名：通常 `root`
- 端口：`22`
- 密码：路由器的 root 密码

不填也能用代理和状态功能。

### 3. 多台路由器

**设置 → + 添加路由器**。每台路由器各自保存地址、密钥、SSH 凭据、收藏和后端类型；点「切换」就能把另一台设为当前。

---

## 构建

需要：

- JDK 17 及以上（实测 21）
- Android SDK，compileSdk 37（minSdk 26）
- Gradle（项目自带 wrapper）

```bash
./gradlew assembleDebug
./gradlew assembleRelease
```

### 签名

release 构建需要 `keystore.properties`（不入库）：

```properties
storeFile=/path/to/your.jks
storePassword=******
keyAlias=your-alias
keyPassword=******
```

没有这个文件时，`assembleRelease` 会产出未签名包。

### 构建校验

`tools/build-check.sh` 的存在是因为「BUILD SUCCESSFUL」本身不算证据。它会先等其他人在跑的 Gradle 构建结束，然后验证三件事：

1. 退出码是 0（不是管道里 `head` 的退出码）
2. APK 真的在磁盘上
3. dex 里能搜到关键符号

```bash
bash tools/build-check.sh            # debug
bash tools/build-check.sh release    # release
```

---

## 项目结构

```
app/src/main/
├── java/com/flykhan/openclash/
│   ├── MainActivity.kt      WebView 宿主 + JS 桥
│   ├── SshRunner.kt         SSH 命令执行（mwiede/jsch）
│   ├── SecureStore.kt       Keystore 加密存储（RouterProfile）
│   ├── CrashApp.kt          崩溃日志落盘
│   ├── core/                ProxyProvider / MihomoProvider / MihomoClient
│   │                        AppConfigStore / ConfigCipher / GroupPicker
│   ├── history/             SQLite 数据库、采样、查询
│   ├── notify/              前台监控服务、通知、故障切换守卫
│   ├── tile/                快捷设置磁贴
│   └── widget/              桌面小组件
└── assets/web/
    ├── index.html
    ├── app.js                路由、API / 桥接、SSH 桥、主题与语言
    ├── i18n.js               中英语言包、t()、oc:langchange
    ├── onboarding.js        三步首次引导
    ├── page-proxy.js        代理页
    ├── page-net.js          状态页（连接 / 规则 / 日志 / 流量）
    ├── page-sub.js          订阅页
    ├── page-history.js      流量历史页（已下线，不再加载）
    ├── page-settings.js     设置页 + 路由器
    └── style.css            设计令牌、三套主题、四套按钮风格

docs/                        工程文档（中文）
├── PLAN.md                  v1.3.0 之后的下一步规划
├── RESEARCH.md              技术调研
├── UI_RESEARCH.md           UI 库与设计系统调研、令牌架构
├── VISUAL.md                29 个设计令牌
├── DESIGN.md                交互审计、三个方向、砍掉的东西
├── SETTINGS_UX.md           设置页 6 个折叠分组的设计
├── THEME.md                 主题与按钮风格系统、对比度验算
├── I18N_INVENTORY.md        还剩 381 条待翻译文案（按文件和优先级）
├── CODE_REVIEW.md           代码审查：1 个 P0、4 个 P1、8 个 P2、6 个 P3
├── POSTMORTEM.md            四类反复出现问题的复盘
├── CREATIVE.md              新功能创意
├── RELEASE_PLAN.md          v1.4.0 发布计划
├── TEST_REPORT.md           真机测试报告
├── images/                  上面那些截图
└── releases/                Release 说明（v1.1.0 … v1.3.0）
```

---

## 已知限制

- **翻译还在进行。** 中英语言包各 376 个 key，但页面只接了一部分。已翻完：底部导航、顶栏、三步引导、订阅页；剩下的页面正在一页一页转，目前是中英混着。因为是按页改的，写死数字几分钟就过期 —— 完整清单在 `docs/I18N_INVENTORY.md`，381 条按文件列好，每条都标了优先级。
- **通知栏和桌面小组件不跟随 App 内语言。** 它们的文案写在 Kotlin 里（`NodeMonitorService`、`NodeNotification`、`NodeWidgetProvider`、磁贴），`strings.xml` 里只有 App 名，所以不管设置里选什么，它们都是中文。
- **JS 里 81 处内联硬编码颜色不跟主题走**（`page-net.js` 53 处、`page-sub.js` 17 处、`page-proxy.js` 9 处，`page-history.js` 和 `page-settings.js` 各 1 处，几乎全在 `style="..."` 里）。状态页图表网格线、日志面板、下载 / 上传配色、设置页「当前路由器」那一行的 tint，在三套主题下是同一个颜色。要修就是把那 81 处换成 `var(--…)`。
- **`text-autospace` 在 Chrome 140 以下无效。** 界面靠它自动给中文和拉丁字母之间加间距；老 WebView 上两者就是紧贴着的。这是渐进增强 —— 不会坏，只是排版更挤。
- **Dashboard Secret 保护大幅改善，但不是零残留。** 它不再落 localStorage（`oc_cfg_v1` 现在只存 `host`、`port`、`sshUser`、`sshPort`），设置页表单拿到的是 `hasSecret` / `hasSshPassword` 标记而不是值，共享存储里的调试日志也不再打印它。仍有三处是设计上的残留：页面内存里为本次会话保留完整配置、WebSocket URL 仍然带 `token=`、`fetch` 降级仍然直接带 `Authorization: Bearer` 打 9090。要彻底去掉得改成原生表单。
- **深色主题的对比度没有在真机上验算。** 它的强调色仍然来自原生 DynamicColors 注入，headless 浏览器复现不了，所以那 16 项深色检查是按默认强调色算的，不是你壁纸的颜色。`纯黑` 和 `柔和` 自己覆盖强调色，验算值就是实际值。
- **新的设置页分组还没走真机验证。** 代码实现和单元层面的检查都有了，真机那一遍还没做。
- **导入只支持粘贴 JSON 文本。** 按文件路径导入的桥接命令已经就绪，但还没有文件选择器。
- **导出文件落在 App 的外部私有目录**，部分文件管理器要额外授权才能进 `Android/data`。更通用的做法是复制文本 → 新手机粘贴导入。
- **引导第 2 步虽然高亮了输入框，但遮罩还盖着** —— 要先点「去设置页」或者关掉引导才能打字。
- **磁贴不支持长按**（`TileService` 没有长按回调），**小组件不轮询** —— 点刷新才会更新。
- **历史采样还在跑，但没有界面可看。** tab 下线了，`history/` 和前台服务里的 60 秒采样一行没动，数据库还在继续攒没人看的数据。而且这套采样本身是已知不准的：App 重启后第一批会偏大（内存里的增量表是空的，累计值被当成新增），监控服务停掉时采样也会停，真机跑 12 小时只捕捉到应有采样点的 1.3% 和总流量的 0.026%。留着只是为了以后能把页面恢复回来。
- **SSH 主机密钥不校验**（`StrictHostKeyChecking=no`）。局域网自用可接受，跨网使用请自行评估。
- **SSH 每次命令新建连接**，没有连接复用。
- **只实现了 mihomo 后端**；sing-box / AdGuard 是预留项，选择框里是灰的。
- **策略组筛选偏严**：只显示有 `now` 字段且 `all` 非空的组。
- **`/rules` 返回体可能到 2 MB**，规则页只渲染前 100 条 + 加载更多。
- **订阅地址脱敏只保留前 40 字符**。
- **切节点没有二次确认**（有切换反馈，但没有弹窗确认）。
- **release 未开混淆**。

---

## 安全提示

- `Dashboard Secret` 等同于密码：拿到它就能切节点、看连接记录（含访问过的域名）、改配置。
- 9090 是明文 HTTP，密钥放在 `Authorization` 头里裸奔。这个 App 只适合你在局域网里用它。9090 默认对局域网开放，如果网络里有不可信设备，考虑改端口或者加防火墙规则。
- 落盘配置用 Android Keystore 加密（AES-GCM，每台设备一把钥匙），按路由器分开存。没有云端账号，不上传任何地方。
- 密钥不再写进 localStorage，也不再写进共享存储的调试日志。WebView 内存里在本次会话期间仍然持有它 —— 见「已知限制」。
- 导出的配置文件用你的密码加密（PBKDF2 + AES-GCM），里面没有明文密钥；密码本身不保存。
- 不要把 `Dashboard Secret` 或 SSH 密码提交到任何仓库。

---

## 开发

端到端验证脚本（会真实切节点再切回）：

```bash
ROUTER_HOST=192.168.1.1 \
API_SECRET=你的密钥 \
tools/e2e-test.sh
```

截图和前端调试用的 mock server（只返回示例数据）：

```bash
python3 tools/mock-server.py 8899
```

构建校验：

```bash
bash tools/build-check.sh
```

---

## 路线图

见 [ROADMAP.md](ROADMAP.md)（还停在 v1.3.0）和 [docs/RELEASE_PLAN.md](docs/RELEASE_PLAN.md) 的 v1.4.0 计划。当前版本是 **v1.4.0**：三套主题与四套按钮风格、国际化地基、设置页六分组、历史 tab 下线，以及策略组选组 / 配置恢复 / 密钥处理 / `dataSync` 崩溃这几处修复。接下来：把翻译铺完、砍掉后端类型下拉、无障碍标签，以及 sing-box / AdGuard 后端。

---

## 致谢

- [OpenClash](https://github.com/vernesong/OpenClash)
- [Mihomo](https://github.com/MetaCubeX/mihomo)
- [mwiede/jsch](https://github.com/mwiede/jsch)

---

## License

MIT
