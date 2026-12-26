package com.flykhan.openclash

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.datastore.core.DataStore
import androidx.datastore.core.handlers.ReplaceFileCorruptionHandler
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/*
 * ============================================================================
 * 备份排除说明（本模块不新建 res/xml 下的文件，规则由 AndroidManifest 负责）
 * ============================================================================
 *
 * 本模块的数据落在 files/datastore/oc_secure.preferences_pb，而 Android 的
 * Auto Backup / 换机数据传输（D2D）默认会把这个目录整个打包带走。一旦备份被恢复
 * 到新设备，Keystore 里的 oc_master_key 并不会跟着走（AndroidKeyStore 的密钥
 * 不可导出、不可迁移），结果就是：cfg_plain 还在、cfg_secret 解不开，用户被迫
 * 重新配置，且每次启动都会撞一次解密失败。
 *
 * 因此必须在 Manifest 层把这份文件排除掉，两层保险：
 *
 * 1) 当前 AndroidManifest.xml 已声明 android:allowBackup="false"，全量备份已关闭。
 * 2) 建议再补一条 dataExtractionRules（API 31+，Android 12 起），做到即使以后
 *    有人把 allowBackup 改回 true 也不会泄漏敏感配置：
 *
 *    <application
 *        android:allowBackup="false"
 *        android:dataExtractionRules="@xml/data_extraction_rules"
 *        ... />
 *
 *    res/xml/data_extraction_rules.xml：
 *    <?xml version="1.0" encoding="utf-8"?>
 *    <data-extraction-rules>
 *        <cloud-backup>
 *            <exclude domain="file" path="datastore/oc_secure.preferences_pb" />
 *            <exclude domain="sharedpref" path="oc_secure.preferences_pb" />
 *        </cloud-backup>
 *        <device-transfer>
 *            <exclude domain="file" path="datastore/oc_secure.preferences_pb" />
 *            <exclude domain="sharedpref" path="oc_secure.preferences_pb" />
 *        </device-transfer>
 *    </data-extraction-rules>
 *
 *    注意 domain 用 "file" 而不是 "root"：DataStore 默认写在 filesDir 下，
 *    对应 domain="file"、path="datastore/oc_secure.preferences_pb"。
 *
 * 另外：Keystore 密钥本身从来不会被备份（硬件/TEE 内不可导出），所以真正的
 * 修复点是「解密失败时自动清空坏数据」——见 load() 里的处理，那样用户只需
 * 重填 secret/密码，而不是重填全部配置。
 *
 * 为什么不使用 EncryptedSharedPreferences：
 *  - androidx.security:security-crypto 已进入维护模式（官方标注 deprecated），
 *    且它自己也是把 IV/密文塞进 SharedPreferences，同样要手动配备份排除；
 *  - 这里直接用 Keystore + AES-GCM，行为完全可控，依赖更少。
 * ============================================================================
 */

/**
 * DataStore 单例。
 *
 * 用 `preferencesDataStore` 属性委托而不是自己 new 一个：委托内部持有
 * `volatile` 单例 + 双重检查，能保证「同一个文件在同一个进程里只有一个
 * DataStore 实例」。DataStore 官方明确要求这一点——同文件多实例会导致
 * 写入互相覆盖、读到脏数据（它只在进程内做并发保护，不跨实例）。
 *
 * 挂在顶层而不是 object 内部：委托属性需要 ReadOnlyProperty 接收者，
 * 顶层定义最省事，也避免 object 初始化顺序问题。
 *
 * corruptionHandler：proto 文件损坏（例如写入过程中进程被杀）时用空配置
 * 顶替并重写文件，否则 DataStore 会一直抛 CorruptionException，load/save
 * 全部永久失败，用户只能清应用数据。
 */
private val Context.ocSecureDataStore: DataStore<Preferences> by preferencesDataStore(
    name = SecureStore.DATA_STORE_NAME,
    corruptionHandler = ReplaceFileCorruptionHandler { emptyPreferences() }
)

