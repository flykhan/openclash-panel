package com.flykhan.openclash.core

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.util.Base64

/**
 * `ConfigCipher` 的回归网。
 *
 * 这个文件守的是「导出的配置能被自己读回来，且读不回来的时候报错是清楚的」：
 *  - 往返：密码对 → 原文回来（含空串、100KB、Unicode）
 *  - 安全：密码错 / 文件被改一个字节 → GCM tag 校验失败，报「密码错误」，
 *          不能像 CBC 那样解出一堆乱码还当成功
 *  - 随机性：salt / IV 每次必须不同（GCM 复用 (key, IV) 会泄漏明文并可被伪造）
 *  - 格式：format / version / kdf / cipher / payload 字段与版本策略
 *
 * 注意：`ConfigCipher` 用 `org.json.JSONObject`，单测跑在 JVM 上，
 * 所以 `app/build.gradle.kts` 里给测试类路径加了真实实现 `org.json:json`
 * （mockable android.jar 里的 JSONObject 全是 "Stub!" 异常）。
 */
class ConfigCipherTest {

    private val password = "correct-horse-battery"

    // ------------------------------------------------------------------ 装置

    private fun parse(json: String): JSONObject = JSONObject(json)

    private fun mutate(json: String, block: (JSONObject) -> Unit): String {
        val root = JSONObject(json)
        block(root)
        return root.toString()
    }

    private fun mutateKdf(json: String, block: (JSONObject) -> Unit): String = mutate(json) { root ->
        val kdf = root.getJSONObject("kdf")
        block(kdf)
        root.put("kdf", kdf)
    }

    private fun mutateCipher(json: String, block: (JSONObject) -> Unit): String = mutate(json) { root ->
        val cipher = root.getJSONObject("cipher")
        block(cipher)
        root.put("cipher", cipher)
    }

    private fun expectMessage(expected: String, block: () -> Unit) {
        try {
            block()
            fail("本应抛 IllegalArgumentException（期望 message 含「$expected」）")
        } catch (e: IllegalArgumentException) {
            assertTrue(
                "报错信息应含「$expected」，实际是「${e.message}」",
                e.message?.contains(expected) == true
            )
        }
    }

    // ------------------------------------------------------------ 1. 往返

    @Test
    fun `round trip`() {
        val plain = """{"host":"192.168.1.1","secret":"abc123","rootPassword":"p@ss"}"""

        val encrypted = ConfigCipher.encrypt(plain, password)
        val decrypted = ConfigCipher.decrypt(encrypted, password)

        assertEquals(plain, decrypted)
    }

    @Test
    fun `empty string round trips`() {
        val encrypted = ConfigCipher.encrypt("", password)

        assertEquals("", ConfigCipher.decrypt(encrypted, password))
    }

    @Test
    fun `large payload round trips`() {
        // 100KB 的配置导出（节点列表 + 日志）
        val plain = buildString {
            append("{\"nodes\":[")
            repeat(2000) { i ->
                if (i > 0) append(',')
                append("{\"name\":\"🇭🇰 香港节点$i\",\"type\":\"Shadowsocks\",\"password\":\"pw-$i\"}")
            }
            append("]}")
        }
        assertTrue("装置本身要有 100KB 量级", plain.toByteArray(Charsets.UTF_8).size > 100_000)

        val encrypted = ConfigCipher.encrypt(plain, password)

        assertEquals(plain, ConfigCipher.decrypt(encrypted, password))
    }

    @Test
    fun `unicode content preserved`() {
        val plain = "中文 🇭🇰🇯🇵 日本S01 | IEPL 　全角空格 emoji🔰 \u0000? 换行\n制表\t"

        val encrypted = ConfigCipher.encrypt(plain, password)

        assertEquals(plain, ConfigCipher.decrypt(encrypted, password))
    }

    @Test
    fun `same plaintext encrypts differently each time`() {
        val a = ConfigCipher.encrypt("same", password)
        val b = ConfigCipher.encrypt("same", password)

        assertNotEquals("salt / IV 都是随机的，两次密文必须不同", a, b)
        assertEquals("same", ConfigCipher.decrypt(a, password))
        assertEquals("same", ConfigCipher.decrypt(b, password))
    }

    // ------------------------------------------------------------ 2. 密码

    @Test
    fun `wrong password fails`() {
        val encrypted = ConfigCipher.encrypt("""{"a":1}""", password)

        try {
            ConfigCipher.decrypt(encrypted, "wrong-password")
            fail("错误密码不该解出任何东西")
        } catch (e: IllegalArgumentException) {
            // 前端直接 toast 这个 message，必须稳定为「密码错误」
            assertEquals("密码错误", e.message)
        }
    }

