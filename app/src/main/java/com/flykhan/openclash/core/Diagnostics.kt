package com.flykhan.openclash.core

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.wifi.WifiManager
import android.os.Build
import android.webkit.WebView
import com.flykhan.openclash.SecureStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.NetworkInterface
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 一键诊断包 —— 生成一份**脱敏**的 markdown 报告，直接贴到 GitHub issue 里。
 *
 * 解决什么问题：用户报 bug 只能口述「连不上」「切不了节点」，没有环境信息，
 * 排查全靠猜。这份报告把「版本 / 设备 / 网络 / 配置形态 / 连通性 / 近期日志」
 * 一次性摊开，让问题可复现。
 *
 * ============================================================================
 * 安全边界（这个类的存在理由，改它之前先读这段）
 * ============================================================================
 *
 * **任何情况下都不输出密钥。** 报告要贴到公开 issue 里，一次泄漏就是永久泄漏
 * （issue 编辑记录、缓存、搜索引擎都留着）。所以这里不是「记得别写」，而是三层
 * 独立的保险，任何一层单独生效都够用：
 *
 * 1. **采集层不落值**：[Report] 的字段里根本没有「密钥值」这个槽位 ——
 *    [ConfigInfo] 只有 `apiSecretSet: Boolean`、[SshInfo] 只有 `passwordSet: Boolean`。
 *    编译期就不可能把密钥写进报告，而不是靠运行期记得过滤。
 * 2. **地址层脱敏**：host 只有两种输出形态（`内网地址` / `公网地址`），端口保留。
 *    用户可能把 Dashboard Secret 直接拼在 host 里（`user:pass@1.2.3.4`），
 *    所以先剥掉 userinfo 再判断内外网 —— 否则密码会跟着 host 一起印出来。
 * 3. **日志层正则过滤**：debug.log 是纯文本，历史上确实往里面写过密钥
 *    （见 [com.flykhan.openclash.MainActivity] 的 `call()` 注释：v1.3 前整包回包
 *    落盘过）。所以 [Sanitizer] 对**任意输入**跑一遍，四过滤路径各管一段：
 *      - `secret` / `password` / `token` 这类 key=value 赋值；
 *      - `Bearer xxx` 头；
 *      - URL 里的 `?token=xxx`（mihomo 的 WS 订阅链接就是这个形状）；
 *      - `sshpass -p xxx` / `--password=xxx` 这类命令行（adb shell 排查时最常见）。
 *
 * 另外 [Sanitizer.maskIp] 顺手把日志里的完整 IP 压成前两段，避免报告里出现
 * 「用户家公网 IP + 时间戳」这种能定位到人的组合。
 *
 * ============================================================================
 * 已知局限（诚实清单，别当成已经覆盖）
 * ============================================================================
 *
 * - **SSID 大概率取不到**：AndroidManifest 里没有 `ACCESS_WIFI_STATE` /
 *   `ACCESS_FINE_LOCATION`，且本功能不允许改 Manifest。`getConnectionInfo()` 在
 *   API 31+ 已被废弃并返回 null，`NetworkCapabilities.getTransportInfo()` 需要
 *   上述权限。拿不到时输出「未知」，不会崩。要真正拿到 SSID 得先补权限。
 * - **安装时间**读的是 `PackageInfo.firstInstallTime`，系统应用或预装场景下
 *   可能是 1970 年，报告里照实显示，不特殊处理。
 * - **WebView 版本**读 `WebView.getCurrentWebViewPackage()`，极少数 ROM 返回 null，
 *   此时显示「未知」。
 * - **日志里的主机地址**：maskIp 只压 IP 字面量，域名（如 `myrouter.ddns.net`）
 *   不在脱敏范围内 —— 域名本身通常不算密钥，但配合时间戳仍可定位，贴公开 issue
 *   前建议自己扫一眼。
 */
object Diagnostics {

    /* ========================================================================
     * 数据模型
     *
     * 注意：所有字段都是「已经脱敏过的、可以公开的值」。这里刻意不提供任何
     * 能装原始密钥的字段 —— 见类注释的第 1 层保险。
     * ======================================================================== */

    data class AppInfo(
        val packageName: String,
        val versionName: String,
        val versionCode: Long,
        val buildType: String,
        /** 已格式化成 `yyyy-MM-dd HH:mm`，安装时间取不到时为「未知」 */
        val installedAt: String
    )

