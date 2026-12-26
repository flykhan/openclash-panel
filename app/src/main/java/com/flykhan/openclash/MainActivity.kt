package com.flykhan.openclash

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.JsResult
import android.webkit.WebChromeClient
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.view.WindowCompat
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewAssetLoader
import com.flykhan.openclash.SecureStore
import com.flykhan.openclash.core.AppConfigStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

class MainActivity : AppCompatActivity() {

    private lateinit var webView: WebView
    private lateinit var assetLoader: WebViewAssetLoader
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    @SuppressLint("SetJavaScriptEnabled")
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 状态栏透明，让前端页面背景透上来（CSS 里已有 padding-top: 30px 兜底，
        // 加上 DecorFitsSystemWindows=false 后 WebView 会画到状态栏下面）。
        // 导航栏保持原样，避免底部安全区算错。
        WindowCompat.setDecorFitsSystemWindows(window, false)
        window.statusBarColor = Color.TRANSPARENT
        // 关掉系统给状态栏自动加的半透明对比度遮罩，否则取色结果会被冲淡
        if (Build.VERSION.SDK_INT >= 29) {
            window.isStatusBarContrastEnforced = false
        }

        requestNotificationPermission()

        // 调试用：允许 chrome://inspect 附加
        WebView.setWebContentsDebuggingEnabled(true)

        assetLoader = WebViewAssetLoader.Builder()
            .addPathHandler("/assets/", WebViewAssetLoader.AssetsPathHandler(this))
            .build()

        webView = WebView(this).apply {
            settings.javaScriptEnabled = true
            settings.domStorageEnabled = true
            settings.mixedContentMode = WebSettings.MIXED_CONTENT_ALWAYS_ALLOW
            webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView,
                    request: WebResourceRequest
                ): WebResourceResponse? = assetLoader.shouldInterceptRequest(request.url)

