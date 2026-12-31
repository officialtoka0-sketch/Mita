package com.mita.ai.avatar

import android.util.Log
import com.google.android.filament.Engine
import com.google.android.filament.gltfio.FilamentAsset
import com.mita.ai.gesture.J
import java.util.EnumMap
import kotlin.math.abs
import kotlin.math.atan2

/**
 * Maps the model's bones to the abstract joints in [J] (by name, works with Mixamo / Bip001 / VRoid / Blender names)
 * and drives them with rig-independent rotations: all axes are computed from the REST pose, so it does not matter how
 * the bones' local axes were oriented in Blender.
 */
class AvatarRig(private val engine: Engine, private val asset: FilamentAsset) {
    private class Bone(val j: J, val entity: Int, val ti: Int) {
        var restT = Vec.ZERO; var restQ = Quat.IDENT; var restS = Vec(1f, 1f, 1f)
        var parentQ = Quat.IDENT; var parentScale = 1f
        var worldPos = Vec.ZERO
        var d = Vec(0f, -1f, 0f)
        var pitchAxis = Vec.X; var rollAxis = Vec.Z
        var restRollDeg = 0f
        var side = 0f
    }

    private val bones = EnumMap<J, Bone>(J::class.java)
    val report = StringBuilder()
    var modelHeight = 1f; private set
    val mappedCount get() = bones.size

    private val banned = setOf(
        "twist", "roll", "helper", "ik", "end", "tail", "skirt", "hair", "ribbon", "ear", "ears", "weapon", "halo", "wing", "cloth",
        "sleeve", "dummy", "nub", "breast", "bust", "toe", "toes", "thumb", "index", "middle", "ring", "pinky", "little", "finger",
        "eye", "eyes", "jaw", "tongue", "armor", "handle", "ponytail", "twintail", "bag", "cape"
    )

    private fun tokens(raw: String): List<String> {
        val spaced = raw.replace(Regex("([a-z])([A-Z])"), "$1 $2").replace(Regex("([0-9])([A-Za-z])"), "$1 $2")
        return spaced.lowercase().split(Regex("[^a-z0-9]+")).filter { it.isNotEmpty() }
    }

    private data class Cand(val j: J, val entity: Int, val depth: Int, val name: String, val spineRank: Boolean = false)

    private fun classify(raw: String): Pair<String, Float>? {
        val tk = tokens(raw)
        if (tk.any { it in banned } || raw.lowercase().contains("twist")) return null
        var side = 0f
        if (tk.any { it == "l" || it == "left" }) side = 1f
        if (tk.any { it == "r" || it == "right" }) side = if (side == 0f) -1f else 0f
        val part = tk.filter { it != "l" && it != "r" && it != "left" && it != "right" }.joinToString("")
        val kind = when {
            part.contains("head") && !part.contains("headtop") -> "head"
            part.contains("neck") -> "neck"
            part.contains("pelvis") || part.endsWith("hips") || part == "hip" || part.endsWith("hip") -> "hips"
            part.contains("spine") || part.contains("chest") -> "spine"
            part.contains("shoulder") || part.contains("clavicle") -> "shoulder"
            part.contains("forearm") || part.contains("lowerarm") || part.contains("elbow") -> "lowerarm"
            part.contains("upperarm") -> "upperarm"
            part.endsWith("arm") && !part.contains("armor") -> "upperarm"
            part.contains("hand") || part.contains("wrist") -> "hand"
            part.contains("upleg") || part.contains("thigh") || part.contains("upperleg") -> "thigh"
            part.contains("calf") || part.contains("shin") || part.contains("lowerleg") || part.contains("knee") -> "shin"
            part.endsWith("leg") -> "leg"
            else -> return null
        }
        return kind to side
    }

    init {
        try { build() } catch (e: Throwable) { Log.e("AvatarRig", "rig build failed", e); report.append("rig build failed: ${e.message}\n") }
    }