    data class DeviceInfo(
        val manufacturer: String,
        val model: String,
        val androidVersion: String,
        val sdkInt: Int,
        val webViewVersion: String
    )

    data class NetworkInfo(
        val connected: Boolean,
        /** `wifi` / `cellular` / `ethernet` / `vpn` / `unknown` */
        val transport: String,
        val wifi: Boolean,
        /** SSID 的 SHA-256 前 8 位；取不到时为「未知」 */
        val ssidHash: String,
        /** 只保留前两段，如 `192.168.x.x`；没有地址时为「未知」 */
        val ipPrefix: String
    )

    data class ConfigInfo(
        val profileCount: Int,
        val activeName: String,
        val activeBackend: String,
        /** 只能是 `内网地址` / `公网地址` / `未配置`，绝不可能是原始 host */
        val hostMasked: String,
        val port: String,
        val apiSecretSet: Boolean,
        val sshUser: String,
        val sshPort: String,
        val sshHostMasked: String,
        val sshPasswordSet: Boolean,
        val favoriteCount: Int
    )

    data class ConnectivityCheck(
        val apiReachable: Boolean,
        /** mihomo 内核版本，如 `v1.19.35`；探测失败为「未知」 */
        val coreVersion: String,
        val groupCount: Int,
        /** 当前节点名。任务定义里明确「节点名保留（不算敏感）」 */
        val currentNode: String,
        val note: String
    )

    data class Report(
        val generatedAt: String,
        val app: AppInfo,
        val device: DeviceInfo,
        val network: NetworkInfo,
        val config: ConfigInfo,
        val connectivity: ConnectivityCheck,
        val recentLogs: List<String>
    )

    /* ========================================================================
     * 采集
     * ======================================================================== */

    /**
     * 采集一份报告。整体吞异常：诊断包是「用户已经遇到问题时点的按钮」，
     * 采集失败再抛异常等于让用户连自助的余地都没有 —— 每个子项各自降级成
     * 「未知」，报告仍然可用。
     */
    suspend fun collect(context: Context): Report {
        val app = runCatching { collectApp(context) }.getOrElse {
            AppInfo(context.packageName, "未知", 0, "未知", "未知")
        }
        val device = runCatching { collectDevice(context) }.getOrElse {
            DeviceInfo("未知", "未知", "未知", 0, "未知")
        }
        val network = runCatching { collectNetwork(context) }.getOrElse {
            NetworkInfo(false, "unknown", false, "未知", "未知")
        }
        val config = runCatching { collectConfig(context) }.getOrElse {
            ConfigInfo(0, "未知", "未知", "未配置", "未知", false, "未知", "未知", "未配置", false, 0)
        }
        val connectivity = runCatching { collectConnectivity(context) }.getOrElse {
            ConnectivityCheck(false, "未知", 0, "未知", "采集失败")
        }
        val logs = runCatching { recentLogs(context) }.getOrElse { emptyList() }
        return Report(
            generatedAt = fmtTs(System.currentTimeMillis(), "yyyy-MM-dd HH:mm:ss"),
            app = app,
            device = device,
            network = network,
            config = config,
            connectivity = connectivity,
            recentLogs = logs
        )
    }

    /** 一行摘要，给前端 toast / 状态栏用，同样不含任何密钥 */
    fun summaryLine(r: Report): String =
        "${r.app.versionName}(${r.app.versionCode}) · ${r.device.model} · " +
            "API ${if (r.connectivity.apiReachable) "可达" else "不可达"} · " +
            "组 ${r.connectivity.groupCount} · 节点 ${r.connectivity.currentNode}"

    private fun collectApp(context: Context): AppInfo {
        val pm = context.packageManager
        val pkg = context.packageName
        val info = pm.getPackageInfo(pkg, 0)
        val versionCode = if (Build.VERSION.SDK_INT >= 28) {
            info.longVersionCode
        } else {
            @Suppress("DEPRECATION")
            info.versionCode.toLong()
        }
        val debuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        return AppInfo(
            packageName = pkg,
            versionName = info.versionName ?: "未知",
            versionCode = versionCode,
            // 不用 BuildConfig.DEBUG：AGP 9 默认不生成 BuildConfig（本项目也没开
            // android.buildFeatures.buildConfig），写了编译不过。FLAG_DEBUGGABLE
            // 判断的是「当前装着的这个包」，等价且更准。
            buildType = if (debuggable) "debug" else "release",
            installedAt = runCatching {
                fmtTs(info.firstInstallTime, "yyyy-MM-dd HH:mm")
            }.getOrDefault("未知")
        )
    }

