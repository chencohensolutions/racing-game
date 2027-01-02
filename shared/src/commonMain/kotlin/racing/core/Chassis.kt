package racing.core

import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * The body of a kart on four wheels. Each wheel has its own spring and damper, and feels the ground right under it: the road,
 * a kerb, a ramp or the bumps in the grass. The springs push the body up, tip its nose and lean it, and how hard
 * each wheel is pressed down decides how well it grips. A wheel in the air does nothing.
 *
 * Wheels count as front left, front right, back left, back right. Heights are above the plan of the track, see [Track].
 */
internal object Chassis {
    const val WHEELS = 4

    /** From the middle of the kart to each wheel: forwards, and to the left. */
    private val AHEAD = floatArrayOf(0.85f, 0.85f, -0.88f, -0.88f)
    private val LEFT = floatArrayOf(1.02f, -1.02f, 1.02f, -1.02f)

    // All for a mass of 1.
    private const val SPRING = 55f
    private const val DAMPER = 3.1f

    /** How far the springs give way under the weight of a resting kart. So far down a wheel can hang, too. */
    const val SAG = KartRules.GRAVITY / (WHEELS * SPRING)

    /** Here the rubber stops begin, and here the springs end. */
    private const val STOPS = 0.11f
    private const val END = 0.2f
    private const val STOP_SPRING = 380f
    private const val PITCH_INERTIA = 0.9f
    private const val ROLL_INERTIA = 0.62f

    /** Height of the middle of the weight: the nose rises when the kart speeds up, and it leans out of a bend. */
    private const val WEIGHT_HEIGHT = 0.4f

    /** A loop presses karts to the road. */
    private const val LOOP_PRESS = 14f
    private const val PARTS = 4

    /** Metres a second that a tyre can climb. Its rubber rounds off sharp edges. */
    private const val TYRE_CLIMBS = 9f

    /** Stands still on its wheels, [above] the ground. */
    fun rest(kart: Kart, above: Float = 0f) {
        kart.body = kart.ground + above
        kart.height = above
        kart.riseSpeed = 0f
        kart.nose = 0f
        kart.noseSpeed = 0f
        kart.roll = 0f
        kart.rollSpeed = 0f
        kart.press = if (above > SAG) 0f else 1f
        kart.frontPress = kart.press
        kart.lastVx = kart.vx
        kart.lastVz = kart.vz
        kart.tilt = atan(kart.slope)
        for (w in 0 until WHEELS) {
            kart.wheelGround[w] = kart.ground
            kart.wheelUp[w] = 0f
        }
        kart.grassLeft = 0f
        kart.grassRight = 0f
    }

    fun step(kart: Kart, track: Track, dt: Float) {
        val s = sin(kart.yaw)
        val c = cos(kart.yaw)
        // Everything that changed the speed since the last step pushes the body around: engine, tyres, other karts and fists.
        val ax = (kart.vx - kart.lastVx) / dt
        val az = (kart.vz - kart.lastVz) / dt
        kart.lastVx = kart.vx
        kart.lastVz = kart.vz
        val touching = kart.press.coerceIn(0f, 1f)
        val forwards = (ax * s + az * c).coerceIn(-MOST_PUSH, MOST_PUSH) * touching
        val leftwards = (ax * c - az * s).coerceIn(-MOST_PUSH, MOST_PUSH) * touching

        val old = kart.wheelGround
        val new = kart.wheelNext
        kart.grassLeft = 0f
        kart.grassRight = 0f
        var middle = 0f
        for (w in 0 until WHEELS) {
            val x = kart.x + s * AHEAD[w] + c * LEFT[w]
            val z = kart.z + c * AHEAD[w] - s * LEFT[w]
            new[w] = minOf(groundAt(kart, track, x, z, LEFT[w] > 0f), old[w] + TYRE_CLIMBS * dt)
            middle += new[w] / WHEELS
        }

        val h = dt / PARTS
        // An open umbrella carries most of a kart that falls.
        val gliding = kart.umbrella > 0f && kart.riseSpeed < 0f && kart.height > 0.4f
        val gravity = (KartRules.GRAVITY + if (kart.inLoop) LOOP_PRESS else 0f) * if (gliding) Gifts.UMBRELLA_WEIGHT else 1f
        var carried = 0f
        var carriedInFront = 0f
        var hardest = 0f
        for (part in 1..PARTS) {
            var up = 0f
            var tip = 0f
            var lean = 0f
            for (w in 0 until WHEELS) {
                val ground = old[w] + (new[w] - old[w]) * part / PARTS
                val gap = kart.body + AHEAD[w] * kart.nose + LEFT[w] * kart.roll - ground
                if (gap >= SAG) continue
                val rising = kart.riseSpeed + AHEAD[w] * kart.noseSpeed + LEFT[w] * kart.rollSpeed - (new[w] - old[w]) / dt
                var force = SPRING * (SAG - gap) - DAMPER * rising
                if (gap < -STOPS) force += STOP_SPRING * (-STOPS - gap)
                // The ground pushes, but it never pulls.
                if (force <= 0f) continue
                up += force
                tip += force * AHEAD[w]
                lean += force * LEFT[w]
                carried += force / PARTS
                if (AHEAD[w] > 0f) carriedInFront += force / PARTS
                hardest = maxOf(hardest, force)
            }
            if (up == 0f) {
                // In the air the nose slowly follows the flight, like a dart.
                val flight = atan2(kart.riseSpeed, maxOf(12f, abs(kart.speed)))
                tip = (22f * (flight - kart.nose) - 6f * kart.noseSpeed) * PITCH_INERTIA
                lean = (-16f * kart.roll - 4f * kart.rollSpeed) * ROLL_INERTIA
            }
            kart.riseSpeed += (up - gravity) * h
            kart.noseSpeed += (tip + forwards * WEIGHT_HEIGHT) / PITCH_INERTIA * h
            kart.rollSpeed += (lean + leftwards * WEIGHT_HEIGHT) / ROLL_INERTIA * h
            kart.body += kart.riseSpeed * h
            kart.nose += kart.noseSpeed * h
            kart.roll += kart.rollSpeed * h
            if (abs(kart.nose) > MOST_TILT) { kart.nose = kart.nose.coerceIn(-MOST_TILT, MOST_TILT); kart.noseSpeed = 0f }
            if (abs(kart.roll) > MOST_LEAN) { kart.roll = kart.roll.coerceIn(-MOST_LEAN, MOST_LEAN); kart.rollSpeed = 0f }
        }

        var lowest = Float.MAX_VALUE
        for (w in 0 until WHEELS) lowest = minOf(lowest, kart.body + AHEAD[w] * kart.nose + LEFT[w] * kart.roll - new[w])
        if (lowest < -END) {
            // The frame hits the road.
            kart.body += -END - lowest
            if (kart.riseSpeed < 0f) {
                hardest = maxOf(hardest, -kart.riseSpeed * SPRING)
                kart.riseSpeed *= -0.15f
            }
            lowest = -END
        }
        kart.height = maxOf(0f, lowest - SAG)
        kart.ground = middle
        for (w in 0 until WHEELS) {
            kart.wheelUp[w] = -(kart.body + AHEAD[w] * kart.nose + LEFT[w] * kart.roll - new[w]).coerceIn(-END, SAG)
            old[w] = new[w]
        }
        kart.tilt = atan(kart.slope) + kart.nose
        kart.jolt = maxOf(hardest / (KartRules.GRAVITY / WHEELS), kart.jolt * 0.8f)
        kart.press += (minOf(carried / KartRules.GRAVITY, MOST_PRESS) - kart.press) * minOf(1f, 15f * dt)
        kart.frontPress += (minOf(carriedInFront * 2 / KartRules.GRAVITY, MOST_PRESS) - kart.frontPress) * minOf(1f, 15f * dt)
    }