/**
 * 敏感配置的安全存储。
 *
 * 存放两类数据，分成两个 preference key：
 *  - `cfg_plain`  非敏感：host / port / sshUser / sshPort，明文 JSON
 *  - `cfg_secret` 敏感：apiSecret / sshPassword，AES-256-GCM 加密后的 JSON
 *
 * 密文格式：`Base64(iv) + ":" + Base64(ciphertext)`，iv 为 12 字节 GCM nonce。
 * 分隔符 `:` 不会出现在标准 Base64 字母表里，所以按第一个 `:` 切分是安全的。
 *
 * 降级策略（关键）：
 *  - Keystore 密钥可能被系统删除（恢复出厂、用户手动移除、换机、部分 ROM 清理），
 *    此时解密必然失败。load() 会把坏掉的 `cfg_secret` 清掉并回退到默认值，
 *    避免「每次启动都失败一次」；非敏感的 host/port 等保留，用户只需重填密码。
 *  - 加密失败时 save() 宁可丢掉 secret 也不写明文（p.remove(KEY_SECRET)）。
 *  - 任何异常都不向外抛，调用方永远拿到可用的 AppConfig。
 *
 * 线程安全：DataStore 自己串行化 edit 操作；Keystore 建密钥用 [keyLock] 兜住
 * 并发首次创建。所有方法都可从任意线程调用。
 */
object SecureStore {

    private const val KEY_PROFILES = "profiles_v1"
    private const val KEY_ACTIVE_ID = "active_profile_id"

    /** 一台路由器的完整配置。id 为空表示新建。 */
    data class RouterProfile(
        val id: String = "",
        val name: String = "",
        val host: String = "",
        val port: String = "9090",
        val apiSecret: String = "",
        val sshUser: String = "root",
        val sshPassword: String = "",
        val sshPort: String = "22",
        /**
         * 代理后端类型，取 [com.flykhan.openclash.core.BackendType.id]。
         *
         * 默认 `"mihomo"`：老配置里没有这个字段，读出来也走 mihomo，行为与加字段前完全一致。
         * 只存字符串不存枚举，是为了让「认不出的后端」也能原样读出来（而不是被吞成默认值），
         * 这样以后加新后端时老数据不会莫名其妙地变。
         */
        val backend: String = "mihomo",
        /** 收藏的节点名，Tile 和小组件用它做「一键切常用」 */
        val favorites: List<String> = emptyList()
    ) {
        /** 配置是否完整到能连内核 */
        fun isUsable(): Boolean = host.isNotBlank() && port.isNotBlank()

        /** 展示名，没起名字就用地址 */
        fun displayName(): String = name.ifBlank { host.ifBlank { "未命名路由器" } }

        fun toAppConfig(): AppConfig = AppConfig(
            host = host, port = port, apiSecret = apiSecret,
            sshUser = sshUser, sshPassword = sshPassword, sshPort = sshPort
        )

        companion object {
            fun fromAppConfig(cfg: AppConfig, id: String = "", name: String = ""): RouterProfile =
                RouterProfile(
                    id = id, name = name, host = cfg.host, port = cfg.port,
                    apiSecret = cfg.apiSecret, sshUser = cfg.sshUser,
                    sshPassword = cfg.sshPassword, sshPort = cfg.sshPort
                )
        }
    }


    /** DataStore 文件名，落盘为 files/datastore/oc_secure.preferences_pb */
    const val DATA_STORE_NAME = "oc_secure"

    /** Keystore 别名。换别名等于换密钥，旧数据全部解不开，务必不要改。 */
    private const val KEY_ALIAS = "oc_master_key"

    private const val KEY_STORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALGORITHM = KeyProperties.KEY_ALGORITHM_AES
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_TAG_BITS = 128

    /** GCM 推荐 nonce 长度；每次加密重新随机生成，绝不复用。 */
    private const val GCM_IV_BYTES = 12

    /** 密文里 iv 与 ciphertext 的分隔符。 */
    private const val SEPARATOR = ":"

    private const val KEY_PLAIN = "cfg_plain"
    private const val KEY_SECRET = "cfg_secret"

    private const val JSON_HOST = "host"
    private const val JSON_PORT = "port"
    private const val JSON_SSH_USER = "sshUser"
    private const val JSON_SSH_PORT = "sshPort"
    private const val JSON_API_SECRET = "apiSecret"
    private const val JSON_SSH_PASSWORD = "sshPassword"

    private val PLAIN_KEY = stringPreferencesKey(KEY_PLAIN)
    private val SECRET_KEY = stringPreferencesKey(KEY_SECRET)
    private val PROFILES_KEY = stringPreferencesKey(KEY_PROFILES)
    private val ACTIVE_ID_KEY = stringPreferencesKey(KEY_ACTIVE_ID)

