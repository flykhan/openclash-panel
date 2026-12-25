# OpenClash Panel

[![License: MIT](https://img.shields.io/badge/License-MIT-6366f1.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3ddc84.svg)]()
[![Mihomo](https://img.shields.io/badge/Mihomo-v1.19%2B-blue.svg)]()

An Android app to control [OpenClash](https://github.com/vernesong/OpenClash) (Mihomo / Clash Meta) on your router — **without ever re-logging in**.

[简体中文](README.zh-CN.md)

---

## Why not just use LuCI?

OpenClash's web UI (LuCI) has two problems:

1. **Sessions expire.** LuCI keeps your login in rpcd's memory with a 3600-second sliding timeout, and a router reboot wipes everything. Wrap it in a WebView and you get "your cookie expired, please log in again" — forever.
2. **LuCI has no "switch node" feature at all.** Node selection happens in Mihomo's RESTful API; LuCI only handles config and mode.

So this app takes a different route:

- **Proxy stuff** (switch nodes, connections, rules, logs, traffic) → straight to Mihomo's port 9090
- **Subscription stuff** (update subscriptions, switch configs) → SSH into the router and run OpenClash's scripts

Port 9090 authenticates with a **static secret**. No TTL, no rotation, no expiry — so "login expired" simply doesn't exist.

---

## Screenshots

<table>
<tr>
<td align="center"><b>Proxies</b><br><img src="docs/images/proxy-groups.png" width="260"></td>
<td align="center"><b>Connections</b><br><img src="docs/images/connections.png" width="260"></td>
<td align="center"><b>Settings</b><br><img src="docs/images/settings.png" width="260"></td>
</tr>
</table>

> Screenshots are generated against a mock server (`tools/mock-server.py`) with sample data only.

---

## Features

### Proxy
- Strategy group list, tap to expand, tap a node to switch
- Per-node latency test, one-tap group test, test-all
- Concurrency capped at 5, colour-coded by latency (green < 100ms, yellow < 300ms, orange ≥ 300ms, grey = timeout)

### Status
- Live connections (3s refresh), kill one or all
- Rule lookup with search
- Live logs over WebSocket
- Traffic graph over WebSocket (canvas)

### Subscriptions *(requires SSH)*
- List / create / edit / delete subscriptions
- Trigger an update, check remaining quota and expiry
- Switch between downloaded config files

### Settings
- Router address, port, Dashboard Secret, SSH credentials
- Persisted locally (Keystore-encrypted storage is implemented, wiring in progress)

### UX
- Pull-to-refresh, dark theme, mobile-first layout
- Crash logs written to disk (for ROMs that block `adb logcat`)

---

## Install

Grab `OpenClashPanel-*.apk` from [Releases](https://github.com/flykhan/openclash-panel/releases) and allow unknown sources.

Requires Android 8.0 (API 26) or newer.

---

## Setup

On first launch you land on the settings page.

### 1. Mihomo API address and secret

- **Address** — your router's LAN IP
- **Port** — `9090` by default
- **Dashboard Secret** — LuCI → `Services` → `OpenClash` → `Plugin Settings` → `Dashboard Settings` tab

Tap **Test connection** to verify.

### 2. SSH credentials (optional)

Only needed for subscription management:

- Username: usually `root`
- Port: `22`
- Password: your router's root password

Without SSH you still get proxies and status.

---

## Build

Requires:

- JDK 17+ (tested on 21)
- Android SDK with compileSdk 37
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

---

## Project layout

```
app/src/main/
├── java/com/flykhan/openclash/
│   ├── MainActivity.kt      WebView host + JS bridge
│   ├── SshRunner.kt         SSH command runner (mwiede/jsch)
│   ├── SecureStore.kt       Keystore-encrypted storage
│   ├── CrashApp.kt          Crash log to disk
│   └── core/
│       ├── MihomoClient.kt  Native Mihomo API client
│       └── AppConfigStore.kt
└── assets/web/
    ├── index.html
    ├── app.js               Routing, API, SSH bridge
    ├── page-proxy.js        Proxies
    ├── page-net.js          Status
    ├── page-sub.js          Subscriptions
    ├── page-settings.js     Settings
    └── style.css
```

---

## Known limitations

- **Config is still plaintext** in WebView localStorage. `SecureStore` (Keystore AES-GCM) is implemented but not yet wired up.
- **SSH host key is not verified** (`StrictHostKeyChecking=no`). Fine on a trusted LAN; evaluate before using across networks.
- **No SSH connection reuse** — every command opens a new session.
- **Group filtering is strict**: only groups with a `now` field and a non-empty `all` list are shown.
- **Subscription URLs are masked** to the first 40 characters.
- **No confirmation before switching nodes.**
- **`/rules` can be 2 MB+**; the rules page renders the first 100 with "load more".
- **Release build is not minified.**

---

## Security

- `Dashboard Secret` is as sensitive as a password: whoever holds it can switch nodes, read your connection log (including visited domains), and change config.
- Port 9090 is open to the LAN by default. If untrusted devices share your network, change the port or add firewall rules.
- Never commit your `Dashboard Secret` or SSH password.

---

## Development

End-to-end check (it really switches nodes and switches back):

```bash
ROUTER_HOST=192.168.1.1 \
API_SECRET=your-secret \
tools/e2e-test.sh
```

Screenshots for the README:

```bash
python3 tools/mock-server.py 8899   # serves fake data
```

---

## Roadmap

See [ROADMAP.md](ROADMAP.md).

---

## Credits

- [OpenClash](https://github.com/vernesong/OpenClash)
- [Mihomo](https://github.com/MetaCubeX/mihomo)
- [mwiede/jsch](https://github.com/mwiede/jsch)

---

## License

MIT
