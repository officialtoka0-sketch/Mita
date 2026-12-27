package com.mita.ai.overlay

import android.animation.ValueAnimator
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.os.IBinder
import android.provider.Settings
import android.view.Gravity
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import android.view.TextureView
import android.view.View
import android.view.ViewConfiguration
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.TextView
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.mita.ai.MainActivity
import com.mita.ai.MitaApp
import com.mita.ai.avatar.Avatar
import com.mita.ai.avatar.AvatarAssets
import com.mita.ai.avatar.AvatarEngine
import com.mita.ai.avatar.AvatarEvent
import com.mita.ai.core.Phase
import com.mita.ai.gesture.Move
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/**
 * Foreground service: keeps Mita alive in the background (mic + brain) and draws the 3D avatar over other apps.
 * The avatar can be dragged, pinch-resized, walks around the screen and teleports.
 */
class MitaService : Service() {
    companion object {
        val overlayActive = MutableStateFlow(false)
        @Volatile var inst: MitaService? = null
        private const val CH = "mita_bg"
        fun start(ctx: Context) = ContextCompat.startForegroundService(ctx, Intent(ctx, MitaService::class.java))
        fun stop(ctx: Context) { ctx.stopService(Intent(ctx, MitaService::class.java)) }
        fun canOverlay(ctx: Context) = Settings.canDrawOverlays(ctx)
    }

    private val app get() = application as MitaApp
    private val scope = CoroutineScope(Dispatchers.Main + SupervisorJob())
    private lateinit var wm: WindowManager
    private var root: FrameLayout? = null
    private var tv: TextureView? = null
    private var bubble: TextView? = null
    private var lp: WindowManager.LayoutParams? = null
    private var walkAnim: ValueAnimator? = null
    private var bubbleHide: Job? = null
    private var screenW = 0; private var screenH = 0

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        inst = this
        wm = getSystemService(WINDOW_SERVICE) as WindowManager
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Mita ai", NotificationManager.IMPORTANCE_LOW))
        promote()