    private const val DEFAULT_PORT = "9090"
    private const val DEFAULT_SSH_USER = "root"
    private const val DEFAULT_SSH_PORT = "22"
    /** 老配置没有 backend 字段时按 mihomo 处理 */
    private const val DEFAULT_BACKEND = "mihomo"

    /** 只用于生成 IV。SecureRandom 是线程安全的，可共享。 */
    private val ivRandom = SecureRandom()

    /** 保护 Keystore 建密钥的并发首次创建。 */
    private val keyLock = Any()

    /**
     * 应用配置。字段默认值即「未配置」状态。
     *
     * 注意：apiSecret / sshPassword 的默认值是空串，不要改成任何有意义的值，
     * 否则「解密失败回退默认值」和「用户本来就没填」将无法区分。
     */
    data class AppConfig(
        val host: String = "",
        val port: String = DEFAULT_PORT,
        val apiSecret: String = "",
        val sshUser: String = DEFAULT_SSH_USER,
        val sshPassword: String = "",
        val sshPort: String = DEFAULT_SSH_PORT
    ) {

        /**
         * 防泄漏：data class 自动生成的 toString() 会把 apiSecret / sshPassword
         * 明文打出来。一旦有人 Log.d 一下、或异常信息里带上了这个对象，密钥就
         * 进了 logcat（同设备其他应用在某些条件下能读到）。这里只暴露「设没设」。
         */
        override fun toString(): String {
            val secret = if (apiSecret.isEmpty()) "未设置" else "已设置"
            val password = if (sshPassword.isEmpty()) "未设置" else "已设置"
            return "AppConfig(host='$host', port='$port', apiSecret=$secret, " +
                "sshUser='$sshUser', sshPassword=$password, sshPort='$sshPort')"
        }
    }

    /**
     * 读取配置。永不抛异常。
     *
     * 解密失败（Keystore 密钥丢失/被替换/数据被篡改）时：
     *  1. 清空 DataStore 里的 `cfg_secret` 坏数据；
     *  2. 敏感字段回退为空串，非敏感字段照常返回。
     *
     * 只清 `cfg_secret` 而保留 `cfg_plain`，是因为 host/port 不依赖密钥、
     * 解开后依然有效，用户只补一个密码就能继续用。
     */
    suspend fun load(context: Context): AppConfig = withContext(Dispatchers.IO) {
        val prefs = try {
            context.applicationContext.ocSecureDataStore.data.first()
        } catch (e: Exception) {
            // 连 DataStore 都读不出来（极少见，corruptionHandler 已兜一层）
            return@withContext AppConfig()
        }

        val plain = parseJson(prefs[PLAIN_KEY])
        val cfg = AppConfig(
            host = plain.optString(JSON_HOST, ""),
            port = plain.optString(JSON_PORT, DEFAULT_PORT).ifEmpty { DEFAULT_PORT },
            sshUser = plain.optString(JSON_SSH_USER, DEFAULT_SSH_USER).ifEmpty { DEFAULT_SSH_USER },
            sshPort = plain.optString(JSON_SSH_PORT, DEFAULT_SSH_PORT).ifEmpty { DEFAULT_SSH_PORT }
        )

        val blob = prefs[SECRET_KEY]
        if (blob.isNullOrEmpty()) return@withContext cfg

        val decoded = decrypt(blob)
        if (decoded == null) {
            // 密钥没了 / 数据坏了：清掉坏数据，下次启动不再重复失败
            clearSecret(context.applicationContext)
            return@withContext cfg
        }

        val secret = parseJson(decoded)
        cfg.copy(
            apiSecret = secret.optString(JSON_API_SECRET, ""),
            sshPassword = secret.optString(JSON_SSH_PASSWORD, "")
        )
    }

