package com.mita.ai

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import com.mita.ai.avatar.AvatarEngine
import com.mita.ai.overlay.MitaService
import com.mita.ai.ui.MitaRoot
import com.mita.ai.ui.MitaTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File
import android.content.pm.ApplicationInfo
import com.mita.ai.core.Phase
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.withContext

class MainActivity : ComponentActivity() {
    companion object { private val debugOnce = java.util.concurrent.atomic.AtomicBoolean(false) }
    private val app get() = application as MitaApp

    private val pickGguf = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) app.appScope.launch {
            try { val info = app.models.onPicked(uri); toast(info) } catch (e: Exception) { toast(e.message ?: e.toString()) }
        }
    }
    private val pickGlb = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) app.appScope.launch(Dispatchers.IO) {
            try {
                val out = File(filesDir, "avatar.glb")
                contentResolver.openInputStream(uri)!!.use { i -> out.outputStream().use { o -> i.copyTo(o) } }
                app.settings.glbName = uri.lastPathSegment?.substringAfterLast('/') ?: "avatar.glb"
                launch(Dispatchers.Main) {
                    val ok = AvatarEngine.loadGlb(out)
                    toast(if (ok) "OK" else AvatarEngine.report.value)
                }
            } catch (e: Exception) { toast(e.message ?: e.toString()) }
        }
    }
    private val reqMic = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok -> if (ok) { if (MitaService.inst != null) MitaService.start(this); app.brain.toggleMic() } else toast("Microphone permission denied") }
    private val reqNotif = registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    /** Test hook for the CI emulator (debug builds only): am start -a com.mita.ai.DEBUG --es model PATH --ez wake true --es say TEXT */
    private fun handleDebugIntent(i: Intent?) {
        if (i?.action != "com.mita.ai.DEBUG" || (applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) == 0) return
        if (!debugOnce.compareAndSet(false, true)) return
        val model = i.getStringExtra("model"); val wake = i.getBooleanExtra("wake", false); val say = i.getStringExtra("say")
        val out = File(filesDir, "debug_state.txt")
        fun state(tag: String) = runCatching {
            out.appendText("[$tag] phase=${app.brain.phase.value} status=${app.brain.status.value} micOn=${app.brain.micOn.value} avatarLoaded=${AvatarEngine.loaded.value} avatarError=${AvatarEngine.error.value} overlay=${MitaService.overlayActive.value} frames=${AvatarEngine.frames} avatarSteps=${com.mita.ai.avatar.Avatar.steps} notReady=${AvatarEngine.notReady} noSwap=${AvatarEngine.noSwap} beginFailed=${AvatarEngine.beginFailed} attached=${AvatarEngine.isAttached} sleeping=${com.mita.ai.avatar.Avatar.isSleeping()}\n" +
                "    reply=${app.brain.lastReply.value.take(300)}\n    stats=${app.stats.stats.value}\n    model=${app.settings.modelName} ctx=${app.settings.contextSize()} threads=${app.settings.threads()}\n    pose=${com.mita.ai.avatar.Avatar.debugDump()}\n    rigdbg=${AvatarEngine.rigDebug()}\n    rig=${AvatarEngine.report.value.lineSequence().filter { it.isNotBlank() }.take(24).joinToString(" ; ")}\n")
        }
        val tts = i.getBooleanExtra("tts", false); val mic = i.getBooleanExtra("mic", false)
        val overlay = i.getBooleanExtra("overlay", false); val gestures = i.getStringExtra("gestures")
        fun shot(name: String) { out.appendText("[SHOT $name]\n") }
        app.appScope.launch {
            out.writeText("debug run started\n"); delay(8000); state("after-start")
            if (model != null) { runCatching { out.appendText("model: " + app.models.onPicked(Uri.fromFile(File(model))) + "\n") }.onFailure { out.appendText("model pick failed: $it\n") } }
            if (wake) { launch(Dispatchers.Main) { MitaService.start(this@MainActivity) }; app.brain.wake(); withTimeoutOrNull(240_000) { app.brain.phase.first { it == Phase.READY || it == Phase.ERROR } }; delay(2500); app.brain.stopTalking(); delay(7000); state("after-wake") }
            shot("home"); delay(4000)
            if (overlay) {
                launch(Dispatchers.Main) { app.settings.overlayOn = true; MitaService.start(this@MainActivity); delay(1500); MitaService.inst?.showOverlay() }
                delay(7000); state("after-overlay"); shot("overlay"); delay(3500)
            }
            if (gestures != null) for (g in gestures.split(",")) {
                com.mita.ai.avatar.Avatar.play(g); delay(1800)
                out.appendText("gesture $g current=${com.mita.ai.avatar.Avatar.currentGesture}\n"); shot("g_$g"); delay(3500)
            }
            if (tts) withContext(Dispatchers.IO) {
                for (text in listOf("Привет! Я Мита, очень рада тебя видеть.", "Hello! I am Mita, nice to meet you.")) {
                    val t0 = System.nanoTime()
                    try {
                        val a = app.brain.tts.synth(text)
                        val ms = (System.nanoTime() - t0) / 1_000_000
                        out.appendText("tts '${text.take(16)}' -> ${a?.samples?.size} samples @${a?.sampleRate} Hz (${if (a != null) a.samples.size * 1000L / a.sampleRate else 0} ms audio) generated in $ms ms\n")
                        if (a != null) { val p0 = System.nanoTime(); app.brain.tts.play(a) { }; out.appendText("   played in ${(System.nanoTime() - p0) / 1_000_000} ms\n") }
                    } catch (e: Throwable) { out.appendText("tts FAILED: $e\n" + e.stackTraceToString().take(900) + "\n") }
                }
            }
            if (mic) withContext(Dispatchers.IO) {
                try { val ok = app.brain.ears.start(); out.appendText("mic start -> $ok\n"); delay(4000); app.brain.ears.stop() }
                catch (e: Throwable) { out.appendText("mic start failed: $e\n") }
            }
            if (say != null) { app.brain.submit(say); delay(30_000); state("after-say"); app.brain.stopTalking() }
            state("final"); shot("final")
            out.appendText("debug run finished\n")
        }
    }

    private fun toast(s: String) = runOnUiThread { Toast.makeText(this, s, Toast.LENGTH_LONG).show() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        handleDebugIntent(intent)
        if (Build.VERSION.SDK_INT >= 33 && ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            reqNotif.launch(Manifest.permission.POST_NOTIFICATIONS)
        setContent {
            MitaTheme(app.settings.theme) {
                MitaRoot(
                    app = app,
                    onPickGguf = { pickGguf.launch(arrayOf("application/octet-stream", "*/*")) },
                    onPickGlb = { pickGlb.launch(arrayOf("model/gltf-binary", "application/octet-stream", "*/*")) },
                    onMic = {
                        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) app.brain.toggleMic()
                        else reqMic.launch(Manifest.permission.RECORD_AUDIO)
                    },
                    onOverlay = { want ->
                        if (want) {
                            if (!Settings.canDrawOverlays(this)) {
                                startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                            } else {
                                app.settings.overlayOn = true
                                MitaService.start(this)
                                MitaService.inst?.showOverlay()
                            }
                        } else { MitaService.inst?.hideOverlay() }
                    },
                    onStartService = { MitaService.start(this) },
                    onOpenAccessibility = { startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) },
                    onOpenOverlayPerm = { startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName"))) },
                )
            }
        }
    }
}
