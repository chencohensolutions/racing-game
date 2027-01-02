package com.racinggame.app.render

import com.google.android.filament.Camera
import racing.core.Kart
import racing.core.KartPose
import racing.core.Track
import racing.core.wrapAngle
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.sin

/**
 * Follows the player from behind and circles after the finish. It moves calmly on purpose: quick turns, shaking and
 * zooming make people feel sick, so it mostly follows the road and lets the kart do the wild moves.
 *
 * The one exception is a fight with the driver next door. Nobody steers then, so the camera swings round to the front
 * and shows the two drivers slapping each other instead of the road.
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

    /** From 0, behind the kart, to 1, in front of the two fighting drivers. And the side the other driver is on. */
    private var fight = 0f
    private var fightSide = 1
    private val eye = FloatArray(16)
    private val target = FloatArray(16)
    private var started = false

    /**
     * True for a kart that drives between the fight camera and the two fighters. It is left out of the picture
     * for that moment, because the fight is what the player wants to see.
     */
    fun hides(own: KartPose, other: KartPose): Boolean {
        if (fight < 0.3f) return false
        val s = sin(yaw)
        val c = cos(yaw)
        val dx = other.x - own.x
        val dz = other.z - own.z
        val ahead = dx * s + dz * c
        val beside = dx * c - dz * s - fightSide * HALF_GAP
        return ahead > 2f && ahead < FIGHT_AWAY + 5f && kotlin.math.abs(beside) < 2.4f + ahead * 0.6f
    }

    fun bump() {
        shake = 1f
    }

    /** Where the camera is on the plan of the race, for leaving big things out that would hang right in front of it. */
    var x = 0f; private set
    var z = 0f; private set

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
            fight = 0f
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
        val fighting = kart.fighting && !kart.isOut
        if (fighting) fightSide = kart.fightSide
        fight = ease(fight, if (fighting) 1f else 0f, if (fighting) 5.5f else 5f, seconds)
        field = if (fighting) ease(field, FIELD_FIGHT, 8f, seconds) else ease(field, if (kart.boosting) FIELD_BOOST else FIELD, if (fight > 0.02f) 6f else 2f, seconds)
        shake = ease(shake, 0f, 7f, seconds)

        val s = sin(yaw)
        val c = cos(yaw)
        val wobble = sin(clock * 40f) * shake * 0.05f
        lift = ease(lift, pose.y * 0.4f, 5f, seconds)
        camera.setProjection(field.toDouble(), aspect, 0.8, 1000.0, Camera.Fov.VERTICAL)
        // In a loop the road ahead is above, so look up along it.
        loop = ease(loop, if (track.isLoop(pose.sample)) 1f else 0f, 5f, seconds)
        val ahead = AHEAD * (1f - fight)
        var behind = BEHIND + (BEHIND_IN_LOOP - BEHIND) * loop
        val up = UP + (UP_IN_LOOP - UP) * loop
        // In a fight the view turns half a circle around the two karts, past the player's own side, and comes close.
        val around = yaw + fightSide * fight * PI.toFloat()
        val backX = sin(around)
        val backZ = cos(around)
        // The middle between the two drivers is to the side of the player's kart.
        val middle = fightSide * HALF_GAP * fight
        val x = pose.x + c * middle
        val z = pose.z - s * middle
        val look = LOOK_UP + (FIGHT_LOOK_UP - LOOK_UP) * fight
        track.town?.let { town ->
            // The view follows ramps softly, and comes closer when a house is in the way.
            floor = ease(floor, track.rampAt(pose.x, pose.z, pose.sample), 6f, seconds)
            var free = CLOSEST
            while (free < behind && !town.isInHouse(pose.x - s * (free + 1f), pose.z - c * (free + 1f))) free += 1f
            space = if (free < space) ease(space, free, 14f, seconds) else ease(space, free, 3f, seconds)
            behind = minOf(behind, space)
            val higher = (BEHIND - behind) * 0.25f * (1f - fight)
            behind += (FIGHT_AWAY - behind) * fight
            this.x = x - backX * behind
            this.z = z - backZ * behind
            camera.lookAt(
                (x - backX * behind + c * wobble).toDouble(), (up + (FIGHT_UP - up) * fight + higher + lift + floor + wobble).toDouble(), (z - backZ * behind - s * wobble).toDouble(),
                (x + s * ahead).toDouble(), (look + lift + floor).toDouble(), (z + c * ahead).toDouble(),
                0.0, 1.0, 0.0,
            )
            return
        }
        behind += (FIGHT_AWAY - behind) * fight
        this.x = x - backX * behind
        this.z = z - backZ * behind
        track.toWorld(x - backX * behind + c * wobble, up + (FIGHT_UP - up) * fight + lift + wobble, z - backZ * behind - s * wobble, pose.sample, eye)
        track.toWorld(x + s * ahead, look - loop * 0.6f + lift, z + c * ahead, pose.sample, target)
        camera.lookAt(
            eye[12].toDouble(), eye[13].toDouble(), eye[14].toDouble(),
            target[12].toDouble(), target[13].toDouble(), target[14].toDouble(),
            eye[4].toDouble(), eye[5].toDouble(), eye[6].toDouble(),
        )
    }

    private companion object {
        const val FIELD = 60f
        const val FIELD_BOOST = 66f

        /** The fight is seen closer, from the front, at the height of the drivers' heads. */
        const val FIELD_FIGHT = 46f
        const val FIGHT_AWAY = 7.2f
        const val FIGHT_UP = 3.9f
        const val FIGHT_LOOK_UP = 1.7f

        /** Half of what fighting karts keep between them. */
        const val HALF_GAP = 1.3f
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
