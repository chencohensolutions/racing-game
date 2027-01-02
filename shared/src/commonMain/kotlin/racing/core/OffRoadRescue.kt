package racing.core

import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.sign
import kotlin.math.sqrt

/** Slapstick for a kart that was shoved off the road. Each [OutStage] follows the one before. */
internal object OffRoadRescue {
    fun start(kart: Kart, track: Track) {
        val i = kart.sample
        val side = sign(track.offsetAt(kart.x, kart.z, i))
        enter(kart, OutStage.FLYING)
        kart.outSide = if (side < 0f) -1 else 1
        kart.vx = kart.vx * 0.45f + track.dirZ[i] * side * 9f
        kart.vz = kart.vz * 0.45f - track.dirX[i] * side * 9f
        kart.drift = 0
        kart.turnHeld = 0f
        kart.boosting = false
        kart.burst = 0f
        kart.shoved = 0f
        kart.swirl = 0f
        kart.recovering = false
        kart.spin = 0f
        kart.steer = 0f
        val body = kart.body
        Chassis.rest(kart)
        kart.height = maxOf(0f, body - kart.ground)
        kart.riseSpeed = 11f
        kart.show(Face.DIZZY, OutStage.FLYING.seconds + OutStage.CLIMBING.seconds)
    }

    fun step(kart: Kart, input: KartInput, track: Track, dt: Float) {
        // Holding boost makes the driver pull faster.
        val hurry = if (kart.outStage == OutStage.DRAGGING && input.boost) 1.7f else 1f
        kart.outProgress += dt * hurry / kart.outStage.seconds
        if (kart.outStage == OutStage.FLYING) {
            val fade = maxOf(0f, 1f - 1.3f * dt)
            kart.vx *= fade
            kart.vz *= fade
            kart.x += kart.vx * dt
            kart.z += kart.vz * dt
            kart.ground = approach(kart.ground, 0f, 1.5f * dt)
            KartPhysics.hop(kart, dt)
            keepInside(kart, track)
        } else if (kart.outStage == OutStage.DRAGGING) {
            drag(kart, track)
        } else if (kart.outStage == OutStage.JUMPING_IN) {
            kart.yaw = wrapAngle(kart.yaw + wrapAngle(kart.roadYaw - kart.yaw) * minOf(1f, 14f * dt))
        }
        KartPhysics.follow(kart, track)
        kart.slope = if (track.town == null) track.slopeAt(kart.x, kart.z, kart.sample) else 0f
        kart.tilt = atan(kart.slope)
        kart.body = kart.height + kart.ground
        kart.speed = 0f
        if (kart.outProgress < 1f) return
        when (kart.outStage) {
            OutStage.FLYING -> enter(kart, OutStage.CLIMBING)
            OutStage.CLIMBING -> enter(kart, OutStage.FLIPPING)
            OutStage.FLIPPING -> {
                enter(kart, OutStage.DRAGGING)
                kart.dragFromX = kart.x
                kart.dragFromZ = kart.z
                kart.dragFromYaw = kart.yaw
            }
            OutStage.DRAGGING -> enter(kart, OutStage.JUMPING_IN)
            else -> backInTheRace(kart)
        }
    }

    private fun enter(kart: Kart, stage: OutStage) {
        kart.outStage = stage
        kart.outProgress = 0f
        if (stage != OutStage.FLYING) {
            kart.height = 0f
            kart.riseSpeed = 0f
        }
    }

    private fun drag(kart: Kart, track: Track) {
        val i = kart.sample
        val offset = track.offsetAt(kart.dragFromX, kart.dragFromZ, i)
        val goal = sign(offset) * track.halfWidth * 0.55f
        val goalX = track.x[i] + track.dirZ[i] * goal
        val goalZ = track.z[i] - track.dirX[i] * goal
        val dx = goalX - kart.dragFromX
        val dz = goalZ - kart.dragFromZ
        // Pulls in jerks: two heaves with a short rest between them.
        val t = minOf(1f, kart.outProgress) * HEAVES
        val heave = t.toInt().toFloat()
        val part = t - heave
        val share = (heave + part * part * (3 - 2 * part)) / HEAVES
        kart.x = kart.dragFromX + dx * share
        kart.z = kart.dragFromZ + dz * share
        if (sqrt(dx * dx + dz * dz) > 1f) {
            val towards = atan2(dx, dz)
            kart.yaw = wrapAngle(kart.dragFromYaw + wrapAngle(towards - kart.dragFromYaw) * minOf(1f, kart.outProgress * 5f))
        }
        val side = abs(track.offsetAt(kart.x, kart.z, i))
        kart.ground = if (side > track.halfWidth + Track.KERB_WIDTH) 0f else if (side > track.halfWidth) Track.KERB_HEIGHT else Track.ROAD_HEIGHT
    }

    private fun keepInside(kart: Kart, track: Track) {
        track.town?.let { town ->
            if (town.hitsWall(kart.x, kart.z)) {
                kart.x += town.outX * town.depth
                kart.z += town.outZ * town.depth
            }
            return
        }
        val i = kart.sample
        val offset = track.offsetAt(kart.x, kart.z, i)
        val extra = abs(offset) - track.limit(i)
        if (extra <= 0f) return
        kart.x -= track.dirZ[i] * sign(offset) * extra
        kart.z += track.dirX[i] * sign(offset) * extra
    }

    private fun backInTheRace(kart: Kart) {
        kart.outStage = OutStage.RACING
        kart.outProgress = 0f
        kart.yaw = kart.roadYaw
        kart.onGrass = false
        kart.ground = Track.ROAD_HEIGHT
        kart.safe = KartRules.SAFE_SECONDS
        KartPhysics.setSpeed(kart, 28f)
        Chassis.rest(kart)
        // A full bar, so the kart can fight its way back.
        kart.boostMeter = 1f
    }

    private const val HEAVES = 2
}
