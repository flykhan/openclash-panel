# OpenClash Panel

一个安卓 App，用来在手机上管理路由器上的 [OpenClash](https://github.com/vernesong/OpenClash)（Mihomo / Clash Meta 内核）。

核心卖点：**不用每次重新登录**。配置存本机，一次填好，之后打开就能用。

---

## 为什么不用 LuCI 网页

OpenClash 的网页管理界面（LuCI）有两个问题：

1. **会话会过期**。LuCI 的登录态是 rpcd 进程内存里的一个会话，默认 3600 秒滑动过期，路由器重启全部失效。套壳网页的话，用户会反复遇到「Cookie 掉了，请重新登录」。
2. **LuCI 里根本没有「切换节点」这个功能**。节点选择发生在 Mihomo 内核的 RESTful API 上，LuCI 只负责配置和模式。

所以这个 App 走的是另一条路：

- **代理相关**（切节点、连接、规则、日志、流量）→ 直连 Mihomo 的 9090 端口
- **订阅相关**（更新订阅、切换配置、查用量）→ SSH 执行 OpenClash 的脚本

9090 的认证是一个**静态密钥**，不失效、不轮换，所以不存在「登录过期」这回事。

---

## 功能

### 已实现

| 模块 | 功能 |
|---|---|
| **代理** | 策略组列表、展开节点、点击切换、单节点测速、组级一键测速、全部测速（并发限 5，按延迟着色） |
| **状态** | 连接列表（3 秒刷新，可断开单条/全部）、规则查询（支持搜索）、实时日志（WebSocket）、流量曲线（WebSocket + canvas） |
| **订阅** | 订阅列表、新增/编辑/删除订阅、触发更新、查用量与到期、切换配置文件 |
| **设置** | 路由器地址、端口、Dashboard Secret、SSH 凭据，本地持久化 |
| **体验** | 下拉刷新、深色主题、移动端适配、崩溃日志落盘 |

### 规划中

见 [ROADMAP.md](ROADMAP.md)。

---

## 安装

从 Releases 下载 `OpenClashPanel-*.apk`，允许安装未知来源后直接装。

要求 Android 8.0（API 26）及以上。

---

## 配置

首次打开会进入设置页，填三项：

### 1. Mihomo API 地址与密钥

- **地址**：路由器的局域网 IP
- **端口**：默认 `9090`
- **Dashboard Secret**：
  LuCI → `服务` → `OpenClash` → `插件设置` → `外部控制` 标签页
  （英文界面叫 `Dashboard Settings`）

填完可以点「测试连接」验证。

### 2. SSH 凭据（可选）

只有要用「订阅管理」才需要：

- 用户名：通常 `root`
- 端口：`22`
- 密码：路由器的 root 密码

不填也能用代理和状态功能。

---

## 构建

需要：

- JDK 17 及以上（实测 21）
- Android SDK，compileSdk 37
- Gradle（项目自带 wrapper）

```bash
./gradlew assembleDebug      # 调试包
./gradlew assembleRelease    # 发布包（需要签名配置）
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

---

## 项目结构

```
app/src/main/
├── java/com/flykhan/openclash/
│   ├── MainActivity.kt      WebView 宿主 + JS 桥
│   ├── SshRunner.kt         SSH 命令执行（mwiede/jsch）
│   ├── SecureStore.kt       Keystore 加密存储（已实现，待接线）
│   └── CrashApp.kt          崩溃日志落盘
└── assets/web/
    ├── index.html
    ├── app.js               路由、API、SSH 桥
    ├── page-proxy.js        代理页
    ├── page-net.js          状态页
    ├── page-sub.js          订阅页
    ├── page-settings.js     设置页
    └── style.css
```

---

## 已知限制

- **配置目前存在 WebView localStorage，明文**。`SecureStore`（Keystore 加密）已经写好但还没接线，计划中。
- **SSH 主机密钥不校验**（`StrictHostKeyChecking=no`）。局域网自用可接受，跨网使用请自行评估。
- **SSH 每次命令新建连接**，没有连接复用。
- **策略组筛选偏严**：只显示有 `now` 字段且 `all` 非空的组。如果某个策略组类型不暴露 `all`，会被一起过滤掉。
- **订阅地址脱敏只保留前 40 字符**。
- **切节点没有二次确认**，点错会直接生效。
- **`/rules` 返回体可能到 2 MB**，规则页只渲染前 100 条 + 加载更多。
- **release 未开混淆**。

---

## 安全提示

- `Dashboard Secret` 等同于密码，拿到它就能切节点、看连接记录（含访问过的域名）、改配置。
- 9090 端口默认对局域网开放。如果你的网络里有不可信设备，考虑改端口或者加防火墙规则。
- 不要把 `Dashboard Secret` 或 SSH 密码提交到任何仓库。

---

## 开发

端到端验证脚本（会真实切节点再切回）：

```bash
ROUTER_HOST=192.168.1.1 \
API_SECRET=你的密钥 \
tools/e2e-test.sh
```

---

## 致谢

- [OpenClash](https://github.com/vernesong/OpenClash) — 路由器上的代理管理插件
- [Mihomo](https://github.com/MetaCubeX/mihomo) — Clash Meta 内核
- [mwiede/jsch](https://github.com/mwiede/jsch) — SSH 库（JSch 的维护分支）

---

## License

MIT
