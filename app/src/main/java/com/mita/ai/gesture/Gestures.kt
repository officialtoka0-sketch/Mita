package com.mita.ai.gesture

/**
 * Procedural gesture library (no authored animation clips needed).
 *
 * Joint rotations are described in a rig-independent "semantic" space (degrees):
 *   p = pitch  : swing forward (arms/legs/torso/head bend forward = positive)
 *   r = roll   : swing sideways (arms/legs: outward = positive; torso/head: toward the character's left = positive)
 *   y = twist  : rotation about the bone's own axis (torso/head: turn toward the character's left = positive)
 * Arms are measured from "hanging straight down" (r = 0). AvatarRig converts this to real bone rotations.
 */
enum class J { HIPS, SPINE, CHEST, NECK, HEAD, SH_L, SH_R, UA_L, UA_R, LA_L, LA_R, HAND_L, HAND_R, TH_L, TH_R, SHIN_L, SHIN_R }

/** Face expressions (morph targets). */
enum class E { SMILE, JOY, ANGRY, SAD, SURPRISED, BLUSH, WINK_L, WINK_R, TROUBLED, SMUG, CLOSED_EYES, OPEN_MOUTH, POUT, TEAR, TONGUE, HEART_EYES, SPIRAL_EYES, STAR_EYES }

/** Movements of the whole avatar (handled by the overlay service / avatar root). */
enum class Move { NONE, WALK_LEFT, WALK_RIGHT, WALK_RANDOM, TELEPORT, SPIN, JUMP }

data class V(val p: Float = 0f, val r: Float = 0f, val y: Float = 0f)

/** axis: 0=pitch 1=roll 2=twist 3=hips up/down 4=hips left/right 5=hips forward/back (3..5 in fractions of model height) */
data class Osc(val joint: J, val axis: Int, val amp: Float, val hz: Float, val phase: Float = 0f)

data class Gesture(
    val id: String,
    val cat: String,
    val dur: Float,
    val pose: Map<J, V>,
    val osc: List<Osc>,
    val expr: Map<E, Float>,
    val move: Move,
    val walkCycle: Boolean = false,
)

private class GB(val id: String, val cat: String, val dur: Float) {
    val pose = HashMap<J, V>()
    val osc = ArrayList<Osc>()
    val expr = HashMap<E, Float>()
    var move = Move.NONE
    var walk = false

    fun mv(m: Move) { move = m }
    fun j(j: J, p: Float = 0f, r: Float = 0f, y: Float = 0f) { pose[j] = V(p, r, y) }
    fun armR(ua: V = V(), la: V = V(), hd: V = V()) { pose[J.UA_R] = ua; pose[J.LA_R] = la; pose[J.HAND_R] = hd }
    fun armL(ua: V = V(), la: V = V(), hd: V = V()) { pose[J.UA_L] = ua; pose[J.LA_L] = la; pose[J.HAND_L] = hd }
    /** Mirrored: the same semantic values for both arms (twist is mirrored automatically). */
    fun arms(ua: V = V(), la: V = V(), hd: V = V()) {
        armR(ua, la, hd); armL(ua.copy(y = -ua.y), la.copy(y = -la.y), hd.copy(y = -hd.y))
    }
    fun legs(th: V = V(), sh: V = V()) { pose[J.TH_L] = th; pose[J.TH_R] = th; pose[J.SHIN_L] = sh; pose[J.SHIN_R] = sh }
    fun o(j: J, axis: Int, amp: Float, hz: Float, phase: Float = 0f) { osc.add(Osc(j, axis, amp, hz, phase)) }
    fun e(vararg x: Pair<E, Float>) { x.forEach { expr[it.first] = it.second } }
    fun bounce(amp: Float = 0.012f, hz: Float = 2f) = o(J.HIPS, 3, amp, hz * 2f)
    fun sway(amp: Float = 0.015f, hz: Float = 1f) { o(J.HIPS, 4, amp, hz); o(J.HIPS, 1, amp * 200f, hz) }
}

object Gestures {
    val all = LinkedHashMap<String, Gesture>()
    fun get(id: String): Gesture? = all[id] ?: all[alias[id.lowercase()] ?: ""]
    val categories: Map<String, List<String>> get() = all.values.groupBy({ it.cat }, { it.id })

    private val alias = mapOf(
        "hi" to "wave", "hello" to "wave", "bye" to "wave_big", "goodbye" to "wave_big", "smile" to "smile_gentle",
        "laugh" to "laugh", "yes" to "nod", "no" to "shake_head", "sad" to "sad_head_down", "angry" to "angry_cross_arms",
        "shy" to "embarrassed", "blush" to "blush_cover_face", "dance" to "dance_cute", "teleport" to "tp", "heart" to "heart_hands",
        "kiss" to "blow_kiss", "think" to "think_chin", "sleep" to "sleep", "walk" to "walk_right", "jump" to "jump",
        "love" to "heart_hands", "cry" to "cry", "happy" to "happy_hop", "surprise" to "surprised", "tp_random" to "tp",
    )

    private fun g(id: String, cat: String, dur: Float, block: GB.() -> Unit) {
        val b = GB(id, cat, dur); b.block()
        all[id] = Gesture(id, cat, dur, b.pose, b.osc, b.expr, b.move, b.walk)
    }

