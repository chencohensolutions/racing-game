package racing.core

import kotlin.math.atan

/** Where to draw a kart on the flat plan, blended between two race steps. [Track.toWorld] gives the real place. */
class KartPose {
    var x = 0f; internal set
    var y = 0f; internal set
    var z = 0f; internal set
    var yaw = 0f; internal set

    /** How far the nose points down compared with the road, in radians. */
    var pitch = 0f; internal set
    var sample = 0; internal set
}

/**
 * Runs a race in real time. The view calls [advance] once per drawn frame, at any frame rate,
 * and then draws [poses]. This is the whole boundary between the logic and a phone's view.
 */
class RaceSession(val race: Race) {
    val poses: List<KartPose> = List(race.karts.size) { KartPose() }

    private val oldX = FloatArray(poses.size)
    private val oldY = FloatArray(poses.size)
    private val oldZ = FloatArray(poses.size)
    private val oldPitch = FloatArray(poses.size)
    private val oldYaw = FloatArray(poses.size)
    private var waiting = 0f
    private val taps = KartInput()

    init {
        remember()
        blend(1f)
    }

    /** Controls of the player's own kart. Taps are kept until the next step, so a quick one always counts. */
    fun setPlayerInput(kart: Int, steer: Float, boost: Boolean, honk: Boolean = false, punch: Boolean = false, useItem: Boolean = false) {
        if (honk) taps.honk = true
        if (punch) taps.punch = true
        if (useItem) taps.useItem = true
        val input = race.inputs[kart]
        input.set(steer, boost, taps.honk)
        input.punch = taps.punch
        input.useItem = taps.useItem
    }

    fun advance(frameSeconds: Float) {
        // After a long pause, such as a phone call, carry on instead of racing to catch up.
        waiting += frameSeconds.coerceIn(0f, MAX_FRAME)
        while (waiting >= Race.STEP) {
            remember()
            race.step()
            taps.clearTaps()
            for (input in race.inputs) input.clearTaps()
            waiting -= Race.STEP
        }
        blend(waiting / Race.STEP)
    }

    private fun remember() {
        for (i in oldX.indices) {
            val kart = race.karts[i]
            oldX[i] = kart.x
            oldY[i] = kart.height + kart.ground
            oldZ[i] = kart.z
            oldYaw[i] = kart.yaw
            oldPitch[i] = pitchOf(kart)
        }
    }

    private fun blend(t: Float) {
        for (i in oldX.indices) {
            val kart = race.karts[i]
            val pose = poses[i]
            pose.x = oldX[i] + (kart.x - oldX[i]) * t
            pose.y = oldY[i] + (kart.height + kart.ground - oldY[i]) * t
            pose.z = oldZ[i] + (kart.z - oldZ[i]) * t
            pose.yaw = wrapAngle(oldYaw[i] + wrapAngle(kart.yaw - oldYaw[i]) * t)
            pose.pitch = oldPitch[i] + (pitchOf(kart) - oldPitch[i]) * t
            pose.sample = kart.sample
        }
    }

    private fun pitchOf(kart: Kart) = atan(kart.slope) - kart.tilt

    private companion object {
        const val MAX_FRAME = 0.1f
    }
}
