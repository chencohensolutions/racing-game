package racing.core

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.sqrt

/**
 * A closed track, drawn flat and sampled at equal distances along its centre line.
 *
 * All driving happens on this flat plan. [toWorld] turns a place on it into the real road with its hills and loops.
 * Axes match the 3D views: x and z are on the ground, y is up. Facing +z, left is +x.
 */
class Track(
    val name: String,
    controlPoints: FloatArray,
    val halfWidth: Float,
    spacing: Float = 2f,
    reliefs: List<Relief> = emptyList(),
    /** With a town, the track is only a line through open streets, and its [reliefs] are ramps on the road. Not for tracks with a [Loop]. */
    val town: Town? = null,
) {
    val count: Int
    val length: Float

    /** Distance between two samples. */
    val step: Float
    val x: FloatArray
    val z: FloatArray

    /** Unit direction of travel at each sample. */
    val dirX: FloatArray
    val dirZ: FloatArray

    internal val shape: TrackShape

    /** The ramps that karts fly off. */
    internal val jumps: List<Jump> = reliefs.filterIsInstance<Jump>()

    init {
        require(controlPoints.size % 2 == 0 && controlPoints.size >= 8) { "A track needs at least 4 points" }
        val points = controlPoints.size / 2
        val fine = points * FINE_STEPS
        val fx = FloatArray(fine + 1)
        val fz = FloatArray(fine + 1)
        val travelled = FloatArray(fine + 1)
        for (i in 0..fine) {
            val segment = (i / FINE_STEPS) % points
            val t = (i % FINE_STEPS) / FINE_STEPS.toFloat()
            fx[i] = catmullRom(controlPoints, points, segment, t, 0)
            fz[i] = catmullRom(controlPoints, points, segment, t, 1)
            if (i > 0) travelled[i] = travelled[i - 1] + hypot(fx[i] - fx[i - 1], fz[i] - fz[i - 1])
        }
        length = travelled[fine]
        count = ceil(length / spacing).toInt()
        step = length / count
        x = FloatArray(count)
        z = FloatArray(count)
        var k = 0
        for (i in 0 until count) {
            val target = i * step
            while (k < fine - 1 && travelled[k + 1] < target) k++
            val t = (target - travelled[k]) / (travelled[k + 1] - travelled[k])
            x[i] = fx[k] + (fx[k + 1] - fx[k]) * t
            z[i] = fz[k] + (fz[k + 1] - fz[k]) * t
        }
        dirX = FloatArray(count)
        dirZ = FloatArray(count)
        for (i in 0 until count) {
            val dx = x[wrap(i + 1)] - x[wrap(i - 1)]
            val dz = z[wrap(i + 1)] - z[wrap(i - 1)]
            val d = hypot(dx, dz)
            dirX[i] = dx / d
            dirZ[i] = dz / d
        }
        shape = TrackShape(this, reliefs)
    }

    fun wrap(index: Int): Int = ((index % count) + count) % count

    fun indexAt(distance: Float): Int = wrap((distance / step).toInt())

    /** Nearest sample to a point. Searches close to [hint], or everywhere when it is negative. */
    fun nearest(px: Float, pz: Float, hint: Int): Int {
        var best = 0
        var bestD = Float.MAX_VALUE
        val from = if (hint < 0) 0 else hint - SEARCH
        val to = if (hint < 0) count - 1 else hint + SEARCH
        for (raw in from..to) {
            val i = wrap(raw)
            val dx = px - x[i]
            val dz = pz - z[i]
            val d = dx * dx + dz * dz
            if (d < bestD) {
                bestD = d
                best = i
            }
        }
        return best
    }

    /** Distance along the centre line for a point near sample [i]. May be slightly below 0 or above [length]. */
    fun distanceAt(px: Float, pz: Float, i: Int): Float =
        i * step + (px - x[i]) * dirX[i] + (pz - z[i]) * dirZ[i]

    /** Sideways distance from the centre line. Positive is left of the direction of travel. */
    fun offsetAt(px: Float, pz: Float, i: Int): Float =
        (px - x[i]) * dirZ[i] - (pz - z[i]) * dirX[i]

    /** The middle of the real track. */
    val middleX: Float get() = (shape.x.min() + shape.x.max()) / 2
    val middleZ: Float get() = (shape.z.min() + shape.z.max()) / 2

    /** How far from the centre line a kart can go here. */
    fun limit(i: Int): Float = if (town == null) shape.limit[i] else ANYWHERE

    fun isLoop(i: Int): Boolean = shape.looping[i]

    /** True where there is open grass beside the road, without rails. */
    fun isOpen(i: Int): Boolean = town != null || shape.limit[i] >= halfWidth + GRASS_WIDTH

    /** Metres up for each metre ahead, at a point near sample [i]. */
    fun slopeAt(px: Float, pz: Float, i: Int): Float {
        val t = ((px - x[i]) * dirX[i] + (pz - z[i]) * dirZ[i]) / step
        val j = wrap(if (t < 0f) i - 1 else i + 1)
        return shape.slope[i] + (shape.slope[j] - shape.slope[i]) * minOf(1f, abs(t))
    }

    /**
     * Where a place on the flat plan is on the real road. [height] is above the road surface, and [hint] is a sample close by.
     * Fills [out] with a 4x4 matrix, column by column: how directions on the plan turn, and the real place.
     */
    fun toWorld(px: Float, height: Float, pz: Float, hint: Int, out: FloatArray) {
        if (town == null || rampAt(px, pz, hint) > 0f) return shape.toWorld(px, height, pz, hint, out)
        // A town is as flat as its plan.
        for (k in out.indices) out[k] = if (k % 5 == 0) 1f else 0f
        out[12] = px
        out[13] = height
        out[14] = pz
    }

    /** In a town: how high a ramp lifts the road at a place, or 0 beside it. */
    fun rampAt(px: Float, pz: Float, hint: Int): Float {
        if (town == null) return 0f
        val i = nearest(px, pz, hint)
        if (abs(offsetAt(px, pz, i)) > RAMP_HALF) return 0f
        val t = ((px - x[i]) * dirX[i] + (pz - z[i]) * dirZ[i]) / step
        // Far past the last sample is another part of the town.
        if (abs(t) > 1.5f) return 0f
        val j = wrap(if (t < 0f) i - 1 else i + 1)
        return shape.y[i] + (shape.y[j] - shape.y[i]) * minOf(1f, abs(t))
    }

    /** How sharply the track turns around sample [i], in radians per metre. Left is positive. */
    fun curvature(i: Int): Float {
        val a = wrap(i - 2)
        val b = wrap(i + 2)
        return (dirZ[a] * dirX[b] - dirX[a] * dirZ[b]) / (4 * step)
    }

    /** The sharpest turn in the next [metres], as an absolute curvature. */
    fun sharpestTurn(i: Int, metres: Float): Float {
        var worst = 0f
        for (k in 0..(metres / step).toInt()) worst = maxOf(worst, abs(curvature(wrap(i + k))))
        return worst
    }

    companion object {
        const val ROAD_HEIGHT = 0.1f
        const val KERB_HEIGHT = 0.22f
        const val KERB_WIDTH = 0.95f

        /** Grass a kart can drive on beside the road. */
        const val GRASS_WIDTH = 9f

        /** Ramps in a town leave room to drive past. */
        const val RAMP_HALF = 5.2f
        private const val ANYWHERE = 10_000f

        private const val FINE_STEPS = 64
        private const val SEARCH = 12

        private fun hypot(a: Float, b: Float) = sqrt(a * a + b * b)

        private fun catmullRom(p: FloatArray, n: Int, i: Int, t: Float, axis: Int): Float {
            val a = p[((i - 1 + n) % n) * 2 + axis]
            val b = p[i * 2 + axis]
            val c = p[((i + 1) % n) * 2 + axis]
            val d = p[((i + 2) % n) * 2 + axis]
            return 0.5f * (2 * b + (c - a) * t + (2 * a - 5 * b + 4 * c - d) * t * t + (3 * b - a - 3 * c + d) * t * t * t)
        }
    }
}