    private const val MOST_PUSH = 130f
    private const val MOST_TILT = 0.8f
    private const val MOST_LEAN = 0.5f
    private const val MOST_PRESS = 1.3f

    /** Height of the ground at a wheel, seen from the tangent of the road under the middle of the kart. */
    private fun groundAt(kart: Kart, track: Track, x: Float, z: Float, isLeft: Boolean): Float {
        val i = kart.sample
        val town = track.town
        if (town != null) {
            val edge = town.edgeAt(x, z)
            if (edge > CityTracks.PAVEMENT) return grass(kart, x, z, isLeft) + CityGround.FIELD_Y - kart.floor
            if (edge > KERB_STONE) return -kart.floor
            if (edge > 0f) return CityGround.KERB_Y - kart.floor
            val along = (x - kart.x) * track.dirX[i] + (z - kart.z) * track.dirZ[i]
            val level = kart.floor + kart.slope * along
            // The side of a ramp is a wall, and wheels don't climb walls.
            val ramp = track.rampAt(x, z, i).let { if (it - level > TownDriving.STEP_UP + maxOf(0f, kart.body)) 0f else it }
            return Track.ROAD_HEIGHT + asphalt(x, z) + ramp - level
        }
        val side = abs(track.offsetAt(x, z, i))
        val surface = when {
            side > track.halfWidth + Track.KERB_WIDTH -> grass(kart, x, z, isLeft)
            // The stones of a kerb rattle.
            side > track.halfWidth -> Track.KERB_HEIGHT + 0.025f * sin(track.distanceAt(x, z, i) * 3.1f)
            else -> Track.ROAD_HEIGHT + asphalt(x, z)
        }
        return surface + if (kart.inLoop) 0f else bend(kart, track, x, z)
    }

    private const val KERB_STONE = 0.42f

    /** Over the top of a hill the front wheels are already on the way down. */
    private fun bend(kart: Kart, track: Track, x: Float, z: Float): Float {
        val i = kart.sample
        val from = ((kart.x - track.x[i]) * track.dirX[i] + (kart.z - track.z[i]) * track.dirZ[i]) / track.step
        val to = ((x - track.x[i]) * track.dirX[i] + (z - track.z[i]) * track.dirZ[i]) / track.step
        return roadHeight(track, i, to) - roadHeight(track, i, from) - kart.slope * (to - from) * track.step
    }

    private fun roadHeight(track: Track, i: Int, t: Float): Float {
        val j = track.wrap(if (t < 0f) i - 1 else i + 1)
        return track.shape.y[i] + (track.shape.y[j] - track.shape.y[i]) * abs(t)
    }

    /** Almost flat. */
    private fun asphalt(x: Float, z: Float) = 0.009f * (sin(x * 1.9f + z * 0.7f) + sin(z * 2.3f - x * 1.1f))

    /** Long waves that throw a fast kart into the air, with small bumps on them. */
    private fun grass(kart: Kart, x: Float, z: Float, isLeft: Boolean): Float {
        if (isLeft) kart.grassLeft += 0.5f else kart.grassRight += 0.5f
        return 0.2f * (1f + sin(x * 0.75f + z * 0.5f)) + 0.03f * (1f + sin(x * 2.7f - z * 2.1f))
    }
}
