package com.mita.ai.avatar

import kotlin.math.*

data class Vec(val x: Float, val y: Float, val z: Float) {
    operator fun plus(o: Vec) = Vec(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec) = Vec(x - o.x, y - o.y, z - o.z)
    operator fun times(s: Float) = Vec(x * s, y * s, z * s)
    fun dot(o: Vec) = x * o.x + y * o.y + z * o.z
    fun cross(o: Vec) = Vec(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun len() = sqrt(x * x + y * y + z * z)
    fun norm(): Vec { val l = len(); return if (l < 1e-8f) Vec(0f, 1f, 0f) else Vec(x / l, y / l, z / l) }
    companion object { val X = Vec(1f, 0f, 0f); val Y = Vec(0f, 1f, 0f); val Z = Vec(0f, 0f, 1f); val ZERO = Vec(0f, 0f, 0f) }
}

class Quat(val w: Float, val x: Float, val y: Float, val z: Float) {
    operator fun times(o: Quat) = Quat(
        w * o.w - x * o.x - y * o.y - z * o.z,
        w * o.x + x * o.w + y * o.z - z * o.y,
        w * o.y - x * o.z + y * o.w + z * o.x,
        w * o.z + x * o.y - y * o.x + z * o.w
    )
    fun inv() = Quat(w, -x, -y, -z)           // unit quaternion
    fun norm(): Quat { val l = sqrt(w * w + x * x + y * y + z * z); return if (l < 1e-8f) IDENT else Quat(w / l, x / l, y / l, z / l) }
    fun rotate(v: Vec): Vec {
        val u = Vec(x, y, z); val t = u.cross(v) * 2f
        return v + t * w + u.cross(t)
    }
    companion object {
        val IDENT = Quat(1f, 0f, 0f, 0f)
        fun axisAngle(axis: Vec, deg: Float): Quat {
            if (abs(deg) < 1e-4f) return IDENT
            val a = axis.norm(); val h = Math.toRadians(deg.toDouble()).toFloat() * 0.5f; val s = sin(h)
            return Quat(cos(h), a.x * s, a.y * s, a.z * s)
        }
    }
}

/** Column-major 4x4 helpers (Filament layout: m[col*4 + row]). */
object M4 {
    fun identity() = FloatArray(16).also { it[0] = 1f; it[5] = 1f; it[10] = 1f; it[15] = 1f }

    fun translation(m: FloatArray) = Vec(m[12], m[13], m[14])
    fun scale(m: FloatArray) = Vec(
        sqrt(m[0] * m[0] + m[1] * m[1] + m[2] * m[2]),
        sqrt(m[4] * m[4] + m[5] * m[5] + m[6] * m[6]),
        sqrt(m[8] * m[8] + m[9] * m[9] + m[10] * m[10])
    )

    fun rotation(m: FloatArray): Quat {
        val s = scale(m)
        val sx = if (s.x < 1e-8f) 1f else s.x; val sy = if (s.y < 1e-8f) 1f else s.y; val sz = if (s.z < 1e-8f) 1f else s.z
        val r00 = m[0] / sx; val r10 = m[1] / sx; val r20 = m[2] / sx
        val r01 = m[4] / sy; val r11 = m[5] / sy; val r21 = m[6] / sy
        val r02 = m[8] / sz; val r12 = m[9] / sz; val r22 = m[10] / sz
        val tr = r00 + r11 + r22
        val q = if (tr > 0f) {
            val s2 = sqrt(tr + 1f) * 2f
            Quat(0.25f * s2, (r21 - r12) / s2, (r02 - r20) / s2, (r10 - r01) / s2)
        } else if (r00 > r11 && r00 > r22) {
            val s2 = sqrt(1f + r00 - r11 - r22) * 2f
            Quat((r21 - r12) / s2, 0.25f * s2, (r01 + r10) / s2, (r02 + r20) / s2)
        } else if (r11 > r22) {
            val s2 = sqrt(1f + r11 - r00 - r22) * 2f
            Quat((r02 - r20) / s2, (r01 + r10) / s2, 0.25f * s2, (r12 + r21) / s2)
        } else {
            val s2 = sqrt(1f + r22 - r00 - r11) * 2f
            Quat((r10 - r01) / s2, (r02 + r20) / s2, (r12 + r21) / s2, 0.25f * s2)
        }
        return q.norm()
    }

    fun compose(t: Vec, q: Quat, s: Vec, out: FloatArray = FloatArray(16)): FloatArray {
        val x = q.x; val y = q.y; val z = q.z; val w = q.w
        out[0] = (1f - 2f * (y * y + z * z)) * s.x; out[1] = 2f * (x * y + z * w) * s.x; out[2] = 2f * (x * z - y * w) * s.x; out[3] = 0f
        out[4] = 2f * (x * y - z * w) * s.y; out[5] = (1f - 2f * (x * x + z * z)) * s.y; out[6] = 2f * (y * z + x * w) * s.y; out[7] = 0f
        out[8] = 2f * (x * z + y * w) * s.z; out[9] = 2f * (y * z - x * w) * s.z; out[10] = (1f - 2f * (x * x + y * y)) * s.z; out[11] = 0f
        out[12] = t.x; out[13] = t.y; out[14] = t.z; out[15] = 1f
        return out
    }

    fun mul(a: FloatArray, b: FloatArray): FloatArray {
        val o = FloatArray(16)
        for (c in 0 until 4) for (r in 0 until 4) {
            var s = 0f
            for (k in 0 until 4) s += a[k * 4 + r] * b[c * 4 + k]
            o[c * 4 + r] = s
        }
        return o
    }
}
