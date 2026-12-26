# OpenClash Panel

[![License: MIT](https://img.shields.io/badge/License-MIT-6366f1.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3ddc84.svg)]()
[![Mihomo](https://img.shields.io/badge/Mihomo-v1.19%2B-blue.svg)]()
[![Version](https://img.shields.io/badge/version-1.3.0-8b5cf6.svg)]()

An Android app to control [OpenClash](https://github.com/vernesong/OpenClash) (Mihomo / Clash Meta) on your router — **without ever re-logging in**.

[简体中文](README.zh-CN.md)

---

## Why not just use LuCI?

OpenClash's web UI (LuCI) has two problems:

1. **Sessions expire.** LuCI keeps your login in rpcd's memory with a 3600-second sliding timeout, and a router reboot wipes everything. Wrap it in a WebView and you get "your cookie expired, please log in again" — forever.
2. **LuCI has no "switch node" feature at all.** Node selection happens in Mihomo's RESTful API; LuCI only handles config and mode.

So this app takes a different route:

- **Proxy stuff** (switch nodes, connections, rules, logs, traffic) → straight to Mihomo's port 9090, through a native API client
- **Subscription stuff** (update subscriptions, switch configs) → SSH into the router and run OpenClash's scripts

Port 9090 authenticates with a **static secret**. No TTL, no rotation, no expiry — so "login expired" simply doesn't exist.

---

## Screenshots

<table>
<tr>
<td align="center"><b>Proxy groups</b><br><img src="docs/images/proxy-groups.png" width="260"></td>
<td align="center"><b>Group expanded + latency</b><br><img src="docs/images/proxy-expanded.png" width="260"></td>
<td align="center"><b>Connections</b><br><img src="docs/images/connections.png" width="260"></td>
</tr>
<tr>
<td align="center"><b>Traffic history</b><br><img src="docs/images/history.png" width="260"></td>
<td align="center"><b>Routers</b><br><img src="docs/images/settings-routers.png" width="260"></td>
<td align="center"><b>First run</b><br><img src="docs/images/onboarding.png" width="260"></td>
</tr>
</table>

> Screenshots are generated against `tools/mock-server.py` with sample data only — no real router, node, or domain appears in them.

---

## Features

### Proxy
- Strategy group list; tap a group to expand, tap a node to switch
- Per-node latency test (tap the number), per-group test (⚡), or **test all**
- Latency probes run with concurrency capped at 5, colour-coded: green < 100 ms, yellow < 300 ms, orange ≥ 300 ms, grey = timeout
- **Switch feedback**: `切换中…` appears before the request is sent, then `已生效 ✓` / `失败 ✗`; the list only re-renders after the animation, and rapid taps collapse into one reload
- **Favorites**: tap ☆ on any node to star it (★). Favorites are stored per router and drive the tile, the widget, and failover

### Status
- Live connections, 3-second refresh, kill one or all
- Rule lookup with search — the payload can be large, so the page renders 100 at a time with "load more"
- Live logs over WebSocket, with level filter
- Traffic graph over WebSocket (canvas)

### Native access
- **Quick Settings tile**: cycles through your *favorited* nodes instead of blind-switching, shows the current node as its subtitle, and opens the app when you have no favorites yet
- **Persistent notification**: current node + live speed, with **Switch / Speed test / Stop** actions; it also hosts the 60-second history sampling
- **Automatic failover** (opt-in, off by default): runs inside the notification service, probes the current node every 30 s, switches to a favorited node after ~90 s of failures, then says so in the notification
- **Home-screen widget**: router name, strategy group, current node, and up to 4 favorite chips you can tap to switch

### Subscriptions *(requires SSH)*
- List / create / edit / delete subscriptions
- Trigger an update, check remaining quota and expiry
- Switch between downloaded config files

### Traffic history
- Dedicated **History** tab: today / 7 days / 30 days
- Overview totals, node usage ranking, top 20 domains, daily trend
- Sampled every 60 seconds by the foreground service, kept for 30 days, pruned automatically
- "Sample once" button for an immediate reading

### Multi-router
- Each router is its own profile: name, address, port, Dashboard Secret, SSH credentials, favorites, backend
- Settings page lists every router — switch, edit, delete, or add; the active one is marked
- An existing single-config install is migrated to one router automatically on first launch
- Config is stored with the Android Keystore (AES-GCM), one encrypted store per device

### Portability
- Encrypted config export / import for moving to a new phone
- `PBKDF2WithHmacSHA256` (120 000 iterations, 16-byte salt) → AES-GCM (256-bit key, 12-byte IV, 128-bit tag)
- Fresh salt and IV on every export; profile ids are **not** exported and are regenerated on import, and the active router is matched by name
- The export password (8+ characters) is the only key — lose it and the file cannot be opened

### Pluggable backends
```
ProxyProvider (interface)
├── MihomoProvider      ← implemented (OpenClash / PassWall / standalone mihomo)
├── SingBoxProvider     ← reserved
└── AdGuardProvider     ← reserved
```
- `ProviderCapabilities` tells the UI what a backend supports instead of guessing
- The settings page has a **backend type** selector; only mihomo is selectable today
- Proxy API calls are mapped to native bridge commands, so the secret is used by the native provider rather than by page scripts (a `fetch` fallback remains for browser debugging)

### Settings & UX
- **Material You** on Android 12+: the accent colour follows your wallpaper (accent only — the dark theme stays)
- Dark theme, mobile-first layout, pull-to-refresh
- Crash logs written to disk (for ROMs that block `adb logcat`)

---

## Install

Grab `OpenClashPanel-*.apk` from [Releases](https://github.com/flykhan/openclash-panel/releases) and allow unknown sources.

Requires Android 8.0 (API 26) or newer.

---

## Setup

On first launch you get a three-step guide:

1. **Welcome** — what the app is, and what it does not do (no re-login to LuCI)
2. **Address and secret** — the two inputs are highlighted, and the guide spells out where the secret lives
3. **Connectivity test** — probes the API and reports the mihomo version, or why it failed

You can replay it any time from **Settings → Help → 重新查看引导** (Replay guide).

### 1. Mihomo API address and secret

- **Address** — your router's LAN IP
- **Port** — `9090` by default
- **Dashboard Secret** — LuCI → `Services` → `OpenClash` → `Plugin Settings` → `Dashboard Settings` tab
  (中文界面：`服务` → `OpenClash` → `插件设置` → `外部控制`)

### 2. SSH credentials (optional)

Only needed for subscription management:

- Username: usually `root`
- Port: `22`
- Password: your router's root password

Without SSH you still get proxies, status, and history.

### 3. More routers

**Settings → + Add router**. Each router keeps its own address, secret, SSH credentials, favorites, and backend; tap **Switch** to make another router active.

---

## Build

Requires:

- JDK 17+ (tested on 21)
- Android SDK with compileSdk 37 (minSdk 26)
- Gradle (wrapper included)

```bash
./gradlew assembleDebug
./gradlew assembleRelease
```

### Signing

`assembleRelease` needs `keystore.properties` (not committed):

```properties
storeFile=/path/to/your.jks
storePassword=******
keyAlias=your-alias
keyPassword=******
```

Without it you get an unsigned APK.

### Build check

`tools/build-check.sh` exists because "BUILD SUCCESSFUL" alone is not proof. It waits for any concurrent Gradle build, then verifies three things:

1. the exit code is 0 (not the exit code of `head` in a pipe)
2. the APK actually exists on disk
3. a known symbol is present in the dex

```bash
bash tools/build-check.sh            # debug
bash tools/build-check.sh release    # release
```

---

## Project layout

```
app/src/main/
├── java/com/flykhan/openclash/
│   ├── MainActivity.kt      WebView host + JS bridge
│   ├── SshRunner.kt         SSH command runner (mwiede/jsch)
│   ├── SecureStore.kt       Keystore-encrypted storage (RouterProfile)
│   ├── CrashApp.kt          Crash log to disk
│   ├── core/                ProxyProvider / MihomoProvider / MihomoClient
│   │                        AppConfigStore / ConfigCipher
│   ├── history/             SQLite database, recorder, queries
│   ├── notify/              Foreground monitor service, notification, failover guard
│   ├── tile/                Quick Settings tile
│   └── widget/              Home-screen widget
└── assets/web/
    ├── index.html
    ├── app.js               Routing, API/bridge, SSH bridge
    ├── onboarding.js        Three-step first-run guide
    ├── page-proxy.js        Proxies
    ├── page-net.js          Status (connections / rules / logs / traffic)
    ├── page-sub.js          Subscriptions
    ├── page-history.js      Traffic history
    ├── page-settings.js     Settings + routers
    └── style.css
```

---

## Known limitations

- **The UI is in Chinese.** Strings are not localized yet; this README and the release notes are the English entry point.
- **A plaintext mirror of the active config still lands in WebView localStorage.** Native storage is Keystore-encrypted, and API calls go through the bridge, but `listProfiles` still returns the secret to the settings form, and saving writes `oc_cfg_v1` (host, secret, SSH password) to localStorage. Removing that needs a native-side form or masked fields.
- **Import only accepts pasted JSON text.** The bridge command for importing from a file path exists, but there is no file picker yet.
- **Export files live in the app's external private directory**; some file managers need extra permission to reach `Android/data`. Copying the JSON text and pasting it on the new phone is the more portable path.
- **The onboarding overlay still covers the inputs on step 2** — tap "去设置页" or dismiss the guide before typing.
- **Tile long-press is unsupported** (`TileService` has no long-click callback), and **the widget does not poll** — tap refresh to update it.
- **History over-counts the first batch after an app restart** (the in-memory delta map starts empty, so cumulative counters are counted as new), and sampling stops when the monitor service is stopped.
- **SSH host key is not verified** (`StrictHostKeyChecking=no`). Fine on a trusted LAN; evaluate before using across networks.
- **No SSH connection reuse** — every command opens a new session.
- **Only the mihomo backend is implemented**; sing-box and AdGuard are reserved and disabled in the selector.
- **Group filtering is strict**: only groups with a `now` field and a non-empty `all` list are shown.
- **`/rules` can be 2 MB+**; the rules page renders the first 100 with "load more".
- **Subscription URLs are masked** to the first 40 characters.
- **No confirmation before switching nodes** (there is switch feedback, but no prompt).
- **Release build is not minified.**

---

## Security

- `Dashboard Secret` is as sensitive as a password: whoever holds it can switch nodes, read your connection log (including visited domains), and change config.
- The 9090 API is plain HTTP. The secret travels in the `Authorization` header in cleartext, so this app is meant for a LAN you trust. Port 9090 is open to the LAN by default — if untrusted devices share your network, change the port or add firewall rules.
- Config at rest is encrypted with the Android Keystore (AES-GCM, one key per device) and stored per router. There is **no** cloud account and nothing is uploaded anywhere.
- Exported config files are encrypted with your password (PBKDF2 + AES-GCM) and contain no plaintext secrets; the password is not stored anywhere.
- Never commit your `Dashboard Secret` or SSH password.

---

## Development

End-to-end check against a real router (it really switches nodes and switches back):

```bash
ROUTER_HOST=192.168.1.1 \
API_SECRET=your-secret \
tools/e2e-test.sh
```

Mock server for screenshots and UI work (serves sample data only):

```bash
python3 tools/mock-server.py 8899
```

Build verification:

```bash
bash tools/build-check.sh
```

---

## Roadmap

See [ROADMAP.md](ROADMAP.md). Current milestone: **M4 polish** shipped as v1.3.0; next up are accessibility labels and the sing-box / AdGuard backends.

---

## Credits

- [OpenClash](https://github.com/vernesong/OpenClash)
- [Mihomo](https://github.com/MetaCubeX/mihomo)
- [mwiede/jsch](https://github.com/mwiede/jsch)

---

## License

MIT
