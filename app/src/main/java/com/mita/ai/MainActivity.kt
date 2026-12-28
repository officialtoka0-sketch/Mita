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

class MainActivity : ComponentActivity() {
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
        val model = i.getStringExtra("model"); val wake = i.getBooleanExtra("wake", false); val say = i.getStringExtra("say")
        val out = File(filesDir, "debug_state.txt")
        fun state(tag: String) = runCatching {
            out.appendText("[$tag] phase=${app.brain.phase.value} status=${app.brain.status.value} micOn=${app.brain.micOn.value} avatarLoaded=${AvatarEngine.loaded.value} avatarError=${AvatarEngine.error.value} overlay=${MitaService.overlayActive.value}\n" +
                "    reply=${app.brain.lastReply.value.take(300)}\n    stats=${app.stats.stats.value}\n    model=${app.settings.modelName} ctx=${app.settings.contextSize()} threads=${app.settings.threads()}\n")
        }
        app.appScope.launch {
            out.writeText("debug run started\n"); delay(8000); state("after-start")
            if (model != null) { runCatching { out.appendText("model: " + app.models.onPicked(Uri.fromFile(File(model))) + "\n") }.onFailure { out.appendText("model pick failed: $it\n") } }
            if (wake) { launch(Dispatchers.Main) { MitaService.start(this@MainActivity) }; app.brain.wake(); withTimeoutOrNull(240_000) { app.brain.phase.first { it == Phase.READY || it == Phase.ERROR } }; state("after-wake") }
            if (say != null) { app.brain.submit(say); delay(60_000); state("after-say") }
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
