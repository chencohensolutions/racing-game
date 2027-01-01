package racing.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sign
import kotlin.math.sin

/** What a driver asks for in one step. The same for a player, a computer driver and, later, a remote phone. */
class KartInput {
    /** -1 is full left, 1 is full right. */
    var steer = 0f
    var boost = false
    var honk = false

    fun set(steer: Float, boost: Boolean, honk: Boolean) {
        this.steer = steer.coerceIn(-1f, 1f)
        this.boost = boost
        this.honk = honk
    }
}

enum class Face { HAPPY, SMUG, SHOCKED, DIZZY }

/** One kart. The view may read everything; only the race changes it. */
class Kart(val id: Int) {
    var x = 0f; internal set
    var z = 0f; internal set

    /** Where the nose points. 0 faces +z, and left is positive. */
    var yaw = 0f; internal set
    var speed = 0f; internal set

    /** Front wheel angle from -1 (left) to 1 (right), smoothed. */
    var steer = 0f; internal set

    /** -1 or 1 while drifting left or right, otherwise 0. */
    var drift = 0; internal set
    var boostMeter = 0.3f; internal set
    var boosting = false; internal set

    /** Seconds until this kart is put back on the road, after being shoved off it. 0 while racing. */
    var out = 0f; internal set

    /** Seconds in which nobody can touch this kart, just after it came back. */
    var safe = 0f; internal set
    var onGrass = false; internal set

    /** Height of the surface under the kart: grass, kerb or road. */
    var ground = Track.ROAD_HEIGHT; internal set

    /** Height above the surface, from honks, bumps and flying off. */
    var height = 0f; internal set
    var face = Face.HAPPY; internal set

    var place = 1; internal set
    var finished = false; internal set
    var finishTime = 0f; internal set

    /** Metres driven from the start line. Negative before crossing it the first time. */
    var travelled = 0f; internal set

    val stats = KartStats()

    internal var motionYaw = 0f
    internal var pushX = 0f
    internal var pushZ = 0f
    internal var riseSpeed = 0f
    internal var turnHeld = 0f
    internal var driftTime = 0f
    internal var burst = 0f
    internal var slippery = 0f
    internal var honkWait = 0f
    internal var wallWait = 0f
    internal var shoved = 0f
    internal var shovedBy = -1
    internal var catchUp = 1f
    internal var faceTime = 0f
    internal var sample = 0
    internal var topSpeed = KartRules.TOP_SPEED

    internal fun show(newFace: Face, seconds: Float) {
        face = newFace
        faceTime = seconds
    }
}

/** Counters behind the joke awards. */
class KartStats {
    var honks = 0; internal set
    var wallHits = 0; internal set
    var bumps = 0; internal set

    /** Rivals shoved off the road. */
    var knockouts = 0; internal set
    var driftSeconds = 0f; internal set
    var backwardsSeconds = 0f; internal set
}

internal object KartRules {
    const val TOP_SPEED = 30f
    const val ACCELERATION = 15f
    const val BOOST_SPEED = 12f
    const val BOOST_ACCELERATION = 36f
    const val TURN_RATE = 1.7f
    const val DRIFT_TURN_RATE = 2.2f
    const val GRIP = 9f
    const val DRIFT_GRIP = 3.6f
    const val SLIPPERY_GRIP = 2f

    /** A turn held this long, this hard, becomes a drift. */
    const val DRIFT_AFTER = 0.4f
    const val DRIFT_STEER = 0.65f
    const val DRIFT_KEEP_STEER = 0.25f
    const val DRIFT_MIN_SPEED = 16f

    const val METER_PER_DRIFT_SECOND = 0.32f
    const val METER_PER_SECOND = 0.02f
    const val METER_USE = 0.55f
    const val METER_TO_START = 0.15f

    const val RADIUS = 1.35f
    const val GRAVITY = 24f

    /** Share of the speed left on grass. */
    const val GRASS_SPEED = 0.6f

