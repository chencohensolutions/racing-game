package com.racinggame.app.render

import com.google.android.filament.Camera
import racing.core.Kart
import racing.core.KartPose
import racing.core.wrapAngle
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** Follows the player from behind. Swings wide in drifts, widens the view on boost and circles after the finish. */
internal class ChaseCamera(private val camera: Camera) {
    var aspect = 2.0
    var yaw = 0f; private set
    private var field = FIELD
    private var shake = 0f
    private var clock = 0f
    private var started = false

    fun bump() {
        shake = 1f
    }

    fun restart() {
        started = false
    }

    fun update(kart: Kart, pose: KartPose, seconds: Float) {
        if (!started) {
            started = true
            yaw = pose.yaw
        }
        clock += seconds
        if (kart.finished) yaw = wrapAngle(yaw + seconds * 0.7f)
        else {
            // Look along the road while the kart whirls around or its driver is out.
            val calm = kart.swirling || kart.isOut
            yaw = wrapAngle(yaw + wrapAngle((if (calm) kart.roadYaw else pose.yaw) - yaw) * (1f - exp(-(if (calm) 3f else 6f) * seconds)))
        }
        field = ease(field, if (kart.boosting) FIELD_BOOST else FIELD, 4f, seconds)
        shake = ease(shake, 0f, 7f, seconds)

        val s = sin(yaw)
        val c = cos(yaw)
        val wobble = sin(clock * 55f) * shake * 0.18f
        val lift = pose.y * 0.4f
        camera.setProjection(field.toDouble(), aspect, 0.8, 1000.0, Camera.Fov.VERTICAL)
        camera.lookAt(
            (pose.x - s * BEHIND + c * wobble).toDouble(), (UP + lift + wobble).toDouble(), (pose.z - c * BEHIND - s * wobble).toDouble(),
            (pose.x + s * AHEAD).toDouble(), (LOOK_UP + lift).toDouble(), (pose.z + c * AHEAD).toDouble(),
            0.0, 1.0, 0.0,
        )
    }

    private companion object {
        const val FIELD = 60f
        const val FIELD_BOOST = 80f
        const val BEHIND = 7.2f
        const val UP = 3.9f
        const val AHEAD = 4f
        const val LOOK_UP = 1.1f
    }
}
