package racing.puppet

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * A movement of one bone around its own turning point: written outside in, so `move` then `turnY` then `scale`
 * scales first, turns that, and moves the result. Reused, so moving a kart creates no garbage.
 *
 * Angles follow the kart: [turnY] to the left, [turnX] nose down, [turnZ] left side up.
 */
internal class Local {
    val m = FloatArray(16)

    init {
        clear()
    }

    fun clear(): Local {
        for (k in 0..15) m[k] = if (k % 5 == 0) 1f else 0f
        return this
    }

    fun move(x: Float, y: Float, z: Float): Local {
        m[12] += m[0] * x + m[4] * y + m[8] * z
        m[13] += m[1] * x + m[5] * y + m[9] * z
        m[14] += m[2] * x + m[6] * y + m[10] * z
        return this
    }

    fun scale(x: Float, y: Float = x, z: Float = x): Local {
        for (row in 0..2) {
            m[row] *= x
            m[4 + row] *= y
            m[8 + row] *= z
        }
        return this
    }

    /** Turns from the column [a] towards the column [b]. */
    private fun turnColumns(a: Int, b: Int, angle: Float): Local {
        if (angle == 0f) return this
        val s = sin(angle)
        val c = cos(angle)
        for (row in 0..2) {
            val p = m[a * 4 + row]
            val q = m[b * 4 + row]
            m[a * 4 + row] = p * c + q * s
            m[b * 4 + row] = q * c - p * s
        }
        return this
    }

    fun turnX(angle: Float) = turnColumns(1, 2, angle)
    fun turnY(angle: Float) = turnColumns(2, 0, angle)
    fun turnZ(angle: Float) = turnColumns(0, 1, angle)

    /** Turns around any direction of length 1. */
    fun turn(x: Float, y: Float, z: Float, angle: Float): Local {
        val s = sin(angle)
        val c = cos(angle)
        val t = 1f - c
        return times(
            t * x * x + c, t * x * y + s * z, t * x * z - s * y,
            t * x * y - s * z, t * y * y + c, t * y * z + s * x,
            t * x * z + s * y, t * y * z - s * x, t * z * z + c,
        )
    }

    /** The shortest turn that brings the direction [a] to the direction [b]. Neither needs length 1. */
    fun turnFromTo(ax: Float, ay: Float, az: Float, bx: Float, by: Float, bz: Float): Local {
        val la = sqrt(ax * ax + ay * ay + az * az)
        val lb = sqrt(bx * bx + by * by + bz * bz)
        if (la < 1e-6f || lb < 1e-6f) return this
        val ux = ax / la; val uy = ay / la; val uz = az / la
        val vx = bx / lb; val vy = by / lb; val vz = bz / lb
        var x = uy * vz - uz * vy
        var y = uz * vx - ux * vz
        var z = ux * vy - uy * vx
        val s = sqrt(x * x + y * y + z * z)
        val c = ux * vx + uy * vy + uz * vz
        if (s < 1e-6f) {
            // The same direction, or straight back: then any axis across it will do.
            if (c > 0f) return this
            if (abs(ux) < 0.9f) { x = 0f; y = uz; z = -uy } else { x = -uz; y = 0f; z = ux }
            val l = sqrt(x * x + y * y + z * z)
            return turn(x / l, y / l, z / l, PI)
        }
        x /= s; y /= s; z /= s
        val t = 1f - c
        return times(
            t * x * x + c, t * x * y + s * z, t * x * z - s * y,
            t * x * y - s * z, t * y * y + c, t * y * z + s * x,
            t * x * z + s * y, t * y * z - s * x, t * z * z + c,
        )
    }

    /** Leans: every point moves along x by [k] for each unit of its height y. */
    fun leanX(k: Float): Local {
        for (row in 0..2) m[4 + row] += m[row] * k
        return this
    }

    /** m = m * r, where r is given column by column. */
    private fun times(r00: Float, r10: Float, r20: Float, r01: Float, r11: Float, r21: Float, r02: Float, r12: Float, r22: Float): Local {
        for (row in 0..2) {
            val a = m[row]
            val b = m[4 + row]
            val c = m[8 + row]
            m[row] = a * r00 + b * r10 + c * r20
            m[4 + row] = a * r01 + b * r11 + c * r21
            m[8 + row] = a * r02 + b * r12 + c * r22
        }
        return this
    }

    private companion object {
        const val PI = kotlin.math.PI.toFloat()
    }
}

/**
 * Where every bone of a kart is. Each bone has a 4x4 matrix, column by column, that carries its corners of the
 * resting model to where they are now. That is exactly what the GPU needs for a skin, so the view passes [matrices] on.
 */
internal class Bones(val rig: KartRig) {
    val matrices = FloatArray(rig.count * 16)
    private val about = FloatArray(16)
    private val product = FloatArray(16)

    init {
        for (bone in 0 until rig.count) rest(bone)
    }

