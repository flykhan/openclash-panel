# v1.1.0 — Native shell, multi-router, traffic history

This release turns the app from a WebView wrapper into something with a native
core: switch nodes from the notification shade, keep config encrypted on disk,
manage several routers, and look back at where your traffic actually went.

---

## Native components

**Quick Settings tile**
- Cycles through your *favorited* nodes instead of blind-switching
- Shows the current node as the tile subtitle
- Opens the app when you have no favorites yet (instead of doing nothing)

**Persistent notification**
- Shows current node + live up/down speed
- Actions: switch node / speed test / stop
- Doubles as the host for periodic history sampling

**Home-screen widget**
- Router name, strategy group, current node, and up to 4 favorite chips
- Tap a chip to switch straight to that node
- Falls back to a "go favorite" button when the list is empty

## Multi-router support

- Each router is its own profile: name, address, secret, SSH credentials, favorites
- Settings page lists all routers — switch, edit, delete, or add
- Old single-config installs migrate automatically on first launch
- Everything stored in Keystore-encrypted storage

## Node favorites

- Tap the ☆ next to any node to favorite it (★ when saved)
- Favorites are stored per router, so switching routers swaps the list
- The tile and the widget only cycle through favorites

## Traffic history

- New **History** tab in the bottom navigation
- Time ranges: today / 7 days / 30 days
- Overview totals, node usage ranking, top 20 domains
- The foreground service samples every 60 seconds
- 30-day retention, pruned automatically

---

## Known limitations

- Tile long-press is not supported (`TileService` has no long-click callback)
- The widget does not poll — tap refresh to update it
- The first sample after an app restart can be inflated (in-memory delta map is empty)
- Config is still cached in plaintext in WebView localStorage; the native side is encrypted
- No confirmation before switching nodes

## Upgrade notes

- On first launch the existing single config becomes one router named "默认"
- Requires Android 8.0 (API 26) or newer

## Artifacts

- `OpenClashPanel-1.1.0.apk` — signed release build (3.9 MB)

---

# 中文说明

这个版本把 App 从「WebView 套壳」推进到「原生优先」：切节点可以从通知栏完成，配置加密存储，支持多台路由器，还能回看流量历史。

## 原生组件

**快捷设置磁贴**
- 在**收藏节点**之间循环，不再是盲切
- 磁贴副标题显示当前节点
- 没有收藏时打开 App 引导

**常驻通知**
- 显示当前节点 + 实时速度
- 按钮：切换 / 测速 / 停止
- 同时作为流量历史采样的宿主

**桌面小组件**
- 显示路由器名、策略组、当前节点，最多 4 个收藏快捷按钮
- 点哪个切哪个
- 收藏为空时显示「去收藏」

## 多路由器

- 每台路由器一条独立记录（名字、地址、密钥、SSH、收藏）
- 设置页可切换 / 编辑 / 删除 / 添加
- 旧配置首次启动自动迁移
- 全部存在 Keystore 加密存储

## 节点收藏

- 代理页点节点右边的 ☆ 收藏，变 ★
- 收藏按路由器分开存
- 磁贴和小组件只在收藏之间切

## 流量历史

- 底部导航新增「历史」tab
- 今天 / 7 天 / 30 天
- 总览、节点使用排行、域名 Top 20
- 前台服务每 60 秒自动采样
- 保留 30 天

## 已知限制

- 磁贴不支持长按（系统 API 没有这个回调）
- 小组件不轮询，点刷新才更新
- App 重启后第一次采样的增量会偏大
- 配置在 JS 侧仍是明文缓存（原生侧已加密）
- 切节点没有二次确认

## 升级注意

- 首次启动会把旧配置迁移成一台名为「默认」的路由器
- 需要 Android 8.0（API 26）及以上
