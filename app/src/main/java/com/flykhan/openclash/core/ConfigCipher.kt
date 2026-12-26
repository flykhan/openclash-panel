package com.flykhan.openclash.core

import org.json.JSONObject
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.time.Instant
import java.util.Base64
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

/**
 * 配置导出 / 导入的加解密。
 *
 * 为什么必须加密：导出内容里有 Dashboard Secret 和路由器 root 密码。明文落盘
 * （`getExternalFilesDir` 在 Android 11+ 仍可被文件管理器、以及同设备其他 App
 * 通过 SAF 读到）等于把两台设备的钥匙放在一个 json 里。所以这里用用户输入的
 * 密码把 payload 整个包起来，文件里只剩 salt / IV / 密文。
 *
 * 方案（全部走 JDK 自带实现，不引入额外依赖）：
 *  - KDF：PBKDF2WithHmacSHA256，12 万次迭代，16 字节随机 salt，导出 256 位密钥
 *  - 加密：AES/GCM/NoPadding，12 字节随机 IV，128 位 tag
 *
 * 这两个参数选择的原因：
 *  - PBKDF2 迭代数取 12 万是「手机端能接受」和「离线爆破不便宜」的折中：
 *    在中等性能的手机上约 100~300ms，用户点一次导出/导入感知不到；而攻击者
 *    拿到文件后每条候选密码仍要付同样的 12 万次 HMAC 成本。
 *  - GCM 是 AEAD：密码错或文件被改一个字节，`doFinal` 都会因 tag 校验失败抛
 *    [AEADBadTagException]，不会像 CBC 那样解出一堆乱码还「看起来成功」。
 *    这条特性是「密码错误」能给出明确报错的前提。
 *
 * 随机数全部来自 [SecureRandom]，每次调用重新生成 salt 和 IV —— GCM 下
 * 复用 (key, IV) 会泄漏明文异或关系并可被伪造，属于致命错误。
 *
 * 线程安全：无可变状态（[random] 是线程安全的），可从任意线程调用。
 */
object ConfigCipher {

    /** 导出文件的 format 标识，导入时据此判断「这是不是本 App 导出的文件」 */
    const val FORMAT = "openclash-panel-config"

    /** 当前支持的格式版本。导入时拒绝更高的版本，避免新格式被老 App 误读 */
    const val VERSION = 1

    /** 导出密码的最小长度。前端也校验一遍，这里再兜一层（桥可以被直接调用） */
    const val MIN_PASSWORD_LENGTH = 8

    private const val KDF_ALGORITHM = "PBKDF2WithHmacSHA256"
    private const val ITERATIONS = 120_000
    private const val SALT_BYTES = 16
    private const val KEY_BITS = 256

    private const val CIPHER_ALGORITHM = "AES/GCM/NoPadding"
    private const val IV_BYTES = 12
    private const val GCM_TAG_BITS = 128

    /** 迭代次数的合法区间：太小等于没加密，太大是格式损坏 / 拒绝服务 */
    private const val MIN_ITERATIONS = 1_000
    private const val MAX_ITERATIONS = 5_000_000

    /**
     * 导出文件的结构。
     *
     * 字段与文件里的 JSON 一一对应（嵌套结构由 [toJson] 负责），
     * 单独建模是为了让 encrypt / decrypt 共用一份字段清单，不靠手写 key 字符串对齐。
     */
    data class EncryptedBundle(
        val format: String,
        val version: Int,
        val createdAt: String,
        val kdfAlgorithm: String,
        val iterations: Int,
        val salt: String,
        val cipherAlgorithm: String,
        val iv: String,
        val payload: String
    ) {
        fun toJson(): String = JSONObject()
            .put("format", format)
            .put("version", version)
            .put("createdAt", createdAt)
            .put(
                "kdf",
                JSONObject()
                    .put("algorithm", kdfAlgorithm)
                    .put("iterations", iterations)
                    .put("salt", salt)
            )
            .put(
                "cipher",
                JSONObject()
                    .put("algorithm", cipherAlgorithm)
                    .put("iv", iv)
            )
            .put("payload", payload)
            .toString()
    }

    private val random = SecureRandom()
    private val encoder: Base64.Encoder = Base64.getEncoder()
    private val decoder: Base64.Decoder = Base64.getDecoder()

    /**
     * 用密码加密 JSON 字符串，返回完整的导出文件内容。
     *
     * @throws IllegalArgumentException 密码短于 [MIN_PASSWORD_LENGTH] 位
     */
    @Throws(IllegalArgumentException::class)
    fun encrypt(json: String, password: String): String {
        require(password.length >= MIN_PASSWORD_LENGTH) {
            "密码至少 $MIN_PASSWORD_LENGTH 位"
        }

        val salt = ByteArray(SALT_BYTES).also { random.nextBytes(it) }
        val iv = ByteArray(IV_BYTES).also { random.nextBytes(it) }
        val key = deriveKey(password, salt, ITERATIONS)

        val cipher = Cipher.getInstance(CIPHER_ALGORITHM)
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val payload = cipher.doFinal(json.toByteArray(Charsets.UTF_8))

        return EncryptedBundle(
            format = FORMAT,
            version = VERSION,
            createdAt = Instant.now().toString(),
            kdfAlgorithm = KDF_ALGORITHM,
            iterations = ITERATIONS,
            salt = encoder.encodeToString(salt),
            cipherAlgorithm = CIPHER_ALGORITHM,
            iv = encoder.encodeToString(iv),
            payload = encoder.encodeToString(payload)
        ).toJson()
    }

