package racing.core

import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** Something that lifts the road off the ground. [at] is in metres along the track. */
sealed class Relief {
    abstract val at: Float
    abstract val length: Float
}

/** A smooth hill. */
class Hill(override val at: Float, override val length: Float, val height: Float) : Relief()

/** A ramp that ends in a lip, so fast karts fly. */
class Jump(override val at: Float, val rise: Float, val fall: Float, val height: Float) : Relief() {
    override val length get() = rise + fall
}

/** A full loop. The road comes out [shift] metres to the left of where it went in, because both are at the same place. */
class Loop(override val at: Float, val radius: Float, val shift: Float) : Relief() {
    override val length get() = 2 * PI.toFloat() * radius
}

/**
 * Turns the flat plan of a track, where all driving happens, into the real road with hills and loops.
 *
 * The plan is the road rolled out flat: a loop is a straight piece as long as the loop is round. So the plan is longer
 * than the real road there, and everything after the loop sits closer. Loops must come in pairs on straights with
 * opposite directions, so the real road closes too.
 */
internal class TrackShape(private val track: Track, reliefs: List<Relief>, space: ((Float, Float) -> Float)? = null) {
    private val n = track.count
    val x = FloatArray(n)
    val y = FloatArray(n)
    val z = FloatArray(n)

    /** Direction of travel, to the left, and away from the road surface. Three numbers for each sample. */
    val ahead = FloatArray(n * 3)
    val left = FloatArray(n * 3)
    val up = FloatArray(n * 3)

    /** Metres up for each metre ahead. 0 in loops, where karts stick to the road. */
    val slope = FloatArray(n)
    val looping = BooleanArray(n)

    /** How far from the centre line a kart can go. */
    val limit = FloatArray(n)

    /** How far the real road is from its plan at the end of the lap. Should be 0. */
    val gapX: Float
    val gapZ: Float

    init {
        var moveX = 0f
        var moveZ = 0f
        val loops = reliefs.filterIsInstance<Loop>().sortedBy { it.at }
        var next = 0
        val full = track.halfWidth + Track.GRASS_WIDTH
        for (i in 0 until n) {
            val s = i * track.step
            if (next < loops.size && s >= loops[next].at + loops[next].length) {
                val loop = loops[next++]
                val start = track.indexAt(loop.at)
                moveX += -track.dirX[start] * loop.length + track.dirZ[start] * loop.shift
                moveZ += -track.dirZ[start] * loop.length - track.dirX[start] * loop.shift
            }
            val loop = loops.getOrNull(next)?.takeIf { s >= it.at }
            if (loop != null) onLoop(i, s - loop.at, loop, moveX, moveZ) else {
                x[i] = track.x[i] + moveX
                z[i] = track.z[i] + moveZ
                for (relief in reliefs) climb(i, s, relief)
                val size = sqrt(1 + slope[i] * slope[i])
                set(ahead, i, track.dirX[i] / size, slope[i] / size, track.dirZ[i] / size)
                set(left, i, track.dirZ[i], 0f, -track.dirX[i])
            }
            cross(i)
            // The road gets rails before a loop, closer and closer, so nobody misses it.
            var room = full
            for (other in loops) {
                val away = if (s < other.at) other.at - s else maxOf(0f, s - other.at - other.length)
                val closed = track.halfWidth - LOOP_MARGIN
                room = minOf(room, closed + maxOf(0f, away - 4f) * 0.32f)
            }
            if (space != null) room = minOf(room, space(x[i], z[i]) - WALL_ROOM).coerceAtLeast(track.halfWidth)
            limit[i] = room
        }
        // Rails come closer bit by bit, so nobody runs into the end of one. Twice around, because the track is closed.
        if (space != null) for (k in 0 until n * 2) {
            val ahead = k % n
            val back = n - 1 - ahead
            limit[ahead] = minOf(limit[ahead], limit[track.wrap(ahead - 1)] + track.step * 0.32f)
            limit[back] = minOf(limit[back], limit[track.wrap(back + 1)] + track.step * 0.32f)
        }
        gapX = moveX
        gapZ = moveZ
    }

    private fun climb(i: Int, s: Float, relief: Relief) {
        val t = s - relief.at
        if (t < 0f || t > relief.length) return
        when (relief) {
            is Hill -> {
                val turn = 2 * PI_F / relief.length
                y[i] += relief.height * (1 - cos(t * turn)) / 2
                slope[i] += relief.height * sin(t * turn) * turn / 2
            }
            is Jump -> if (t <= relief.rise) {
                val u = t / relief.rise
                y[i] += relief.height * u * u
                slope[i] += relief.height * 2 * u / relief.rise
            } else {
                val u = (t - relief.rise) / relief.fall
                y[i] += relief.height * (1 - u * u * (3 - 2 * u))
                slope[i] -= relief.height * 6 * u * (1 - u) / relief.fall
            }
            is Loop -> {}
        }
    }