    @Test
    fun `short password rejected`() {
        expectMessage("至少") { ConfigCipher.encrypt("""{"a":1}""", "1234567") }
    }

    @Test
    fun `minimum length password accepted`() {
        val encrypted = ConfigCipher.encrypt("""{"a":1}""", "12345678")

        assertEquals("""{"a":1}""", ConfigCipher.decrypt(encrypted, "12345678"))
    }

    @Test
    fun `password is not stored in plaintext`() {
        val plain = """{"secret":"SUPER-SECRET-VALUE"}"""
        val encrypted = ConfigCipher.encrypt(plain, password)

        assertTrue("导出文件里不能出现明文 payload", !encrypted.contains("SUPER-SECRET-VALUE"))
        assertTrue("导出文件里不能出现明文密码", !encrypted.contains(password))
    }

    // ------------------------------------------------------------ 3. 随机性

    @Test
    fun `salt is random`() {
        val a = parse(ConfigCipher.encrypt("x", password)).getJSONObject("kdf").getString("salt")
        val b = parse(ConfigCipher.encrypt("x", password)).getJSONObject("kdf").getString("salt")

        assertNotEquals("每次加密必须换 salt", a, b)
        assertEquals("salt 应是 16 字节", 16, Base64.getDecoder().decode(a).size)
    }

    @Test
    fun `iv is random`() {
        val a = parse(ConfigCipher.encrypt("x", password)).getJSONObject("cipher").getString("iv")
        val b = parse(ConfigCipher.encrypt("x", password)).getJSONObject("cipher").getString("iv")

        assertNotEquals("GCM 下 IV 复用是致命错误", a, b)
        assertEquals("IV 应是 12 字节", 12, Base64.getDecoder().decode(a).size)
    }

    // ------------------------------------------------------------ 4. 格式

    @Test
    fun `format field is correct`() {
        val root = parse(ConfigCipher.encrypt("x", password))

        assertEquals(ConfigCipher.FORMAT, root.getString("format"))
        assertEquals("openclash-panel-config", root.getString("format"))
        assertEquals("PBKDF2WithHmacSHA256", root.getJSONObject("kdf").getString("algorithm"))
        assertEquals("AES/GCM/NoPadding", root.getJSONObject("cipher").getString("algorithm"))
        assertEquals(120_000, root.getJSONObject("kdf").getInt("iterations"))
        assertTrue("payload 不能为空", root.getString("payload").isNotEmpty())
    }

    @Test
    fun `version is 1`() {
        val root = parse(ConfigCipher.encrypt("x", password))

        assertEquals(1, root.getInt("version"))
        assertEquals(1, ConfigCipher.VERSION)
    }

    @Test
    fun `created at is a timestamp`() {
        val createdAt = parse(ConfigCipher.encrypt("x", password)).getString("createdAt")

        assertTrue("createdAt 不该为空", createdAt.isNotEmpty())
        // ISO-8601，能解析就说明没写坏
        assertNotNull(java.time.Instant.parse(createdAt))
    }

    // ------------------------------------------------------------ 5. 损坏 / 篡改

    @Test
    fun `broken json reports clearly`() {
        expectMessage("不是有效的 JSON") { ConfigCipher.decrypt("这不是 json", password) }
        expectMessage("不是有效的 JSON") { ConfigCipher.decrypt("{oops", password) }
        expectMessage("不是有效的 JSON") { ConfigCipher.decrypt("", password) }
    }

    @Test
    fun `higher version rejected`() {
        val encrypted = ConfigCipher.encrypt("x", password)
        val future = mutate(encrypted) { it.put("version", ConfigCipher.VERSION + 1) }

        expectMessage("版本过高") { ConfigCipher.decrypt(future, password) }
    }

    @Test
    fun `missing version rejected`() {
        val encrypted = ConfigCipher.encrypt("x", password)
        val noVersion = mutate(encrypted) { it.remove("version") }

        expectMessage("缺少 version") { ConfigCipher.decrypt(noVersion, password) }
    }

    @Test
    fun `foreign format rejected`() {
        val encrypted = ConfigCipher.encrypt("x", password)
        val foreign = mutate(encrypted) { it.put("format", "some-other-app") }

        expectMessage("不是本 App 的导出文件") { ConfigCipher.decrypt(foreign, password) }
    }

