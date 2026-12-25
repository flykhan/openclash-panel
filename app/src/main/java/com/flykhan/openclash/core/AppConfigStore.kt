package com.flykhan.openclash.core

import android.content.Context
import com.flykhan.openclash.SecureStore

/**
 * 配置读写的统一入口。
 *
 * 以前配置存在 WebView 的 localStorage（明文，JS 侧自己管），
 * 现在统一走 SecureStore（Keystore 加密），原生侧和 JS 侧都从这里拿。
 */
object AppConfigStore {

    suspend fun load(context: Context): SecureStore.AppConfig {
        return SecureStore.load(context)
    }

    suspend fun save(context: Context, cfg: SecureStore.AppConfig) {
        SecureStore.save(context, cfg)
    }

    suspend fun clear(context: Context) {
        SecureStore.clear(context)
    }

    /** 配置是否完整到能连上内核 */
    fun isUsable(cfg: SecureStore.AppConfig): Boolean {
        return cfg.host.isNotBlank() && cfg.port.isNotBlank()
    }

    fun toClient(cfg: SecureStore.AppConfig): MihomoClient {
        return MihomoClient(cfg.host, cfg.port, cfg.apiSecret)
    }
}