    private fun collectDevice(context: Context): DeviceInfo = DeviceInfo(
        manufacturer = Build.MANUFACTURER ?: "未知",
        model = Build.MODEL ?: "未知",
        androidVersion = Build.VERSION.RELEASE ?: "未知",
        sdkInt = Build.VERSION.SDK_INT,
        webViewVersion = webViewVersion()
    )

    /**
     * WebView 版本。`getCurrentWebViewPackage()` 要等 WebView 初始化完才有值，
     * 用户点按钮时早就初始化完了；仍返回 null 的 ROM 降级成「未知」。
     *
     * 只用 `WebView.getCurrentWebViewPackage()`（API 26+ 的公开 API）。
     * 以前还想走 `WebViewFactoryProvider` 反射兜底，但那个类在 SDK 里不是
     * 公开 API（编译期就 Unresolved reference），拿不到就不拿 —— 一个只读的
     * 版本号不值得为它引入反射和隐藏 API 依赖。
     */
    private fun webViewVersion(): String {
        runCatching {
            WebView.getCurrentWebViewPackage()?.versionName
        }.getOrNull()?.takeIf { it.isNotBlank() }?.let { return it }
        return "未知"
    }

    private fun collectNetwork(context: Context): NetworkInfo {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
        val transport = when {
            caps == null -> "unknown"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cellular"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "ethernet"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
            else -> "unknown"
        }
        val connected = caps != null
        val wifi = transport == "wifi"
        return NetworkInfo(
            connected = connected,
            transport = transport,
            wifi = wifi,
            ssidHash = ssidHash(context),
            ipPrefix = localIpPrefix()
        )
    }

    /**
     * SSID 哈希。
     *
     * 为什么哈希而不是原样输出：SSID 经常是「姓+门牌号」「ChinaNet-xxxx」这种
     * 能定位到住户的信息，但排查「是不是连了同一个 WiFi」又确实需要它。哈希
     * 保留了「相同 / 不同」的判断能力，丢掉了可读内容。
     *
     * 取不到的原因见类注释：Manifest 没声明 ACCESS_WIFI_STATE /
     * ACCESS_FINE_LOCATION，且本功能不允许改 Manifest。这里不崩、不抛，
     * 输出「未知」，并在 [ConnectivityCheck.note] 里说明。
     */
    private fun ssidHash(context: Context): String {
        val raw = runCatching {
            if (!hasPermission(context, android.Manifest.permission.ACCESS_WIFI_STATE)) return@runCatching null
            val wm = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                ?: return@runCatching null
            if (Build.VERSION.SDK_INT >= 31) {
                // API 31+ 的 getConnectionInfo() 已废弃且恒返回 null；
                // NetworkCapabilities 路线需要 ACCESS_FINE_LOCATION（没声明）。
                val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                val caps = cm?.getNetworkCapabilities(cm.activeNetwork)
                @Suppress("DEPRECATION")
                val info = caps?.transportInfo as? android.net.wifi.WifiInfo
                info?.ssid
            } else {
                @Suppress("DEPRECATION")
                wm.connectionInfo?.ssid
            }
        }.getOrNull()

        val ssid = raw?.trim()?.trim('"')
        if (ssid.isNullOrEmpty() || ssid == "<unknown ssid>" || ssid == "0x") return "未知"
        return sha256Short(ssid)
    }

    private fun hasPermission(context: Context, perm: String): Boolean =
        context.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED

