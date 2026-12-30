package com.mita.ai.avatar

import com.mita.ai.gesture.E
import com.mita.ai.gesture.Gesture
import com.mita.ai.gesture.Gestures
import com.mita.ai.gesture.J
import com.mita.ai.gesture.Move
import kotlinx.coroutines.flow.MutableSharedFlow
import java.util.concurrent.ConcurrentLinkedQueue
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin

/** Facial channels the renderer maps to the model's morph targets. */
enum class Ch { BLINK, SMILE, JOY, ANGRY, SAD, SURPRISED, BLUSH, WINK_L, WINK_R, TROUBLED, SMUG, POUT, TEAR, TONGUE, MOUTH, MOUTH_I, MOUTH_U, MOUTH_E, MOUTH_O, GAG_HEART, GAG_SPIRAL, GAG_STAR }

/** One evaluated frame of the avatar. */
class PoseFrame {
    val n = J.values().size
    val p = FloatArray(n); val r = FloatArray(n); val y = FloatArray(n)
    var hipsX = 0f; var hipsY = 0f; var hipsZ = 0f   // fractions of model height
    val ch = FloatArray(Ch.values().size)
    var rootYaw = 0f; var rootScale = 1f
}

sealed class AvatarEvent {
    data class Walk(val move: Move, val seconds: Float) : AvatarEvent()
    object TeleportNow : AvatarEvent()
    data class Jump(val seconds: Float) : AvatarEvent()
}

/** Command bus + animation driver. Anything can call play()/mouth(); the renderer calls step() every frame. */
object Avatar {
    private val queue = ConcurrentLinkedQueue<String>()
    @Volatile private var mouthTarget = 0f
    @Volatile private var sleepFlag = true
    @Volatile private var thinkFlag = false
    /** Where the avatar should face while walking (degrees about Y); the overlay service sets it. */
    @Volatile var walkFacing = 0f
    @Volatile var steps = 0L
    val events = MutableSharedFlow<AvatarEvent>(extraBufferCapacity = 16)
    val currentGesture: String? get() = cur?.id

    /** Text snapshot of the current (smoothed) pose, used by the CI smoke test. */
    fun debugDump(): String {
        val s = smooth; val sb = StringBuilder()
        for (j in listOf(J.UA_L, J.UA_R, J.LA_L, J.LA_R, J.HEAD, J.HIPS, J.SPINE)) sb.append("${j.name}(p=${s.p[j.ordinal].toInt()},r=${s.r[j.ordinal].toInt()},y=${s.y[j.ordinal].toInt()}) ")
        sb.append("gesture=${cur?.id} sleeping=$sleepFlag think=$thinkFlag clock=${clock.toInt()}")
        return sb.toString()
    }

    fun play(id: String) { if (Gestures.get(id) != null) queue.add(id) }
    fun mouth(v: Float) { mouthTarget = v.coerceIn(0f, 1f) }
    fun sleeping(b: Boolean) { sleepFlag = b }
    fun thinking(b: Boolean) { thinkFlag = b }
    fun isSleeping() = sleepFlag

    // ── driver state (render thread only) ──
    private var cur: Gesture? = null
    private var curStart = 0f
    private var clock = 0f
    private var teleported = false
    private var lastExpr: Map<E, Float> = emptyMap()
    private var lastExprEnd = 0f
    private var nextBlink = 2.5f
    private var blinkT = -1f
    private var visT = 0f
    private var visIdx = 0
    private var yawSmooth = 0f
    private var mouthSmooth = 0f
    private val smooth = PoseFrame()
    private val target = PoseFrame()

    private fun ease(x: Float): Float { val t = x.coerceIn(0f, 1f); return t * t * (3f - 2f * t) }

    private fun eChannel(e: E): Ch = when (e) {
        E.SMILE -> Ch.SMILE; E.JOY -> Ch.JOY; E.ANGRY -> Ch.ANGRY; E.SAD -> Ch.SAD; E.SURPRISED -> Ch.SURPRISED
        E.BLUSH -> Ch.BLUSH; E.WINK_L -> Ch.WINK_L; E.WINK_R -> Ch.WINK_R; E.TROUBLED -> Ch.TROUBLED; E.SMUG -> Ch.SMUG
        E.CLOSED_EYES -> Ch.BLINK; E.OPEN_MOUTH -> Ch.MOUTH; E.POUT -> Ch.POUT; E.TEAR -> Ch.TEAR; E.TONGUE -> Ch.TONGUE
        E.HEART_EYES -> Ch.GAG_HEART; E.SPIRAL_EYES -> Ch.GAG_SPIRAL; E.STAR_EYES -> Ch.GAG_STAR
    }