        scope.launch { collectEvents() }
        scope.launch { app.brain.lastReply.collect { showBubble(it) } }
        scope.launch { autoBehaviour() }
        if (app.settings.overlayOn && canOverlay(this)) showOverlay()
    }

    /** (Re)declares the foreground service types; called again after the microphone permission is granted. */
    private fun promote() {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n: Notification = NotificationCompat.Builder(this, CH)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now).setContentTitle("Mita ai").setContentText("Mita is with you")
            .setContentIntent(open).setOngoing(true).build()
        var type = ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE
        if (checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) type = type or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
        try { startForeground(1, n, type) } catch (e: Exception) { startForeground(1, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        promote()
        when (intent?.action) {
            "show" -> if (canOverlay(this)) showOverlay()
            "hide" -> hideOverlay()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        val keep = app.settings.overlayOn; hideOverlay(); app.settings.overlayOn = keep; inst = null; scope.cancel(); super.onDestroy()
    }

    // ───────────── overlay window ─────────────

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()

    fun showOverlay() {
        if (root != null) return
        // after a process restart the engine has no model yet
        if (!AvatarEngine.loaded.value) runCatching { AvatarEngine.loadGlb(AvatarAssets.ensureDefault(this)) }
        val dm = resources.displayMetrics; screenW = dm.widthPixels; screenH = dm.heightPixels
        val s = app.settings
        val avW = dp(s.overlayWidthDp)
        val winW = max(avW, dp(240))
        val avH = (avW / AvatarEngine.aspect).toInt()
        val bubbleH = dp(70)

        val container = FrameLayout(this)
        val t = TextureView(this).apply { isOpaque = false }
        container.addView(t, FrameLayout.LayoutParams(avW, avH, Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL))
        val b = TextView(this).apply {
            setTextColor(Color.WHITE); textSize = 13f; setPadding(dp(10), dp(6), dp(10), dp(6)); maxLines = 3
            background = GradientDrawable().apply { cornerRadius = dp(14).toFloat(); setColor(Color.argb(200, 20, 20, 28)) }
            visibility = View.GONE
        }
        container.addView(b, FrameLayout.LayoutParams(winW, FrameLayout.LayoutParams.WRAP_CONTENT, Gravity.TOP))

        val p = WindowManager.LayoutParams(
            winW, avH + bubbleH, WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL or WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            PixelFormat.TRANSLUCENT
        ).apply { gravity = Gravity.TOP or Gravity.START; x = s.overlayX; y = s.overlayY }

        container.setOnTouchListener(touch(container, p))
        wm.addView(container, p)
        root = container; tv = t; bubble = b; lp = p
        try { AvatarEngine.attach(this, t) } catch (e: Throwable) { android.util.Log.e("MitaService", "attach failed", e) }
        overlayActive.value = true
        s.overlayOn = true
    }

    fun hideOverlay() {
        walkAnim?.cancel()
        val r = root ?: run { overlayActive.value = false; return }
        AvatarEngine.detach()
        runCatching { wm.removeView(r) }
        root = null; tv = null; bubble = null; lp = null
        overlayActive.value = false
        app.settings.overlayOn = false
    }

    fun resizeOverlay(newDp: Int) {
        val r = root ?: return; val p = lp ?: return
        val s = app.settings
        s.overlayWidthDp = newDp.coerceIn(120, 520)
        val avW = dp(s.overlayWidthDp); val winW = max(avW, dp(240)); val avH = (avW / AvatarEngine.aspect).toInt()
        p.width = winW; p.height = avH + dp(70)
        tv?.let { v -> v.layoutParams = (v.layoutParams as FrameLayout.LayoutParams).also { it.width = avW; it.height = avH } }
        bubble?.let { v -> v.layoutParams = (v.layoutParams as FrameLayout.LayoutParams).also { it.width = winW } }
        runCatching { wm.updateViewLayout(r, p) }
    }

    private fun touch(v: View, p: WindowManager.LayoutParams): View.OnTouchListener {
        val slop = ViewConfiguration.get(this).scaledTouchSlop
        var downX = 0f; var downY = 0f; var startX = 0; var startY = 0; var dragging = false
        val scale = ScaleGestureDetector(this, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
            override fun onScale(d: ScaleGestureDetector): Boolean { resizeOverlay((app.settings.overlayWidthDp * d.scaleFactor).toInt()); return true }
        })
        val gd = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onSingleTapConfirmed(e: MotionEvent): Boolean {
                Avatar.play(listOf("surprised", "giggle", "embarrassed", "wink", "wave_small", "hmm_tilt", "blush_cover_face").random()); return true
            }
            override fun onDoubleTap(e: MotionEvent): Boolean { app.brain.toggleMic(); Avatar.play("listen_ear"); return true }
            override fun onLongPress(e: MotionEvent) {
                startActivity(Intent(this@MitaService, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP))
            }
        })
        return View.OnTouchListener { _, ev ->
            gd.onTouchEvent(ev); scale.onTouchEvent(ev)
            if (scale.isInProgress) return@OnTouchListener true
            when (ev.actionMasked) {
                MotionEvent.ACTION_DOWN -> { downX = ev.rawX; downY = ev.rawY; startX = p.x; startY = p.y; dragging = false; walkAnim?.cancel() }
                MotionEvent.ACTION_MOVE -> if (ev.pointerCount == 1) {
                    val dx = ev.rawX - downX; val dy = ev.rawY - downY
                    if (dragging || abs(dx) > slop || abs(dy) > slop) {
                        dragging = true
                        p.x = (startX + dx).toInt(); p.y = (startY + dy).toInt()
                        runCatching { wm.updateViewLayout(root, p) }
                    }
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> if (dragging) { app.settings.overlayX = p.x; app.settings.overlayY = p.y }
            }
            true
        }
    }

    // ───────────── bubble ─────────────

    private fun showBubble(text: String) {
        val b = bubble ?: return
        if (text.isBlank()) { b.visibility = View.GONE; return }
        b.text = text.takeLast(160); b.visibility = View.VISIBLE
        bubbleHide?.cancel()
        bubbleHide = scope.launch { delay(7000); bubble?.visibility = View.GONE }
    }

    // ───────────── movement ─────────────

    private suspend fun collectEvents() {
        Avatar.events.collect { ev ->
            val p = lp ?: return@collect
            when (ev) {
                is AvatarEvent.Walk -> {
                    val w = p.width
                    val maxX = max(0, screenW - w)
                    val dir = when (ev.move) { Move.WALK_LEFT -> -1; Move.WALK_RIGHT -> 1; else -> if (p.x > maxX / 2) -1 else 1 }
                    val dist = (screenW * 0.35f).toInt()
                    val to = (p.x + dir * dist).coerceIn(-w / 4, maxX + w / 4)
                    Avatar.walkFacing = if (dir > 0) 70f else -70f
                    walkAnim?.cancel()
                    walkAnim = ValueAnimator.ofInt(p.x, to).apply {
                        duration = (ev.seconds * 1000).toLong()
                        addUpdateListener { a -> p.x = a.animatedValue as Int; runCatching { root?.let { wm.updateViewLayout(it, p) } } }
                        addListener(object : android.animation.AnimatorListenerAdapter() {
                            override fun onAnimationEnd(animation: android.animation.Animator) { app.settings.overlayX = p.x; Avatar.walkFacing = 0f }
                        })
                        start()
                    }
                }
                is AvatarEvent.TeleportNow -> {
                    val maxX = max(1, screenW - p.width); val maxY = max(1, screenH - p.height)
                    p.x = (Math.random() * maxX).toInt(); p.y = (maxY * (0.1 + Math.random() * 0.7)).toInt()
                    runCatching { root?.let { wm.updateViewLayout(it, p) } }
                    app.settings.overlayX = p.x; app.settings.overlayY = p.y
                }
                is AvatarEvent.Jump -> {
                    val y0 = p.y
                    ValueAnimator.ofInt(0, -dp(70), 0).apply {
                        duration = (ev.seconds * 600).toLong()
                        addUpdateListener { a -> p.y = y0 + (a.animatedValue as Int); runCatching { root?.let { wm.updateViewLayout(it, p) } } }
                        start()
                    }
                }
            }
        }
    }

    /** Random life: walks, looks around, teleports while idle. */
    private suspend fun autoBehaviour() {
        while (true) {
            delay(10_000L + (Math.random() * 20_000).toLong())
            val brainIdle = app.brain.phase.value == Phase.READY
            if (!brainIdle || root == null) continue
            val s = app.settings
            val pool = if (s.autoWalk) listOf("walk_right", "walk_left", "walk_around", "tp", "look_around", "stretch", "pose_idle_b", "fidget", "hop_small", "wait_pose")
            else listOf("look_around", "stretch", "pose_idle_b", "fidget", "wait_pose")
            Avatar.play(pool.random())
        }
    }
}