    private fun onLoop(i: Int, along: Float, loop: Loop, moveX: Float, moveZ: Float) {
        looping[i] = true
        val start = track.indexAt(loop.at)
        val dx = track.dirX[start]
        val dz = track.dirZ[start]
        val u = along / loop.length
        val turn = u * 2 * PI_F
        val sideways = loop.shift * u * u * (3 - 2 * u)
        // Back to the start of the loop, then round it.
        val forward = loop.radius * sin(turn) - along
        x[i] = track.x[i] + moveX + dx * forward + dz * sideways
        y[i] = loop.radius * (1 - cos(turn))
        z[i] = track.z[i] + moveZ + dz * forward - dx * sideways
        val drift = loop.shift * 6 * u * (1 - u) / loop.length
        val size = sqrt(1 + drift * drift)
        set(ahead, i, (dx * cos(turn) + dz * drift) / size, sin(turn) / size, (dz * cos(turn) - dx * drift) / size)
        // Left stays level, only turned a little so it is square to the road.
        val lx = dz - drift * dx * cos(turn)
        val ly = -drift * sin(turn)
        val lz = -dx - drift * dz * cos(turn)
        set(left, i, lx / size, ly / size, lz / size)
    }

    private fun cross(i: Int) {
        val a = i * 3
        up[a] = ahead[a + 1] * left[a + 2] - ahead[a + 2] * left[a + 1]
        up[a + 1] = ahead[a + 2] * left[a] - ahead[a] * left[a + 2]
        up[a + 2] = ahead[a] * left[a + 1] - ahead[a + 1] * left[a]
    }

    private fun set(list: FloatArray, i: Int, a: Float, b: Float, c: Float) {
        list[i * 3] = a
        list[i * 3 + 1] = b
        list[i * 3 + 2] = c
    }

    /** See [Track.toWorld]. */
    fun toWorld(px: Float, height: Float, pz: Float, hint: Int, out: FloatArray) {
        var i = track.nearest(px, pz, hint)
        if (along(px, pz, i) < 0f) i = track.wrap(i - 1)
        val j = track.wrap(i + 1)
        val before = along(px, pz, i)
        val after = -along(px, pz, j)
        val t = if (before + after > 0.001f) (before / (before + after)).coerceIn(0f, 1f) else 0f
        val offset = mix(track.offsetAt(px, pz, i), track.offsetAt(px, pz, j), t)

        var ax = mix(ahead, i, j, 0, t); var ay = mix(ahead, i, j, 1, t); var az = mix(ahead, i, j, 2, t)
        var size = sqrt(ax * ax + ay * ay + az * az)
        ax /= size; ay /= size; az /= size
        var lx = mix(left, i, j, 0, t); var ly = mix(left, i, j, 1, t); var lz = mix(left, i, j, 2, t)
        val lean = lx * ax + ly * ay + lz * az
        lx -= ax * lean; ly -= ay * lean; lz -= az * lean
        size = sqrt(lx * lx + ly * ly + lz * lz)
        lx /= size; ly /= size; lz /= size
        val ux = ay * lz - az * ly
        val uy = az * lx - ax * lz
        val uz = ax * ly - ay * lx
        var fx = mix(track.dirX[i], track.dirX[j], t)
        var fz = mix(track.dirZ[i], track.dirZ[j], t)
        size = sqrt(fx * fx + fz * fz)
        fx /= size; fz /= size

        // Each column says where one axis of the plan points in the real world.
        out[0] = lx * fz + ax * fx; out[1] = ly * fz + ay * fx; out[2] = lz * fz + az * fx; out[3] = 0f
        out[4] = ux; out[5] = uy; out[6] = uz; out[7] = 0f
        out[8] = -lx * fx + ax * fz; out[9] = -ly * fx + ay * fz; out[10] = -lz * fx + az * fz; out[11] = 0f
        out[12] = mix(x[i] + left[i * 3] * offset, x[j] + left[j * 3] * offset, t) + ux * height
        out[13] = mix(y[i] + left[i * 3 + 1] * offset, y[j] + left[j * 3 + 1] * offset, t) + uy * height
        out[14] = mix(z[i] + left[i * 3 + 2] * offset, z[j] + left[j * 3 + 2] * offset, t) + uz * height
        out[15] = 1f
    }

    private fun along(px: Float, pz: Float, i: Int) = (px - track.x[i]) * track.dirX[i] + (pz - track.z[i]) * track.dirZ[i]

    private fun mix(a: Float, b: Float, t: Float) = a + (b - a) * t

    private fun mix(list: FloatArray, i: Int, j: Int, axis: Int, t: Float) = mix(list[i * 3 + axis], list[j * 3 + axis], t)

    private companion object {
        const val LOOP_MARGIN = 0.2f

        /** From the middle of a kart at the rail to the wall behind that rail. */
        const val WALL_ROOM = 2f
    }
}
