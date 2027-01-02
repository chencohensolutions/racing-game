package racing.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * A board with arrows on two posts. In open streets a row of them stands as a fence around the outside of every turn of
 * the race, across the street that goes straight on, and shows the way. A kart that crashes into one breaks it.
 */
class Sign internal constructor(
    val x: Float,
    val z: Float,
    val sample: Int,
    /** The way its front looks, which is at the karts that come along. */
    val yaw: Float,
    /** Whether its arrows point to the left of somebody who looks at its front. */
    val pointsLeft: Boolean,
) {
    /** Seconds since a kart broke it, or -1 while it stands. */
    var broken = -1f; internal set

    /** How fast the kart that broke it was, in m/s on the plan. Its pieces fly that way. */
    var flyX = 0f; internal set
    var flyZ = 0f; internal set

    val stands: Boolean get() = broken < 0f

    internal fun sync(s: StateStream) {
        broken = s.float(broken)
        flyX = s.float(flyX)
        flyZ = s.float(flyZ)
    }
}

class Signs internal constructor(private val race: Race) {
    val all: List<Sign>

    init {
        val track = race.track
        val town = track.town
        val made = mutableListOf<Sign>()
        if (town != null) {
            val reach = (LOOKS / track.step).toInt()
            fun turnAt(i: Int) = wrapAngle(heading(track, track.wrap(i + reach)) - heading(track, track.wrap(i - reach)))
            var i = 0
            while (i < track.count && made.size < MOST) {
                val turn = turnAt(i)
                // The middle of a turn: where it turns the most.
                val isTurn = abs(turn) > TURN && abs(turn) >= abs(turnAt(track.wrap(i - 1))) && abs(turn) >= abs(turnAt(track.wrap(i + 1)))
                if (!isTurn) {
                    i++
                    continue
                }
                // Positive across the road is left. The fence stands on the outside, and faces those who come.
                val outside = if (turn > 0f) -1f else 1f
                val facing = wrapAngle(heading(track, track.wrap(i - reach)) + PI_F)
                val every = (BETWEEN / track.step).toInt().coerceAtLeast(1)
                for (k in -BOARDS / 2..BOARDS / 2) {
                    val j = track.wrap(i + k * every)
                    val x = track.x[j] + track.dirZ[j] * outside * (track.halfWidth + BESIDE)
                    val z = track.z[j] - track.dirX[j] * outside * (track.halfWidth + BESIDE)
                    // Not in a house, on a ramp or at a checkpoint's arch.
                    if (town.hitsWall(x, z, 1.6f) || track.rampAt(x, z, j) > 0f) continue
                    if (town.gates.any { abs(track.wrap(it - j + track.count / 2) - track.count / 2) * track.step < 10f }) continue
                    made += Sign(x, z, j, facing, pointsLeft = turn > 0f)
                }
                i += (APART / track.step).toInt()
            }
        }
        all = made
    }

    internal fun sync(s: StateStream) {
        for (sign in all) sign.sync(s)
    }

    internal fun step(dt: Float) {
        for (sign in all) {
            if (!sign.stands) {
                sign.broken += dt
                // A new one is put up when nobody is in the way.
                if (sign.broken > COMES_BACK && race.karts.none { near(it, sign, 6f) }) sign.broken = -1f
                continue
            }
            for (kart in race.karts) {
                if (kart.height > OVER || !touches(kart, sign)) continue
                if (kart.vx * kart.vx + kart.vz * kart.vz < SLOWEST * SLOWEST) continue
                sign.broken = 0f
                sign.flyX = kart.vx
                sign.flyZ = kart.vz
                // Wood and tin: it costs a little speed, and no more.
                kart.vx *= KEEPS
                kart.vz *= KEEPS
                kart.speed *= KEEPS
                kart.stats.signs++
                race.events.add(EventType.SIGN_BROKEN, kart.id)
                break
            }
        }
    }

    private fun near(kart: Kart, sign: Sign, within: Float): Boolean {
        val dx = kart.x - sign.x
        val dz = kart.z - sign.z
        return dx * dx + dz * dz < within * within
    }

    /** The board is wide and thin, so the kart has to be close in front or behind, and not far to the side. */
    private fun touches(kart: Kart, sign: Sign): Boolean {
        val dx = kart.x - sign.x
        val dz = kart.z - sign.z
        val s = sin(sign.yaw)
        val c = cos(sign.yaw)
        val across = dx * s + dz * c
        val along = dx * c - dz * s
        return abs(across) < THICK && abs(along) < HALF_WIDE
    }

    private fun heading(track: Track, i: Int) = atan2(track.dirX[i], track.dirZ[i])

    companion object {
        /** A turn is what turns more than [TURN] radians within [LOOKS] metres before and after. */
        private const val LOOKS = 14f
        private const val TURN = 0.55f

        /** So many boards in a fence, this far apart along the road and beside it, and fences at least [APART] metres apart. */
        private const val BOARDS = 5
        private const val BETWEEN = 5f
        private const val BESIDE = 2.6f
        private const val APART = 30f
        private const val MOST = 160

        /** Half the width of a board with a kart's own half width, and how close in front of it a kart breaks it. */
        const val HALF_WIDE = 2.5f
        private const val THICK = 1.5f
        private const val OVER = 1.6f
        private const val SLOWEST = 3f
        private const val KEEPS = 0.9f

        /** A new board is put up soon, so that those who come later still see the way. */
        const val COMES_BACK = 4f
    }
}