    fun rest(bone: Int) {
        for (k in 0..15) matrices[bone * 16 + k] = if (k % 5 == 0) 1f else 0f
    }

    /** Puts a bone on the bone it sits on, moved by [local] around its own turning point. */
    fun put(bone: Int, local: Local) = put(bone, local, matrices, rig.parent[bone] * 16)

    /** The same, but on any matrix: [on] from [at], or on nothing when [at] is below 0. */
    fun put(bone: Int, local: Local, on: FloatArray, at: Int) {
        val l = local.m
        val x = rig.x(bone); val y = rig.y(bone); val z = rig.z(bone)
        // T(pivot) * local * T(-pivot)
        l.copyInto(about)
        about[12] = l[12] + x - (l[0] * x + l[4] * y + l[8] * z)
        about[13] = l[13] + y - (l[1] * x + l[5] * y + l[9] * z)
        about[14] = l[14] + z - (l[2] * x + l[6] * y + l[10] * z)
        if (at < 0) about.copyInto(matrices, bone * 16) else multiply(on, at, about, 0, matrices, bone * 16)
    }

    /**
     * For a rod between two joints: the bone keeps its resting point [restX], [restY], [restZ] at [x], [y], [z]
     * and turns as [turn] says.
     */
    fun pin(bone: Int, turn: Local, restX: Float, restY: Float, restZ: Float, x: Float, y: Float, z: Float) {
        val l = turn.m
        val o = bone * 16
        l.copyInto(matrices, o)
        matrices[o + 12] = x - (l[0] * restX + l[4] * restY + l[8] * restZ)
        matrices[o + 13] = y - (l[1] * restX + l[5] * restY + l[9] * restZ)
        matrices[o + 14] = z - (l[2] * restX + l[6] * restY + l[10] * restZ)
        matrices[o + 15] = 1f
    }

    /** Where a bone has carried the resting point [x], [y], [z]. */
    fun carry(bone: Int, x: Float, y: Float, z: Float, out: FloatArray) {
        val o = bone * 16
        out[0] = matrices[o] * x + matrices[o + 4] * y + matrices[o + 8] * z + matrices[o + 12]
        out[1] = matrices[o + 1] * x + matrices[o + 5] * y + matrices[o + 9] * z + matrices[o + 13]
        out[2] = matrices[o + 2] * x + matrices[o + 6] * y + matrices[o + 10] * z + matrices[o + 14]
    }

    /** Moves the bones [from] until [until] as a whole: each becomes [by] * bone. */
    fun moveAll(by: FloatArray, from: Int, until: Int) {
        for (bone in from until until) {
            multiply(by, 0, matrices, bone * 16, product, 0)
            product.copyInto(matrices, bone * 16)
        }
    }

    private companion object {
        /** out = a * b: does [b] first, then [a]. Only the three rows that matter; the last stays 0 0 0 1. */
        fun multiply(a: FloatArray, ai: Int, b: FloatArray, bi: Int, out: FloatArray, oi: Int) {
            for (column in 0..3) {
                val x = b[bi + column * 4]; val y = b[bi + column * 4 + 1]; val z = b[bi + column * 4 + 2]
                for (row in 0..2) {
                    var sum = a[ai + row] * x + a[ai + 4 + row] * y + a[ai + 8 + row] * z
                    if (column == 3) sum += a[ai + 12 + row]
                    out[oi + column * 4 + row] = sum
                }
                out[oi + column * 4 + 3] = if (column == 3) 1f else 0f
            }
        }
    }
}

/**
 * Something with weight on a spring: it runs after a target, shoots past it and settles. Nearly everything that
 * wobbles on a kart is one of these. [pace] is swings per second, and [damping] 1 stops it without any swing.
 */
internal class Spring(private val pace: Float, private val damping: Float, var value: Float = 0f) {
    var speed = 0f

    fun step(target: Float, seconds: Float): Float {
        val w = 2f * PI * pace
        var left = seconds
        // Small steps keep a stiff spring steady on a slow frame.
        while (left > 0f) {
            val h = minOf(left, STEP)
            speed += (w * w * (target - value) - 2f * damping * w * speed) * h
            value += speed * h
            left -= h
        }
        return value
    }

    fun kick(by: Float) {
        speed += by
    }

    fun set(to: Float) {
        value = to
        speed = 0f
    }

    private companion object {
        const val PI = kotlin.math.PI.toFloat()
        const val STEP = 1f / 240f
    }
}

/** Moves smoothly towards a target, the same at any frame rate. */
internal fun ease(from: Float, to: Float, speed: Float, seconds: Float): Float =
    from + (to - from) * (1f - kotlin.math.exp(-speed * seconds))

internal fun smooth(t: Float): Float {
    val x = t.coerceIn(0f, 1f)
    return x * x * (3f - 2f * x)
}

/** Keeps a value within [most] either way, softly: small values stay as they are, big ones come ever closer to [most]. */
internal fun soft(value: Float, most: Float): Float = most * value / (most + kotlin.math.abs(value))
