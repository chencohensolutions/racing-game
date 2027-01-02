package com.racinggame.app.render

import com.google.android.filament.Camera
import racing.core.Kart
import racing.core.KartPose
import racing.core.Track
import racing.core.wrapAngle
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Follows the player from behind and circles after the finish. It moves calmly on purpose: quick turns, shaking and
 * zooming make people feel sick, so it mostly follows the road and lets the kart do the wild moves.
 */
internal class ChaseCamera(private val camera: Camera, private val track: Track) {
    var aspect = 2.0
    var yaw = 0f; private set
    private var field = FIELD
    private var shake = 0f
    private var clock = 0f
    private var loop = 0f
    private var lift = 0f
    private var floor = 0f
    private var space = BEHIND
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
            lift = 0f
            floor = 0f
            space = BEHIND
        }
        clock += seconds
        if (kart.finished) yaw = wrapAngle(yaw + seconds * 0.7f)
        else {
            // Look along the road while the kart whirls around or its driver is out.
            val calm = kart.swirling || kart.straightening || kart.isOut
            // The sine is 0 straight ahead and straight back, so the view stays calm when driving the wrong way too.
            val off = sin(pose.yaw - kart.roadYaw)
            val goal = if (calm) kart.roadYaw else pose.yaw - off * FOLLOWS_ROAD
            yaw = wrapAngle(yaw + wrapAngle(goal - yaw) * (1f - exp(-(if (calm) 3f else 5f) * seconds)))
        }
        field = ease(field, if (kart.boosting) FIELD_BOOST else FIELD, 2f, seconds)
        shake = ease(shake, 0f, 7f, seconds)

        val s = sin(yaw)
        val c = cos(yaw)
        val wobble = sin(clock * 40f) * shake * 0.05f
        lift = ease(lift, pose.y * 0.4f, 5f, seconds)
        camera.setProjection(field.toDouble(), aspect, 0.8, 1000.0, Camera.Fov.VERTICAL)
        // In a loop the road ahead is above, so look up along it.
        loop = ease(loop, if (track.isLoop(pose.sample)) 1f else 0f, 5f, seconds)
        val ahead = AHEAD
        var behind = BEHIND + (BEHIND_IN_LOOP - BEHIND) * loop
        val up = UP + (UP_IN_LOOP - UP) * loop
        track.town?.let { town ->
            // The view follows ramps softly, and comes closer when a house is in the way.
            floor = ease(floor, track.rampAt(pose.x, pose.z, pose.sample), 6f, seconds)
            var free = CLOSEST
            while (free < behind && !town.isInHouse(pose.x - s * (free + 1f), pose.z - c * (free + 1f))) free += 1f
            space = if (free < space) ease(space, free, 14f, seconds) else ease(space, free, 3f, seconds)
            behind = minOf(behind, space)
            val higher = (BEHIND - behind) * 0.25f
            camera.lookAt(
                (pose.x - s * behind + c * wobble).toDouble(), (up + higher + lift + floor + wobble).toDouble(), (pose.z - c * behind - s * wobble).toDouble(),
                (pose.x + s * ahead).toDouble(), (LOOK_UP + lift + floor).toDouble(), (pose.z + c * ahead).toDouble(),
                0.0, 1.0, 0.0,
            )
            return
        }
        track.toWorld(pose.x - s * behind + c * wobble, up + lift + wobble, pose.z - c * behind - s * wobble, pose.sample, eye)
        track.toWorld(pose.x + s * ahead, LOOK_UP - loop * 0.6f + lift, pose.z + c * ahead, pose.sample, target)
        camera.lookAt(
            eye[12].toDouble(), eye[13].toDouble(), eye[14].toDouble(),
            target[12].toDouble(), target[13].toDouble(), target[14].toDouble(),
            eye[4].toDouble(), eye[5].toDouble(), eye[6].toDouble(),
        )
    }

    private companion object {
        const val FIELD = 60f
        const val FIELD_BOOST = 66f
        const val BEHIND = 10.5f

        /** How close the camera can come in a narrow place. */
        const val CLOSEST = 3.5f
        const val UP = 5.2f
        const val BEHIND_IN_LOOP = 8.5f
        const val UP_IN_LOOP = 4.3f
        const val AHEAD = 5f
        const val LOOK_UP = 1.3f

        /** Share of the kart's own turning that the camera leaves out. */
        const val FOLLOWS_ROAD = 0.5f
    }
}
