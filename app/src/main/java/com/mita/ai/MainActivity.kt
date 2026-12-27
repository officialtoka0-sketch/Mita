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

    private fun toast(s: String) = runOnUiThread { Toast.makeText(this, s, Toast.LENGTH_LONG).show() }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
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
