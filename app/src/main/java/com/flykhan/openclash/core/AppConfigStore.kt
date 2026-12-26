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

    /* ---------- 转 provider（后端抽象层） ---------- */

    /**
     * 拿当前激活路由器的 provider，不可用时返回 null。
     *
     * 「不可用」包括三种情况：没有激活的路由器、配置不完整（host/port 为空）、
     * 以及 backend 指向本期还没实现的后端（sing-box / AdGuard）。
     * 调用方统一按 null 处理，不要自己再判一遍 backend。
     */
    suspend fun providerForActive(context: Context): ProxyProvider? {
        val p = SecureStore.activeProfile(context) ?: return null
        return providerFor(p)
    }

    /**
     * 拿指定 profile 的 provider，不可用时返回 null。
     *
     * [ProviderFactory] 对未实现的后端抛 [UnsupportedOperationException]，
     * 这里兜住并降级成 null —— 调用方看到 null 就知道「这个后端现在用不了」，
     * 而不是拿着一个每个方法都返回空值的假 provider 到处跑。
     */
    fun providerFor(p: SecureStore.RouterProfile): ProxyProvider? {
        if (!p.isUsable()) return null
        return try {
            ProviderFactory.create(p)
        } catch (e: Exception) {
            // 主要是未实现后端的 UnsupportedOperationException；
            // 构造期的其他异常（地址畸形之类）也一并降级，不让它冒到 UI 线程
            null
        }
    }
}
