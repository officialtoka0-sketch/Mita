package com.mita.ai.avatar

import android.util.Log
import com.google.android.filament.Engine
import com.google.android.filament.gltfio.FilamentAsset

/** Finds the model's blend shapes (shape keys / morph targets) by name and drives them from the face channels. */
class MorphRig(private val engine: Engine, private val asset: FilamentAsset, glb: ByteArray) {
    private class Target(val inst: Int, val names: List<String>) {
        val w = FloatArray(names.size)
        val map = HashMap<Ch, IntArray>()
        /** "MitaHide_<channel>" keys collapse an overlay mesh (tears, gag eyes); weight = 1 - visibility. */
        val hide = ArrayList<Pair<Int, Ch>>()
    }
    private val targets = ArrayList<Target>()
    val report = StringBuilder()

    /** Exact (normalized) shape-key names of the bundled Koikatsu model; they win over the generic lists below. */
    private val kk: Map<Ch, List<String>> = mapOf(
        Ch.BLINK to listOf("kkeyes_default_cl"),
        Ch.SMILE to listOf("kkmouth_smile_op", "kkeyes_smile_op"),
        Ch.JOY to listOf("kkeyes_smile_cl", "kkmouth_happy_broad_op", "kkmouth_happy_moderate_op"),
        Ch.ANGRY to listOf("kkeyebrows_angry_op", "kkeyes_angry_op", "kkmouth_angry_op"),
        Ch.SAD to listOf("kkeyebrows_dejected_op", "kkeyes_sad_op", "kkmouth_lonely_op"),
        Ch.SURPRISED to listOf("kkeyebrows_shocked_op", "kkmouth_shocked_small_op"),
        Ch.BLUSH to listOf("kkeyes_shy_op"),
        Ch.TROUBLED to listOf("kkeyebrows_worried_op", "kkeyes_worried_op"),
        Ch.SMUG to listOf("kkeyebrows_smug_op", "kkeyes_smug_op", "kkmouth_smug_op"),
        Ch.POUT to listOf("kkmouth_displeased_cl", "kkmouth_impatient_op"),
        Ch.TEAR to listOf("tearssmall", "tearsmed", "tearsbig", "kkeyes_crying_op"),
        Ch.TONGUE to listOf("kkmouth_tongue_out_op"),
        Ch.WINK_L to listOf("kkeyes_wink_left_op", "kkeyebrows_wink_left_op"),
        Ch.WINK_R to listOf("kkeyes_wink_right_op", "kkeyebrows_wink_right_op"),
        Ch.MOUTH to listOf("kkmouth_a_big_op"),
        Ch.MOUTH_I to listOf("kkmouth_i_small_op"),
        Ch.MOUTH_U to listOf("kkmouth_u_small_op"),
        Ch.MOUTH_E to listOf("kkmouth_e_small_op"),
        Ch.MOUTH_O to listOf("kkmouth_o_small_op"),
    )

    private val lists: Map<Ch, List<String>> = mapOf(
        Ch.BLINK to listOf("blink", "まばたき", "瞬き", "eye_close", "eyeclose", "eyes_close", "close_eye", "closeeyes", "fcl_eye_close", "とじ", "eyes_closed", "eyeclosed"),
        Ch.SMILE to listOf("smile", "笑顔", "にこ", "mouth_smile", "mouthsmile", "grin", "fcl_all_fun", "fcl_mth_fun", "egao"),
        Ch.JOY to listOf("joy", "happy", "喜", "笑い", "laugh", "eyes_happy", "happyeyes", "eye_smile", "にっこり", "fcl_all_joy", "fcl_eye_joy", "fcl_eye_fun"),
        Ch.ANGRY to listOf("angry", "anger", "怒", "おこ", "mad", "fcl_all_angry", "fcl_brw_angry"),
        Ch.SAD to listOf("sad", "sorrow", "悲", "哀", "しょんぼり", "fcl_all_sorrow", "fcl_brw_sorrow"),
        Ch.SURPRISED to listOf("surpris", "驚", "びっくり", "shock", "astonish", "fcl_all_surprised", "fcl_brw_surprised"),
        Ch.BLUSH to listOf("blush", "照れ", "頬", "赤面", "cheek_red", "blushing", "tere", "shy", "cheek"),
        Ch.TROUBLED to listOf("troubled", "困", "worry", "embarrass", "weary"),
        Ch.SMUG to listOf("smug", "どや", "ドヤ", "smirk", "にやり", "ジト", "jito"),
        Ch.POUT to listOf("pout", "ぷく", "むす", "sulk", "puff", "pucker"),
        Ch.TEAR to listOf("tear", "涙", "namida", "teary"),
        Ch.TONGUE to listOf("tongue", "べー", "舌", "ぺろ"),
        Ch.WINK_L to listOf("wink_l", "winkl", "wink_left", "winkleft", "eyeblinkleft", "blink_l", "blinkl", "ウィンク左", "ウィンク2"),
        Ch.WINK_R to listOf("wink_r", "winkr", "wink_right", "winkright", "eyeblinkright", "blink_r", "blinkr", "ウィンク右", "ウィンク"),
    )
    private val exact: Map<Ch, List<String>> = mapOf(
        Ch.MOUTH to listOf("a", "aa", "あ", "vrc.v_aa", "viseme_aa", "mouth_a", "ah", "jawopen", "mouthopen", "mouth_open", "open", "fcl_mth_a"),
        Ch.MOUTH_I to listOf("i", "ih", "い", "vrc.v_ih", "viseme_i", "mouth_i", "fcl_mth_i"),
        Ch.MOUTH_U to listOf("u", "ou", "う", "vrc.v_ou", "viseme_u", "mouth_u", "fcl_mth_u"),
        Ch.MOUTH_E to listOf("e", "eh", "え", "vrc.v_e", "viseme_e", "mouth_e", "fcl_mth_e"),
        Ch.MOUTH_O to listOf("o", "oh", "お", "vrc.v_oh", "viseme_o", "mouth_o", "fcl_mth_o"),
    )