    private fun addGesture(f: PoseFrame, g: Gesture, t: Float, w: Float) {
        if (w <= 0f) return
        for ((j, v) in g.pose) { val i = j.ordinal; f.p[i] += v.p * w; f.r[i] += v.r * w; f.y[i] += v.y * w }
        for (o in g.osc) {
            val s = sin((t * o.hz * 2.0 * PI + o.phase).toFloat()) * o.amp * w
            when (o.axis) {
                0 -> f.p[o.joint.ordinal] += s; 1 -> f.r[o.joint.ordinal] += s; 2 -> f.y[o.joint.ordinal] += s
                3 -> f.hipsY += s; 4 -> f.hipsX += s; 5 -> f.hipsZ += s
            }
        }
        if (g.walkCycle) {
            val ph = (t * 1.7 * 2.0 * PI).toFloat(); val s = sin(ph)
            f.p[J.TH_L.ordinal] += 28f * s * w; f.p[J.TH_R.ordinal] -= 28f * s * w
            f.p[J.SHIN_L.ordinal] -= 30f * max(0f, sin(ph + 1.6f)) * w; f.p[J.SHIN_R.ordinal] -= 30f * max(0f, sin(ph + 1.6f + PI.toFloat())) * w
            f.p[J.UA_L.ordinal] -= 18f * s * w; f.p[J.UA_R.ordinal] += 18f * s * w
            f.hipsY += 0.008f * abs(s) * w
            f.y[J.SPINE.ordinal] += 5f * s * w
        }
    }