    /**
     * 保存配置。永不抛异常。
     *
     * 加密失败时只写 `cfg_plain`，并移除旧的 `cfg_secret`——绝不降级成明文落盘。
     * 调用方如果发现 `isEncrypted()` 为 false，应提示用户「本机无法启用加密」。
     */
    suspend fun save(context: Context, cfg: AppConfig) {
        val app = context.applicationContext

        val plain = JSONObject()
            .put(JSON_HOST, cfg.host.trim())
            .put(JSON_PORT, cfg.port.trim().ifEmpty { DEFAULT_PORT })
            .put(JSON_SSH_USER, cfg.sshUser.trim().ifEmpty { DEFAULT_SSH_USER })
            .put(JSON_SSH_PORT, cfg.sshPort.trim().ifEmpty { DEFAULT_SSH_PORT })
            .toString()

        // 密码不做 trim：首尾空格是合法字符，trim 会静默改掉用户密码
        val secret = JSONObject()
            .put(JSON_API_SECRET, cfg.apiSecret)
            .put(JSON_SSH_PASSWORD, cfg.sshPassword)
            .toString()

        val encrypted = withContext(Dispatchers.IO) {
            try {
                encrypt(secret)
            } catch (e: Exception) {
                null
            }
        }

        try {
            app.ocSecureDataStore.edit { prefs ->
                prefs[PLAIN_KEY] = plain
                if (encrypted != null) {
                    prefs[SECRET_KEY] = encrypted
                } else {
                    // 加密不可用：清掉旧密文，避免留下「新旧不一致」的脏数据
                    prefs.remove(SECRET_KEY)
                }
            }
        } catch (e: Exception) {
            // 磁盘满 / 权限问题等：保存失败不崩，下次进入仍是旧配置
        }
    }

    /**
     * 清空全部已存配置。
     *
     * 故意不删除 Keystore 密钥：密钥不是用户数据，删了下次保存还要重建，
     * 而且「清空配置」和「让本机加密能力失效」是两件事。
     * 如需彻底抹除（例如安全审计要求），另行删除 [KEY_ALIAS] 即可。
     */
    /* ==================== 多路由器 ==================== */

