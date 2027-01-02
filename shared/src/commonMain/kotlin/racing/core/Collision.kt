package racing.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/** Where two karts touch. The normal points from the first kart to the second. */
internal class Contact {
    var nx = 0f
    var nz = 0f
    var depth = 0f
    var x = 0f
    var z = 0f
}

/** Karts are boxes seen from above, so it matters where one is hit: the middle pushes it, a corner spins it. */
internal object Collision {
    const val HALF_WIDTH = 1.15f
    const val HALF_LENGTH = 1.75f

    /** How hard a kart is to spin, for a mass of 1. */
    private const val INERTIA = (4 * HALF_WIDTH * HALF_WIDTH + 4 * HALF_LENGTH * HALF_LENGTH) / 12f
    private const val CALM_SECONDS = 2.5f

    /** The rubber bumpers give back a good part of the speed. */
    private const val BOUNCE = 0.5f
    private const val FRICTION = 0.25f
    private const val MAX_SPIN = 13f
    private const val SWIRL_SPIN = 2.8f

    /** Sideways pushes of this many metres a second, all at once or quickly after each other, break the tyres loose, see [KartRules.LOOSE_GRIP]. */
    private const val BREAKS_LOOSE = 2.5f

    /** Finds the contact, or returns false when the karts do not touch. */
    fun find(a: Kart, b: Kart, contact: Contact): Boolean {
        val dx = b.x - a.x
        val dz = b.z - a.z
        contact.depth = Float.MAX_VALUE
        for (axis in 0..3) {
            val yaw = if (axis < 2) a.yaw else b.yaw
            val ax = if (axis % 2 == 0) sin(yaw) else cos(yaw)
            val az = if (axis % 2 == 0) cos(yaw) else -sin(yaw)
            val apart = dx * ax + dz * az
            val depth = reach(a, ax, az) + reach(b, ax, az) - abs(apart)
            if (depth <= 0f) return false
            if (depth < contact.depth) {
                contact.depth = depth
                val side = if (apart < 0f) -1f else 1f
                contact.nx = ax * side
                contact.nz = az * side
            }
        }
        findPoint(a, b, contact)
        return true
    }

    private fun reach(kart: Kart, ax: Float, az: Float): Float {
        val s = sin(kart.yaw)
        val c = cos(kart.yaw)
        return HALF_LENGTH * abs(s * ax + c * az) + HALF_WIDTH * abs(c * ax - s * az)
    }

    /** The middle of all corners that are inside the other kart. */
    private fun findPoint(a: Kart, b: Kart, contact: Contact) {
        var count = 0
        var x = 0f
        var z = 0f
        for (k in 0..7) {
            val from = if (k < 4) a else b
            val other = if (k < 4) b else a
            val ahead = if (k % 4 < 2) HALF_LENGTH else -HALF_LENGTH
            val left = if (k % 2 == 0) HALF_WIDTH else -HALF_WIDTH
            val px = from.x + sin(from.yaw) * ahead + cos(from.yaw) * left
            val pz = from.z + cos(from.yaw) * ahead - sin(from.yaw) * left
            val rx = px - other.x
            val rz = pz - other.z
            val along = rx * sin(other.yaw) + rz * cos(other.yaw)
            val across = rx * cos(other.yaw) - rz * sin(other.yaw)
            if (abs(along) > HALF_LENGTH || abs(across) > HALF_WIDTH) continue
            count++
            x += px
            z += pz
        }
        contact.x = if (count > 0) x / count else (a.x + b.x) / 2
        contact.z = if (count > 0) z / count else (a.z + b.z) / 2
    }

    /** Pushes the karts apart and lets them bounce. Returns the speed of the impact, 0 when they already part. */
    fun resolve(a: Kart, b: Kart, contact: Contact): Float {
        val nx = contact.nx
        val nz = contact.nz
        a.x -= nx * contact.depth / 2
        a.z -= nz * contact.depth / 2
        b.x += nx * contact.depth / 2
        b.z += nz * contact.depth / 2

        val ax = contact.x - a.x
        val az = contact.z - a.z
        val bx = contact.x - b.x
        val bz = contact.z - b.z
        val relX = b.vx + b.spin * bz - a.vx - a.spin * az
        val relZ = b.vz - b.spin * bx - a.vz + a.spin * ax
        val closing = -(relX * nx + relZ * nz)
        if (closing <= 0f) return 0f

        val armA = az * nx - ax * nz
        val armB = bz * nx - bx * nz
        // Both karts weigh the same, so both get the same push. Who was faster, and who has the edge of the road
        // behind them, decides who loses.
        val hit = (1 + BOUNCE) * closing / (2 + (armA * armA + armB * armB) / INERTIA)

        // Rubbing along each other also turns them a little.
        val tx = -nz
        val tz = nx
        val rub = (-(relX * tx + relZ * tz) * 0.2f).coerceIn(-hit * FRICTION, hit * FRICTION)
        val fx = nx * hit + tx * rub
        val fz = nz * hit + tz * rub
        push(a, -fx, -fz, ax, az, b.id)
        push(b, fx, fz, bx, bz, a.id)
        return closing
    }

    private fun push(kart: Kart, fx: Float, fz: Float, rx: Float, rz: Float, from: Int) {
        kart.vx += fx
        kart.vz += fz
        val turn = (rz * fx - rx * fz) / INERTIA
        kart.spin = (kart.spin + turn).coerceIn(-MAX_SPIN, MAX_SPIN)
        jolt(kart, fx, fz, from)
        if (abs(turn) > SWIRL_SPIN) startSwirl(kart)
    }

    /** Tyres hold until a hard or a long push from the side. Then they slide, and whoever gave the push gets the credit. */
    fun jolt(kart: Kart, fx: Float, fz: Float, from: Int) {
        kart.strain += fx * cos(kart.yaw) - fz * sin(kart.yaw)
        if (abs(kart.strain) < BREAKS_LOOSE) return
        kart.loose = true
        kart.shoved = KartRules.SHOVE_MEMORY
        kart.shovedBy = from
    }

    fun startSwirl(kart: Kart) {
        if (kart.calm > 0f) return
        kart.swirl = (0.35f + abs(kart.spin) * 0.11f).coerceAtMost(1.5f)
        kart.calm = kart.swirl + CALM_SECONDS
        kart.recovering = true
        kart.drift = 0
        kart.turnHeld = 0f
        kart.boosting = false
        kart.stats.swirls++
        kart.show(Face.DIZZY, kart.swirl + 0.4f)
    }
}
