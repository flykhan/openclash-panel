package com.flykhan.openclash

import android.Manifest
import android.annotation.SuppressLint
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import androidx.webkit.WebViewAssetLoader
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
                    dbg("onPageFinished url=" + url)
                    view.evaluateJavascript("location.search + '|' + document.querySelectorAll('[data-nav]').length + '|' + (window.__ocNav ? 'hasNav' : 'noNav')") { v ->
                        dbg("pageState=" + v)
                    }
                    intent?.getStringExtra("js")?.let { js ->
                        view.post { view.evaluateJavascript(js, null) }
                    }
                    // base64 版本，避免 shell 转义把 JS 搞坏
                    intent?.getStringExtra("js_b64")?.let { b64 ->
                        try {
                            val js = String(android.util.Base64.decode(b64, android.util.Base64.NO_WRAP), Charsets.UTF_8)
                            view.post { view.evaluateJavascript(js, null) }
                        } catch (e: Exception) {
                            dbg("js_b64 decode failed: " + e)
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

    private fun loadSecureConfig() {
        lifecycleScope.launch(Dispatchers.IO) {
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
        val id = req.optString("id")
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
