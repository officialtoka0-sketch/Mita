package com.mita.ai.core

import android.content.Context
import android.os.Build
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Saves the stack trace of a crash to a file so it can be shown (and copied) inside the app on the next start. */
object CrashLog {
    private fun file(ctx: Context) = File(ctx.filesDir, "last_crash.txt")

    fun install(ctx: Context) {
        val app = ctx.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try {
                val sw = StringWriter(); e.printStackTrace(PrintWriter(sw))
                val head = "Mita ai 1.0 | ${SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date())} | ${Build.MANUFACTURER} ${Build.MODEL} | Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) | thread ${t.name}\n"
                file(app).writeText(head + sw.toString().take(12000))
            } catch (_: Throwable) { }
            previous?.uncaughtException(t, e)
        }
    }

    fun read(ctx: Context): String? = try { file(ctx).takeIf { it.exists() }?.readText()?.takeIf { it.isNotBlank() } } catch (_: Throwable) { null }
    fun clear(ctx: Context) { try { file(ctx).delete() } catch (_: Throwable) { } }
}