    /** Sideways pushes fade this quickly. */
    const val PUSH_FADE = 3f

    /** A kart that crosses the edge this soon after a hard shove flies off. */
    const val SHOVE_MEMORY = 1.3f
    const val HARD_SHOVE = 5f
    const val OUT_SECONDS = 1.8f
    const val SAFE_SECONDS = 1.5f
    const val KNOCKOUT_METER = 0.4f
    const val HONK_COOLDOWN = 3f
    const val HONK_RANGE = 9f
}

/** Moves one kart by one fixed step. */
internal object KartPhysics {
    fun step(kart: Kart, input: KartInput, track: Track, dt: Float, meterBonus: Float, events: RaceEvents) {
        if (kart.out > 0f) {
            flyOff(kart, track, dt)
            return
        }
        val wantedSteer = input.steer
        kart.steer = approach(kart.steer, wantedSteer, 7f * dt)
        updateDrift(kart, wantedSteer, dt, events)
        updateBoost(kart, input, dt, meterBonus, events)

        val turnRate = if (kart.drift != 0) KartRules.DRIFT_TURN_RATE else KartRules.TURN_RATE
        val speedShare = (kart.speed / 8f).coerceIn(0f, 1f)
        kart.yaw = wrapAngle(kart.yaw - kart.steer * turnRate * speedShare * dt)

        val grip = when {
            kart.slippery > 0f -> KartRules.SLIPPERY_GRIP
            kart.drift != 0 -> KartRules.DRIFT_GRIP
            else -> KartRules.GRIP
        }
        kart.motionYaw = wrapAngle(kart.motionYaw + wrapAngle(kart.yaw - kart.motionYaw) * minOf(1f, grip * dt))

        val fast = kart.boosting || kart.burst > 0f
        val onRoad = kart.topSpeed * kart.catchUp * (1f - 0.1f * abs(kart.steer)) + if (fast) KartRules.BOOST_SPEED else 0f
        val target = if (kart.onGrass) onRoad * KartRules.GRASS_SPEED else onRoad
        val acceleration = if (fast) KartRules.BOOST_ACCELERATION else KartRules.ACCELERATION
        kart.speed = approach(kart.speed, target, acceleration * dt)

        kart.x += (sin(kart.motionYaw) * kart.speed + kart.pushX) * dt
        kart.z += (cos(kart.motionYaw) * kart.speed + kart.pushZ) * dt
        val fade = maxOf(0f, 1f - KartRules.PUSH_FADE * dt)
        kart.pushX *= fade
        kart.pushZ *= fade

        hop(kart, dt)
        kart.burst = maxOf(0f, kart.burst - dt)
        kart.slippery = maxOf(0f, kart.slippery - dt)
        kart.honkWait = maxOf(0f, kart.honkWait - dt)
        kart.wallWait = maxOf(0f, kart.wallWait - dt)
        kart.shoved = maxOf(0f, kart.shoved - dt)
        kart.safe = maxOf(0f, kart.safe - dt)
        kart.faceTime -= dt
        if (kart.faceTime <= 0f) kart.face = Face.HAPPY

        kart.sample = track.nearest(kart.x, kart.z, kart.sample)
        touchSurface(kart, track, dt)
        bounceOffWall(kart, track, events)
        trackProgress(kart, track, dt)
    }

    /** Places a kart and forgets all movement. [distance] may be negative, which is behind the start line. */
    fun place(kart: Kart, track: Track, distance: Float, offset: Float) {
        val i = track.indexAt(if (distance < 0f) distance + track.length else distance)
        kart.sample = i
        kart.x = track.x[i] + track.dirZ[i] * offset
        kart.z = track.z[i] - track.dirX[i] * offset
        kart.yaw = atan2(track.dirX[i], track.dirZ[i])
        kart.motionYaw = kart.yaw
        val along = track.distanceAt(kart.x, kart.z, i)
        kart.travelled = if (distance < 0f) along - track.length else along
    }

