package racing.core

/** Where to draw a kart, blended between two race steps. */
class KartPose {
    var x = 0f; internal set
    var y = 0f; internal set
    var z = 0f; internal set
    var yaw = 0f; internal set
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
    private val oldYaw = FloatArray(poses.size)
    private var waiting = 0f
    private var honkWaiting = false

    init {
        remember()
        blend(1f)
    }

    /** Controls of the player's own kart. A honk is kept until the next step, so a quick tap always counts. */
    fun setPlayerInput(kart: Int, steer: Float, boost: Boolean, honk: Boolean) {
        if (honk) honkWaiting = true
        race.inputs[kart].set(steer, boost, honkWaiting)
    }

    fun advance(frameSeconds: Float) {
        // After a long pause, such as a phone call, carry on instead of racing to catch up.
        waiting += frameSeconds.coerceIn(0f, MAX_FRAME)
        while (waiting >= Race.STEP) {
            remember()
            race.step()
            honkWaiting = false
            for (input in race.inputs) input.honk = false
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
        }
    }

    private companion object {
        const val MAX_FRAME = 0.1f
    }
}
