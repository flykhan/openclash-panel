package com.flykhan.openclash.core

import android.content.Context
import com.flykhan.openclash.SecureStore

/**
 * 配置读写的统一入口。
 *
 * 现在支持多台路由器：每台一个 [RouterProfile]，其中一台是「激活」的。
 * Tile、通知、小组件都读激活的那台；JS 侧通过桥拿到同一份数据。
 */
object AppConfigStore {

    /* ---------- 多路由器 ---------- */

    suspend fun listProfiles(context: Context): List<SecureStore.RouterProfile> =
        SecureStore.listProfiles(context)

    suspend fun activeProfile(context: Context): SecureStore.RouterProfile? =
        SecureStore.activeProfile(context)

    suspend fun saveProfile(context: Context, p: SecureStore.RouterProfile): SecureStore.RouterProfile =
        SecureStore.saveProfile(context, p)

    suspend fun deleteProfile(context: Context, id: String) = SecureStore.deleteProfile(context, id)

    suspend fun setActive(context: Context, id: String) = SecureStore.saveActiveId(context, id)

    suspend fun toggleFavorite(context: Context, profileId: String, node: String): SecureStore.RouterProfile? =
        SecureStore.toggleFavorite(context, profileId, node)

    suspend fun setFavorites(context: Context, profileId: String, nodes: List<String>): SecureStore.RouterProfile? =
        SecureStore.setFavorites(context, profileId, nodes)

    /** 首次启动时把旧的单配置迁移成一条 profile */
    suspend fun migrateLegacy(context: Context) = SecureStore.migrateLegacyConfigIfNeeded(context)

    /* ---------- 兼容旧接口（操作激活的那台） ---------- */

    suspend fun load(context: Context): SecureStore.AppConfig {
        val active = SecureStore.activeProfile(context)
        return active?.toAppConfig() ?: SecureStore.load(context)
    }

    suspend fun save(context: Context, cfg: SecureStore.AppConfig) {
        val active = SecureStore.activeProfile(context)
        if (active == null) {
            SecureStore.saveProfile(context, SecureStore.RouterProfile.fromAppConfig(cfg, name = "默认"))
        } else {
            SecureStore.saveProfile(context, active.copy(
                host = cfg.host, port = cfg.port, apiSecret = cfg.apiSecret,
                sshUser = cfg.sshUser, sshPassword = cfg.sshPassword, sshPort = cfg.sshPort
            ))
        }
    }

    suspend fun clear(context: Context) {
        SecureStore.clear(context)
    }

    fun isUsable(cfg: SecureStore.AppConfig): Boolean =
        cfg.host.isNotBlank() && cfg.port.isNotBlank()

    fun isUsable(p: SecureStore.RouterProfile?): Boolean = p != null && p.isUsable()

    /* ---------- 转客户端 ---------- */

    fun toClient(cfg: SecureStore.AppConfig): MihomoClient =
        MihomoClient(cfg.host, cfg.port, cfg.apiSecret)

    fun toClient(p: SecureStore.RouterProfile): MihomoClient =
        MihomoClient(p.host, p.port, p.apiSecret)
}