    /** Advance the animation. Returns the smoothed frame (valid until the next call). */
    fun step(dt: Float): PoseFrame {
        clock += dt; steps++
        // new gesture requests (the latest wins)
        while (true) { val req = queue.poll() ?: break; startGesture(req) }

        val f = target
        java.util.Arrays.fill(f.p, 0f); java.util.Arrays.fill(f.r, 0f); java.util.Arrays.fill(f.y, 0f); java.util.Arrays.fill(f.ch, 0f)
        f.hipsX = 0f; f.hipsY = 0f; f.hipsZ = 0f; f.rootScale = 1f

        // baseline: idle pose + state
        val idle = Gestures.get("pose_idle_a")!!
        // arms relaxed
        f.r[J.UA_L.ordinal] = 10f; f.r[J.UA_R.ordinal] = 10f; f.p[J.LA_L.ordinal] = 14f; f.p[J.LA_R.ordinal] = 14f
        // breathing + micro motion
        f.p[J.CHEST.ordinal] += 1.3f * sin(clock * 1.7f); f.y[J.HEAD.ordinal] += 3f * sin(clock * 0.37f); f.r[J.HIPS.ordinal] += 1.2f * sin(clock * 0.5f)
        f.p[J.HEAD.ordinal] += 1.5f * sin(clock * 0.6f + 1f)

        val g = cur
        val sleeping = sleepFlag
        var gW = 0f
        if (sleeping) {
            addGesture(f, Gestures.get("sleep")!!, clock, 1f)
            for ((e, v) in Gestures.get("sleep")!!.expr) f.ch[eChannel(e).ordinal] = max(f.ch[eChannel(e).ordinal], v)
        } else {
            if (g != null) {
                val t = clock - curStart
                gW = ease(t / 0.3f) * ease((g.dur - t) / 0.45f)
                if (t > g.dur) { lastExpr = g.expr; lastExprEnd = clock + 1.2f; cur = null }
                else {
                    val loopT = t
                    addGesture(f, g, loopT, gW)
                    for ((e, v) in g.expr) { val c = eChannel(e).ordinal; f.ch[c] = max(f.ch[c], v * gW) }
                    handleMove(g, t, f)
                }
            }
            if (cur == null && lastExprEnd > clock) {
                val k = ((lastExprEnd - clock) / 1.2f).coerceIn(0f, 1f)
                for ((e, v) in lastExpr) { val c = eChannel(e).ordinal; f.ch[c] = max(f.ch[c], v * k) }
            }
            // thinking pose when nothing else is going on
            val baseW = 1f - gW
            if (thinkFlag && baseW > 0f) {
                addGesture(f, Gestures.get("hmm_tilt")!!, clock, baseW * 0.8f)
                f.ch[Ch.TROUBLED.ordinal] = max(f.ch[Ch.TROUBLED.ordinal], 0.3f * baseW)
            } else if (mouthTarget > 0.05f && baseW > 0f) {
                addGesture(f, Gestures.get("speaking_idle")!!, clock, baseW * 0.8f)
                f.ch[Ch.SMILE.ordinal] = max(f.ch[Ch.SMILE.ordinal], 0.3f * baseW)
            } else if (baseW > 0f) {
                addGesture(f, idle, clock, baseW * 0.5f)
            }
        }

        // blinking
        if (blinkT < 0f && clock > nextBlink) { blinkT = 0f }
        if (blinkT >= 0f) {
            blinkT += dt
            val b = 1f - abs(blinkT / 0.09f - 1f)
            f.ch[Ch.BLINK.ordinal] = max(f.ch[Ch.BLINK.ordinal], b.coerceIn(0f, 1f))
            if (blinkT > 0.18f) { blinkT = -1f; nextBlink = clock + 2.2f + (Math.random() * 3.5).toFloat() }
        }

        // lip sync: smooth mouth, rotate through vowels
        mouthSmooth += (mouthTarget - mouthSmooth) * (1f - exp(-dt * 30f))
        visT += dt
        if (visT > 0.11f) { visT = 0f; visIdx = (Math.random() * 4).toInt() }
        f.ch[Ch.MOUTH.ordinal] = max(f.ch[Ch.MOUTH.ordinal], mouthSmooth)
        val vi = when (visIdx) { 0 -> Ch.MOUTH_I; 1 -> Ch.MOUTH_U; 2 -> Ch.MOUTH_E; else -> Ch.MOUTH_O }
        f.ch[vi.ordinal] = mouthSmooth * 0.5f

        // root yaw (facing) smoothing
        val wantYaw = if (g != null && g.move != Move.NONE && (g.move == Move.WALK_LEFT || g.move == Move.WALK_RIGHT || g.move == Move.WALK_RANDOM)) walkFacing else 0f
        yawSmooth += (wantYaw - yawSmooth) * (1f - exp(-dt * 6f))
        f.rootYaw += yawSmooth

        // blend towards target (natural transitions between gestures)
        val k = 1f - exp(-dt * 14f)
        val s = smooth
        for (i in 0 until f.n) { s.p[i] += (f.p[i] - s.p[i]) * k; s.r[i] += (f.r[i] - s.r[i]) * k; s.y[i] += (f.y[i] - s.y[i]) * k }
        for (i in s.ch.indices) { val kk = if (i == Ch.MOUTH.ordinal || i >= Ch.MOUTH_I.ordinal || i == Ch.BLINK.ordinal) 1f else 1f - exp(-dt * 10f); s.ch[i] += (f.ch[i] - s.ch[i]) * kk }
        s.hipsX = f.hipsX; s.hipsY = f.hipsY; s.hipsZ = f.hipsZ; s.rootYaw = f.rootYaw; s.rootScale = f.rootScale
        return s
    }

    private fun startGesture(id: String) {
        val g = Gestures.get(id) ?: return
        if (sleepFlag && g.cat != "state") return
        cur = g; curStart = clock; teleported = false
        when (g.move) {
            Move.WALK_LEFT, Move.WALK_RIGHT, Move.WALK_RANDOM -> events.tryEmit(AvatarEvent.Walk(g.move, g.dur))
            Move.JUMP -> events.tryEmit(AvatarEvent.Jump(g.dur))
            else -> {}
        }
    }

    private fun handleMove(g: Gesture, t: Float, f: PoseFrame) {
        when (g.move) {
            Move.SPIN -> {
                val turns = if (g.id.contains("twice") || g.id.contains("dance_spin")) 2f else 1f
                f.rootYaw += 360f * turns * ease(t / g.dur)
            }
            Move.JUMP -> f.hipsY += 0.12f * sin((t / g.dur).coerceIn(0f, 1f) * PI.toFloat())
            Move.TELEPORT -> {
                val u = t / g.dur
                f.rootYaw += 720f * ease(u)
                f.rootScale = when { u < 0.4f -> 1f - ease(u / 0.4f); u < 0.5f -> 0f; else -> ease((u - 0.5f) / 0.4f) }.coerceAtLeast(0.001f)
                if (!teleported && u >= 0.45f) { teleported = true; events.tryEmit(AvatarEvent.TeleportNow) }
            }
            else -> {}
        }
    }
}