    @Test
    fun `missing sections rejected`() {
        val encrypted = ConfigCipher.encrypt("x", password)

        expectMessage("缺少 kdf") { ConfigCipher.decrypt(mutate(encrypted) { it.remove("kdf") }, password) }
        expectMessage("缺少 cipher") { ConfigCipher.decrypt(mutate(encrypted) { it.remove("cipher") }, password) }
        expectMessage("缺少 payload") { ConfigCipher.decrypt(mutate(encrypted) { it.remove("payload") }, password) }
        expectMessage("缺少 salt") { ConfigCipher.decrypt(mutateKdf(encrypted) { it.remove("salt") }, password) }
        expectMessage("缺少 iv") { ConfigCipher.decrypt(mutateCipher(encrypted) { it.remove("iv") }, password) }
    }

    @Test
    fun `unsupported algorithms rejected`() {
        val encrypted = ConfigCipher.encrypt("x", password)

        expectMessage("不支持的 KDF 算法") {
            ConfigCipher.decrypt(mutateKdf(encrypted) { it.put("algorithm", "PBKDF2WithHmacSHA1") }, password)
        }
        expectMessage("不支持的加密算法") {
            ConfigCipher.decrypt(mutateCipher(encrypted) { it.put("algorithm", "AES/CBC/PKCS5Padding") }, password)
        }
    }

    @Test
    fun `absurd iteration count rejected`() {
        val encrypted = ConfigCipher.encrypt("x", password)

        // 太小 = 等于没加密
        expectMessage("迭代次数异常") {
            ConfigCipher.decrypt(mutateKdf(encrypted) { it.put("iterations", 10) }, password)
        }
        // 太大 = 格式损坏 / 拒绝服务
        expectMessage("迭代次数异常") {
            ConfigCipher.decrypt(mutateKdf(encrypted) { it.put("iterations", 50_000_000) }, password)
        }
    }

    @Test
    fun `tampered payload fails`() {
        val encrypted = ConfigCipher.encrypt("""{"secret":"x"}""", password)

        // 改密文的一个字节（不是 Base64 字符，确保仍是合法 Base64）
        val tampered = mutate(encrypted) { root ->
            val raw = Base64.getDecoder().decode(root.getString("payload"))
            raw[0] = (raw[0].toInt() xor 0x01).toByte()
            root.put("payload", Base64.getEncoder().encodeToString(raw))
        }

        // GCM 是 AEAD：改一个字节必须 tag 校验失败，报「密码错误」，不能解出乱码
        try {
            ConfigCipher.decrypt(tampered, password)
            fail("被篡改的密文不该解出任何东西")
        } catch (e: IllegalArgumentException) {
            assertEquals("密码错误", e.message)
        }
    }

    @Test
    fun `tampered iv fails`() {
        val encrypted = ConfigCipher.encrypt("""{"secret":"x"}""", password)

        val tampered = mutateCipher(encrypted) { cipher ->
            val iv = Base64.getDecoder().decode(cipher.getString("iv"))
            iv[0] = (iv[0].toInt() xor 0xFF).toByte()
            cipher.put("iv", Base64.getEncoder().encodeToString(iv))
        }

        try {
            ConfigCipher.decrypt(tampered, password)
            fail("换掉 IV 后 GCM tag 必须校验失败")
        } catch (e: IllegalArgumentException) {
            assertEquals("密码错误", e.message)
        }
    }

    @Test
    fun `tampered salt fails`() {
        val encrypted = ConfigCipher.encrypt("""{"secret":"x"}""", password)

        // 换 salt = 派生出不同的 key → 解不开
        val tampered = mutateKdf(encrypted) { kdf ->
            val salt = ByteArray(16) { 0x42 }
            kdf.put("salt", Base64.getEncoder().encodeToString(salt))
        }

        try {
            ConfigCipher.decrypt(tampered, password)
            fail("换掉 salt 后必须解不开")
        } catch (e: IllegalArgumentException) {
            assertEquals("密码错误", e.message)
        }
    }

    @Test
    fun `malformed fields rejected`() {
        val encrypted = ConfigCipher.encrypt("x", password)

        expectMessage("salt 不是合法的 Base64") {
            ConfigCipher.decrypt(mutateKdf(encrypted) { it.put("salt", "!!!not-base64!!!") }, password)
        }
        expectMessage("payload 不是合法的 Base64") {
            ConfigCipher.decrypt(mutate(encrypted) { it.put("payload", "!!!not-base64!!!") }, password)
        }
        expectMessage("IV 应为 12 字节") {
            ConfigCipher.decrypt(
                mutateCipher(encrypted) { it.put("iv", Base64.getEncoder().encodeToString(ByteArray(8))) },
                password
            )
        }
        // 注意：payload 为空串在 parse 阶段就被拦下（"缺少 payload"），
        // decrypt 里那句「密文为空」实际上走不到 —— 属于防御性死代码，见报告。
        expectMessage("缺少 payload") {
            ConfigCipher.decrypt(mutate(encrypted) { it.put("payload", "") }, password)
        }
    }
}
