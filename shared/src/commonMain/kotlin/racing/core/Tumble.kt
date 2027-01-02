package racing.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.round
import kotlin.math.sign
import kotlin.math.sin

/**
 * A kart that tips over. Seen from behind it is a stiff box with a heavy head on top, which turns around its middle and
 * hits the ground with its wheels, its sides, its bonnet or the head. Where it ends up follows from how fast it was pushed.
 */
internal object Tumble {
    /** Height of the middle of the weight above the bottom of the wheels. The driver's big head makes it high. */
    const val MIDDLE = 0.8f
    private const val INERTIA = 0.62f
    private const val PARTS = 4

    // Corners, to the left of the middle and above it. The head comes last, because it is gone when the driver is out.
    private val LEFT = floatArrayOf(1.02f, -1.02f, 1.24f, -1.24f, 0.7f, -0.7f, 0.6f, -0.6f)
    private val UP = floatArrayOf(-MIDDLE, -MIDDLE, 0.15f, 0.15f, 0.75f, 0.75f, 1.95f, 1.95f)
    private const val WITHOUT_HEAD = 6
    private const val BOUNCE = 0.25f
    private const val FRICTION = 0.7f
    private const val SLIDES = 0.45f
    private const val MOST_TURNING = 9f

    /** The wheels sit this far out, so the middle has to rise over them before the kart tips. */
    private const val WHEEL_LEFT = 1.02f
    private val CORNER = WHEEL_LEFT * WHEEL_LEFT + MIDDLE * MIDDLE
    private val CLIMB = KartRules.GRAVITY * (kotlin.math.sqrt(CORNER) - MIDDLE)

    /**
     * The wheels catch on the edge of the road while the kart slides sideways. What was speed becomes turning. Returns true
     * when it may tip over; a slower kart only rocks on its springs.
     */
    fun trip(kart: Kart): Boolean {
        val s = sin(kart.yaw)
        val c = cos(kart.yaw)
        val leftwards = kart.vx * c - kart.vz * s
        // Wheels roll over an edge, they only catch on it sideways.
        if (abs(leftwards) < ROLLS_OVER) return false
        val turning = MIDDLE * abs(leftwards) / (INERTIA + CORNER)
        val share = 0.5f * (INERTIA + CORNER) * turning * turning / CLIMB
        if (share < ROCKS) {
            kart.shoved = 0f
            kart.rollSpeed -= leftwards * 0.25f
            kart.vx -= c * leftwards * 0.3f
            kart.vz += s * leftwards * 0.3f
            return false
        }
        val side = sign(leftwards)
        kart.rollSpeed = -side * turning
        kart.riseSpeed = maxOf(0f, kart.riseSpeed) + turning * WHEEL_LEFT
        val left = side * turning * MIDDLE - leftwards
        kart.vx += c * left
        kart.vz -= s * left
        kart.middle = kart.body + MIDDLE * cos(kart.roll)
        return true
    }

    private const val ROLLS_OVER = 2f
    private const val ROCKS = 0.7f

    /** Moves on for one step. [head] is how much of the driver's head sticks out. Returns true when something touches the ground. */
    fun step(kart: Kart, head: Float, dt: Float): Boolean {
        val s = sin(kart.yaw)
        val c = cos(kart.yaw)
        var ahead = kart.vx * s + kart.vz * c
        var left = kart.vx * c - kart.vz * s
        var touched = false
        val h = dt / PARTS
        for (part in 1..PARTS) {
            kart.riseSpeed -= KartRules.GRAVITY * h
            kart.middle += kart.riseSpeed * h
            kart.roll += kart.rollSpeed * h
            val sr = sin(kart.roll)
            val cr = cos(kart.roll)
            var deepest = 0f
            for (k in 0 until if (head > 0f) LEFT.size else WITHOUT_HEAD) {
                val up = heightOf(k, head)
                val px = LEFT[k] * cr - up * sr
                val py = LEFT[k] * sr + up * cr
                val deep = kart.ground - kart.middle - py
                if (deep < 0f) continue
                touched = true
                deepest = maxOf(deepest, deep)
                val falling = kart.riseSpeed + kart.rollSpeed * px
                if (falling >= 0f) continue
                val push = -(1f + if (falling < -2f) BOUNCE else 0f) * falling / (1f + px * px / INERTIA)
                kart.riseSpeed += push
                kart.rollSpeed += px * push / INERTIA
                val sliding = left - kart.rollSpeed * py
                val rub = (-sliding / (1f + py * py / INERTIA)).coerceIn(-FRICTION * push, FRICTION * push)
                left += rub
                kart.rollSpeed -= py * rub / INERTIA
                ahead = approach(ahead, 0f, SLIDES * push)
            }
            kart.middle += deepest
        }
        kart.rollSpeed = kart.rollSpeed.coerceIn(-MOST_TURNING, MOST_TURNING)
        if (touched) {
            kart.rollSpeed *= 1f - 1.5f * dt
            kart.spin *= 1f - 3f * dt
        }
        kart.yaw = wrapAngle(kart.yaw + kart.spin * dt)
        kart.vx = s * ahead + c * left
        kart.vz = c * ahead - s * left
        kart.nose -= kart.nose * minOf(1f, 6f * dt)
        kart.height = maxOf(0f, kart.middle - kart.ground - support(kart.roll, head))
        return touched
    }

    private fun heightOf(k: Int, head: Float) = if (k < WITHOUT_HEAD) UP[k] else UP[4] + (UP[k] - UP[4]) * head

    /** Height of the middle when a kart lies on the ground, turned by [roll]. */
    fun support(roll: Float, head: Float): Float {
        var lowest = 0f
        for (k in 0 until if (head > 0f) LEFT.size else WITHOUT_HEAD) lowest = minOf(lowest, LEFT[k] * sin(roll) + heightOf(k, head) * cos(roll))
        return -lowest
    }

    /** The closest angle at which it stands on its wheels. */
    fun upright(roll: Float): Float = round(roll / (2 * PI_F)) * 2 * PI_F
}
