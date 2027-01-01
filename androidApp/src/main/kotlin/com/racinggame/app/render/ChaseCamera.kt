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
    private var yaw = 0f
    private var field = FIELD
    private var shake = 0f
    private var clock = 0f
    private var started = false

    // When a kart is put back on the road it jumps. The camera slides after it instead of jumping too.
    private var lastX = 0f
    private var lastZ = 0f
    private var slideX = 0f
    private var slideZ = 0f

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
            lastX = pose.x
            lastZ = pose.z
            slideX = 0f
            slideZ = 0f
        }
        val jumpX = lastX - pose.x
        val jumpZ = lastZ - pose.z
        val possible = 3f + 60f * seconds
        if (jumpX * jumpX + jumpZ * jumpZ > possible * possible) {
            slideX += jumpX
            slideZ += jumpZ
        }
        lastX = pose.x
        lastZ = pose.z
        slideX = ease(slideX, 0f, 7f, seconds)
        slideZ = ease(slideZ, 0f, 7f, seconds)
        val x = pose.x + slideX
        val z = pose.z + slideZ
        clock += seconds
        if (kart.finished) yaw = wrapAngle(yaw + seconds * 0.7f)
        else yaw = wrapAngle(yaw + wrapAngle(pose.yaw - yaw) * (1f - exp(-6f * seconds)))
        field = ease(field, if (kart.boosting) FIELD_BOOST else FIELD, 4f, seconds)
        shake = ease(shake, 0f, 7f, seconds)

        val s = sin(yaw)
        val c = cos(yaw)
        val wobble = sin(clock * 55f) * shake * 0.18f
        val lift = pose.y * 0.4f
        camera.setProjection(field.toDouble(), aspect, 0.8, 1000.0, Camera.Fov.VERTICAL)
        camera.lookAt(
            (x - s * BEHIND + c * wobble).toDouble(), (UP + lift + wobble).toDouble(), (z - c * BEHIND - s * wobble).toDouble(),
            (x + s * AHEAD).toDouble(), (LOOK_UP + lift).toDouble(), (z + c * AHEAD).toDouble(),
            0.0, 1.0, 0.0,
        )
    }

    private companion object {
        const val FIELD = 58f
        const val FIELD_BOOST = 76f
        const val BEHIND = 7.2f
        const val UP = 3.9f
        const val AHEAD = 4f
        const val LOOK_UP = 1.1f
    }
}