    private fun build() {
        val tm = engine.transformManager
        val names = HashMap<Int, String>()
        for (e in asset.entities) asset.getName(e)?.let { names[e] = it }
        fun depth(e: Int): Int { var d = 0; var cur = e; while (true) { val ti = tm.getInstance(cur); if (ti == 0) break; val p = tm.getParent(ti); if (p == 0) break; cur = p; d++; if (d > 64) break }; return d }

        // "Left leg" is the thigh when the rig also has a "knee" bone (Koikatsu/Rigify naming), otherwise the shin (Mixamo)
        val hasKnee = names.values.any { n -> tokens(n).any { it == "knee" } }
        val cands = ArrayList<Cand>()
        val spine = ArrayList<Cand>()
        for ((e, n) in names) {
            val (kind, side) = classify(n) ?: continue
            val dpt = depth(e)
            fun s(l: J, r: J) = if (side > 0f) l else if (side < 0f) r else null
            val j: J? = when (kind) {
                "head" -> J.HEAD; "neck" -> J.NECK; "hips" -> J.HIPS
                "shoulder" -> s(J.SH_L, J.SH_R); "upperarm" -> s(J.UA_L, J.UA_R); "lowerarm" -> s(J.LA_L, J.LA_R)
                "hand" -> s(J.HAND_L, J.HAND_R); "thigh" -> s(J.TH_L, J.TH_R); "shin" -> s(J.SHIN_L, J.SHIN_R)
                "leg" -> if (hasKnee) s(J.TH_L, J.TH_R) else s(J.SHIN_L, J.SHIN_R)
                "spine" -> { spine.add(Cand(J.SPINE, e, dpt, n)); null }
                else -> null
            }
            if (j != null) cands.add(Cand(j, e, dpt, n))
        }
        val chosen = HashMap<J, Cand>()
        for (c in cands.sortedWith(compareBy({ it.depth }, { it.name.length }))) chosen.putIfAbsent(c.j, c)
        val sp = spine.sortedWith(compareBy({ it.depth }, { it.name }))
        if (sp.isNotEmpty()) chosen[J.SPINE] = sp.first()
        if (sp.size >= 2) chosen[J.CHEST] = Cand(J.CHEST, sp.last().entity, sp.last().depth, sp.last().name)

        val w = FloatArray(16)
        for ((j, c) in chosen) {
            val ti = tm.getInstance(c.entity); if (ti == 0) continue
            val b = Bone(j, c.entity, ti)
            tm.getTransform(ti, w)
            b.restT = M4.translation(w); b.restQ = M4.rotation(w); b.restS = M4.scale(w)
            val pe = tm.getParent(ti)
            if (pe != 0) {
                val pti = tm.getInstance(pe)
                if (pti != 0) { tm.getWorldTransform(pti, w); b.parentQ = M4.rotation(w); b.parentScale = M4.scale(w).x.coerceAtLeast(1e-6f) }
            }
            tm.getWorldTransform(ti, w); b.worldPos = M4.translation(w)
            b.side = when (j) { J.SH_L, J.UA_L, J.LA_L, J.HAND_L, J.TH_L, J.SHIN_L -> 1f; J.SH_R, J.UA_R, J.LA_R, J.HAND_R, J.TH_R, J.SHIN_R -> -1f; else -> 0f }
            bones[j] = b
        }
        // model height from the bounding box
        modelHeight = asset.boundingBox.halfExtent[1] * 2f

        // directions along the chains
        fun next(j: J): J? = when (j) {
            J.HIPS -> if (bones.containsKey(J.SPINE)) J.SPINE else J.NECK
            J.SPINE -> if (bones.containsKey(J.CHEST)) J.CHEST else J.NECK
            J.CHEST -> J.NECK; J.NECK -> J.HEAD
            J.SH_L -> J.UA_L; J.SH_R -> J.UA_R; J.UA_L -> J.LA_L; J.UA_R -> J.LA_R; J.LA_L -> J.HAND_L; J.LA_R -> J.HAND_R
            J.TH_L -> J.SHIN_L; J.TH_R -> J.SHIN_R
            else -> null
        }
        val prevOf = mapOf(J.HEAD to J.NECK, J.HAND_L to J.LA_L, J.HAND_R to J.LA_R, J.SHIN_L to J.TH_L, J.SHIN_R to J.TH_R)
        for ((j, b) in bones) {
            val nx = next(j)?.let { bones[it] }
            val d = if (nx != null) (nx.worldPos - b.worldPos) else prevOf[j]?.let { bones[it] }?.let { b.worldPos - it.worldPos } ?: Vec.Y
            b.d = d.norm()
            val out = Vec(if (b.side == 0f) 1f else b.side, 0f, 0f)
            b.pitchAxis = b.d.cross(Vec.Z).let { if (it.len() < 0.25f) Vec.X else it.norm() }
            // bone pointing along 'out' (T-pose arm): d x out degenerates -> use the frontal-plane axis, sign by side (+Z left, -Z right)
            b.rollAxis = b.d.cross(out).let { if (it.len() < 0.25f) Vec(0f, 0f, if (b.side == 0f) -1f else b.side) else it.norm() }
            if (j == J.UA_L || j == J.UA_R || j == J.TH_L || j == J.TH_R) {
                b.restRollDeg = Math.toDegrees(atan2((b.d.dot(out)).toDouble(), (-b.d.y).toDouble())).toFloat()
            }
        }
        dups = chosen.entries.joinToString(",") { (j, c) -> "${j.name}:${names.values.count { it == c.name }}" }
        report.append("bones mapped: ${bones.size}/${J.values().size}\n")
        for (j in J.values()) report.append("  $j -> ${chosen[j]?.name ?: "NOT FOUND"}\n")
    }

