package com.flykhan.openclash

import android.app.Application
import com.google.android.material.color.DynamicColors
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 崩溃日志兜底。
 *
 * 荣耀等国产 ROM 会限制 adb logcat 的可读性（实测 ring buffer 0 B readable），
 * 导致崩溃时抓不到任何日志。这里把未捕获异常写到
 * /sdcard/Android/data/com.flykhan.openclash/files/crash.log，方便现场取证。
 */
class CrashApp : Application() {

    override fun onCreate() {
        super.onCreate()
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            try {
                val sw = StringWriter()
                throwable.printStackTrace(PrintWriter(sw))
                val ts = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())
                val dir = getExternalFilesDir(null) ?: filesDir
                File(dir, "crash.log").appendText(
                    "\n=== $ts (thread ${thread.name}) ===\n${sw}\n"
                )
            } catch (_: Throwable) {
                // 连日志都写不了，放弃
            }
            previous?.uncaughtException(thread, throwable)
        }
    }
}