                // 调试通道：adb shell am start ... --es js "window.__ocNav('proxy')"
                // 小米等 ROM 禁用了 input tap 注入，只能靠这个驱动页面测试
                override fun onPageFinished(view: WebView, url: String) {
                    super.onPageFinished(view, url)
                    // 页面加载完才能改 CSS 变量，所以取色注入放在这里
                    injectThemeColors()
                    // 调试注入只执行一次：执行完立刻清掉 extra，
                    // 否则页面 reload 后会再次触发 onPageFinished，造成死循环
                    val rawJs = intent?.getStringExtra("js")
                    val b64 = intent?.getStringExtra("js_b64")
                    if (rawJs != null || b64 != null) {
                        intent?.removeExtra("js")
                        intent?.removeExtra("js_b64")
                        val js = rawJs ?: try {
                            String(android.util.Base64.decode(b64!!, android.util.Base64.NO_WRAP), Charsets.UTF_8)
                        } catch (e: Exception) {
                            null
                        }
                        if (js != null) {
                            view.post { view.evaluateJavascript(js, null) }
                        }
                    }
                }
            }
            dbg("onCreate view=" + intent?.getStringExtra("view"))
        // 支持 adb shell am start ... --es view proxy 指定初始页面（调试用）
            val forcedView = intent?.getStringExtra("view")
            val baseUrl = "https://appassets.androidplatform.net/assets/web/index.html"
            loadUrl(if (forcedView.isNullOrEmpty()) baseUrl else "$baseUrl?view=$forcedView")
        }

        setupChromeClient()
        setupBridge()

        // 从 Keystore 加密存储里读配置，注入给前端（替代 localStorage 明文）
        loadSecureConfig()

        setContentView(webView)
    }

    /**
     * JS ↔ 原生桥。
     *
     * 不用 addWebMessageListener：实测它的 JavaScriptReplyProxy.postMessage 在
     * 部分 ROM 的 WebView 上回调不到前端（消息发出去了但页面收不到）。
     * 改用 addJavascriptInterface + evaluateJavascript 手动回调，路径更直白。
     */
    /** Android 13+ 需要运行时申请通知权限，否则前台服务的通知不显示 */
    private fun requestNotificationPermission() {
        if (Build.VERSION.SDK_INT < 33) return
        if (checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1001)
    }

    /**
     * 把原生主题色（Android 12+ 由 DynamicColors 换成系统取色）同步给 WebView 里的 CSS。
     *
     * 为什么需要：DynamicColors 只作用于原生 View/状态栏，WebView 里的页面是纯 CSS，
     * 不知道系统取色结果，所以这里读主题属性后覆盖 style.css 里的 :root 变量。
     *
     * 降级策略：API < 31 只有 Material3 内置色板（浅色偏白），而前端 style.css 是深色底
     * （--bg #0a0a0f），照搬会让页面变成白底浅字直接不可读。所以低版本只同步强调色
     * --accent，其余变量保留 CSS 里的深色兜底值。
     */
    private fun injectThemeColors() {
        if (!::webView.isInitialized) return
        val a = obtainStyledAttributes(
            intArrayOf(
                com.google.android.material.R.attr.colorPrimary,
                com.google.android.material.R.attr.colorSurface,
                com.google.android.material.R.attr.colorOnSurface,
                android.R.attr.colorBackground
            )
        )
        try {
            val primary = a.getColor(0, 0xFF6366F1.toInt())
            val js = buildString {
                append("document.documentElement.style.setProperty('--accent','#")
                append(cssHex(primary))
                append("');")
                if (Build.VERSION.SDK_INT >= 31) {
                    append("document.documentElement.style.setProperty('--card','#")
                    append(cssHex(a.getColor(1, 0xFF15151D.toInt())))
                    append("');")
                    append("document.documentElement.style.setProperty('--bg','#")
                    append(cssHex(a.getColor(3, 0xFF0F0F17.toInt())))
                    append("');")
                    append("document.documentElement.style.setProperty('--text','#")
                    append(cssHex(a.getColor(2, 0xFFE6E6F0.toInt())))
                    append("');")
                }
            }
            webView.evaluateJavascript(js, null)
        } finally {
            a.recycle()
        }
    }

    /** ARGB int -> #rrggbb（丢掉 alpha，CSS 变量用不到） */
    private fun cssHex(argb: Int): String = String.format("%06x", argb and 0xFFFFFF)

    private fun loadSecureConfig() {
        lifecycleScope.launch(Dispatchers.IO) {
            // 首次启动：把旧版单配置迁移成一台路由器
            runCatching { AppConfigStore.migrateLegacy(this@MainActivity) }
            val cfg = AppConfigStore.load(this@MainActivity)
            if (!AppConfigStore.isUsable(cfg)) return@launch
            val json = JSONObject()
                .put("host", cfg.host)
                .put("port", cfg.port)
                .put("secret", cfg.apiSecret)
                .put("sshUser", cfg.sshUser)
                .put("sshPort", cfg.sshPort)
                .put("sshPassword", cfg.sshPassword)
                .toString()
            withContext(Dispatchers.Main) {
                webView.evaluateJavascript(
                    "window.__ocInitConfig && window.__ocInitConfig($json)",
                    null
                )
            }
        }
    }

    /**
     * WebView 的对话框接管。
     *
     * 不设 WebChromeClient 时，`confirm()` 会立刻返回 false 而且根本不弹框 ——
     * 表现就是「点了删除没反应」。这里用原生 AlertDialog 接管。
     */
    @SuppressLint("SetJavaScriptEnabled")
    private fun setupChromeClient() {
        webView.webChromeClient = object : WebChromeClient() {
            override fun onJsConfirm(
                view: WebView,
                url: String,
                message: String,
                result: JsResult
            ): Boolean {
                AlertDialog.Builder(this@MainActivity)
                    .setMessage(message)
                    .setPositiveButton("确定") { _, _ -> result.confirm() }
                    .setNegativeButton("取消") { _, _ -> result.cancel() }
                    .setOnCancelListener { result.cancel() }
                    .show()
                return true
            }

            override fun onJsAlert(
                view: WebView,
                url: String,
                message: String,
                result: JsResult
            ): Boolean {
                AlertDialog.Builder(this@MainActivity)
                    .setMessage(message)
                    .setPositiveButton("知道了") { _, _ -> result.confirm() }
                    .setOnCancelListener { result.cancel() }
                    .show()
                return true
            }
        }
    }

    @SuppressLint("JavascriptInterface")
    private fun setupBridge() {
        webView.addJavascriptInterface(object {
            @JavascriptInterface
            fun ssh(payload: String) {
                executor.execute {
                    val reply = try {
                        handle(JSONObject(payload))
                    } catch (e: Exception) {
                        JSONObject().put("ok", false).put("error", e.message ?: e.toString())
                    }
                    val json = reply.toString()
                    mainHandler.post {
                        webView.evaluateJavascript(
                            "window.__ocSshReply && window.__ocSshReply($json)",
                            null
                        )
                    }
                }
            }

            // 前端保存配置 → 写进 Keystore 加密存储
            @JavascriptInterface
            fun saveConfig(json: String) {
                executor.execute {
                    try {
                        val o = JSONObject(json)
                        val cfg = com.flykhan.openclash.SecureStore.AppConfig(
                            host = o.optString("host"),
                            port = o.optString("port", "9090"),
                            apiSecret = o.optString("secret"),
                            sshUser = o.optString("sshUser", "root"),
                            sshPort = o.optString("sshPort", "22"),
                            sshPassword = o.optString("sshPassword")
                        )
                        kotlinx.coroutines.runBlocking {
                            AppConfigStore.save(this@MainActivity, cfg)
                        }
                        dbg("config saved: host=" + cfg.host)
                    } catch (e: Exception) {
                        dbg("saveConfig failed: " + e)
                    }
                }
            }

            /**
             * 统一桥接入口：前端一个 call(cmd, payload) 打进来，
             * 原生在 IO 线程跑完再用 __ocBridgeReply 回调。
             * 避免 addJavascriptInterface 同步阻塞主线程。
             */
            @JavascriptInterface
            fun call(payload: String) {
                executor.execute {
                    val result = try {
                        kotlinx.coroutines.runBlocking { handleBridgeCall(JSONObject(payload)) }
                    } catch (e: Exception) {
                        JSONObject().put("ok", false).put("error", e.message ?: e.toString())
                    }
                    dbg("bridge " + JSONObject(payload).optString("cmd") + " -> " + result.toString().take(300))
                    val json = result.toString()
                    mainHandler.post {
                        webView.evaluateJavascript("window.__ocBridgeReply && window.__ocBridgeReply($json)", null)
                    }
                }
            }

            @JavascriptInterface
            fun startMonitor() {
                try {
                    val i = android.content.Intent(this@MainActivity, com.flykhan.openclash.notify.NodeMonitorService::class.java)
                    if (android.os.Build.VERSION.SDK_INT >= 26) {
                        startForegroundService(i)
                    } else {
                        startService(i)
                    }
                    dbg("monitor started")
                } catch (e: Exception) {
                    dbg("startMonitor failed: " + e)
                }
            }

            @JavascriptInterface
            fun stopMonitor() {
                try {
                    stopService(android.content.Intent(this@MainActivity, com.flykhan.openclash.notify.NodeMonitorService::class.java))
                    dbg("monitor stopped")
                } catch (e: Exception) {
                    dbg("stopMonitor failed: " + e)
                }
            }

            @JavascriptInterface
            fun clearConfig() {
                executor.execute {
                    try {
                        kotlinx.coroutines.runBlocking {
                            AppConfigStore.clear(this@MainActivity)
                        }
                        dbg("config cleared")
                    } catch (e: Exception) {
                        dbg("clearConfig failed: " + e)
                    }
                }
            }
        }, "OCBridge")
    }

    private fun handle(req: JSONObject): JSONObject {
        // 信封 id 用保留字段 __ocId（payload 里的业务 id 会覆盖它）；旧前端回退读 id
        val id = req.optString("__ocId").ifEmpty { req.optString("id") }
        return when (req.optString("cmd")) {
            "ssh" -> {
                val r = SshRunner.exec(
                    host = req.getString("host"),
                    port = req.optInt("port", 22),
                    user = req.optString("user", "root"),
                    password = req.getString("password"),
                    command = req.getString("command"),
                    timeoutMs = req.optInt("timeout", 30000)
                )
                JSONObject()
                    .put("id", id)
                    .put("ok", true)
                    .put("code", r.code)
                    .put("out", r.out)
                    .put("err", r.err)
            }
            else -> JSONObject().put("id", id).put("ok", false).put("error", "unknown cmd")
        }
    }

    /** 多路由器 + 收藏的桥接处理 */
    private suspend fun handleBridgeCall(req: JSONObject): JSONObject {
        // 信封 id 用保留字段 __ocId（payload 里的业务 id 会覆盖它）；旧前端回退读 id
        val id = req.optString("__ocId").ifEmpty { req.optString("id") }
        val cmd = req.optString("cmd")
        fun ok(extra: JSONObject = JSONObject()) =
            JSONObject().put("id", id).put("ok", true).also { base ->
                extra.keys().forEach { k -> base.put(k, extra.get(k)) }
            }

        // 后端不可用时明确报错，而不是回一个「真的 0 条」的空数据 —— 
        // 否则前端分不清「没配路由器」和「路由器返回空列表」
        fun unavailable(): JSONObject =
            JSONObject().put("id", id).put("ok", false)
                .put("error", "未配置路由器或该后端不可用")

        return when (cmd) {
            "listProfiles" -> {
                val arr = org.json.JSONArray()
                AppConfigStore.listProfiles(this).forEach { arr.put(profileToJson(it)) }
                val activeId = AppConfigStore.activeProfile(this)?.id ?: ""
                ok(JSONObject().put("profiles", arr).put("activeId", activeId))
            }
            "saveProfile" -> {
                val o = req.optJSONObject("profile") ?: JSONObject()
                val p = SecureStore.RouterProfile(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    host = o.optString("host"),
                    port = o.optString("port", "9090"),
                    apiSecret = o.optString("apiSecret"),
                    sshUser = o.optString("sshUser", "root"),
                    sshPassword = o.optString("sshPassword"),
                    sshPort = o.optString("sshPort", "22"),
                    backend = o.optString("backend", "mihomo"),
                    favorites = o.optJSONArray("favorites")?.let { a ->
                        (0 until a.length()).map { a.optString(it) }
                    } ?: emptyList()
                )
                val saved = AppConfigStore.saveProfile(this, p)
                ok(JSONObject().put("profile", profileToJson(saved)))
            }
            "deleteProfile" -> {
                AppConfigStore.deleteProfile(this, req.optString("id"))
                ok()
            }
            "setActive" -> {
                AppConfigStore.setActive(this, req.optString("id"))
                ok()
            }
            "toggleFavorite" -> {
                val p = AppConfigStore.toggleFavorite(this, req.optString("profileId"), req.optString("node"))
                if (p == null) JSONObject().put("id", id).put("ok", false).put("error", "profile not found")
                else ok(JSONObject().put("profile", profileToJson(p)))
            }
            "setFavorites" -> {
                val nodes = req.optJSONArray("nodes")?.let { a ->
                    (0 until a.length()).map { a.optString(it) }
                } ?: emptyList()
                val p = AppConfigStore.setFavorites(this, req.optString("profileId"), nodes)
                if (p == null) JSONObject().put("id", id).put("ok", false).put("error", "profile not found")
                else ok(JSONObject().put("profile", profileToJson(p)))
            }
            /* ---------- Provider 抽象（多后端） ---------- */

            "providerCapabilities" -> {
                val p = AppConfigStore.providerForActive(this)
                if (p == null) unavailable()
                else ok(JSONObject().put("available", true)
                    .put("backend", p.backend.id)
                    .put("capabilities", JSONObject()
                        .put("groups", p.capabilities.groups)
                        .put("switchNode", p.capabilities.switchNode)
                        .put("delay", p.capabilities.delay)
                        .put("connections", p.capabilities.connections)
                        .put("rules", p.capabilities.rules)
                        .put("traffic", p.capabilities.traffic)
                        .put("logs", p.capabilities.logs)
                        .put("closeConnections", p.capabilities.closeConnections)))
            }
            "providerVersion" -> {
                val p = AppConfigStore.providerForActive(this)
                if (p == null) unavailable()
                else {
                    val v = p.version()
                    p.close()
                    ok(JSONObject().put("version", v ?: ""))
                }
            }
            "providerGroups" -> {
                val p = AppConfigStore.providerForActive(this)
                if (p == null) unavailable()
                else {
                    val gs = p.groups()
                    p.close()
                    val arr = org.json.JSONArray()
                    gs.forEach {
                        arr.put(JSONObject().put("name", it.name).put("type", it.type)
                            .put("now", it.now).put("all", org.json.JSONArray(it.all)))
                    }
                    ok(JSONObject().put("groups", arr))
                }
            }
            "providerSwitch" -> {
                val p = AppConfigStore.providerForActive(this)
                if (p == null) unavailable()
                else {
                    val done = p.switchNode(req.optString("group"), req.optString("node"))
                    p.close()
                    ok(JSONObject().put("switched", done))
                }
            }
            "providerDelay" -> {
                val p = AppConfigStore.providerForActive(this)
                if (p == null) unavailable()
                else {
                    val d = p.delay(req.optString("node"), req.optInt("timeoutMs", 5000))
                    p.close()
                    if (d == null) {
                        ok(JSONObject().put("delay", JSONObject.NULL)
                            .put("message", "超时或请求失败"))
                    } else {
                        ok(JSONObject().put("delay", d))
                    }
                }
            }
            "providerConnections" -> {
                val p = AppConfigStore.providerForActive(this)
                if (p == null) unavailable()
                else {
                    // 优先走 snapshot：一次请求同时拿到连接列表和累计总量，
                    // 否则状态页的「本机累计上传/下载」会是 0
                    val snap = (p as? com.flykhan.openclash.core.ConnectionSnapshotProvider)
                        ?.connectionSnapshot()
                    val cs = snap?.connections ?: p.connections()
                    p.close()
                    val arr = org.json.JSONArray()
                    cs.forEach {
                        arr.put(JSONObject().put("id", it.id).put("host", it.host)
                            .put("destinationIP", it.destinationIP)
                            .put("destinationPort", it.destinationPort)
                            .put("network", it.network).put("type", it.type)
                            .put("rule", it.rule).put("rulePayload", it.rulePayload)
                            .put("chains", org.json.JSONArray(it.chains))
                            .put("upload", it.upload).put("download", it.download)
                            .put("start", it.start))
                    }
                    ok(JSONObject().put("connections", arr)
                        .put("downloadTotal", snap?.downloadTotal ?: 0L)
                        .put("uploadTotal", snap?.uploadTotal ?: 0L))
                }
            }
            "providerRules" -> {
                val p = AppConfigStore.providerForActive(this)
                if (p == null) unavailable()
                else {
                    val rs = p.rules()
                    p.close()
                    val arr = org.json.JSONArray()
                    rs.forEach {
                        arr.put(JSONObject().put("type", it.type).put("payload", it.payload)
                            .put("proxy", it.proxy))
                    }
                    ok(JSONObject().put("rules", arr))
                }
            }
            "providerCloseOne" -> {
                val p = AppConfigStore.providerForActive(this)
                if (p == null) unavailable()
                else {
                    val done = p.closeConnection(req.optString("id"))
                    p.close()
                    ok(JSONObject().put("closed", done))
                }
            }
            "providerCloseAll" -> {
                val p = AppConfigStore.providerForActive(this)
                if (p == null) unavailable()
                else {
                    val done = p.closeAllConnections()
                    p.close()
                    ok(JSONObject().put("closed", done))
                }
            }
            "historyByNode" -> {
                val routerId = req.optString("routerId").ifEmpty {
                    AppConfigStore.activeProfile(this)?.id ?: ""
                }
                val items = com.flykhan.openclash.history.HistoryQueriesFor.byNode(
                    this, routerId, req.optLong("since"), req.optLong("until")
                )
                val arr = org.json.JSONArray()
                items.forEach {
                    arr.put(JSONObject().put("node", it.node).put("upload", it.upload)
                        .put("download", it.download).put("samples", it.samples))
                }
                ok(JSONObject().put("items", arr).put("count", items.size))
            }
            "historyByHost" -> {
                val routerId = req.optString("routerId").ifEmpty {
                    AppConfigStore.activeProfile(this)?.id ?: ""
                }
                val items = com.flykhan.openclash.history.HistoryQueriesFor.byHost(
                    this, routerId, req.optLong("since"), req.optLong("until"), req.optInt("limit", 20)
                )
                val arr = org.json.JSONArray()
                items.forEach {
                    arr.put(JSONObject().put("host", it.host).put("upload", it.upload)
                        .put("download", it.download).put("samples", it.samples))
                }
                ok(JSONObject().put("items", arr).put("count", items.size))
            }
            "historyByDay" -> {
                val routerId = req.optString("routerId").ifEmpty {
                    AppConfigStore.activeProfile(this)?.id ?: ""
                }
                val items = com.flykhan.openclash.history.HistoryQueriesFor.byDay(
                    this, routerId, req.optInt("days", 7)
                )
                val arr = org.json.JSONArray()
                items.forEach {
                    arr.put(JSONObject().put("dayStart", it.dayStart).put("upload", it.upload)
                        .put("download", it.download))
                }
                ok(JSONObject().put("items", arr).put("count", items.size))
            }
            "historySample" -> {
                val r = com.flykhan.openclash.history.HistoryRecorder(this).sample()
                ok(JSONObject()
                    .put("newConnections", r.newConnections)
                    .put("updatedConnections", r.updatedConnections)
                    .put("totalUploadDelta", r.totalUploadDelta)
                    .put("totalDownloadDelta", r.totalDownloadDelta)
                    .put("dropped", r.dropped))
            }
            "historyInfo" -> {
                val recorder = com.flykhan.openclash.history.HistoryRecorder(this)
                val earliest = com.flykhan.openclash.history.HistoryQueriesFor.earliestSample(this)
                val latest = com.flykhan.openclash.history.HistoryQueriesFor.latestSample(this)
                ok(JSONObject()
                    .put("sizeBytes", recorder.sizeBytes())
                    .put("rowCount", recorder.sampleCount())
                    .put("earliestSample", earliest ?: 0L)
                    .put("latestSample", latest ?: 0L))
            }
            "migrateLegacy" -> {
                AppConfigStore.migrateLegacy(this)
                ok()
            }
            else -> JSONObject().put("id", id).put("ok", false).put("error", "unknown cmd: $cmd")
        }
    }

    private fun profileToJson(p: SecureStore.RouterProfile): JSONObject =
        JSONObject()
            .put("id", p.id)
            .put("name", p.name)
            .put("host", p.host)
            .put("port", p.port)
            .put("apiSecret", p.apiSecret)
            .put("sshUser", p.sshUser)
            .put("sshPort", p.sshPort)
            .put("sshPassword", p.sshPassword)
            .put("backend", p.backend)
            .put("favorites", org.json.JSONArray(p.favorites))
            .put("displayName", p.displayName())

    private fun dbg(msg: String) {
        try {
            File(getExternalFilesDir(null), "debug.log").appendText("${System.currentTimeMillis()} $msg\n")
        } catch (_: Throwable) {}
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
    }
}