    /** 取第一个非 loopback 的地址，只保留前两段 */
    private fun localIpPrefix(): String {
        val ifaces = runCatching { NetworkInterface.getNetworkInterfaces() }.getOrNull()
            ?: return "未知"
        var v6: String? = null
        for (iface in ifaces) {
            if (!runCatching { iface.isUp && !iface.isLoopback }.getOrDefault(false)) continue
            for (addr in iface.inetAddresses) {
                when (addr) {
                    is Inet4Address -> {
                        val ip = addr.hostAddress ?: continue
                        if (ip.startsWith("127.") || ip.startsWith("169.254.")) continue
                        return Sanitizer.maskIp(ip)
                    }
                    is Inet6Address -> {
                        if (v6 == null && !addr.isLoopbackAddress && !addr.isLinkLocalAddress) {
                            // IPv6 走 maskIp6：maskIp 只认 IPv4 字面量，直接拿它处理
                            // IPv6 会原样返回 —— 等于把完整地址印进报告（泄漏）。
                            v6 = Sanitizer.maskIp6(addr.hostAddress ?: continue)
                        }
                    }
                }
            }
        }
        return v6 ?: "未知"
    }

    private fun collectConfig(context: Context): ConfigInfo = kotlinx.coroutines.runBlocking {
        val profiles = runCatching { AppConfigStore.listProfiles(context) }.getOrDefault(emptyList())
        val active = runCatching { AppConfigStore.activeProfile(context) }.getOrNull()
        ConfigInfo(
            profileCount = profiles.size,
            activeName = active?.name?.takeIf { it.isNotBlank() } ?: "未配置",
            activeBackend = active?.backend ?: "未配置",
            hostMasked = maskHost(active?.host),
            port = active?.port?.takeIf { it.isNotBlank() } ?: "未知",
            // 只输出「有没有」，不输出值。这是第 1 层保险的落点。
            apiSecretSet = !active?.apiSecret.isNullOrBlank(),
            sshUser = active?.sshUser?.takeIf { it.isNotBlank() } ?: "未知",
            sshPort = active?.sshPort?.takeIf { it.isNotBlank() } ?: "未知",
            sshHostMasked = maskHost(active?.host),
            sshPasswordSet = !active?.sshPassword.isNullOrBlank(),
            favoriteCount = active?.favorites?.size ?: 0
        )
    }

    private suspend fun collectConnectivity(context: Context): ConnectivityCheck {
        val provider = AppConfigStore.providerForActive(context)
            ?: return ConnectivityCheck(false, "未知", 0, "未知", "未配置路由器或后端不可用")
        val note = StringBuilder()
        val version = runCatching { provider.version() }.getOrNull()
        val groups = runCatching { provider.groups() }.getOrDefault(emptyList())
        val reachable = version != null
        if (!reachable) note.append("API 不可达")
        // 主策略组里的当前节点。取第一个有 now 的组，和 GroupPicker 的保守策略
        // 保持一致（这里只是展示，不需要它那么严格）。
        val current = groups.firstOrNull { it.now.isNotBlank() }?.now
        runCatching { provider.close() }
        if (ssidHash(context) == "未知") {
            if (note.isNotEmpty()) note.append("；")
            note.append("SSID 未采集（缺 ACCESS_WIFI_STATE 权限）")
        }
        return ConnectivityCheck(
            apiReachable = reachable,
            coreVersion = version ?: "未知",
            groupCount = groups.size,
            currentNode = current ?: "未知",
            note = note.toString().ifEmpty { "正常" }
        )
    }

    /**
     * debug.log 最后 50 行。
     *
     * 倒着读：文件可能已经几 MB（每次 dbg 都 append），整读进内存再取尾既慢又
     * 浪费。RandomAccessFile 从尾部按块回退，凑够 50 行就停。
     *
     * 每行都过一遍 [Sanitizer.sanitizeLogLine]。
     */
    private fun recentLogs(context: Context): List<String> {
        val file = File(context.getExternalFilesDir(null) ?: context.filesDir, "debug.log")
        if (!file.isFile) return emptyList()
        val lines = readTail(file, MAX_LOG_LINES)
        return lines.map { Sanitizer.sanitizeLogLine(it) }
    }

    /** 从文件尾部读最多 [maxLines] 行，按原顺序返回 */
    private fun readTail(file: File, maxLines: Int): List<String> {
        val out = ArrayDeque<String>()
        var buf = StringBuilder()
        RandomAccessFile(file, "r").use { raf ->
            var pos = raf.length()
            val chunk = ByteArray(4096)
            var done = false
            while (pos > 0 && !done) {
                val read = minOf(chunk.size.toLong(), pos).toInt()
                pos -= read
                raf.seek(pos)
                raf.readFully(chunk, 0, read)
                for (i in read - 1 downTo 0) {
                    val c = chunk[i].toInt().toChar()
                    if (c == '\n') {
                        if (buf.isNotEmpty()) {
                            out.addFirst(buf.toString())
                            buf = StringBuilder()
                            if (out.size >= maxLines) { done = true; break }
                        }
                    } else if (c != '\r') {
                        buf.append(c)
                    }
                }
            }
        }
        if (buf.isNotEmpty() && out.size < maxLines) out.addFirst(buf.toString())
        return out.toList()
    }