    private fun touchSurface(kart: Kart, track: Track, dt: Float) {
        val side = abs(track.offsetAt(kart.x, kart.z, kart.sample))
        kart.onGrass = side > track.halfWidth + Track.KERB_WIDTH
        val surface = when {
            kart.onGrass -> 0f
            side > track.halfWidth -> Track.KERB_HEIGHT
            else -> Track.ROAD_HEIGHT
        }
        kart.ground = approach(kart.ground, surface, 1.5f * dt)
    }

    /** True when a shoved kart has crossed the edge of the road. */
    fun isOverTheEdge(kart: Kart, track: Track): Boolean =
        kart.shoved > 0f && kart.out <= 0f && abs(track.offsetAt(kart.x, kart.z, kart.sample)) > track.halfWidth + 0.4f

    fun knockOut(kart: Kart, track: Track) {
        val side = sign(track.offsetAt(kart.x, kart.z, kart.sample))
        kart.out = KartRules.OUT_SECONDS
        kart.riseSpeed = 11f
        kart.pushX = track.dirZ[kart.sample] * side * 11f
        kart.pushZ = -track.dirX[kart.sample] * side * 11f
        kart.drift = 0
        kart.turnHeld = 0f
        kart.boosting = false
        kart.burst = 0f
        kart.shoved = 0f
        kart.show(Face.DIZZY, KartRules.OUT_SECONDS + 0.6f)
    }

    private fun flyOff(kart: Kart, track: Track, dt: Float) {
        kart.out -= dt
        kart.speed = approach(kart.speed, 0f, 22f * dt)
        kart.x += (sin(kart.motionYaw) * kart.speed + kart.pushX) * dt
        kart.z += (cos(kart.motionYaw) * kart.speed + kart.pushZ) * dt
        val fade = maxOf(0f, 1f - 1.5f * dt)
        kart.pushX *= fade
        kart.pushZ *= fade
        hop(kart, dt)
        kart.sample = track.nearest(kart.x, kart.z, kart.sample)
        if (kart.out <= 0f) putBack(kart, track)
        trackProgress(kart, track, dt)
    }

    private fun putBack(kart: Kart, track: Track) {
        val i = kart.sample
        val offset = sign(track.offsetAt(kart.x, kart.z, i)) * track.halfWidth * 0.45f
        kart.out = 0f
        kart.x = track.x[i] + track.dirZ[i] * offset
        kart.z = track.z[i] - track.dirX[i] * offset
        kart.yaw = atan2(track.dirX[i], track.dirZ[i])
        kart.motionYaw = kart.yaw
        kart.pushX = 0f
        kart.pushZ = 0f
        kart.height = 1.2f
        kart.riseSpeed = 0f
        kart.ground = Track.ROAD_HEIGHT
        kart.onGrass = false
        kart.speed = 14f
        kart.safe = KartRules.SAFE_SECONDS
    }

    private fun updateDrift(kart: Kart, steer: Float, dt: Float, events: RaceEvents) {
        if (kart.drift == 0) {
            val turning = abs(steer) > KartRules.DRIFT_STEER && kart.speed > KartRules.DRIFT_MIN_SPEED
            val sameWay = sign(steer) == sign(kart.turnHeld) || kart.turnHeld == 0f
            kart.turnHeld = if (turning && sameWay) kart.turnHeld + sign(steer) * dt else 0f
            if (abs(kart.turnHeld) >= KartRules.DRIFT_AFTER) {
                kart.drift = if (steer > 0f) 1 else -1
                kart.driftTime = 0f
                kart.turnHeld = 0f
                events.add(EventType.DRIFT_START, kart.id)
            }
            return
        }
        kart.driftTime += dt
        kart.stats.driftSeconds += dt
        val released = steer * kart.drift < KartRules.DRIFT_KEEP_STEER
        if (released || kart.speed < KartRules.DRIFT_MIN_SPEED * 0.7f) {
            if (released && kart.driftTime > 0.5f) {
                kart.burst = minOf(0.35f + kart.driftTime * 0.25f, 0.9f)
                events.add(EventType.DRIFT_BURST, kart.id)
            }
            kart.drift = 0
        }
    }

