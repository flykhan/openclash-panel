# OpenClash Panel

[![License: MIT](https://img.shields.io/badge/License-MIT-6366f1.svg)](LICENSE)
[![Android](https://img.shields.io/badge/Android-8.0%2B-3ddc84.svg)]()
[![Mihomo](https://img.shields.io/badge/Mihomo-v1.19%2B-blue.svg)]()
[![Version](https://img.shields.io/badge/version-1.4.0-8b5cf6.svg)]()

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
- **Persistent notification**: current node + live speed, with **Switch / Speed test / Stop** actions; it also hosts the 60-second history sampling (still running, but the tab that displayed it is gone)
- **Automatic failover** (opt-in, off by default): runs inside the notification service, probes the current node every 30 s, switches to a favorited node after ~90 s of failures, then says so in the notification
- **Home-screen widget**: router name, strategy group, current node, and up to 4 favorite chips you can tap to switch

### Subscriptions *(requires SSH)*
- List / create / edit / delete subscriptions
- Trigger an update, check remaining quota and expiry
- Switch between downloaded config files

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
- Mobile-first layout, pull-to-refresh
- Crash logs written to disk (for ROMs that block `adb logcat`)

### Themes & appearance
- **Three themes**, switched from **Settings → App → Appearance**: `Dark` (default), `AMOLED` (pure `#000000`, for OLED panels) and `Soft` (lower contrast, for long sessions)
- **Four button styles** — filled / outlined / soft / ghost — chosen independently of the theme
- The choice survives a restart and is applied by a small inline script in `<head>` *before* the stylesheet loads, so the first frame never paints the wrong theme
- All three themes pass WCAG AA: **16 contrast checks each (3 × 16)** — body text ≥ 4.5:1, UI boundaries ≥ 3:1
- `color-scheme: dark` is declared, so form controls and the first paint do not flash white
- **Material You** still works on Android 12+, but only on the default theme, where the accent follows your wallpaper. `AMOLED` and `Soft` override the accent themselves, so the wallpaper colour does not reach them

### Localization
- **Chinese and English**, switched from **Settings → App → Language**
- The choice is saved and reapplied on cold start; on a fresh install the app follows the system language (`zh*` → Chinese, anything else → English)
- Switching re-renders the current page in place — no restart
- **Coverage is partial and still rolling out.** The pack holds 376 keys per language and the switch works. Done so far: the navigation, the top bar, the three-step guide and subscriptions. The remaining pages are being converted one at a time — `docs/I18N_INVENTORY.md` is the work list, and Known limitations has the details

### Settings organization
- The settings page is now **six collapsible groups** instead of seven stacked cards: Current connection, Routers, Automation, SSH subscriptions, Backup & migration, App
- Each group header shows a one-line summary, so a collapsed group still tells you its state (which router, which backend, which language)
- Defaults are derived from the config: the connection group opens while the address or secret is missing, SSH opens while no password is set, Routers opens while there is only one; everything else starts collapsed
- Your choice is remembered for the session, and collapsed groups are dropped from the tab order and the accessibility tree — the headers are real buttons with `aria-expanded`

### Changes in v1.4.0
- **Strategy group selection.** Failover, the notification and the widget used to operate on `GLOBAL` — a group that carries no traffic — so self-healing reported success while nothing changed, and both surfaces showed a node that was not in use. Group choice now goes through one shared algorithm (`core/GroupPicker.kt`) that skips `GLOBAL`; the notification, the failover guard, the tile and the widget all call it
- **Config restore after restart.** `__ocInitConfig` had never taken effect since M1, so the app came up empty and re-read the config from storage. It is injected again, with the page-side race fixed
- **Dashboard Secret handling.** The secret no longer lands in localStorage, is no longer returned to the settings form, and is no longer written to the debug log in shared storage
- **`dataSync` crash on Android 15+.** A `dataSync` foreground service may only run for six accumulated hours per day; the system calls `onTimeout()` when that budget runs out, and the default implementation is empty, which takes the process down. Both overloads now call `stopSelf()`
- **Latency test for node names containing spaces.** `URLEncoder` encodes a space as `+`, which mihomo reads as a literal plus, so every node whose name had a space returned 404. The Kotlin client and the page both use `%20` now
- **The History tab is gone.** The bottom navigation is down to four tabs, and `?view=history` (plus the native debug entry point) now redirects to the status page. The page and its SQLite layer are still in the tree and the foreground service still samples every 60 seconds, but nothing displays the result — see Known limitations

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

You can replay it any time from **Settings → App → 重新查看引导** (Replay guide).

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

Without SSH you still get proxies and status.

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
│   │                        AppConfigStore / ConfigCipher / GroupPicker
│   ├── history/             SQLite database, recorder, queries
│   ├── notify/              Foreground monitor service, notification, failover guard
│   ├── tile/                Quick Settings tile
│   └── widget/              Home-screen widget
└── assets/web/
    ├── index.html
    ├── app.js               Routing, API/bridge, SSH bridge, theme + language
    ├── i18n.js              zh-CN / en dictionary, t(), oc:langchange
    ├── onboarding.js        Three-step first-run guide
    ├── page-proxy.js        Proxies
    ├── page-net.js          Status (connections / rules / logs / traffic)
    ├── page-sub.js          Subscriptions
    ├── page-history.js      Traffic history (retired, no longer loaded)
    ├── page-settings.js     Settings + routers
    └── style.css            Design tokens, three themes, four button styles

docs/                        Engineering notes (Chinese)
├── PLAN.md                  Next steps after v1.3.0
├── RESEARCH.md              Technical research
├── UI_RESEARCH.md           UI-library and design-system research, token architecture
├── VISUAL.md                The 29 design tokens
├── DESIGN.md                Interaction audit, three directions, what was cut
├── SETTINGS_UX.md           The six collapsible settings groups
├── THEME.md                 Theme and button-style system, contrast maths
├── I18N_INVENTORY.md        The 381 strings still to translate, per file and priority
├── CODE_REVIEW.md           Review findings: 1 P0, 4 P1, 8 P2, 6 P3
├── POSTMORTEM.md            Retrospective on four recurring failures
├── CREATIVE.md              Feature ideas
├── RELEASE_PLAN.md          The v1.4.0 release plan
├── TEST_REPORT.md           Real-device verification
├── images/                  The screenshots above
└── releases/                Release notes (v1.1.0 … v1.3.0)
```

---

## Known limitations

- **Translation is still in progress.** The zh-CN / en pack holds 376 keys per language, but the pages are only partly wired to it. The navigation, the top bar, the three-step guide and subscriptions are done; the remaining pages are converted one at a time and currently render a mix of Chinese and English. Because the work is page-by-page, an exact count goes stale within minutes — `docs/I18N_INVENTORY.md` lists all 381 strings, per file, with a priority each.
- **The notification and the home-screen widget do not follow the in-app language.** Their strings live in Kotlin (`NodeMonitorService`, `NodeNotification`, `NodeWidgetProvider`, the tile) and `strings.xml` holds only the app name, so they stay Chinese whatever the setting says.
- **81 inline hardcoded colours in the page scripts ignore the theme** (`page-net.js` 53, `page-sub.js` 17, `page-proxy.js` 9, and one each in `page-history.js` and `page-settings.js` — almost all inside `style="..."`). The traffic chart grid, the log panel, the download / upload colours and the settings "current router" tint look identical in all three themes. Fixing it means replacing those 81 with `var(--…)`.
- **`text-autospace` is ignored below Chrome 140.** The UI leans on it for automatic spacing between Chinese and Latin text; on older WebViews the two simply sit next to each other. It is a progressive enhancement — nothing breaks, the typography is just tighter.
- **The Dashboard Secret is much better protected, not fully protected.** It no longer lands in localStorage (`oc_cfg_v1` now stores only `host`, `port`, `sshUser`, `sshPort`), the settings form receives `hasSecret` / `hasSshPassword` flags instead of the value, and the debug log in shared storage no longer prints it. Three residuals are by design: the page keeps the full config in memory for the session, the WebSocket URL still carries `token=`, and the `fetch` fallback still sends `Authorization: Bearer` straight to port 9090. Removing those needs a native-side form.
- **The dark theme's contrast was not measured on a device.** Its accent still comes from the native DynamicColors injection, which a headless browser cannot reproduce, so the 16 dark-theme checks were computed against the default accent rather than your wallpaper colour. `AMOLED` and `Soft` override the accent themselves, so their numbers are what you actually see.
- **The new settings grouping has not had its real-device pass yet.** It is implemented and checked at the unit level, but the device verification is still outstanding.
- **Import only accepts pasted JSON text.** The bridge command for importing from a file path exists, but there is no file picker yet.
- **Export files live in the app's external private directory**; some file managers need extra permission to reach `Android/data`. Copying the JSON text and pasting it on the new phone is the more portable path.
- **The onboarding overlay still covers the inputs on step 2** — tap "去设置页" or dismiss the guide before typing.
- **Tile long-press is unsupported** (`TileService` has no long-click callback), and **the widget does not poll** — tap refresh to update it.
- **The history recorder still runs with nothing to show for it.** The tab is gone, but `history/` and the 60-second sampler inside the foreground service are untouched, so the database keeps filling with data no screen displays. The recorder is also known to be inaccurate: it over-counts the first batch after an app restart (the in-memory delta map starts empty, so cumulative counters count as new), sampling stops when the monitor service stops, and a 12-hour real-device run captured 1.3% of the expected samples and 0.026% of total traffic. It is kept only so the page can be restored.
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
- The secret is no longer written to localStorage or to the debug log in shared storage. The WebView still holds it in memory for the session — see Known limitations.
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

See [ROADMAP.md](ROADMAP.md) (last updated for v1.3.0) and [docs/RELEASE_PLAN.md](docs/RELEASE_PLAN.md) for the v1.4.0 plan. This build is **v1.4.0**: three themes and four button styles, the localization groundwork, the six-group settings page, the history tab's removal, and the strategy-group / config-restore / secret-handling / `dataSync`-crash fixes. Next up: the rest of the translation pass, dropping the backend-type selector, accessibility labels, and the sing-box / AdGuard backends.

---

## Credits

- [OpenClash](https://github.com/vernesong/OpenClash)
- [Mihomo](https://github.com/MetaCubeX/mihomo)
- [mwiede/jsch](https://github.com/mwiede/jsch)

---

## License

MIT
