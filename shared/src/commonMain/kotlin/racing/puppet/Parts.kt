package racing.puppet

import racing.core.GameRandom
import racing.core.KartPose
import racing.core.wrapAngle
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

internal const val PI = kotlin.math.PI.toFloat()

/**
 * What a kart feels, worked out from where it is drawn: how hard it is pushed ahead, to the left and up, in metres
 * per second squared, and how fast it turns. Everything loose on the kart swings from these.
 */
internal class Motion {
    var pushAhead = 0f; private set
    var pushLeft = 0f; private set
    var pushUp = 0f; private set

    /** Radians per second, to the left. */
    var turning = 0f; private set

    /** Metres per second sideways, to the left: above 0 the kart slides. */
    var sliding = 0f; private set
    var rising = 0f; private set
    private var started = false
    private var x = 0f
    private var y = 0f
    private var z = 0f
    private var yaw = 0f
    private var speedX = 0f
    private var speedY = 0f
    private var speedZ = 0f

    /** [wild] is for a kart that rolls over: then nothing is felt, so loose things just settle. */
    fun update(pose: KartPose, seconds: Float, wild: Boolean = false) {
        if (seconds <= 0f) return
        val dx = pose.x - x
        val dy = pose.y - y
        val dz = pose.z - z
        val turned = wrapAngle(pose.yaw - yaw)
        x = pose.x; y = pose.y; z = pose.z; yaw = pose.yaw
        // The first frame, and a kart that was put somewhere else, have no past.
        if (!started || dx * dx + dz * dz > 25f) {
            started = true
            speedX = 0f; speedY = 0f; speedZ = 0f
            pushAhead = 0f; pushLeft = 0f; pushUp = 0f; turning = 0f; sliding = 0f; rising = 0f
            return
        }
        val newX = dx / seconds
        val newY = dy / seconds
        val newZ = dz / seconds
        val s = sin(yaw)
        val c = cos(yaw)
        val ax = (newX - speedX) / seconds
        val ay = (newY - speedY) / seconds
        val az = (newZ - speedZ) / seconds
        speedX = newX; speedY = newY; speedZ = newZ
        // The race moves in steps and the picture between them, so the raw numbers jump. This calms them.
        val k = 1f - exp(-seconds / CALM)
        val felt = if (wild) 0f else 1f
        pushAhead += ((ax * s + az * c).coerceIn(-MOST, MOST) * felt - pushAhead) * k
        pushLeft += ((ax * c - az * s).coerceIn(-MOST, MOST) * felt - pushLeft) * k
        pushUp += (ay.coerceIn(-MOST, MOST) * felt - pushUp) * k
        turning += ((turned / seconds).coerceIn(-12f, 12f) - turning) * k
        sliding += ((newX * c - newZ * s) - sliding) * k
        rising += (newY - rising) * k
    }

    private companion object {
        const val CALM = 0.07f
        const val MOST = 120f
    }
}

/**
 * A pair of eyes that is alive: the pupils jump to what they look at and rest there, and the lids blink now and then.
 */
internal class Gaze(seed: Int) {
    /** Where the pupils point, in radians: to the left, and up. */
    var yaw = 0f; private set
    var pitch = 0f; private set

    /** How far a blink has closed the lids, 0 to 1. */
    var shut = 0f; private set
    private val random = GameRandom(seed * 7919 + 17)
    private var aimYaw = 0f
    private var aimPitch = 0f
    private var hold = 0f
    private var nextBlink = 1f + random.next() * 2f
    private var blink = 1f

    fun update(wantYaw: Float, wantPitch: Float, mayBlink: Boolean, seconds: Float) {
        hold -= seconds
        // Eyes jump, they don't glide: a new aim only when the old one is clearly off, or has been held long enough.
        if (hold <= 0f || abs(wantYaw - aimYaw) > 0.3f || abs(wantPitch - aimPitch) > 0.25f) {
            val moved = abs(wantYaw - aimYaw) > 0.5f
            aimYaw = wantYaw + (random.next() - 0.5f) * 0.1f
            aimPitch = wantPitch + (random.next() - 0.5f) * 0.08f
            hold = 0.4f + random.next() * 1.3f
            // People blink when they look somewhere else.
            if (moved && mayBlink && blink >= 1f && random.next() < 0.6f) blink = 0f
        }
        yaw = ease(yaw, aimYaw.coerceIn(-1.25f, 1.25f), 30f, seconds)
        pitch = ease(pitch, aimPitch.coerceIn(-0.6f, 0.6f), 30f, seconds)
        nextBlink -= seconds
        if (nextBlink <= 0f) {
            if (mayBlink) blink = 0f
            // Sometimes twice in a row.
            nextBlink = if (random.next() < 0.2f) 0.3f else 1.5f + random.next() * 3.5f
        }
        if (blink < 1f) blink += seconds / BLINK_SECONDS
        shut = if (blink < 1f) sin(PI * blink) else 0f
    }

    /** Looks exactly there, now. For eyes that roll. */
    fun force(toYaw: Float, toPitch: Float) {
        yaw = toYaw; pitch = toPitch
        aimYaw = toYaw; aimPitch = toPitch
    }

    fun blinkNow() {
        blink = 0f
    }

    private companion object {
        const val BLINK_SECONDS = 0.17f
    }
}

/**
 * Something long and bendy on a few bones, such as an aerial, a scarf or a tail. Each piece swings on its own
 * springs after the piece before it, so a push runs along it like along a whip.
 *
 * Every piece turns around x, and around y or z: [sideways] says which suits the way the thing points.
 */
internal class Whip(private val bones: IntArray, pace: Float, damping: Float, private val sideways: Axis, private val most: Float = 1.1f) {
    enum class Axis { Y, Z }

    private val nod = Array(bones.size) { Spring(pace * (1f + 0.3f * it), damping) }
    private val sway = Array(bones.size) { Spring(pace * (1f + 0.3f * it), damping) }

    /** How far the first piece nods and sways right now. */
    val nodNow: Float get() = nod[0].value
    val swayNow: Float get() = sway[0].value

    /**
     * [nodTo] and [swayTo] are where the first piece wants to be. [ripple] adds a wave that runs to the tip, so far
     * at each piece as [rippleSize] times its number.
     */
    fun update(into: Bones, local: Local, nodTo: Float, swayTo: Float, seconds: Float, ripple: Float = 0f, rippleSize: Float = 0f) {
        var wantNod = nodTo
        var wantSway = swayTo
        for (k in bones.indices) {
            val a = limit(nod[k], wantNod, seconds)
            val b = limit(sway[k], wantSway, seconds)
            val wave = rippleSize * (k + 1)
            local.clear().turnX(a + wave * sin(ripple - k * 1.1f))
            val side = b + wave * 0.8f * sin(ripple * 1.31f - k * 1.3f + 1f)
            if (sideways == Axis.Y) local.turnY(side) else local.turnZ(side)
            into.put(bones[k], local)
            wantNod = a
            wantSway = b
        }
    }

    fun kick(nodBy: Float, swayBy: Float) {
        for (k in bones.indices) {
            nod[k].kick(nodBy)
            sway[k].kick(swayBy)
        }
    }

    private fun limit(spring: Spring, target: Float, seconds: Float): Float {
        val value = spring.step(target.coerceIn(-most, most), seconds)
        if (abs(value) > most) {
            spring.value = value.coerceIn(-most, most)
            spring.speed *= -0.3f
        }
        return spring.value
    }
}
