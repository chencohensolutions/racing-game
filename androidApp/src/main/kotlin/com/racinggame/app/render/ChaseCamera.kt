package com.racinggame.app.render

import com.google.android.filament.Camera
import racing.core.Kart
import racing.core.KartPose
import racing.core.Track
import racing.core.wrapAngle
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/** Follows the player from behind. Swings wide in drifts, widens the view on boost and circles after the finish. */
internal class ChaseCamera(private val camera: Camera, private val track: Track) {
    var aspect = 2.0
    var yaw = 0f; private set
    private var field = FIELD
    private var shake = 0f
    private var clock = 0f
    private var loop = 0f
    private val eye = FloatArray(16)
    private val target = FloatArray(16)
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
            val calm = kart.swirling || kart.straightening || kart.isOut
            yaw = wrapAngle(yaw + wrapAngle((if (calm) kart.roadYaw else pose.yaw) - yaw) * (1f - exp(-(if (calm) 3f else 6f) * seconds)))
        }
        field = ease(field, if (kart.boosting) FIELD_BOOST else FIELD, 4f, seconds)
        shake = ease(shake, 0f, 7f, seconds)

        val s = sin(yaw)
        val c = cos(yaw)
        val wobble = sin(clock * 55f) * shake * 0.18f
        val lift = pose.y * 0.4f
        camera.setProjection(field.toDouble(), aspect, 0.8, 1000.0, Camera.Fov.VERTICAL)
        // In a loop the road ahead is above, so look up along it.
        loop = ease(loop, if (track.isLoop(pose.sample)) 1f else 0f, 5f, seconds)
        val ahead = AHEAD + loop * 3f
        track.toWorld(pose.x - s * BEHIND + c * wobble, UP + lift + wobble, pose.z - c * BEHIND - s * wobble, pose.sample, eye)
        track.toWorld(pose.x + s * ahead, LOOK_UP + loop * 1.1f + lift, pose.z + c * ahead, pose.sample, target)
        camera.lookAt(
            eye[12].toDouble(), eye[13].toDouble(), eye[14].toDouble(),
            target[12].toDouble(), target[13].toDouble(), target[14].toDouble(),
            eye[4].toDouble(), eye[5].toDouble(), eye[6].toDouble(),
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
