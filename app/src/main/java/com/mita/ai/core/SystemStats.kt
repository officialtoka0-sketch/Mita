package com.mita.ai.core

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Debug
import android.os.Process
import android.os.StatFs
import android.os.SystemClock
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File

data class Stats(
    val ramTotalMb: Long = 0, val ramUsedMb: Long = 0, val ramAvailMb: Long = 0,
    val diskTotalGb: Float = 0f, val diskFreeGb: Float = 0f,
    val appMb: Long = 0, val cpuTempC: Float? = null, val tempIsBattery: Boolean = false, val appCpuPct: Float = 0f,
)

class SystemStats(private val ctx: Context) {
    private val _stats = MutableStateFlow(Stats())
    val stats: StateFlow<Stats> = _stats
    private var lastCpu = Process.getElapsedCpuTime()
    private var lastWall = SystemClock.elapsedRealtime()
    private val cores = Runtime.getRuntime().availableProcessors()

    suspend fun run() {
        val am = ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        while (true) {
            try { _stats.value = read(am) } catch (_: Exception) { }
            delay(1500)
        }
    }

    fun totalMb(): Long {
        val mi = ActivityManager.MemoryInfo()
        (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
        return mi.totalMem / 1048576
    }

    fun availMb(): Long {
        val mi = ActivityManager.MemoryInfo()
        (ctx.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager).getMemoryInfo(mi)
        return mi.availMem / 1048576
    }

    private fun read(am: ActivityManager): Stats {
        val mi = ActivityManager.MemoryInfo(); am.getMemoryInfo(mi)
        val total = mi.totalMem / 1048576; val avail = mi.availMem / 1048576
        val sf = StatFs(ctx.filesDir.absolutePath)
        val dTotal = sf.totalBytes / 1e9f; val dFree = sf.availableBytes / 1e9f
        val pss = Debug.MemoryInfo().also { Debug.getMemoryInfo(it) }.totalPss / 1024L
        val now = SystemClock.elapsedRealtime(); val cpu = Process.getElapsedCpuTime()
        val pct = ((cpu - lastCpu).toFloat() / (now - lastWall).coerceAtLeast(1) / cores * 100f).coerceIn(0f, 100f)
        lastCpu = cpu; lastWall = now
        var temp = cpuTemp(); var batt = false
        if (temp == null) { temp = batteryTemp(); batt = temp != null }
        return Stats(total, total - avail, avail, dTotal, dFree, pss, temp, batt, pct)
    }

    private var thermalBlocked = false

    private fun cpuTemp(): Float? {
        if (thermalBlocked) return null
        return try {
            val zones = File("/sys/class/thermal").listFiles { f -> f.name.startsWith("thermal_zone") }
            if (zones == null || zones.isEmpty()) { thermalBlocked = true; return null }
            val vals = zones.mapNotNull { z ->
                val type = File(z, "type").takeIf { it.canRead() }?.readText()?.trim()?.lowercase() ?: return@mapNotNull null
                if (!(type.contains("cpu") || type.contains("soc") || type.contains("tsens") || type.contains("big") || type.contains("mid"))) return@mapNotNull null
                val raw = File(z, "temp").takeIf { it.canRead() }?.readText()?.trim()?.toFloatOrNull() ?: return@mapNotNull null
                val c = if (raw > 1000f) raw / 1000f else raw
                if (c in 10f..120f) c else null
            }
            if (vals.isEmpty()) { thermalBlocked = true; null } else vals.max()
        } catch (_: Exception) { null }
    }

    private fun batteryTemp(): Float? {
        val i: Intent? = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val t = i?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, -1) ?: -1
        return if (t > 0) t / 10f else null
    }
}
