package com.flykhan.openclash

import com.jcraft.jsch.ChannelExec
import com.jcraft.jsch.JSch
import com.jcraft.jsch.Session
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

/**
 * 一次性 SSH 命令执行器（基于 mwiede/jsch）。
 *
 * 为什么不用 sshj：sshj 的 curve25519 密钥交换依赖 JCE 的 X25519 KeyPairGenerator，
 * Android 的 Keystore provider 不支持，挂 BouncyCastle 也报 "no such algorithm: X25519"。
 * mwiede/jsch 自带 X25519 实现，纯 Java 可用。
 *
 * 注意：StrictHostKeyChecking 设为 no，接受任意主机密钥。局域网自用可接受，
 * 正式版本应改为校验 known_hosts 或首次连接展示指纹。
 */
object SshRunner {

    data class Result(val code: Int, val out: String, val err: String)

    @Throws(Exception::class)
    fun exec(
        host: String,
        port: Int,
        user: String,
        password: String,
        command: String,
        timeoutMs: Int = 30_000
    ): Result {
        val jsch = JSch()
        val session: Session = jsch.getSession(user, host, port)
        session.setPassword(password)
        session.setConfig("StrictHostKeyChecking", "no")
        session.setConfig("PreferredAuthentications", "password,keyboard-interactive")
        session.serverAliveInterval = 10_000
        session.connect(minOf(timeoutMs, 15_000))
        try {
            val channel = session.openChannel("exec") as ChannelExec
            channel.setCommand(command)
            channel.setInputStream(null)
            val errBuf = ByteArrayOutputStream()
            channel.setErrStream(errBuf)
            val input = channel.inputStream
            channel.connect(minOf(timeoutMs, 15_000))

            // 不能直接 readText()：JSch 的流在命令结束前不会 EOF，会永久阻塞。
            // 按 JSch 官方示例轮询 available() + isClosed()。
            val sb = StringBuilder()
            val buf = ByteArray(4096)
            val deadline = System.currentTimeMillis() + timeoutMs
            while (System.currentTimeMillis() < deadline) {
                while (input.available() > 0) {
                    val n = input.read(buf, 0, buf.size)
                    if (n < 0) break
                    sb.append(String(buf, 0, n, Charsets.UTF_8))
                }
                if (channel.isClosed) {
                    if (input.available() > 0) continue
                    break
                }
                TimeUnit.MILLISECONDS.sleep(80)
            }
            val code = if (channel.isClosed) channel.exitStatus else -1
            return Result(code, sb.toString(), errBuf.toString("UTF-8"))
        } finally {
            session.disconnect()
        }
    }
}