    /**
     * 解密导出文件内容，返回原始 JSON。
     *
     * @throws IllegalArgumentException 文件格式不对、版本不支持，或密码错误
     *         （密码错误的 message 固定为「密码错误」，前端直接 toast 这个字符串）
     */
    @Throws(IllegalArgumentException::class)
    fun decrypt(fileContent: String, password: String): String {
        val bundle = parse(fileContent)

        val salt = decode(bundle.salt, "salt")
        val iv = decode(bundle.iv, "iv")
        val payload = decode(bundle.payload, "payload")
        if (salt.isEmpty()) throw IllegalArgumentException("文件格式不正确：salt 为空")
        if (iv.size != IV_BYTES) {
            throw IllegalArgumentException("文件格式不正确：IV 应为 $IV_BYTES 字节，实际 ${iv.size}")
        }
        if (payload.isEmpty()) throw IllegalArgumentException("文件格式不正确：密文为空")

        val key = deriveKey(password, salt, bundle.iterations)

        // getInstance / init 放在 try 外面：算法或参数层面的问题不该被报成「密码错误」
        val cipher = Cipher.getInstance(bundle.cipherAlgorithm)
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(GCM_TAG_BITS, iv))
        val plain = try {
            cipher.doFinal(payload)
        } catch (e: AEADBadTagException) {
            // 标准路径：GCM tag 校验失败 = 密码不对，或文件被改过
            throw IllegalArgumentException("密码错误")
        } catch (e: GeneralSecurityException) {
            // 部分 provider 不抛 AEADBadTagException 而是抛它的父类，同样按密码错误处理
            throw IllegalArgumentException("密码错误")
        }
        return String(plain, Charsets.UTF_8)
    }

    /**
     * 解析并校验文件结构。所有「不是本 App 导出物」的情况都在这里给出可读的原因，
     * 不让 JSONException / Base64 异常直接冒到桥接层（那边的 message 对用户没意义）。
     */
    private fun parse(fileContent: String): EncryptedBundle {
        val root = try {
            JSONObject(fileContent.trim())
        } catch (e: Exception) {
            throw IllegalArgumentException("文件格式不正确：不是有效的 JSON")
        }

        val format = root.optString("format")
        if (format != FORMAT) {
            throw IllegalArgumentException(
                if (format.isEmpty()) "文件格式不正确：缺少 format 字段"
                else "文件格式不正确：format 是「$format」，不是本 App 的导出文件"
            )
        }

        val version = root.optInt("version", 0)
        if (version < 1) throw IllegalArgumentException("文件格式不正确：缺少 version 字段")
        if (version > VERSION) {
            throw IllegalArgumentException("文件版本过高（v$version），当前 App 只支持 v$VERSION")
        }

        val kdf = root.optJSONObject("kdf")
            ?: throw IllegalArgumentException("文件格式不正确：缺少 kdf 段")
        val kdfAlgorithm = kdf.optString("algorithm")
        if (kdfAlgorithm != KDF_ALGORITHM) {
            throw IllegalArgumentException("不支持的 KDF 算法：$kdfAlgorithm")
        }
        val iterations = kdf.optInt("iterations", 0)
        if (iterations < MIN_ITERATIONS || iterations > MAX_ITERATIONS) {
            throw IllegalArgumentException("文件格式不正确：迭代次数异常（$iterations）")
        }
        val salt = kdf.optString("salt")
        if (salt.isEmpty()) throw IllegalArgumentException("文件格式不正确：缺少 salt")

        val cipherObj = root.optJSONObject("cipher")
            ?: throw IllegalArgumentException("文件格式不正确：缺少 cipher 段")
        val cipherAlgorithm = cipherObj.optString("algorithm")
        if (cipherAlgorithm != CIPHER_ALGORITHM) {
            throw IllegalArgumentException("不支持的加密算法：$cipherAlgorithm")
        }
        val iv = cipherObj.optString("iv")
        if (iv.isEmpty()) throw IllegalArgumentException("文件格式不正确：缺少 iv")

        val payload = root.optString("payload")
        if (payload.isEmpty()) throw IllegalArgumentException("文件格式不正确：缺少 payload")

        return EncryptedBundle(
            format = format,
            version = version,
            createdAt = root.optString("createdAt"),
            kdfAlgorithm = kdfAlgorithm,
            iterations = iterations,
            salt = salt,
            cipherAlgorithm = cipherAlgorithm,
            iv = iv,
            payload = payload
        )
    }

    /** PBKDF2 派生 AES 密钥。PBEKeySpec 用完立刻清掉密码副本 */
    private fun deriveKey(password: String, salt: ByteArray, iterations: Int): SecretKeySpec {
        val spec = PBEKeySpec(password.toCharArray(), salt, iterations, KEY_BITS)
        return try {
            val factory = SecretKeyFactory.getInstance(KDF_ALGORITHM)
            SecretKeySpec(factory.generateSecret(spec).encoded, "AES")
        } finally {
            spec.clearPassword()
        }
    }

    private fun decode(b64: String, field: String): ByteArray = try {
        decoder.decode(b64)
    } catch (e: IllegalArgumentException) {
        throw IllegalArgumentException("文件格式不正确：$field 不是合法的 Base64")
    }
}