    /** 列出所有已保存的路由器 */
    suspend fun listProfiles(context: Context): List<RouterProfile> = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val prefs = try {
            app.ocSecureDataStore.data.first()
        } catch (e: Exception) {
            return@withContext emptyList()
        }
        val blob = prefs[PROFILES_KEY] ?: return@withContext emptyList()
        val decoded = decrypt(blob) ?: return@withContext emptyList()
        parseProfiles(decoded)
    }

    /** 当前激活的路由器 */
    suspend fun activeProfile(context: Context): RouterProfile? = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val prefs = try {
            app.ocSecureDataStore.data.first()
        } catch (e: Exception) {
            return@withContext null
        }
        val activeId = prefs[ACTIVE_ID_KEY]
        val all = listProfiles(context)
        if (all.isEmpty()) return@withContext null
        // 没有激活 id 时退回第一个
        all.firstOrNull { it.id == activeId } ?: all.first()
    }

    suspend fun activeProfileId(context: Context): String? = withContext(Dispatchers.IO) {
        try {
            context.applicationContext.ocSecureDataStore.data.first()[ACTIVE_ID_KEY]
        } catch (e: Exception) {
            null
        }
    }

    /**
     * 新增或更新一个路由器配置。
     * id 为空表示新建（自动生成）；返回写进去的完整对象（带 id）。
     */
    suspend fun saveProfile(context: Context, profile: RouterProfile): RouterProfile = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val all = listProfiles(app).toMutableList()
        val isNew = profile.id.isBlank()
        val id = if (isNew) java.util.UUID.randomUUID().toString() else profile.id
        val toSave = profile.copy(id = id)
        val idx = all.indexOfFirst { it.id == id }
        if (idx >= 0) all[idx] = toSave else all.add(toSave)
        writeProfiles(app, all)
        // 新建的第一个自动设为激活
        if (isNew && all.size == 1) saveActiveId(app, id)
        toSave
    }

    suspend fun deleteProfile(context: Context, id: String) = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val all = listProfiles(app).filterNot { it.id == id }
        writeProfiles(app, all)
        val activeId = activeProfileId(app)
        if (activeId == id) {
            saveActiveId(app, all.firstOrNull()?.id ?: "")
        }
    }

    suspend fun saveActiveId(context: Context, id: String) = withContext(Dispatchers.IO) {
        context.applicationContext.ocSecureDataStore.edit { prefs ->
            if (id.isBlank()) prefs.remove(ACTIVE_ID_KEY) else prefs[ACTIVE_ID_KEY] = id
        }
    }

    private suspend fun writeProfiles(context: Context, profiles: List<RouterProfile>) {
        val arr = org.json.JSONArray()
        profiles.forEach { p ->
            arr.put(
                JSONObject()
                    .put("id", p.id)
                    .put("name", p.name)
                    .put("host", p.host)
                    .put("port", p.port)
                    .put("apiSecret", p.apiSecret)
                    .put("sshUser", p.sshUser)
                    .put("sshPassword", p.sshPassword)
                    .put("sshPort", p.sshPort)
                    .put("backend", p.backend)
                    .put("favorites", org.json.JSONArray(p.favorites))
            )
        }
        val encrypted = encrypt(arr.toString())
        context.ocSecureDataStore.edit { prefs ->
            if (encrypted == null) prefs.remove(PROFILES_KEY) else prefs[PROFILES_KEY] = encrypted
        }
    }

    private fun parseProfiles(json: String): List<RouterProfile> {
        return try {
            val arr = org.json.JSONArray(json)
            (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id")
                if (id.isBlank()) return@mapNotNull null
                RouterProfile(
                    id = id,
                    name = o.optString("name"),
                    host = o.optString("host"),
                    port = o.optString("port", DEFAULT_PORT).ifEmpty { DEFAULT_PORT },
                    apiSecret = o.optString("apiSecret"),
                    sshUser = o.optString("sshUser", DEFAULT_SSH_USER).ifEmpty { DEFAULT_SSH_USER },
                    sshPassword = o.optString("sshPassword"),
                    sshPort = o.optString("sshPort", DEFAULT_SSH_PORT).ifEmpty { DEFAULT_SSH_PORT },
                    backend = o.optString("backend", DEFAULT_BACKEND).ifEmpty { DEFAULT_BACKEND },
                    favorites = o.optJSONArray("favorites")?.let { arr ->
                        (0 until arr.length()).map { arr.optString(it) }.filter { it.isNotBlank() }
                    } ?: emptyList()
                )
            }
        } catch (e: Exception) {
            emptyList()
        }
    }

    /** 切换某个节点的收藏状态，返回更新后的 profile */
    suspend fun toggleFavorite(context: Context, profileId: String, node: String): RouterProfile? = withContext(Dispatchers.IO) {
        val all = listProfiles(context).toMutableList()
        val idx = all.indexOfFirst { it.id == profileId }
        if (idx < 0) return@withContext null
        val cur = all[idx]
        val next = if (cur.favorites.contains(node)) {
            cur.copy(favorites = cur.favorites - node)
        } else {
            cur.copy(favorites = cur.favorites + node)
        }
        all[idx] = next
        writeProfiles(context, all)
        next
    }

    /** 直接设置收藏列表（前端整体提交时用） */
    suspend fun setFavorites(context: Context, profileId: String, nodes: List<String>): RouterProfile? = withContext(Dispatchers.IO) {
        val all = listProfiles(context).toMutableList()
        val idx = all.indexOfFirst { it.id == profileId }
        if (idx < 0) return@withContext null
        val next = all[idx].copy(favorites = nodes.distinct())
        all[idx] = next
        writeProfiles(context, all)
        next
    }

    /** 把旧的单配置迁移成一条 profile（只跑一次） */
    suspend fun migrateLegacyConfigIfNeeded(context: Context) = withContext(Dispatchers.IO) {
        val app = context.applicationContext
        val prefs = try {
            app.ocSecureDataStore.data.first()
        } catch (e: Exception) {
            return@withContext
        }
        if (prefs[PROFILES_KEY] != null) return@withContext   // 已经迁移过
        val legacy = load(app)
        if (legacy.host.isBlank()) return@withContext
        saveProfile(app, RouterProfile.fromAppConfig(legacy, name = "默认"))
    }

    suspend fun clear(context: Context) {
        try {
            context.applicationContext.ocSecureDataStore.edit { it.clear() }
        } catch (e: Exception) {
            // 清不掉也不抛，调用方不需要为这个失败写分支
        }
    }

    /**
     * Keystore 主密钥是否可用。不存在时会尝试创建（首次调用即完成初始化）。
     *
     * 返回 false 表示本机当前无法使用 Keystore 加密（密钥损坏、被系统禁用、
     * 或 ROM 不支持），此时 save() 不会写入任何敏感字段。
     *
     * 只检查密钥本身，不读已存数据。要判断「已存的 secret 还能不能解开」，
     * 直接调 [load]——它会在失败时自动清掉坏数据。
     *
     * 非挂起函数，会做一次 Keystore 访问（通常几毫秒）。建议别在主线程高频调用。
     */
    fun isEncrypted(context: Context): Boolean {
        return try {
            val ks = KeyStore.getInstance(KEY_STORE_PROVIDER).apply { load(null) }
            if (!ks.containsAlias(KEY_ALIAS)) {
                // 首次使用：建好密钥才算「可用」
                masterKey()
                return true
            }
            val key = ks.getKey(KEY_ALIAS, null) as? SecretKey ?: return false
            KEY_ALGORITHM.equals(key.algorithm, ignoreCase = true)
        } catch (e: Exception) {
            false
        }
    }

    // ------------------------------------------------------------------
    // 内部实现
    // ------------------------------------------------------------------

    /** 读密钥，不存在则创建。并发安全。 */
    @Throws(Exception::class)
    private fun masterKey(): SecretKey {
        lookupKey()?.let { return it }

        synchronized(keyLock) {
            // 双重检查：等锁期间可能已被别的线程建好
            lookupKey()?.let { return it }

            val ks = keyStore()
            if (ks.containsAlias(KEY_ALIAS)) {
                // 有同名条目但取不出 SecretKey（类型不对/已损坏）→ 先删再建，
                // 否则 KeyGenerator 会抛 "alias already exists"
                runCatching { ks.deleteEntry(KEY_ALIAS) }
            }

            val generator = KeyGenerator.getInstance(KEY_ALGORITHM, KEY_STORE_PROVIDER)
            generator.init(
                KeyGenParameterSpec.Builder(
                    KEY_ALIAS,
                    KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
                )
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .setKeySize(256)
                    // IV 由我们每次用 SecureRandom 现生成，因此这里必须放开
                    // 「禁止调用方自带 IV」的默认限制（GCM 默认要求随机 IV）。
                    .setRandomizedEncryptionRequired(false)
                    .build()
            )
            return generator.generateKey()
        }
    }

    @Throws(Exception::class)
    private fun keyStore(): KeyStore =
        KeyStore.getInstance(KEY_STORE_PROVIDER).apply { load(null) }

    /** 只查不建，取不到返回 null。 */
    private fun lookupKey(): SecretKey? = try {
        keyStore().getKey(KEY_ALIAS, null) as? SecretKey
    } catch (e: Exception) {
        null
    }

    /**
     * 加密。每次调用都重新生成 IV，绝不复用。
     *
     * 复用 IV + 同一把密钥是 GCM 的致命错误（会泄漏明文异或关系、可被伪造），
     * 所以这里不用 Cipher 自带的 IV，也不缓存任何 IV。
     */
    @Throws(Exception::class)
    private fun encrypt(plainText: String): String {
        val key = masterKey()

        val iv = ByteArray(GCM_IV_BYTES).also { ivRandom.nextBytes(it) }
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val cipherText = cipher.doFinal(plainText.toByteArray(Charsets.UTF_8))

        val encoder = Base64.getEncoder()
        return encoder.encodeToString(iv) + SEPARATOR + encoder.encodeToString(cipherText)
    }

    /**
     * 解密。任何失败（密钥丢失、IV 非法、GCM tag 校验不过 = 数据被篡改）
     * 一律返回 null，由调用方降级处理。绝不抛异常、绝不崩溃。
     */
    private fun decrypt(blob: String): String? {
        return try {
            val split = blob.indexOf(SEPARATOR)
            if (split <= 0 || split == blob.length - 1) return null

            val decoder = Base64.getDecoder()
            val iv = decoder.decode(blob.substring(0, split))
            // 长度不对直接拒：GCM 只接受 12 字节 nonce，别把非法输入喂给 Keystore
            if (iv.size != GCM_IV_BYTES) return null
            val cipherText = decoder.decode(blob.substring(split + 1))
            if (cipherText.isEmpty()) return null

            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, masterKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(cipherText), Charsets.UTF_8)
        } catch (e: Exception) {
            null
        }
    }

    /** 解析 JSON，坏数据当空对象处理（字段全部走默认值）。 */
    private fun parseJson(text: String?): JSONObject {
        if (text.isNullOrEmpty()) return JSONObject()
        return try {
            JSONObject(text)
        } catch (e: Exception) {
            JSONObject()
        }
    }

    /** 只删敏感项，保留 host/port 等非敏感配置。 */
    private suspend fun clearSecret(context: Context) {
        // load() 本身已在 IO 线程且是挂起函数，这里直接挂起调用。
        // 不要用 runBlocking——那会占住一个 IO 线程，还可能和 edit 抢锁。
        try {
            context.ocSecureDataStore.edit { it.remove(SECRET_KEY) }
        } catch (e: Exception) {
            // 清不掉也无妨：下次 load 会再试一次，不影响返回值
        }
    }
}