    init {
        // ───────── GREETINGS ─────────
        g("wave", "greeting", 2.6f) { armR(V(r = 150f), V(r = -10f)); o(J.LA_R, 1, 22f, 2.6f); e(E.SMILE to 0.8f); j(J.HEAD, r = 5f) }
        g("wave_big", "greeting", 3.2f) { armR(V(r = 165f), V(r = -5f)); o(J.UA_R, 1, 8f, 2.2f); o(J.LA_R, 1, 28f, 2.8f); e(E.JOY to 0.8f); bounce(0.006f, 1.5f) }
        g("wave_small", "greeting", 2.0f) { armR(V(p = 30f, r = 50f), V(p = 95f)); o(J.HAND_R, 1, 20f, 3f); e(E.SMILE to 0.6f) }
        g("wave_both", "greeting", 3.0f) { arms(V(r = 150f), V(r = -10f)); o(J.LA_R, 1, 22f, 2.4f); o(J.LA_L, 1, 22f, 2.4f, 3.1f); e(E.JOY to 0.9f) }
        g("hello_bow", "greeting", 2.8f) { j(J.SPINE, p = 22f); j(J.CHEST, p = 8f); j(J.HEAD, p = 12f); arms(V(p = 15f, r = 8f), V(p = 25f)); e(E.SMILE to 0.7f) }
        g("bow_deep", "greeting", 3.2f) { j(J.SPINE, p = 38f); j(J.CHEST, p = 14f); j(J.HEAD, p = 10f); arms(V(p = 20f, r = 6f), V(p = 15f)); e(E.CLOSED_EYES to 0.5f) }
        g("curtsy", "greeting", 3.0f) { j(J.SPINE, p = 10f); j(J.HEAD, p = 8f); arms(V(p = 20f, r = 30f), V(p = 30f)); legs(V(p = 18f), V(p = -30f)); j(J.HIPS, p = 0f); o(J.HIPS, 3, -0.04f, 0.3f); e(E.SMILE to 0.8f) }
        g("salute", "greeting", 2.2f) { armR(V(p = 10f, r = 120f), V(p = 140f, r = -60f)); j(J.HEAD, p = -3f); e(E.SMUG to 0.5f, E.SMILE to 0.4f) }
        g("hands_together_hello", "greeting", 2.8f) { arms(V(p = 35f, r = 12f), V(p = 100f, r = -35f)); j(J.HEAD, r = 6f, p = 5f); e(E.SMILE to 0.9f) }
        g("welcome_open_arms", "greeting", 3.0f) { arms(V(p = 20f, r = 70f), V(p = 25f)); j(J.CHEST, p = -4f); e(E.JOY to 0.7f) }
        g("peace_greet", "greeting", 2.4f) { armR(V(p = 50f, r = 60f), V(p = 110f)); j(J.HEAD, r = 8f); e(E.WINK_R to 0.7f, E.SMILE to 0.8f) }
        g("hi_five_offer", "greeting", 2.4f) { armR(V(p = 40f, r = 110f), V(p = 30f)); o(J.HAND_R, 0, 8f, 2f); e(E.JOY to 0.7f) }

        // ───────── AGREE / THINK ─────────
        g("nod", "reaction", 1.6f) { j(J.HEAD, p = 6f); o(J.HEAD, 0, 11f, 2.2f); e(E.SMILE to 0.4f) }
        g("nod_big", "reaction", 2.0f) { j(J.HEAD, p = 8f); o(J.HEAD, 0, 16f, 2.0f); o(J.SPINE, 0, 4f, 2.0f); e(E.JOY to 0.5f) }
        g("nod_slow", "reaction", 2.2f) { j(J.HEAD, p = 6f); o(J.HEAD, 0, 9f, 1.0f); e(E.SMILE to 0.3f) }
        g("shake_head", "reaction", 1.8f) { o(J.HEAD, 2, 22f, 2.6f); e(E.TROUBLED to 0.4f) }
        g("no_hand", "reaction", 2.0f) { armR(V(p = 55f, r = 40f), V(p = 85f)); o(J.LA_R, 1, 22f, 3.0f); o(J.HEAD, 2, 10f, 2.4f); e(E.TROUBLED to 0.3f) }
        g("think_chin", "think", 3.2f) { armR(V(p = 50f, r = 5f), V(p = 135f, r = -20f)); j(J.HEAD, p = 6f, r = 8f, y = 8f); j(J.SPINE, y = 4f); e(E.TROUBLED to 0.3f) }
        g("think_scratch_head", "think", 3.0f) { armR(V(p = 20f, r = 140f), V(p = 110f)); o(J.HAND_R, 1, 12f, 3.5f); j(J.HEAD, r = 10f); e(E.TROUBLED to 0.6f) }
        g("ponder_look_up", "think", 3.0f) { j(J.HEAD, p = -14f, y = 10f); j(J.NECK, p = -6f); armL(V(p = 40f), V(p = 120f)); e(E.TROUBLED to 0.2f) }
        g("hmm_tilt", "think", 2.4f) { j(J.HEAD, r = 14f, p = 3f); j(J.NECK, r = 4f); e(E.TROUBLED to 0.4f) }
        g("shrug", "reaction", 2.2f) { arms(V(r = 14f), V(p = 60f, r = -10f)); j(J.SH_L, r = 10f); j(J.SH_R, r = 10f); j(J.HEAD, r = 6f); e(E.TROUBLED to 0.5f, E.SMILE to 0.2f) }
        g("thumbs_up", "reaction", 2.2f) { armR(V(p = 55f, r = 25f), V(p = 80f)); e(E.WINK_R to 0.8f, E.SMILE to 0.8f) }
        g("ok_sign", "reaction", 2.2f) { armR(V(p = 60f, r = 30f), V(p = 95f)); e(E.SMILE to 0.7f) }
        g("point_at_you", "reaction", 2.2f) { armR(V(p = 85f, r = 8f), V(p = 8f)); j(J.CHEST, p = 4f); e(E.SMUG to 0.4f, E.SMILE to 0.5f) }
        g("idea", "think", 2.4f) { armR(V(r = 160f), V(p = 10f)); j(J.HEAD, p = -5f); bounce(0.008f, 1.5f); e(E.SURPRISED to 0.5f, E.SMILE to 0.7f, E.STAR_EYES to 0.9f) }
        g("explain", "think", 3.4f) { arms(V(p = 45f, r = 25f), V(p = 70f)); o(J.LA_R, 0, 12f, 1.4f); o(J.LA_L, 0, 12f, 1.4f, 1.6f); o(J.HEAD, 0, 4f, 1.1f); e(E.SMILE to 0.4f) }
        g("listen_ear", "think", 3.0f) { armR(V(p = 30f, r = 125f), V(p = 125f)); j(J.HEAD, r = -10f, y = -8f); e(E.SMILE to 0.3f) }

        // ───────── EMOTIONS ─────────
        g("smile_gentle", "emotion", 2.4f) { j(J.HEAD, r = 6f, p = 3f); arms(V(r = 8f), V(p = 15f)); e(E.SMILE to 0.9f) }
        g("happy_hop", "emotion", 2.4f) { arms(V(p = 20f, r = 40f), V(p = 50f)); bounce(0.03f, 2.4f); e(E.JOY to 1f) }
        g("joy", "emotion", 2.8f) { arms(V(r = 120f), V(r = -15f)); bounce(0.025f, 2.0f); o(J.HEAD, 1, 6f, 1.5f); e(E.JOY to 1f) }
        g("laugh", "emotion", 3.0f) { j(J.SPINE, p = 6f); j(J.HEAD, p = -10f); armR(V(p = 30f, r = 10f), V(p = 110f)); o(J.CHEST, 0, 4f, 6f); bounce(0.006f, 3f); e(E.JOY to 1f, E.OPEN_MOUTH to 0.6f) }
        g("giggle", "emotion", 2.6f) { armR(V(p = 40f), V(p = 130f)); j(J.HEAD, r = 8f, p = 6f); o(J.CHEST, 0, 3f, 7f); e(E.JOY to 0.9f, E.BLUSH to 0.3f) }
        g("cover_mouth_laugh", "emotion", 2.6f) { armL(V(p = 45f, r = 5f), V(p = 135f)); j(J.HEAD, p = 5f); o(J.CHEST, 0, 3f, 7f); e(E.JOY to 0.9f) }
        g("evil_laugh", "humor", 3.2f) { j(J.HEAD, p = -16f); j(J.SPINE, p = -6f); armR(V(p = 70f, r = 20f), V(p = 80f)); o(J.CHEST, 0, 3f, 5f); e(E.SMUG to 1f, E.OPEN_MOUTH to 0.5f) }
        g("cry", "emotion", 3.4f) { armR(V(p = 55f), V(p = 135f)); armL(V(p = 55f), V(p = 135f)); j(J.HEAD, p = 18f); j(J.SPINE, p = 10f); o(J.CHEST, 0, 2.5f, 4f); e(E.SAD to 1f, E.TEAR to 1f, E.CLOSED_EYES to 0.5f) }
        g("sob", "emotion", 3.4f) { arms(V(p = 55f), V(p = 135f)); j(J.HEAD, p = 22f); j(J.SPINE, p = 14f); o(J.SPINE, 0, 3f, 3.5f); e(E.SAD to 1f, E.TEAR to 1f) }
        g("sad_head_down", "emotion", 3.0f) { j(J.HEAD, p = 22f); j(J.SPINE, p = 10f); arms(V(p = 8f, r = 4f), V(p = 12f)); j(J.SH_L, r = -4f); j(J.SH_R, r = -4f); e(E.SAD to 0.9f) }
        g("angry_stomp", "emotion", 2.4f) { arms(V(p = 10f, r = 14f), V(p = 80f)); j(J.HEAD, p = 8f); o(J.TH_R, 0, 18f, 2f); o(J.HIPS, 3, 0.01f, 2f); e(E.ANGRY to 1f) }
        g("angry_cross_arms", "emotion", 3.0f) { arms(V(p = 25f, r = -15f), V(p = 60f, r = -90f)); j(J.HEAD, p = 6f, y = 14f); e(E.ANGRY to 0.9f, E.POUT to 0.4f) }
        g("pout", "emotion", 2.8f) { arms(V(p = 8f, r = 12f), V(p = 20f)); j(J.HEAD, p = 6f, y = 18f); j(J.SPINE, y = 6f); e(E.POUT to 1f, E.ANGRY to 0.3f, E.BLUSH to 0.2f) }
        g("sulk", "emotion", 3.0f) { j(J.SPINE, p = 8f, y = 14f); j(J.HEAD, p = 10f, y = 20f); arms(V(p = 25f, r = -15f), V(p = 60f, r = -90f)); e(E.POUT to 0.8f, E.SAD to 0.4f) }
        g("surprised", "emotion", 2.0f) { j(J.HEAD, p = -8f); j(J.SPINE, p = -6f); arms(V(p = 20f, r = 30f), V(p = 40f)); o(J.HIPS, 3, 0.008f, 3f); e(E.SURPRISED to 1f, E.OPEN_MOUTH to 0.6f) }
        g("shocked", "emotion", 2.6f) { j(J.SPINE, p = -10f); j(J.HEAD, p = -6f); arms(V(p = 35f, r = 45f), V(p = 70f)); legs(V(p = -6f), V()); e(E.SURPRISED to 1f, E.OPEN_MOUTH to 0.8f) }
        g("scared", "emotion", 2.8f) { arms(V(p = 55f, r = 8f), V(p = 125f, r = -25f)); j(J.SPINE, p = 6f); j(J.HEAD, p = 6f); o(J.CHEST, 1, 1.8f, 9f); legs(V(p = 6f), V(p = -12f)); e(E.TROUBLED to 1f, E.SURPRISED to 0.5f) }
        g("tremble", "emotion", 2.4f) { arms(V(p = 20f, r = 10f), V(p = 60f)); o(J.CHEST, 1, 2.5f, 10f); o(J.HEAD, 1, 2f, 9f); e(E.TROUBLED to 0.8f) }
        g("embarrassed", "emotion", 3.0f) { arms(V(p = 20f, r = 6f), V(p = 100f, r = -45f)); j(J.HEAD, p = 14f, y = -12f, r = 8f); j(J.SPINE, p = 6f); e(E.BLUSH to 1f, E.TROUBLED to 0.5f, E.SMILE to 0.4f) }
        g("blush_cover_face", "emotion", 3.0f) { arms(V(p = 60f, r = 6f), V(p = 135f)); j(J.HEAD, p = 12f); j(J.SPINE, p = 8f); e(E.BLUSH to 1f, E.CLOSED_EYES to 0.6f) }
        g("shy_fidget", "emotion", 3.4f) { arms(V(p = 18f, r = 4f), V(p = 85f, r = -40f)); j(J.HEAD, p = 12f, y = -10f); o(J.HAND_R, 1, 10f, 2f); o(J.HAND_L, 1, 10f, 2f, 1f); o(J.HIPS, 1, 2f, 0.8f); e(E.BLUSH to 0.9f, E.SMILE to 0.4f) }
        g("proud", "emotion", 2.6f) { j(J.CHEST, p = -6f); j(J.HEAD, p = -8f); arms(V(p = -10f, r = 30f), V(p = 40f, r = -40f)); e(E.SMUG to 1f) }
        g("smug", "emotion", 2.6f) { j(J.HEAD, p = -6f, y = 12f, r = 6f); arms(V(p = 25f, r = -15f), V(p = 60f, r = -90f)); e(E.SMUG to 1f) }
        g("wink", "emotion", 1.8f) { j(J.HEAD, r = 8f); e(E.WINK_R to 1f, E.SMILE to 0.7f) }
        g("tired", "emotion", 3.2f) { j(J.SPINE, p = 12f); j(J.HEAD, p = 16f); arms(V(p = 4f, r = 3f), V(p = 8f)); o(J.CHEST, 0, 1.5f, 0.35f); e(E.CLOSED_EYES to 0.55f) }
        g("yawn", "emotion", 3.0f) { armR(V(p = 40f), V(p = 135f)); j(J.HEAD, p = -8f); j(J.SPINE, p = -4f); e(E.OPEN_MOUTH to 1f, E.CLOSED_EYES to 0.8f) }
        g("sleepy_nod", "emotion", 3.6f) { j(J.HEAD, p = 14f); o(J.HEAD, 0, 10f, 0.5f); j(J.SPINE, p = 6f); e(E.CLOSED_EYES to 0.8f) }
        g("bored", "emotion", 3.0f) { j(J.HEAD, r = 12f, p = 6f); armR(V(p = 60f), V(p = 130f)); j(J.SPINE, r = 3f); e(E.TROUBLED to 0.3f, E.CLOSED_EYES to 0.3f) }
        g("confused", "emotion", 2.8f) { j(J.HEAD, r = 12f, y = -8f); armR(V(p = 15f, r = 140f), V(p = 100f)); e(E.TROUBLED to 1f, E.SPIRAL_EYES to 0.8f) }
        g("sigh", "emotion", 2.8f) { j(J.SPINE, p = 8f); j(J.HEAD, p = 10f); o(J.CHEST, 0, -4f, 0.4f); arms(V(p = 6f, r = 5f), V(p = 12f)); e(E.SAD to 0.5f, E.CLOSED_EYES to 0.5f) }
        g("relieved", "emotion", 2.4f) { j(J.SPINE, p = -4f); j(J.HEAD, p = -6f); arms(V(r = 10f), V(p = 15f)); e(E.SMILE to 0.7f, E.CLOSED_EYES to 0.6f) }
        g("excited", "emotion", 3.0f) { arms(V(p = 40f, r = 25f), V(p = 80f)); o(J.LA_R, 0, 18f, 4f); o(J.LA_L, 0, 18f, 4f, 3.1f); bounce(0.02f, 3f); e(E.JOY to 1f, E.BLUSH to 0.3f, E.STAR_EYES to 0.9f) }
        g("nervous", "emotion", 3.0f) { arms(V(p = 22f, r = 6f), V(p = 95f, r = -40f)); o(J.HAND_R, 0, 10f, 5f); o(J.HEAD, 2, 5f, 0.8f); e(E.TROUBLED to 0.8f, E.SMILE to 0.3f) }
        g("worried", "emotion", 3.0f) { arms(V(p = 38f, r = 4f), V(p = 125f, r = -35f)); j(J.HEAD, p = 8f, r = 6f); e(E.TROUBLED to 1f, E.SAD to 0.3f) }
        g("disappointed", "emotion", 2.8f) { j(J.HEAD, p = 18f); j(J.SPINE, p = 8f); arms(V(p = 4f, r = 6f), V(p = 10f)); e(E.SAD to 0.8f, E.TROUBLED to 0.4f) }
        g("facepalm", "humor", 2.6f) { armR(V(p = 70f, r = 8f), V(p = 140f)); j(J.HEAD, p = 18f); j(J.SPINE, p = 6f); e(E.TROUBLED to 0.7f, E.CLOSED_EYES to 0.7f) }
        g("relax_smile", "emotion", 3.0f) { arms(V(r = 10f), V(p = 18f)); j(J.HEAD, r = 5f); o(J.CHEST, 0, 1.5f, 0.3f); e(E.SMILE to 0.7f) }
        g("determined", "emotion", 2.4f) { armR(V(p = 70f, r = 18f), V(p = 110f)); j(J.CHEST, p = -4f); e(E.ANGRY to 0.3f, E.SMILE to 0.3f) }
        g("lonely", "emotion", 3.4f) { j(J.SPINE, p = 8f); j(J.HEAD, p = 14f); arms(V(p = 30f, r = -3f), V(p = 100f, r = -45f)); e(E.SAD to 0.9f) }
        g("grateful", "emotion", 2.8f) { arms(V(p = 40f, r = 8f), V(p = 110f, r = -35f)); j(J.HEAD, p = 12f); j(J.SPINE, p = 12f); e(E.SMILE to 0.9f, E.CLOSED_EYES to 0.4f, E.BLUSH to 0.3f) }
        g("apologize", "emotion", 3.0f) { j(J.SPINE, p = 28f); j(J.HEAD, p = 12f); arms(V(p = 40f, r = 10f), V(p = 100f, r = -35f)); e(E.SAD to 0.7f, E.TROUBLED to 0.6f) }

        // ───────── CUTE / FLIRTY (light, non-explicit) ─────────
        g("heart_hands", "cute", 3.0f) { arms(V(p = 40f, r = 95f), V(p = 120f, r = -45f)); j(J.HEAD, r = 8f); e(E.SMILE to 1f, E.BLUSH to 0.5f, E.HEART_EYES to 1f) }
        g("blow_kiss", "cute", 2.6f) { armR(V(p = 70f, r = 40f), V(p = 125f)); j(J.HEAD, r = 8f, p = 4f); e(E.WINK_R to 1f, E.POUT to 0.5f, E.BLUSH to 0.4f, E.HEART_EYES to 0.9f) }
        g("wink_flirt", "cute", 2.2f) { j(J.HEAD, r = 10f, p = 3f); j(J.HIPS, y = 6f, r = 3f); armL(V(r = 12f), V(p = 40f)); e(E.WINK_R to 1f, E.SMUG to 0.5f, E.SMILE to 0.6f) }
        g("cute_pose_tilt", "cute", 3.0f) { j(J.HEAD, r = 14f); armR(V(p = 50f, r = 50f), V(p = 110f)); armL(V(p = 40f, r = -5f), V(p = 110f, r = -50f)); j(J.HIPS, r = 5f); e(E.SMILE to 1f, E.BLUSH to 0.4f) }
        g("kitty_paw", "cute", 2.8f) { arms(V(p = 70f, r = 18f), V(p = 110f)); o(J.LA_R, 0, 12f, 2.5f); o(J.LA_L, 0, 12f, 2.5f, 3.1f); j(J.HEAD, r = 10f); e(E.JOY to 0.7f, E.OPEN_MOUTH to 0.3f) }
        g("peek_shy", "cute", 2.8f) { j(J.SPINE, r = 10f, p = 6f); j(J.HEAD, r = -12f, y = 14f); armR(V(p = 50f, r = 20f), V(p = 110f)); e(E.BLUSH to 0.9f, E.SMILE to 0.5f) }
        g("hair_twirl", "cute", 3.2f) { armR(V(p = 30f, r = 115f), V(p = 130f)); o(J.HAND_R, 1, 12f, 1.5f); j(J.HEAD, r = 8f, y = 6f); e(E.SMILE to 0.7f, E.BLUSH to 0.4f) }
        g("lean_forward_tease", "cute", 2.8f) { j(J.SPINE, p = 14f); j(J.HEAD, p = -6f, r = 8f); armL(V(r = 12f), V(p = 40f)); armR(V(p = 30f, r = 8f), V(p = 90f)); e(E.SMUG to 0.8f, E.SMILE to 0.7f) }
        g("finger_to_lips", "cute", 2.6f) { armR(V(p = 45f, r = 8f), V(p = 140f)); j(J.HEAD, r = 8f); e(E.WINK_R to 0.9f, E.SMUG to 0.5f) }
        g("shush", "cute", 2.4f) { armR(V(p = 50f, r = 6f), V(p = 140f)); j(J.HEAD, p = 4f); e(E.SMUG to 0.4f) }
        g("hand_on_cheek", "cute", 3.0f) { armR(V(p = 40f, r = 18f), V(p = 140f, r = -10f)); j(J.HEAD, r = 12f, y = -6f); e(E.SMILE to 0.7f, E.BLUSH to 0.5f) }
        g("hug_self", "cute", 3.0f) { arms(V(p = 20f, r = -20f), V(p = 60f, r = -100f)); j(J.SPINE, p = 6f); j(J.HEAD, p = 8f); e(E.BLUSH to 0.6f, E.SMILE to 0.5f, E.CLOSED_EYES to 0.3f) }
        g("send_hearts", "cute", 3.0f) { armR(V(p = 60f, r = 70f), V(p = 100f)); o(J.HAND_R, 1, 25f, 2f); j(J.HEAD, r = 8f); e(E.WINK_R to 0.8f, E.BLUSH to 0.5f, E.JOY to 0.5f, E.HEART_EYES to 0.9f) }
        g("headpat_wait", "cute", 3.0f) { j(J.HEAD, p = 14f, r = 6f); arms(V(p = 6f, r = 6f), V(p = 40f, r = -30f)); e(E.CLOSED_EYES to 0.9f, E.BLUSH to 0.7f, E.SMILE to 0.9f) }
        g("puppy_eyes", "cute", 2.8f) { j(J.HEAD, p = 8f, r = 10f); arms(V(p = 40f, r = 6f), V(p = 110f, r = -40f)); e(E.TROUBLED to 0.8f, E.SAD to 0.3f, E.BLUSH to 0.4f) }
        g("tease_tongue", "cute", 2.2f) { j(J.HEAD, r = 10f); armR(V(p = 30f, r = 20f), V(p = 40f)); e(E.TONGUE to 1f, E.WINK_L to 0.9f) }
        g("twirl_dress", "cute", 3.0f) { mv(Move.SPIN); arms(V(r = 35f), V(p = 25f)); bounce(0.01f, 1.5f); e(E.JOY to 0.8f) }
        g("model_pose", "cute", 3.2f) { armR(V(r = 25f), V(p = 40f, r = -80f)); armL(V(p = 25f, r = 100f), V(p = 40f)); j(J.HIPS, r = 6f, y = 8f); j(J.HEAD, r = 8f, y = -8f); e(E.SMUG to 0.7f, E.SMILE to 0.5f) }

        // ───────── MOVEMENT ─────────
        g("walk_right", "move", 5.0f) { mv(Move.WALK_RIGHT); walk = true; e(E.SMILE to 0.4f) }
        g("walk_left", "move", 5.0f) { mv(Move.WALK_LEFT); walk = true; e(E.SMILE to 0.4f) }
        g("walk_around", "move", 6.0f) { mv(Move.WALK_RANDOM); walk = true; e(E.SMILE to 0.3f) }
        g("walk_in_place", "move", 3.0f) { walk = true }
        g("jump", "move", 1.6f) { mv(Move.JUMP); arms(V(r = 40f), V(p = 40f)); e(E.JOY to 0.8f) }
        g("hop_small", "move", 1.4f) { o(J.HIPS, 3, 0.03f, 1.8f); arms(V(r = 15f), V(p = 30f)); e(E.SMILE to 0.7f) }
        g("spin", "move", 2.4f) { mv(Move.SPIN); arms(V(r = 40f), V(p = 20f)); e(E.JOY to 0.8f) }
        g("spin_twice", "move", 3.6f) { mv(Move.SPIN); arms(V(r = 50f), V(p = 20f)); bounce(0.012f, 1.6f); e(E.JOY to 1f) }
        g("bounce", "move", 2.4f) { bounce(0.02f, 2.2f); arms(V(r = 14f), V(p = 25f)); e(E.SMILE to 0.7f) }
        g("sway_side", "move", 3.0f) { sway(0.014f, 0.9f); arms(V(r = 10f), V(p = 18f)); e(E.SMILE to 0.5f) }
        g("step_back", "move", 1.8f) { legs(V(p = -12f), V(p = 8f)); j(J.SPINE, p = -6f); e(E.SURPRISED to 0.5f) }
        g("lean_back", "move", 2.2f) { j(J.SPINE, p = -12f); j(J.HEAD, p = -4f); e(E.SMUG to 0.5f) }
        g("lean_forward", "move", 2.2f) { j(J.SPINE, p = 14f); j(J.HEAD, p = -8f); e(E.SMILE to 0.6f) }
        g("turn_left", "move", 1.8f) { j(J.HIPS, y = 25f); j(J.SPINE, y = 12f); j(J.HEAD, y = 20f) }
        g("turn_right", "move", 1.8f) { j(J.HIPS, y = -25f); j(J.SPINE, y = -12f); j(J.HEAD, y = -20f) }
        g("look_left", "move", 1.6f) { j(J.HEAD, y = 35f); j(J.NECK, y = 12f) }
        g("look_right", "move", 1.6f) { j(J.HEAD, y = -35f); j(J.NECK, y = -12f) }
        g("look_up", "move", 1.8f) { j(J.HEAD, p = -22f); j(J.NECK, p = -8f) }
        g("look_down", "move", 1.8f) { j(J.HEAD, p = 22f); j(J.NECK, p = 8f) }
        g("look_around", "move", 3.2f) { o(J.HEAD, 2, 32f, 0.6f); o(J.NECK, 2, 10f, 0.6f); e(E.SURPRISED to 0.2f) }
        g("crouch", "move", 2.4f) { legs(V(p = 55f), V(p = -80f)); j(J.SPINE, p = 12f); o(J.HIPS, 3, -0.09f, 0.05f); arms(V(p = 20f, r = 12f), V(p = 40f)); e(E.SMILE to 0.4f) }
        g("stretch", "move", 3.2f) { arms(V(r = 170f), V(p = 0f)); j(J.SPINE, p = -8f); j(J.HEAD, p = -8f); e(E.CLOSED_EYES to 0.6f, E.OPEN_MOUTH to 0.3f) }
        g("stretch_side", "move", 3.2f) { armR(V(r = 170f)); armL(V(r = 12f)); j(J.SPINE, r = -14f); j(J.CHEST, r = -8f); e(E.CLOSED_EYES to 0.4f) }
        g("tiptoe", "move", 2.2f) { o(J.HIPS, 3, 0.02f, 1.0f); arms(V(p = 20f, r = 25f), V(p = 30f)); e(E.SMILE to 0.6f) }
        g("peek", "move", 2.6f) { j(J.SPINE, r = 12f, p = 4f); j(J.HEAD, r = -14f, y = 12f); e(E.SMUG to 0.5f) }
        g("tap_foot", "move", 3.0f) { o(J.TH_R, 0, 12f, 2.5f); armR(V(p = 30f, r = -2f), V(p = 110f, r = -50f)); armL(V(p = 30f, r = -2f), V(p = 110f, r = -50f)); e(E.TROUBLED to 0.3f) }

        // ───────── TELEPORT ─────────
        g("tp", "teleport", 2.2f) { mv(Move.TELEPORT); arms(V(r = 40f), V(p = 40f)); e(E.WINK_L to 0.8f, E.SMUG to 0.6f) }
        g("tp_out", "teleport", 1.2f) { mv(Move.TELEPORT); e(E.SURPRISED to 0.5f) }
        g("tp_in", "teleport", 1.2f) { mv(Move.TELEPORT); e(E.SMILE to 0.8f) }
        g("tp_corner", "teleport", 2.2f) { mv(Move.TELEPORT); e(E.SMUG to 0.6f) }

        // ───────── DANCE ─────────
        g("dance_sway", "dance", 5.0f) { sway(0.02f, 0.8f); arms(V(p = 25f, r = 40f), V(p = 40f)); o(J.UA_R, 1, 22f, 0.8f); o(J.UA_L, 1, 22f, 0.8f, 3.1f); e(E.JOY to 0.8f) }
        g("dance_bounce", "dance", 5.0f) { bounce(0.03f, 2.2f); arms(V(p = 20f, r = 30f), V(p = 70f)); o(J.UA_R, 0, 15f, 2.2f); o(J.UA_L, 0, 15f, 2.2f, 3.1f); o(J.HEAD, 1, 8f, 1.1f); e(E.JOY to 1f) }
        g("dance_arms_up", "dance", 5.0f) { arms(V(r = 150f), V(r = -12f)); o(J.UA_R, 1, 15f, 1.2f); o(J.UA_L, 1, 15f, 1.2f, 3.1f); bounce(0.022f, 2f); e(E.JOY to 1f) }
        g("dance_disco", "dance", 5.0f) { armR(V(r = 160f)); armL(V(p = 30f, r = 40f), V(p = 90f, r = -40f)); o(J.HIPS, 1, 8f, 1.2f); o(J.HIPS, 4, 0.02f, 1.2f); o(J.UA_R, 1, 12f, 1.2f); e(E.SMUG to 0.6f, E.JOY to 0.5f) }
        g("dance_wave_arms", "dance", 5.0f) { arms(V(r = 75f), V(p = 15f)); o(J.UA_R, 1, 40f, 1.0f); o(J.UA_L, 1, 40f, 1.0f, 1.5f); o(J.LA_R, 0, 25f, 1.0f, 0.8f); o(J.LA_L, 0, 25f, 1.0f, 2.3f); sway(0.012f, 0.5f); e(E.SMILE to 0.8f) }
        g("dance_robot", "dance", 4.5f) { armR(V(p = 90f), V(p = 90f)); armL(V(r = 90f), V(r = -90f)); o(J.HEAD, 2, 30f, 0.7f); o(J.SPINE, 2, 12f, 0.7f); e(E.SMUG to 0.5f) }
        g("dance_cute", "dance", 5.0f) { arms(V(p = 50f, r = 60f), V(p = 110f)); sway(0.018f, 1.1f); o(J.HEAD, 1, 12f, 1.1f); bounce(0.014f, 1.1f); e(E.JOY to 1f, E.BLUSH to 0.3f) }
        g("dance_hip", "dance", 5.0f) { arms(V(p = 25f, r = 18f), V(p = 85f, r = -60f)); o(J.HIPS, 1, 12f, 1.3f); o(J.HIPS, 2, 14f, 1.3f, 1.5f); o(J.HIPS, 4, 0.02f, 1.3f); e(E.SMUG to 0.7f, E.SMILE to 0.6f) }
        g("dance_clap", "dance", 5.0f) { arms(V(p = 65f, r = 18f), V(p = 85f, r = -30f)); o(J.UA_R, 1, -10f, 2.4f); o(J.UA_L, 1, -10f, 2.4f); bounce(0.016f, 1.2f); e(E.JOY to 0.9f) }
        g("dance_spin", "dance", 5.0f) { mv(Move.SPIN); arms(V(r = 60f), V(p = 15f)); bounce(0.012f, 1.4f); e(E.JOY to 1f) }
        g("dance_headbang", "dance", 4.5f) { arms(V(p = 40f, r = 18f), V(p = 100f)); o(J.HEAD, 0, 26f, 2.4f); o(J.SPINE, 0, 10f, 2.4f); bounce(0.012f, 1.2f); e(E.SMUG to 0.8f) }
        g("dance_swing", "dance", 5.0f) { o(J.UA_R, 0, 40f, 1.0f); o(J.UA_L, 0, 40f, 1.0f, 3.1f); arms(V(r = 14f), V(p = 40f)); sway(0.016f, 0.5f); e(E.SMILE to 0.8f) }
        g("dance_idol", "dance", 5.5f) { armR(V(r = 150f), V(r = -10f)); armL(V(p = 40f, r = 45f), V(p = 80f)); o(J.HIPS, 1, 6f, 1.0f); bounce(0.02f, 1.0f); o(J.HEAD, 1, 10f, 1.0f); e(E.JOY to 1f, E.WINK_R to 0.4f) }
        g("dance_step", "dance", 5.0f) { walk = true; arms(V(p = 25f, r = 35f), V(p = 60f)); o(J.HIPS, 4, 0.02f, 1.0f); e(E.JOY to 0.8f) }

        // ───────── ACTIONS ─────────
        g("clap", "action", 2.6f) { arms(V(p = 65f, r = 18f), V(p = 85f, r = -30f)); o(J.UA_R, 1, -10f, 3.5f); o(J.UA_L, 1, -10f, 3.5f); e(E.JOY to 0.9f) }
        g("clap_slow", "action", 3.0f) { arms(V(p = 60f, r = 20f), V(p = 85f, r = -25f)); o(J.UA_R, 1, -10f, 1.6f); o(J.UA_L, 1, -10f, 1.6f); e(E.SMUG to 0.5f, E.SMILE to 0.4f) }
        g("cheer", "action", 2.6f) { arms(V(r = 155f), V(r = -10f)); bounce(0.025f, 2f); e(E.JOY to 1f, E.OPEN_MOUTH to 0.6f, E.STAR_EYES to 0.9f) }
        g("fist_pump", "action", 2.2f) { armR(V(p = 50f, r = 25f), V(p = 110f)); o(J.UA_R, 0, 22f, 2.4f); e(E.JOY to 0.8f, E.SMUG to 0.4f) }
        g("victory", "action", 2.8f) { arms(V(r = 150f), V(r = -10f)); j(J.CHEST, p = -5f); bounce(0.012f, 1.6f); e(E.JOY to 1f) }
        g("hands_on_hips", "action", 3.0f) { arms(V(p = -10f, r = 30f), V(p = 40f, r = -40f)); j(J.CHEST, p = -4f); j(J.HEAD, p = -3f); e(E.SMUG to 0.7f) }
        g("arms_crossed", "action", 3.0f) { arms(V(p = 25f, r = -15f), V(p = 60f, r = -90f)); e(E.SMUG to 0.4f) }
        g("hand_behind_head", "action", 2.8f) { armR(V(p = 10f, r = 120f), V(p = 140f)); j(J.HEAD, r = 5f); e(E.SMILE to 0.6f, E.BLUSH to 0.3f, E.CLOSED_EYES to 0.3f) }
        g("point_left", "action", 2.4f) { armL(V(r = 90f), V(r = 0f)); j(J.HEAD, y = 20f); e(E.SMILE to 0.4f) }
        g("point_right", "action", 2.4f) { armR(V(r = 90f), V(r = 0f)); j(J.HEAD, y = -20f); e(E.SMILE to 0.4f) }
        g("point_forward", "action", 2.4f) { armR(V(p = 90f)); e(E.SMUG to 0.4f) }
        g("point_up", "action", 2.4f) { armR(V(r = 165f)); j(J.HEAD, p = -6f); e(E.SMILE to 0.6f) }
        g("wave_off", "action", 2.4f) { armR(V(p = 50f, r = 45f), V(p = 90f)); o(J.LA_R, 1, 24f, 3.2f); e(E.TROUBLED to 0.3f, E.SMILE to 0.3f) }
        g("stop_hand", "action", 2.4f) { armR(V(p = 85f, r = 12f), V(p = 8f)); e(E.ANGRY to 0.3f) }
        g("come_here", "action", 2.8f) { armR(V(p = 70f, r = 18f), V(p = 40f)); o(J.LA_R, 0, 32f, 2.8f); e(E.SMUG to 0.5f, E.SMILE to 0.5f) }
        g("beckon_two", "action", 2.8f) { arms(V(p = 60f, r = 20f), V(p = 40f)); o(J.LA_R, 0, 30f, 2.4f); o(J.LA_L, 0, 30f, 2.4f, 3.1f); e(E.SMILE to 0.6f) }
        g("whisper", "action", 2.6f) { armR(V(p = 45f, r = 110f), V(p = 120f)); j(J.HEAD, r = -12f); j(J.SPINE, r = 6f); e(E.SMUG to 0.5f) }
        g("adjust_hair", "action", 2.6f) { armR(V(p = 25f, r = 120f), V(p = 125f)); j(J.HEAD, r = 8f); e(E.SMILE to 0.4f) }
        g("hold_hands_front", "idle", 3.0f) { arms(V(p = 18f, r = 4f), V(p = 60f, r = -30f)); e(E.SMILE to 0.5f) }
        g("wait_pose", "idle", 3.0f) { arms(V(p = 10f, r = 5f), V(p = 40f, r = -20f)); o(J.HIPS, 1, 2f, 0.4f); o(J.HEAD, 2, 5f, 0.3f) }
        g("fidget", "idle", 3.0f) { arms(V(p = 22f, r = 5f), V(p = 80f, r = -45f)); o(J.HAND_R, 1, 10f, 2f); o(J.HIPS, 1, 2.5f, 0.6f); e(E.SMILE to 0.3f) }
        g("mic_drop", "humor", 3.0f) { armR(V(p = 60f, r = 20f), V(p = 100f)); j(J.HEAD, p = -4f); e(E.SMUG to 1f, E.WINK_R to 0.6f) }
        g("troll_grin", "humor", 2.6f) { j(J.HEAD, p = -5f, r = 8f); arms(V(p = 20f), V(p = 50f)); o(J.CHEST, 0, 2f, 5f); e(E.SMUG to 1f, E.TONGUE to 0.4f) }
        g("dramatic", "humor", 3.0f) { armR(V(p = 30f, r = 140f), V(p = 100f)); j(J.HEAD, p = -14f, r = 14f); j(J.SPINE, p = -8f); e(E.SAD to 0.6f, E.TROUBLED to 0.4f) }
        g("pose_idle_a", "idle", 3.5f) { arms(V(r = 8f), V(p = 14f)); o(J.HIPS, 1, 2f, 0.35f); o(J.HEAD, 2, 6f, 0.25f) }
        g("pose_idle_b", "idle", 3.5f) { armR(V(r = 8f), V(p = 14f)); armL(V(p = 28f, r = 4f), V(p = 100f, r = -50f)); j(J.HEAD, r = 5f); e(E.SMILE to 0.3f) }
        g("sit_think", "idle", 3.0f) { j(J.SPINE, p = 12f); armR(V(p = 50f), V(p = 135f)); j(J.HEAD, p = 10f); e(E.TROUBLED to 0.3f) }

        // ───────── GAG EYES / TEARS ─────────
        g("heart_eyes", "gag", 3.0f) { arms(V(p = 30f, r = 60f), V(p = 100f, r = -40f)); j(J.HEAD, r = 8f, p = -3f); bounce(0.01f, 1.2f); e(E.HEART_EYES to 1f, E.BLUSH to 0.8f, E.SMILE to 1f) }
        g("dizzy", "gag", 3.0f) { o(J.HEAD, 1, 14f, 0.8f); o(J.HIPS, 1, 6f, 0.8f); o(J.HIPS, 4, 0.02f, 0.8f, 1.5f); arms(V(r = 40f), V(p = 30f)); e(E.SPIRAL_EYES to 1f, E.TROUBLED to 0.6f) }
        g("star_struck", "gag", 3.0f) { arms(V(p = 55f, r = 25f), V(p = 110f, r = -40f)); j(J.HEAD, p = -6f); bounce(0.012f, 1.4f); e(E.STAR_EYES to 1f, E.JOY to 0.8f, E.OPEN_MOUTH to 0.3f) }
        g("tears_of_joy", "gag", 3.2f) { arms(V(p = 55f, r = 6f), V(p = 130f)); j(J.HEAD, p = 8f); o(J.CHEST, 0, 3f, 5f); e(E.TEAR to 1f, E.JOY to 1f, E.OPEN_MOUTH to 0.5f) }
        g("anime_cry", "gag", 3.4f) { arms(V(p = 20f, r = 40f), V(p = 40f)); j(J.HEAD, p = 10f); o(J.CHEST, 0, 2f, 4f); e(E.TEAR to 1f, E.SAD to 1f, E.OPEN_MOUTH to 0.7f, E.TROUBLED to 0.5f) }
        g("lovestruck_sway", "gag", 3.4f) { sway(0.012f, 0.7f); arms(V(p = 35f, r = 10f), V(p = 115f, r = -50f)); j(J.HEAD, r = 10f); e(E.HEART_EYES to 1f, E.BLUSH to 1f, E.SMILE to 0.8f) }

        // ───────── STATES ─────────
        g("sleep", "state", 4.0f) { j(J.SPINE, p = 20f); j(J.CHEST, p = 8f); j(J.HEAD, p = 38f, r = 10f); arms(V(p = 5f, r = 6f), V(p = 12f)); o(J.CHEST, 0, 1.5f, 0.25f); e(E.CLOSED_EYES to 1f) }
        g("wake_up", "state", 3.0f) { j(J.HEAD, p = 10f); arms(V(r = 160f), V(r = -5f)); e(E.OPEN_MOUTH to 0.6f, E.CLOSED_EYES to 0.5f) }
        g("yawn_stretch", "state", 3.4f) { arms(V(r = 165f)); j(J.SPINE, p = -8f); j(J.HEAD, p = -10f); e(E.OPEN_MOUTH to 1f, E.CLOSED_EYES to 0.9f) }
        g("speaking_idle", "state", 4.0f) { arms(V(p = 20f, r = 12f), V(p = 45f)); o(J.LA_R, 0, 8f, 0.9f); o(J.LA_L, 0, 8f, 0.9f, 2f); o(J.HEAD, 0, 3f, 0.7f); o(J.HEAD, 2, 4f, 0.45f) }
    }

}
