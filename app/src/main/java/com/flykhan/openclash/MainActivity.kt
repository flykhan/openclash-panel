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
import com.flykhan.openclash.core.ConfigCipher
import com.flykhan.openclash.widget.WidgetRefresher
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

    /** 导入文件的大小上限：正常导出文件只有几 KB，超过这个数当它不是配置 */
    private val MAX_IMPORT_BYTES = 2L * 1024 * 1024

    /** 允许通过 `--es view` 强制的页面，和 web/app.js 的 PAGES 对齐 */
    private val VIEW_KEYS = setOf("proxy", "sub", "net", "history", "settings")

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
                    // 配置注入必须补这一次。onCreate 里那次 evaluateJavascript 经常
                    // 赶在 app.js 定义 window.__ocInitConfig 之前执行 —— 脚本打在还没
                    // 就绪的文档（about:blank）上会被直接丢弃。真机实测：onCreate 注入
                    // 后 5 秒，前端 cfg 仍是 null，也就是说 v1.1 起「从 Keystore 恢复
                    // 配置」从来没真正生效过。onPageFinished 时 app.js 已经跑完，这次
                    // 才真的到得了前端。JS 侧按 host|port 去重，重复调用无害。
                    loadSecureConfig()
                    // 调试注入。抽成 [handleDebugIntent] 是因为 onNewIntent 也要用同一份逻辑
                    handleDebugIntent(intent)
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
     * Activity 已经存在时新 Intent 会走到这里，而不是重新走 [onCreate]。
     *
     * 为什么必须有：调试注入（`--es js` / `--es js_b64` / `--es view`）原来只在
     * [onPageFinished] 里读一次 Intent。一旦 `am start` 被投递到已存在的实例，
     * 就没有代码去读这些 extra —— 命令正常退出、日志里也没有异常，看起来就像
     * 「脚本写错了」或「页面不响应」，实测排查时极易误判成假故障。
     *
     * 注意这里页面早就加载完了（[onPageFinished] 已经跑过），所以直接
     * evaluateJavascript 即可，不需要再等一次页面加载。
     */
    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        // 让 getIntent() 拿到最新这份：handleDebugIntent 会从里面摘掉用过的 extra
        setIntent(intent)

        // 调试用的初始页面：Activity 复用时也得能切页（等价于 onCreate 里拼 ?view=）
        val forcedView = intent.getStringExtra("view")
        if (!forcedView.isNullOrEmpty() && VIEW_KEYS.contains(forcedView)) {
            webView.post {
                webView.evaluateJavascript("window.__ocNav && window.__ocNav('$forcedView')", null)
            }
        }

        handleDebugIntent(intent)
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
        // Material 的 R.attr 里没有 colorPrimary（它由 Theme.AppCompat 链上的
        // 框架属性承接），必须取 android.R.attr.colorPrimary
        val a = obtainStyledAttributes(intArrayOf(android.R.attr.colorPrimary))
        try {
            val primary = a.getColor(0, 0xFF6366F1.toInt())
            // 只注入强调色。--bg/--card/--text 保持 CSS 里的深色值，不要跟系统主题走：
            // 前端是硬深色设计，而系统主题是浅色时 colorSurface ≈ #FFFBFE，
            // 注进去会变成「白底 + 深色 header」的不可读状态（真机验证过）。
            // 要跟随系统深浅色得整体重做 CSS 变量体系，不在本次范围。
            val js = "document.documentElement.style.setProperty('--accent','#" +
                cssHex(primary) + "');"
            webView.evaluateJavascript(js, null)
        } finally {
            a.recycle()
        }
    }

    /** ARGB int -> #rrggbb（丢掉 alpha，CSS 变量用不到） */
    private fun cssHex(argb: Int): String = String.format("%06x", argb and 0xFFFFFF)

    /**
     * 执行 adb 注入的调试 JS：`am start ... --es js "..."` / `--es js_b64 "<base64>"`。
     *
     * 两个调用点：
     *  - [onPageFinished]：页面刚加载完。onCreate 里那次 evaluateJavascript 经常
     *    赶在 app.js 定义 `window.__ocInitConfig` 之前执行，脚本打在还没就绪的
     *    文档（about:blank）上会被直接丢弃，所以调试注入也必须等这一拍。
     *  - [onNewIntent]：Activity 已存在时 `am start` 不会重新走 onCreate，
     *    页面早就加载完了，这里直接执行。
     *
     * 执行完立刻把 extra 摘掉：否则页面下次 reload 触发 onPageFinished 时会再执行
     * 一遍（一次性调试脚本重复执行很难排查）。摘的是当前 Intent，所以
     * [onNewIntent] 里必须先 `setIntent(intent)`。
     */
    private fun handleDebugIntent(intent: android.content.Intent?) {
        if (intent == null) return
        val rawJs = intent.getStringExtra("js")
        val b64 = intent.getStringExtra("js_b64")
        if (rawJs == null && b64 == null) return
        intent.removeExtra("js")
        intent.removeExtra("js_b64")
        val js = rawJs ?: try {
            String(android.util.Base64.decode(b64!!, android.util.Base64.NO_WRAP), Charsets.UTF_8)
        } catch (e: Exception) {
            dbg("js_b64 解码失败: " + e)
            null
        }
        if (js == null) return
        webView.post { webView.evaluateJavascript(js, null) }
    }

    private fun loadSecureConfig() {
        lifecycleScope.launch(Dispatchers.IO) {
            // 首次启动：把旧版单配置迁移成一台路由器
            runCatching { AppConfigStore.migrateLegacy(this@MainActivity) }
            // 读取失败不能静默：以前这里没有 try，load 抛异常时协程直接死掉，
            // 表现成「配置就是恢复不回来」，排查半天找不到原因。
            val cfg = try {
                AppConfigStore.load(this@MainActivity)
            } catch (e: Exception) {
                dbg("loadSecureConfig 读取失败: " + e)
                return@launch
            }
            // 不打密钥，只打地址和可用性 —— 这一行是给「配置恢复没生效」排障用的
            dbg("loadSecureConfig host=" + cfg.host + " port=" + cfg.port +
                " usable=" + AppConfigStore.isUsable(cfg))
            if (!AppConfigStore.isUsable(cfg)) {
                dbg("loadSecureConfig 跳过：host/port 为空")
                return@launch
            }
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
                        // 回包必须带 id：前端的 __ocBridgeReply 靠 id 找 Promise 回调，
                        // 少了 id 这条回复会被直接丢掉，调用方永远不 settle（表现为转圈）。
                        val errId = try {
                            val o = JSONObject(payload)
                            o.optString("__ocId").ifEmpty { o.optString("id") }
                        } catch (_: Exception) {
                            ""
                        }
                        JSONObject().put("id", errId).put("ok", false)
                            .put("error", e.message ?: e.toString())
                    }
                    // 只记命令名和成败，**不记回包正文**：listProfiles / saveProfile 的
                    // 回包里带着 Dashboard Secret 和 SSH 密码。以前整包写进 debug.log，
                    // 等于把密钥落到外部存储的明文文件里 —— .take(300) 根本不够，
                    // 密钥就在最前面。要细节就临时把正文加回来，别提交。
                    dbg("bridge " + bridgeCmdName(payload) + " ok=" + result.optBoolean("ok", true))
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
                val id = o.optString("id")
                // 密钥「留空 = 不修改」：前端在没敲字时**不会带** apiSecret / sshPassword
                // 这两个 key（见 page-settings.js）。这里必须回落到这台路由器已经存着的
                // 值 —— 否则保存一次就把密钥清成空串，或者（更早的版本里）把**另一台**
                // 路由器的密钥写进来。
                // 注意不能用 optString 的默认值兜：那会让「不带 key」和「显式传空串」
                // 变成同一件事，而后者是调用方明确要清空。
                val existing = if (id.isBlank()) {
                    null
                } else {
                    AppConfigStore.listProfiles(this).firstOrNull { it.id == id }
                }
                // has() 对「键存在但值是 JSON null」也返回 true，而 optString 会把
                // JSON null 读成字符串 "null" —— 那会被当成密钥存进去。
                // 所以这里要 has() && !isNull() 才算「调用方真的给了一个值」。
                val hasSecret = o.has("apiSecret") && !o.isNull("apiSecret")
                val hasSshPassword = o.has("sshPassword") && !o.isNull("sshPassword")
                val p = SecureStore.RouterProfile(
                    id = id,
                    name = o.optString("name"),
                    host = o.optString("host"),
                    port = o.optString("port", "9090"),
                    apiSecret = if (hasSecret) o.optString("apiSecret") else existing?.apiSecret.orEmpty(),
                    sshUser = o.optString("sshUser", "root"),
                    sshPassword = if (hasSshPassword) o.optString("sshPassword") else existing?.sshPassword.orEmpty(),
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
            /* ---------- 节点故障自愈（FailoverGuard） ---------- */

            /**
             * 开关「节点故障自愈」。
             *
             * 偏好一定落盘；服务在跑才顺手把守卫也启停掉。服务没跑时只回
             * `running:false`，让前端提示「开启常驻通知后生效」—— 守卫跑在
             * 常驻通知服务里，没有服务就没有守卫。
             */
            "setFailoverEnabled" -> {
                val enabled = req.optBoolean("enabled", false)
                com.flykhan.openclash.notify.FailoverPrefs.setEnabled(this, enabled)
                val running = com.flykhan.openclash.notify.NodeMonitorService.isRunning
                if (running) {
                    try {
                        startService(
                            android.content.Intent(
                                this,
                                com.flykhan.openclash.notify.NodeMonitorService::class.java
                            )
                                .setAction(com.flykhan.openclash.notify.NodeNotification.ACTION_FAILOVER_CHANGED)
                                .putExtra(
                                    com.flykhan.openclash.notify.NodeNotification.EXTRA_FAILOVER_ENABLED,
                                    enabled
                                )
                        )
                    } catch (e: Exception) {
                        dbg("setFailoverEnabled -> service failed: " + e)
                    }
                }
                ok(JSONObject().put("enabled", enabled).put("running", running))
            }

            /** 设置页渲染开关状态用：开关值 + 服务在不在跑 + 收藏节点够不够 */
            "getFailoverStatus" -> {
                val p = AppConfigStore.activeProfile(this)
                ok(JSONObject()
                    .put("enabled", com.flykhan.openclash.notify.FailoverPrefs.isEnabled(this))
                    .put("running", com.flykhan.openclash.notify.NodeMonitorService.isRunning)
                    .put("favorites", p?.favorites?.count { it.isNotBlank() } ?: 0)
                    .put("active", p?.displayName() ?: ""))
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
                    // 切成功了就叫醒桌面小组件，别让用户等 30 分钟的轮询
                    if (done) WidgetRefresher.refreshAll(this)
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
            /* ---------- 配置导入 / 导出（换机迁移） ---------- */

            /**
             * 导出：所有 profile 用用户密码加密后写进 App 的外部私有目录。
             *
             * 落 `getExternalFilesDir(null)` 而不是 Download：不需要任何存储权限
             * （targetSdk 36 下 scoped storage 也不给这个目录设限），用户用文件管理器
             * 在 Android/data/com.flykhan.openclash/files/ 下能直接看到、能拷走。
             */
            "exportConfig" -> {
                val password = req.optString("password")
                if (password.length < ConfigCipher.MIN_PASSWORD_LENGTH) {
                    JSONObject().put("id", id).put("ok", false)
                        .put("error", "密码至少 ${ConfigCipher.MIN_PASSWORD_LENGTH} 位")
                } else {
                    val profiles = AppConfigStore.listProfiles(this)
                    val active = AppConfigStore.activeProfile(this)
                    val arr = org.json.JSONArray()
                    profiles.forEach { arr.put(exportProfileToJson(it)) }
                    // active 只存名字：导入时 id 全部重新生成，id 对不上
                    val plain = JSONObject()
                        .put("profiles", arr)
                        .put("activeName", active?.name ?: "")
                        .toString()
                    val content = ConfigCipher.encrypt(plain, password)

                    val dir = getExternalFilesDir(null) ?: filesDir
                    if (!dir.exists()) dir.mkdirs()
                    val file = File(dir, "oc-export-${exportTimestamp()}.json")
                    file.writeText(content, Charsets.UTF_8)
                    dbg("exportConfig -> " + file.absolutePath + " (" + profiles.size + " profiles)")
                    ok(JSONObject()
                        .put("path", file.absolutePath)
                        .put("filename", file.name)
                        .put("count", profiles.size))
                }
            }

            /** 导入：从导出文件读。路径由前端给（文件管理器选出来的绝对路径） */
            "importConfig" -> {
                val path = req.optString("path")
                if (path.isBlank()) {
                    JSONObject().put("id", id).put("ok", false).put("error", "缺少文件路径")
                } else {
                    val file = File(path)
                    if (!file.isFile) {
                        JSONObject().put("id", id).put("ok", false)
                            .put("error", "找不到文件：$path")
                    } else if (file.length() > MAX_IMPORT_BYTES) {
                        JSONObject().put("id", id).put("ok", false)
                            .put("error", "文件过大（${file.length()} 字节），不是配置导出文件")
                    } else {
                        try {
                            val content = file.readText(Charsets.UTF_8)
                            ok(doImportConfig(content, req.optString("password")))
                        } catch (e: Exception) {
                            importFailure(id, e)
                        }
                    }
                }
            }

            /**
             * 导入：直接吃粘贴进来的 JSON 文本。
             *
             * 单独开一条命令而不是让前端自己写文件：WebView 里没有可靠的
             * 「选文件」能力（要 ACTION_OPEN_DOCUMENT + onActivityResult 来回），
             * 而导出文件本来就是文本，复制粘贴是最短路径。
             */
            "importConfigFromText" -> {
                val json = req.optString("json")
                if (json.isBlank()) {
                    JSONObject().put("id", id).put("ok", false).put("error", "没有可导入的内容")
                } else {
                    try {
                        ok(doImportConfig(json, req.optString("password")))
                    } catch (e: Exception) {
                        importFailure(id, e)
                    }
                }
            }
            else -> JSONObject().put("id", id).put("ok", false).put("error", "unknown cmd: $cmd")
        }
    }

    /**
     * 给前端看的 profile 序列化。
     *
     * **不回传密钥**：只回 `hasSecret` / `hasSshPassword` 两个布尔值，告诉前端
     * 「这台路由器存过密钥」。密钥本身留在 Keystore 里，前端要改密钥就得重新
     * 输入，留空保存表示不修改。
     *
     * 以前这里回的是明文 `apiSecret` / `sshPassword`，等于把密钥铺进 WebView 的
     * JS 内存和设置页的 DOM —— 页面里任何一段脚本（或一次 XSS）都能顺手拿走。
     *
     * 导出用的那份（[exportProfileToJson]）仍然带密钥，它是加密文件，密钥是
     * 用户自己设的导出密码解出来的。
     */
    private fun profileToJson(p: SecureStore.RouterProfile): JSONObject =
        JSONObject()
            .put("id", p.id)
            .put("name", p.name)
            .put("host", p.host)
            .put("port", p.port)
            .put("hasSecret", p.apiSecret.isNotBlank())
            .put("sshUser", p.sshUser)
            .put("sshPort", p.sshPort)
            .put("hasSshPassword", p.sshPassword.isNotBlank())
            .put("backend", p.backend)
            .put("favorites", org.json.JSONArray(p.favorites))
            .put("displayName", p.displayName())

    /**
     * 导出用的 profile 序列化。
     *
     * 故意不含 `id`：导出的 id 是源设备生成的 UUID，导入时原样沿用会和本机
     * 已有记录撞车（同 id 在 [AppConfigStore.saveProfile] 里是「更新」而不是
     * 「新增」，会把本机那台同名路由器悄悄覆盖掉）。导入侧因此一律传空 id。
     */
    private fun exportProfileToJson(p: SecureStore.RouterProfile): JSONObject =
        JSONObject()
            .put("name", p.name)
            .put("host", p.host)
            .put("port", p.port)
            .put("apiSecret", p.apiSecret)
            .put("sshUser", p.sshUser)
            .put("sshPort", p.sshPort)
            .put("sshPassword", p.sshPassword)
            .put("backend", p.backend)
            .put("favorites", org.json.JSONArray(p.favorites))

    /** 文件名用的本地时间戳：用户拿文件管理器找文件时按时间好认 */
    private fun exportTimestamp(): String =
        java.text.SimpleDateFormat("yyyyMMdd-HHmmss", java.util.Locale.US).format(java.util.Date())

    /**
     * 导入失败的统一回包。
     *
     * 一定带 `id`：前端 `__ocBridgeReply` 用 id 找 Promise 回调，回包丢了 id
     * 就等于这条回复被丢弃，调用方永远不 settle（按钮一直转、什么也不提示）。
     * 错误文案直接用异常 message —— [ConfigCipher] 给的是「密码错误」这种
     * 已经面向用户的话，前端原样 toast 即可。
     */
    private fun importFailure(id: String, e: Exception): JSONObject =
        JSONObject().put("id", id).put("ok", false)
            .put("error", e.message ?: e.toString())

    /**
     * 导入的公共实现（文件 / 粘贴文本共用）。
     *
     * 步骤：解密 → 逐台 `saveProfile`（空 id = 新增）→ 按名字恢复 active。
     *
     * 两个刻意的取舍：
     *  1. **不去重**。源文件里的路由器和本机已有的同名同地址记录会各存一份。
     *     去重需要定义「同一台路由器」的判据（名字？地址？密钥？），猜错就会
     *     静默覆盖用户数据；宁可让用户多删一条。
     *  2. **没有 host 的条目跳过**。这种记录连不上内核，落地只会变成列表里的
     *     垃圾项（设置页保存时也拒绝空 host，口径保持一致）。
     *
     * @throws IllegalArgumentException 密码错误 / 文件格式不对（由 [ConfigCipher] 抛出，
     *         桥接层会把它转成 `{ok:false, error:"密码错误"}`）
     */
    private suspend fun doImportConfig(content: String, password: String): JSONObject {
        if (password.isBlank()) throw IllegalArgumentException("请输入导出时用的密码")

        val plain = ConfigCipher.decrypt(content, password)
        val root = try {
            JSONObject(plain)
        } catch (e: Exception) {
            throw IllegalArgumentException("导入内容不正确：解密后不是有效的 JSON")
        }

        val arr = root.optJSONArray("profiles") ?: org.json.JSONArray()
        val names = org.json.JSONArray()
        // 名字 → 新 id，用于恢复 active。同名时保留第一次出现的（源文件重名就无法
        // 判断哪台才是 active，取第一个是可预期的行为）
        val idByName = LinkedHashMap<String, String>()
        var imported = 0
        var skipped = 0

        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val host = o.optString("host")
            if (host.isBlank()) {
                skipped++
                continue
            }
            val saved = AppConfigStore.saveProfile(
                this,
                SecureStore.RouterProfile(
                    // 空 id：让 SecureStore 生成新的 UUID，不与本机记录冲突
                    id = "",
                    name = o.optString("name"),
                    host = host,
                    port = o.optString("port", "9090"),
                    apiSecret = o.optString("apiSecret"),
                    sshUser = o.optString("sshUser", "root"),
                    sshPassword = o.optString("sshPassword"),
                    sshPort = o.optString("sshPort", "22"),
                    backend = o.optString("backend", "mihomo"),
                    favorites = o.optJSONArray("favorites")?.let { a ->
                        (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() }
                    } ?: emptyList()
                )
            )
            imported++
            names.put(saved.displayName())
            if (!idByName.containsKey(saved.name)) idByName[saved.name] = saved.id
        }

        val activeName = root.optString("activeName")
        if (activeName.isNotBlank()) {
            idByName[activeName]?.let { AppConfigStore.setActive(this, it) }
        }
        dbg("importConfig -> imported=$imported skipped=$skipped active=$activeName")

        return JSONObject()
            .put("imported", imported)
            .put("skipped", skipped)
            .put("names", names)
    }

    /** 从桥接请求里取命令名，只给日志用；解析失败返回空串，不影响主流程 */
    private fun bridgeCmdName(payload: String): String =
        try { JSONObject(payload).optString("cmd") } catch (_: Exception) { "" }

    /**
     * 调试日志，落在外部私有目录（/sdcard/Android/data/<pkg>/files/debug.log）。
     *
     * **只在 debug 包写**：这个路径用户用文件管理器就能拷走，release 包不该往那儿
     * 写运行日志。而且日志内容曾经带着密钥（bridge 回包整包写盘），门禁加上之后
     * 即使以后有人手滑打了敏感字段，release 也不会落盘。
     *
     * 为什么不用 `BuildConfig.DEBUG`：AGP 9 默认不生成 BuildConfig（本项目也没开
     * `android.buildFeatures.buildConfig`），写了编译不过。`FLAG_DEBUGGABLE` 是等价
     * 判断，而且反映的是「当前装着的这个包」本身。
     */
    private fun dbg(msg: String) {
        val debuggable =
            (applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) return
        try {
            File(getExternalFilesDir(null), "debug.log").appendText("${System.currentTimeMillis()} $msg\n")
        } catch (_: Throwable) {}
    }

    override fun onPause() {
        super.onPause()
        CookieManager.getInstance().flush()
    }
}
