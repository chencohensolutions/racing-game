package racing.core

import kotlin.math.abs

/** Where to draw a kart on the flat plan, blended between two race steps. [Track.toWorld] gives the real place. */
class KartPose {
    var x = 0f; internal set
    var y = 0f; internal set
    var z = 0f; internal set
    var yaw = 0f; internal set

    /** How far the nose points down compared with the road, and how much higher the left side is, in radians. */
    var pitch = 0f; internal set
    var roll = 0f; internal set

    /** Only while the kart is out: height of the middle of its weight, which it tumbles around. See [WEIGHT_UP]. */
    var middle = 0f; internal set

    /** How far each wheel is pushed up into the body: front left, front right, back left, back right. */
    val wheels = FloatArray(Chassis.WHEELS)
    var sample = 0; internal set

    companion object {
        /** How far the middle of the weight is above the bottom of the wheels. */
        const val WEIGHT_UP = Tumble.MIDDLE
    }
}

/**
 * Runs a race in real time. The view calls [advance] once per drawn frame, at any frame rate,
 * and then draws [poses]. This is the whole boundary between the logic and a phone's view.
 */
open class RaceSession(val race: Race) {
    val poses: List<KartPose> = List(race.karts.size) { KartPose() }

    private val oldX = FloatArray(poses.size)
    private val oldY = FloatArray(poses.size)
    private val oldZ = FloatArray(poses.size)
    private val oldPitch = FloatArray(poses.size)
    private val oldYaw = FloatArray(poses.size)
    private val oldRoll = FloatArray(poses.size)
    private val oldMiddle = FloatArray(poses.size)
    private val oldWheels = FloatArray(poses.size * Chassis.WHEELS)
    protected var waiting = 0f
    protected val controls = KartInput()
    private var controlled = -1

    init {
        remember()
        blend(1f)
    }

    /** Controls of the player's own kart. Taps are kept until the next step, so a quick one always counts. */
    fun setPlayerInput(kart: Int, steer: Float, boost: Boolean, honk: Boolean = false, punch: Boolean = false, useItem: Boolean = false, useSlot: Int = -1, brake: Boolean = false) {
        controlled = kart
        controls.set(steer, boost, controls.honk || honk)
        controls.brake = brake
        controls.punch = controls.punch || punch
        if (useSlot >= 0) controls.useSlot = useSlot else if (useItem) controls.useSlot = 0
    }

    open fun advance(frameSeconds: Float) {
        // After a long pause, such as a phone call, carry on instead of racing to catch up.
        waiting += frameSeconds.coerceIn(0f, MAX_FRAME)
        while (waiting >= Race.STEP) {
            remember()
            oneStep()
            waiting -= Race.STEP
        }
        blend(waiting / Race.STEP)
    }

    protected open fun oneStep() {
        if (controlled >= 0) race.inputs[controlled].copyFrom(controls)
        race.step()
        controls.clearTaps()
        for (input in race.inputs) input.clearTaps()
    }

    protected fun remember() {
        for (i in oldX.indices) {
            val kart = race.karts[i]
            oldX[i] = kart.x
            oldY[i] = kart.body
            oldZ[i] = kart.z
            oldYaw[i] = kart.yaw
            oldPitch[i] = -kart.nose
            oldRoll[i] = kart.roll
            oldMiddle[i] = middleOf(kart)
            for (w in kart.wheelUp.indices) oldWheels[i * Chassis.WHEELS + w] = kart.wheelUp[w]
        }
    }

    protected fun blend(t: Float) {
        for (i in oldX.indices) {
            val kart = race.karts[i]
            val pose = poses[i]
            pose.x = oldX[i] + (kart.x - oldX[i]) * t
            pose.y = oldY[i] + (kart.body - oldY[i]) * t
            pose.z = oldZ[i] + (kart.z - oldZ[i]) * t
            pose.yaw = wrapAngle(oldYaw[i] + wrapAngle(kart.yaw - oldYaw[i]) * t)
            pose.pitch = oldPitch[i] + (-kart.nose - oldPitch[i]) * t
            // After whole turns in the air, the angle starts at 0 again.
            val turned = kart.roll - oldRoll[i]
            pose.roll = kart.roll - (if (abs(turned) > PI_F) wrapAngle(turned) else turned) * (1f - t)
            pose.middle = oldMiddle[i] + (middleOf(kart) - oldMiddle[i]) * t
            for (w in pose.wheels.indices) {
                val old = oldWheels[i * Chassis.WHEELS + w]
                pose.wheels[w] = old + (kart.wheelUp[w] - old) * t
            }
            pose.sample = kart.sample
        }
    }

    private fun middleOf(kart: Kart) = if (kart.isOut) kart.middle else kart.body + Tumble.MIDDLE

    protected companion object {
        const val MAX_FRAME = 0.1f
    }
}
