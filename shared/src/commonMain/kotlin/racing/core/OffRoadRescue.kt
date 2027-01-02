package racing.core

import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/** For a kart that tips over at the edge of the road. Each [OutStage] follows the one before. */
internal object OffRoadRescue {
    fun start(kart: Kart) {
        enter(kart, OutStage.FLYING)
        kart.tipped = false
        kart.drift = 0
        kart.turnHeld = 0f
        kart.boosting = false
        kart.burst = 0f
        kart.shoved = 0f
        kart.swirl = 0f
        kart.recovering = false
        kart.loose = false
        kart.steer = 0f
        for (w in kart.wheelUp.indices) kart.wheelUp[w] = -Chassis.SAG
        kart.show(Face.SHOCKED, OutStage.FLYING.seconds)
    }

    fun step(kart: Kart, input: KartInput, track: Track, dt: Float) {
        // Holding boost makes the driver pull faster.
        val hurry = if (kart.outStage == OutStage.DRAGGING && input.boost) 1.7f else 1f
        kart.outProgress += dt * hurry / kart.outStage.seconds
        if (kart.outStage == OutStage.FLYING) {
            kart.x += kart.vx * dt
            kart.z += kart.vz * dt
            kart.ground = approach(kart.ground, 0f, 1.5f * dt)
            val touches = Tumble.step(kart, 1f, dt)
            keepInside(kart, track)
            if (touches && landed(kart)) return
        } else if (kart.outStage == OutStage.CLIMBING) {
            // Lies down for good while the driver gets out.
            kart.vx *= 1f - 8f * dt
            kart.vz *= 1f - 8f * dt
            kart.rollSpeed *= 1f - 5f * dt
            Tumble.step(kart, maxOf(0f, 1f - kart.outProgress * 2.5f), dt)
            kart.tippedFrom = kart.roll
        } else if (kart.outStage == OutStage.FLIPPING) {
            // Rocks it once, then over it goes, around the edge it lies on.
            val t = kart.outProgress.coerceIn(0f, 1f)
            val u = ((t - 0.25f) / 0.65f).coerceIn(0f, 1f)
            val to = Tumble.upright(kart.tippedFrom)
            kart.roll = kart.tippedFrom + (to - kart.tippedFrom) * u * u * (3f - 2f * u) + 0.15f * sin(t * 9f) * (1f - t)
            kart.middle = kart.ground + Tumble.support(kart.roll, 0f)
        } else if (kart.outStage == OutStage.DRAGGING) {
            kart.roll = 0f
            drag(kart, track)
        } else if (kart.outStage == OutStage.JUMPING_IN) {
            kart.yaw = wrapAngle(kart.yaw + wrapAngle(kart.roadYaw - kart.yaw) * minOf(1f, 14f * dt))
        }
        KartPhysics.follow(kart, track)
        kart.slope = if (track.town == null) track.slopeAt(kart.x, kart.z, kart.sample) else 0f
        kart.tilt = atan(kart.slope)
        kart.body = kart.ground
        if (kart.outStage >= OutStage.DRAGGING) kart.middle = kart.ground + Tumble.MIDDLE
        kart.speed = 0f
        if (kart.outStage == OutStage.FLYING) {
            if (!liesStill(kart)) return
            if (abs(kart.roll - Tumble.upright(kart.roll)) < 0.9f) return driveOn(kart)
        }
        if (kart.outStage != OutStage.FLYING && kart.outProgress < 1f) return
        when (kart.outStage) {
            OutStage.FLYING -> {
                enter(kart, OutStage.CLIMBING)
                kart.show(Face.DIZZY, OutStage.CLIMBING.seconds)
            }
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

    /** Back on all wheels, it just drives on. */
    private fun landed(kart: Kart): Boolean {
        val off = kart.roll - Tumble.upright(kart.roll)
        if (kart.outProgress < 0.12f || abs(off) > 0.3f || abs(kart.rollSpeed) > 2.5f || abs(kart.riseSpeed) > 2f) return false
        driveOn(kart)
        return true
    }

    private fun driveOn(kart: Kart) {
        kart.outStage = OutStage.RACING
        kart.outProgress = 0f
        kart.roll -= Tumble.upright(kart.roll)
        kart.body = kart.middle - Tumble.MIDDLE
        for (w in kart.wheelGround.indices) kart.wheelGround[w] = kart.ground
        kart.lastVx = kart.vx
        kart.lastVz = kart.vz
        kart.recovering = true
        kart.loose = true
        kart.safe = LANDED_SAFE
    }

    private fun liesStill(kart: Kart): Boolean {
        if (kart.height > 0.15f && kart.outProgress < LONGEST) return false
        val slow = abs(kart.rollSpeed) < 1f && abs(kart.riseSpeed) < 1f && kart.vx * kart.vx + kart.vz * kart.vz < 40f
        return slow || kart.outProgress >= 1f && abs(kart.rollSpeed) < 4f || kart.outProgress >= LONGEST
    }

    private const val LANDED_SAFE = 0.4f

    /** As a share of the usual time. */
    private const val LONGEST = 1.4f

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
                bounce(kart, town.outX, town.outZ)
            }
            return
        }
        val i = kart.sample
        val offset = track.offsetAt(kart.x, kart.z, i)
        val extra = abs(offset) - track.limit(i)
        if (extra <= 0f) return
        kart.x -= track.dirZ[i] * sign(offset) * extra
        kart.z += track.dirX[i] * sign(offset) * extra
        // The rubber wall at the end of the world.
        val outX = track.dirZ[i] * sign(offset)
        val outZ = -track.dirX[i] * sign(offset)
        bounce(kart, -outX, -outZ)
    }

    private fun bounce(kart: Kart, outX: Float, outZ: Float) {
        val inward = -(kart.vx * outX + kart.vz * outZ)
        if (inward <= 0f) return
        kart.vx += outX * inward * 1.4f
        kart.vz += outZ * inward * 1.4f
    }

    private fun backInTheRace(kart: Kart) {
        kart.outStage = OutStage.RACING
        kart.outProgress = 0f
        kart.yaw = kart.roadYaw
        kart.onGrass = false
        kart.roll = 0f
        kart.tipped = false
        kart.ground = Track.ROAD_HEIGHT
        kart.safe = KartRules.SAFE_SECONDS
        KartPhysics.setSpeed(kart, 28f)
        Chassis.rest(kart)
        // A full bar, so the kart can fight its way back.
        kart.boostMeter = 1f
    }

    private const val HEAVES = 2
}