    private fun updateBoost(kart: Kart, input: KartInput, dt: Float, meterBonus: Float, events: RaceEvents) {
        var gain = KartRules.METER_PER_SECOND
        if (kart.drift != 0) gain += KartRules.METER_PER_DRIFT_SECOND
        kart.boostMeter = minOf(1f, kart.boostMeter + gain * meterBonus * dt)
        if (!kart.boosting && input.boost && kart.boostMeter >= KartRules.METER_TO_START) {
            kart.boosting = true
            events.add(EventType.BOOST_START, kart.id)
        }
        if (kart.boosting) {
            kart.boostMeter -= KartRules.METER_USE * dt
            if (kart.boostMeter <= 0f || !input.boost) kart.boosting = false
            kart.boostMeter = maxOf(0f, kart.boostMeter)
        }
    }

    private fun hop(kart: Kart, dt: Float) {
        if (kart.height <= 0f && kart.riseSpeed <= 0f) return
        kart.riseSpeed -= KartRules.GRAVITY * dt
        kart.height += kart.riseSpeed * dt
        if (kart.height <= 0f) {
            kart.height = 0f
            kart.riseSpeed = 0f
        }
    }

    /** The world ends at an invisible rubber wall in the grass: the kart is pushed back in, loses some speed and turns along the road. */
    private fun bounceOffWall(kart: Kart, track: Track, events: RaceEvents) {
        val i = kart.sample
        val offset = track.offsetAt(kart.x, kart.z, i)
        val limit = track.halfWidth + Track.GRASS_WIDTH
        if (abs(offset) <= limit) return

        val side = sign(offset)
        val leftX = track.dirZ[i]
        val leftZ = -track.dirX[i]
        val back = side * limit - offset
        kart.x += leftX * back
        kart.z += leftZ * back

        val roadYaw = atan2(track.dirX[i], track.dirZ[i])
        val angle = wrapAngle(kart.motionYaw - roadYaw)
        val outward = sin(angle) * side * kart.speed + (kart.pushX * leftX + kart.pushZ * leftZ) * side
        if (outward <= 0f) return

        val outwardPush = (kart.pushX * leftX + kart.pushZ * leftZ) * side
        if (outwardPush > 0f) {
            kart.pushX -= leftX * side * outwardPush
            kart.pushZ -= leftZ * side * outwardPush
        }
        // Turn towards the road direction the kart is closest to facing.
        val along = if (abs(angle) <= PI_F / 2) roadYaw else roadYaw + PI_F
        kart.motionYaw = wrapAngle(along - side * 0.05f)
        kart.yaw = wrapAngle(kart.yaw + wrapAngle(along - kart.yaw) * 0.35f)
        if (kart.wallWait > 0f) return

        val hardness = (outward / 12f).coerceIn(0f, 1f)
        kart.pushX -= leftX * side * (2f + 7f * hardness)
        kart.pushZ -= leftZ * side * (2f + 7f * hardness)
        kart.speed *= 1f - 0.35f * hardness
        kart.wallWait = 0.35f
        kart.drift = 0
        kart.stats.wallHits++
        if (hardness > 0.35f) kart.show(Face.DIZZY, 1f)
        events.add(EventType.WALL_HIT, kart.id)
    }

    private fun trackProgress(kart: Kart, track: Track, dt: Float) {
        val lap = track.length
        val position = track.distanceAt(kart.x, kart.z, kart.sample)
        // Same place on the loop as before, give or take less than half a lap.
        var change = (position - kart.travelled) % lap
        if (change > lap / 2) change -= lap
        if (change < -lap / 2) change += lap
        kart.travelled += change
        if (change < -0.01f) kart.stats.backwardsSeconds += dt
    }
}