    private const val MAX_LOG_LINES = 50

    /* ========================================================================
     * 脱敏原语
     * ======================================================================== */

    /**
     * host 脱敏：剥掉 userinfo 后只分「内网 / 公网」两类，端口单独保留。
     *
     * 为什么不输出打码后的 host（比如 `192.168.1.x`）：诊断报告是要贴到公开
     * issue 里的，局域网地址 + 端口 + 时间戳足以让人在同网段里对上号；而
     * 「内网还是公网」这个信息对排查已经够用了（内网 = 需要同网段 / 端口转发，
     * 公网 = 可能是指纹/防火墙/运营商封端口）。原始值一个字都不出现。
     */
    fun maskHost(raw: String?): String {
        val v = raw?.trim().orEmpty()
        if (v.isEmpty()) return "未配置"
        // 用户可能把凭据拼在 host 里：`user:pass@1.2.3.4`。先剥掉 userinfo，
        // 否则密码会跟着 host 一起印到报告里。
        val noUser = if (v.contains('@')) v.substringAfterLast('@') else v
        val hostOnly = when {
            noUser.startsWith("[") -> noUser.substringBefore(']') + "]"
            else -> noUser.substringBefore(':')
        }
        if (isPrivateHost(hostOnly)) return "内网地址"
        return "公网地址"
    }

    /** RFC1918 + loopback + link-local + 常见本地域名 */
    private fun isPrivateHost(host: String): Boolean {
        val h = host.trim().trim('[', ']').lowercase(Locale.US)
        if (h.isEmpty()) return false
        if (h == "localhost" || h == "::1" || h == "0.0.0.0") return true
        if (h.endsWith(".local") || h.endsWith(".lan") || h.endsWith(".internal") ||
            h.endsWith(".home") || h.endsWith(".localdomain")
        ) return true
        // 纯 IPv4 字面量
        val m = IPV4.find(h)
        if (m != null && m.value == h) {
            val p = h.split('.')
            val a = p.getOrNull(0)?.toIntOrNull() ?: return false
            val b = p.getOrNull(1)?.toIntOrNull() ?: return false
            return a == 10 || a == 127 ||
                (a == 192 && b == 168) ||
                (a == 172 && b in 16..31) ||
                (a == 169 && b == 254)
        }
        // 其他 IPv6 字面量（含 fe80::/10、fc00::/7）
        if (h.contains(':')) return true
        // 主机名不带点：一般是局域网主机名（router / openwrt / nas）
        return !h.contains('.')
    }