    init {
        try { parse(glb) } catch (e: Throwable) { Log.e("MorphRig", "morph parse failed", e); report.append("morph parse failed: ${e.message}\n") }
        report.append("morph meshes: ${targets.size}\n")
        for (ch in Ch.values()) {
            val total = targets.sumOf { it.map[ch]?.size ?: 0 }
            report.append("  $ch -> ${if (total > 0) "$total target(s)" else "NOT FOUND"}\n")
        }
    }

    private fun parse(@Suppress("UNUSED_PARAMETER") glb: ByteArray) {
        val rm = engine.renderableManager
        for (ent in asset.renderableEntities) {
            val names = try { asset.getMorphTargetNames(ent) } catch (_: Throwable) { null }
            if (names == null || names.isEmpty()) continue
            val t = Target(rm.getInstance(ent), names.toList())
            buildMap(t)
            targets.add(t)
        }
    }

    private fun norm(s: String) = s.lowercase().replace(" ", "").replace("-", "")

    private fun buildMap(t: Target) {
        val n = t.names.map { norm(it) }
        for (i in n.indices) if (n[i].startsWith("mitahide_")) {
            val ch = runCatching { Ch.valueOf(n[i].removePrefix("mitahide_").uppercase()) }.getOrNull()
            if (ch != null) t.hide.add(i to ch)
        }
        for ((ch, keys) in kk) {
            val idx = n.indices.filter { i -> n[i] in keys }
            if (idx.isNotEmpty()) t.map[ch] = idx.toIntArray()
        }
        if (t.map.isNotEmpty() || t.hide.isNotEmpty()) return          // a Koikatsu mesh: the exact table is enough
        for ((ch, keys) in lists) {
            val idx = n.indices.filter { i -> keys.any { k -> n[i].contains(norm(k)) } && !(ch == Ch.BLINK && n[i].contains("wink")) && !(ch == Ch.SAD && n[i].contains("tear")) }
            if (idx.isNotEmpty()) t.map[ch] = idx.toIntArray()
        }
        for ((ch, keys) in exact) {
            val idx = n.indices.filter { i -> n[i] in keys.map { norm(it) } }
            if (idx.isNotEmpty()) t.map[ch] = idx.toIntArray()
        }
        if (t.map[Ch.MOUTH] == null) {
            val idx = n.indices.filter { n[it].contains("mouth") && n[it].contains("open") }
            if (idx.isNotEmpty()) t.map[Ch.MOUTH] = idx.toIntArray()
        }
    }

    val hasAny get() = targets.any { it.map.isNotEmpty() }

    fun apply(f: PoseFrame) {
        val rm = engine.renderableManager
        for (t in targets) {
            if (t.map.isEmpty() && t.hide.isEmpty()) continue
            java.util.Arrays.fill(t.w, 0f)
            for ((ch, idx) in t.map) {
                val v = f.ch[ch.ordinal]
                if (v <= 0.001f) continue
                for (i in idx) if (v > t.w[i]) t.w[i] = v.coerceIn(0f, 1f)
            }
            for ((i, ch) in t.hide) t.w[i] = 1f - f.ch[ch.ordinal].coerceIn(0f, 1f)
            rm.setMorphWeights(t.inst, t.w, 0)
        }
    }
}