    private val tmp = FloatArray(16)
    @Volatile var debug = ""
    @Volatile var debug2 = ""
    var dups = ""
    @Volatile var applied = 0L

    fun apply(f: PoseFrame) {
        if (bones.isEmpty()) return
        val tm = engine.transformManager
        for ((j, b) in bones) {
            val i = j.ordinal
            var roll = f.r[i]
            if (b.restRollDeg != 0f) roll -= b.restRollDeg           // arms/legs: 0 = hanging straight down
            if (abs(f.p[i]) < 1e-3f && abs(roll) < 1e-3f && abs(f.y[i]) < 1e-3f && j != J.HIPS) {
                if (b.restRollDeg == 0f) { M4.compose(b.restT, b.restQ, b.restS, tmp); tm.setTransform(b.ti, tmp); continue }
            }
            val rw = Quat.axisAngle(b.d, f.y[i]) * Quat.axisAngle(b.rollAxis, roll) * Quat.axisAngle(b.pitchAxis, f.p[i])
            val delta = b.parentQ.inv() * rw * b.parentQ
            val q = (delta * b.restQ).norm()
            if (j == J.UA_L && (applied % 30L) == 0L) debug = "UA_L p=${f.p[i].toInt()} r=${f.r[i].toInt()} rollEff=${roll.toInt()} restRoll=${b.restRollDeg.toInt()} d=(${"%.2f".format(b.d.x)},${"%.2f".format(b.d.y)},${"%.2f".format(b.d.z)}) rollAxis=(${"%.1f".format(b.rollAxis.x)},${"%.1f".format(b.rollAxis.y)},${"%.1f".format(b.rollAxis.z)}) q=(${"%.2f".format(q.w)},${"%.2f".format(q.x)},${"%.2f".format(q.y)},${"%.2f".format(q.z)}) restQ=(${"%.2f".format(b.restQ.w)},${"%.2f".format(b.restQ.x)},${"%.2f".format(b.restQ.y)},${"%.2f".format(b.restQ.z)})"
            var t = b.restT
            if (j == J.HIPS) {
                val off = Vec(f.hipsX, f.hipsY, f.hipsZ) * modelHeight
                t = t + b.parentQ.inv().rotate(off) * (1f / b.parentScale)
            }
            M4.compose(t, q, b.restS, tmp)
            tm.setTransform(b.ti, tmp)
        }
        asset.instance.animator.updateBoneMatrices()
        if (applied % 30L == 0L) {
            val w = FloatArray(16); val l = FloatArray(16)
            fun pos(j: J): String { val b = bones[j] ?: return "-"; tm.getWorldTransform(b.ti, w); return "(%.2f,%.2f,%.2f)".format(w[12], w[13], w[14]) }
            val ua = bones[J.UA_L]; var lq = "-"
            if (ua != null) { tm.getTransform(ua.ti, l); val q = M4.rotation(l); lq = "(%.2f,%.2f,%.2f,%.2f)".format(q.w, q.x, q.y, q.z) }
            debug2 = "world UA_L=${pos(J.UA_L)} LA_L=${pos(J.LA_L)} HAND_L=${pos(J.HAND_L)} HEAD=${pos(J.HEAD)} | readback UA_L localQ=$lq | dupNames=$dups"
        }
        applied++
    }
}