    fun sha256Short(s: String): String {
        val d = MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8))
        return d.take(4).joinToString("") { "%02x".format(it) }
    }

    fun fmtTs(ms: Long, pattern: String): String =
        SimpleDateFormat(pattern, Locale.US).format(Date(ms))

    /* ========================================================================
     * Markdown
     * ======================================================================== */

    /** 报告正文。**这是唯一会变成公开文本的地方**，所有值必须已经脱敏。 */
    fun toMarkdown(r: Report): String {
        val sb = StringBuilder()
        sb.append("## OpenClash Panel 诊断报告\n\n")
        sb.append("**生成时间**：").append(r.generatedAt).append('\n')
        sb.append("**App**：").append(r.app.versionName)
            .append(" (").append(r.app.versionCode).append(") · ")
            .append(r.app.buildType).append('\n')
        sb.append("**包名**：").append(r.app.packageName)
            .append(" · **安装时间**：").append(r.app.installedAt).append('\n')
        sb.append("**设备**：").append(r.device.manufacturer).append(' ')
            .append(r.device.model).append(" · Android ")
            .append(r.device.androidVersion).append(" (SDK ").append(r.device.sdkInt).append(")\n")
        sb.append("**WebView**：").append(r.device.webViewVersion).append("\n\n")

        sb.append("### 网络\n")
        sb.append("- 已连接：").append(if (r.network.connected) "✅ 是" else "❌ 否").append('\n')
        sb.append("- 类型：").append(transportLabel(r.network.transport))
            .append(if (r.network.wifi) "（WiFi）" else "").append('\n')
        sb.append("- SSID：").append(r.network.ssidHash)
            .append(if (r.network.ssidHash == "未知") "" else "（哈希，非原文）").append('\n')
        sb.append("- 本机地址：").append(r.network.ipPrefix).append("\n\n")

        sb.append("### 配置\n")
        sb.append("- 路由器数量：").append(r.config.profileCount).append('\n')
        sb.append("- 当前激活：").append(r.config.activeName)
            .append("（").append(r.config.activeBackend).append("）\n")
        sb.append("- API 地址：").append(r.config.hostMasked)
            .append(':').append(r.config.port).append('\n')
        sb.append("- Dashboard Secret：").append(if (r.config.apiSecretSet) "已设置" else "未设置").append('\n')
        sb.append("- 收藏节点数：").append(r.config.favoriteCount).append('\n')
        sb.append("- SSH：").append(r.config.sshUser).append('@')
            .append(r.config.sshHostMasked).append(':').append(r.config.sshPort)
            .append(" · 密码").append(if (r.config.sshPasswordSet) "已设置" else "未设置").append("\n\n")

        sb.append("### 连通性\n")
        sb.append("- API 可达：").append(if (r.connectivity.apiReachable) "✅ 是" else "❌ 否").append('\n')
        sb.append("- mihomo 版本：").append(r.connectivity.coreVersion).append('\n')
        sb.append("- 策略组数量：").append(r.connectivity.groupCount).append('\n')
        sb.append("- 当前节点：").append(r.connectivity.currentNode).append('\n')
        sb.append("- 备注：").append(r.connectivity.note).append("\n\n")

        sb.append("### 近期日志（最后 ").append(r.recentLogs.size).append(" 行）\n")
        sb.append("```\n")
        if (r.recentLogs.isEmpty()) {
            sb.append("（无 debug.log，或当前不是 debug 包）\n")
        } else {
            r.recentLogs.forEach { sb.append(it).append('\n') }
        }
        sb.append("```\n\n")

        sb.append("### 自查清单\n")
        sb.append("- [ ] 报告中不含任何密钥\n")
        sb.append("- [ ] 报告中不含完整公网 IP\n")
        sb.append("- [ ] 报告中不含 SSID 原文\n")
        return sb.toString()
    }

    private fun transportLabel(t: String): String = when (t) {
        "wifi" -> "WiFi"
        "cellular" -> "移动网络"
        "ethernet" -> "以太网"
        "vpn" -> "VPN"
        else -> "未知"
    }

    private val IPV4 = Regex("""\b(\d{1,3})\.(\d{1,3})\.(\d{1,3})\.(\d{1,3})\b""")

    /* ========================================================================
     * 日志脱敏 —— 唯一处理「外部不可信文本」的地方
     *
     * 这段代码会被单独抽出来跑测试（见 /tmp/test-diag-sanitize.kt），所以：
     *   - 不依赖任何 Android API；
     *   - 所有函数都是纯函数（输入 -> 输出，无副作用）；
     *   - 用 SANITIZER-BEGIN / SANITIZER-END 注释标记边界，方便脚本截取。
     * ======================================================================== */

    /**
     * 日志 / 任意文本脱敏。
     *
     * 设计原则：**宁可多遮，不可漏遮。** 误遮一条日志的代价是排查少一个细节；
     * 漏遮一条密钥的代价是永久公开泄漏。所以下面每条规则都偏激进。
     *
     * 四条泄漏路径各管一段。**顺序有影响**，实测踩过一次（见 [BEARER] 的注释）：
     *   1. [PRIVATE_KEY]  —— PEM 私钥块（ssh 私钥、mihomo 证书）
     *   2. [BEARER]       —— `Authorization: Bearer xxx`（必须早于 KEY_VALUE）
     *   3. [KEY_VALUE]    —— `secret=xxx` / `password: xxx` / `"token":"xxx"` 这类赋值
     *   4. [URL_TOKEN]    —— `?token=xxx`（mihomo WS 订阅链接的形状）
     *   5. [BASIC_AUTH]   —— `http://user:pass@host`
     *   6. [CLI_SECRET]   —— `sshpass -p xxx` / `-password xxx`（adb shell 排查）
     *   7. [IPV4_MASK]    —— 顺手压掉完整 IP（最后做，避免破坏前面规则的匹配）
     */
    // === SANITIZER-BEGIN ===
    object Sanitizer {

        const val MASK = "***"

        /** 私钥块：BEGIN ... END 之间整段替换 */
        private val PRIVATE_KEY = Regex(
            """-----BEGIN [A-Z0-9 ]*PRIVATE KEY-----[\s\S]*?-----END [A-Z0-9 ]*PRIVATE KEY-----"""
        )

        /** `Authorization: Bearer <token>`；Bearer 后面那段是凭据本体 */
        private val BEARER = Regex(
            """(?i)\b(bearer)\s+([A-Za-z0-9._~+/=-]{6,})"""
        )

        /**
         * key=value / key: value 赋值。
         *
         * 几个细节：
         * - 前面用 `(?<![A-Za-z0-9_])` 而不是 `\b`：`apiSecret=xxx` 里的
         *   `Secret` 前面是字母，`\b` 在那里不成立，会把 `apiSecret=9l70ZO9R`
         *   匹配成「Secret=9l70ZO9R」——能遮，但留下的 `api` 前缀和位置容易让人
         *   误以为只遮了一半。负向断言保证从 key 的词首开始。
         * - key 里允许 `.` / `-` / `_`，覆盖 `api-secret`、`ssh.password`、
         *   `mihomo.secret` 这些写法。
         * - 值允许带引号（JSON 形态），但不允许跨空格：日志里 `key=value 其他字段`
         *   很常见，跨空格会把后面的正常字段一起吃掉。
         * - key 集合里**不含 `auth` / `authorization`**：这两个词经常当「动作」
         *   出现在日志里（`authorization ok=true`），把 `ok=true` 遮掉是误伤。
         *   `Authorization: Bearer xxx` 那条凭据走 [BEARER]，它在 sanitize()
         *   里排在 KEY_VALUE **之前** —— 顺序反了就会被 KEY_VALUE 先吃掉
         *   `Bearer` 这个词、留下真正的 token 明文（测试里真抓到过）。
         */
        // 用普通字符串而不是 raw string：正则里要匹配裸双引号，
        // 在三引号字面量里会提前终止字符串，编译器只报 Missing '}'。
        private val KEY_VALUE = Regex(
            "(?<![A-Za-z0-9_])([A-Za-z0-9_.-]*(?:secret|password|passwd|passphrase|token|apikey|api_key|api-key|access_key|accesskey|private_key|privatekey|credential)[A-Za-z0-9_.-]*)" +
                "(\\s*[=:]\\s*)(\"[^\"]*\"|'[^']*'|[^\\s,;&)\\]}]+)",
            RegexOption.IGNORE_CASE
        )

        /**
         * URL 里的 token。
         *
         * 这条必须排在 [KEY_VALUE] 之后：`?token=abc` 也会被 KEY_VALUE 命中，
         * 但 KEY_VALUE 的 `[^\s,;&)\]}]+` 会把 `&level=info` 一起吃进去
         * （`&` 在排除集里，所以不会 —— 那是故意的）。留着这条是为了兜住
         * KEY_VALUE 因前缀字符判断失败而漏掉的形状，以及 `%22` 这类编码形态。
         *
         * 用普通字符串 + 转义写，不用 raw string：正则里本来就有 \s 这类转义，
         * 混着写容易错。raw string 不处理 \xNN 转义（\x22 会变成字面的
         * 「反斜杠 x 2 2」），正则语义直接错掉（本项目实测踩过）。
         */
        private val URL_TOKEN = Regex(
            """(?i)([?&;](?:token|access_token|api_secret|apikey|api_key|secret|password)=)([^&"'\s#]+)"""
        )

        // http://user:pass@host 形态：把密码换成掩码，保留协议和主机。
        // 注释里不能出现「星号紧跟斜杠」—— 那会提前闭合块注释，而编译器只报
        // 一个「Unclosed comment」/「Missing '}'」，极难定位（本项目实测踩过）。
        private val BASIC_AUTH = Regex(
            """([a-zA-Z][a-zA-Z0-9+.\-]*://[^/\s:@]+:)([^/\s@]+)(@)"""
        )

        /**
         * 命令行里的凭据。
         *
         * `sshpass -p lb199811. ssh root@...` 是最典型的形状：adb shell 排查时
         * 用户会把整条命令贴进日志/报告。`-p` 后面跟的就是密码本体。
         *
         * 横线数量不能写死成 `--`：mihomo / curl / ssh 这类工具的参数既有
         * `-password` 也有 `--password`，实测单横线漏过一次。
         * 这里用 `-{1,2}` 把两种形态一起收，`-pw` / `-pass` 这类缩写也一并覆盖。
         */
        private val CLI_SECRET = Regex(
            "(?i)(\\bsshpass\\s+-p\\s+|-{1,2}(?:password|passwd|pass|pw|secret|token)[=\\s]+)(\"[^\"\\s]*\"|'[^'\\s]*'|[^\\s;\"']+)"
        )

        /** 完整 IPv4 -> 前两段保留，后两段打码 */
        private val IPV4_MASK = Regex("""\b(\d{1,3})\.(\d{1,3})\.\d{1,3}\.\d{1,3}\b""")

        /** 一行日志脱敏 */
        fun sanitizeLogLine(line: String): String = sanitize(line)

        /**
         * 通用文本脱敏。入口收敛到一个函数，四条路径串起来跑，
         * 调用方（日志、host、未来的导出）不用再各自记顺序。
         */
        fun sanitize(text: String): String {
            if (text.isEmpty()) return text
            var s = text
            s = PRIVATE_KEY.replace(s) { "[已过滤:私钥]" }
            // BEARER 必须在 KEY_VALUE 之前：否则 `Authorization: Bearer xxx`
            // 会先被 KEY_VALUE 命中 `Authorization: Bearer`，把 Bearer 换成 ***
            // 而把真正的 token 留在后面（实测泄漏过）。
            s = BEARER.replace(s) { m -> m.groupValues[1] + " " + MASK }
            s = KEY_VALUE.replace(s) { m -> m.groupValues[1] + m.groupValues[2] + MASK }
            s = URL_TOKEN.replace(s) { m -> m.groupValues[1] + MASK }
            s = BASIC_AUTH.replace(s) { m -> m.groupValues[1] + MASK + m.groupValues[3] }
            s = CLI_SECRET.replace(s) { m -> m.groupValues[1] + MASK }
            s = maskIp(s)
            return s
        }

        /** IPv4 只留前两段：`192.168.1.23` -> `192.168.x.x` */
        fun maskIp(text: String): String = IPV4_MASK.replace(text) { m ->
            m.groupValues[1] + "." + m.groupValues[2] + ".x.x"
        }

        /**
         * IPv6 只留前两组：`2408:8207:1970:1::5` -> `2408:8207:x:x:x:x:x:x`。
         *
         * 为什么单独写一个：`maskIp` 的正则只认 IPv4 字面量，拿它处理 IPv6 会
         * **原样返回** —— 也就是完整地址直接进报告。蜂窝网络下本机常常只有
         * IPv6 地址，这条路径是真会走到的。
         *
         * 顺带处理 Android 的 zone id（`fe80::1%wlan0`）：`%` 后面的接口名
         * 属于本机信息，一并丢掉。
         */
        fun maskIp6(text: String): String {
            val raw = text.substringBefore('%').trim()
            if (raw.isEmpty()) return "未知"
            // `::` 是压缩写法，直接 split 会得出「组数不够」的错误结论，
            // 必须先把中间补成 0 组，才能保证输出稳定是 8 组。
            val halves = raw.split("::")
            val groups: List<String> = if (halves.size == 2) {
                val left = halves[0].split(':').filter { it.isNotEmpty() }
                val right = halves[1].split(':').filter { it.isNotEmpty() }
                val fill = (8 - left.size - right.size).coerceAtLeast(0)
                left + List(fill) { "0" } + right
            } else {
                raw.split(':').filter { it.isNotEmpty() }
            }
            if (groups.size <= 2) return groups.joinToString(":") { it.ifEmpty { "0" } }
            val head = groups.take(2).joinToString(":") { it.ifEmpty { "0" } }
            val tail = List(groups.size - 2) { "x" }.joinToString(":")
            return "$head:$tail"
        }
    }
    // === SANITIZER-END ===
}
