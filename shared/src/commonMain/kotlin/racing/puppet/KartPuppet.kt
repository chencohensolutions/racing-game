package racing.puppet

import racing.core.Chassis
import racing.core.EventType
import racing.core.Face
import racing.core.Kart
import racing.core.KartPose
import racing.core.OutStage
import racing.core.Phase
import racing.core.Race
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Brings one kart to life. The race says where the kart is, how far each spring is pushed in and what happens to it;
 * this works out where every bone of the model is: wishbones, springs and tyres, the kart's own face, and its driver.
 *
 * Nothing here changes the race. It is all for show, and it runs once per drawn frame, at any frame rate.
 * The view gives [matrices] to the model's skin, and [update] fills them.
 */
class KartPuppet(val rig: KartRig, private val number: Int) {
    private val bones = Bones(rig)
    private val local = Local()
    private val motion = Motion()
    private val mood = Mood()
    private val driver = DriverPuppet(rig, bones, number)

    /** One 4x4 matrix for every bone, column by column, in the kart's own space. */
    val matrices: FloatArray get() = bones.matrices
    val boneCount: Int get() = rig.count

    private val chassis = rig.bone("chassis")
    private val nose = rig.bone("nose")
    private val tail = rig.bone("tail")
    private val eyes = intArrayOf(rig.bone("eye_l"), rig.bone("eye_r"))
    private val lids = intArrayOf(rig.bone("lid_l"), rig.bone("lid_r"))
    private val unders = intArrayOf(rig.bone("under_l"), rig.bone("under_r"))
    private val mouth = rig.bone("mouth")
    private val teeth = rig.bone("teeth")
    private val tongue = intArrayOf(rig.bone("tongue_a"), rig.bone("tongue_b"))
    private val exhausts = intArrayOf(rig.bone("exhaust_l"), rig.bone("exhaust_r"))
    private val key = rig.bone("key")
    private val keyAxis = rig.point("key_axis")
    private val steering = rig.bone("steering")
    private val steeringAxis = rig.point("steering_axis")
    private val aerial = Whip(intArrayOf(rig.bone("aerial_a"), rig.bone("aerial_b"), rig.bone("aerial_c")), 2.1f, 0.13f, Whip.Axis.Z, most = 0.42f)
    private val firstDriverBone = rig.bone("d_body")

    private val wheels = Array(WHEEL_NAMES.size) { Wheel(WHEEL_NAMES[it], it) }

    private var clock = number * 1.7f
    private var wasHigh = false
    private var airSeconds = 0f
    private var stretch = 0f
    private var wag = 0f
    private var shiver = 0f
    private var honking = 0f
    private var launch = 0f
    private var keyTurn = 0f
    private var lastPhase = Phase.COUNTDOWN

    /** The body bounces on landing, on top of what its springs already do. */
    private val bounce = Spring(3.2f, 0.32f)
    private val noseYaw = Spring(2.6f, 0.5f)
    private val nosePitch = Spring(3.4f, 0.4f)
    private val tailYaw = Spring(2.2f, 0.3f)
    private val eyeSize = Spring(5f, 0.45f, 1f)
    private val gaze = Gaze(number + 40)
    private val a = FloatArray(3)
    private val b = FloatArray(3)

    /** Metres from the middle of the kart to where each wheel touches the ground: left, ahead. For dust and smoke. */
    val wheelLeft = FloatArray(WHEEL_NAMES.size) { rig.x(wheels[it].susp) }
    val wheelAhead = FloatArray(WHEEL_NAMES.size) { rig.z(wheels[it].susp) }

    /** How much dust each wheel throws up right now, 0 to 1. */
    val dust = FloatArray(WHEEL_NAMES.size)

    /** Above 0 in the frame the kart comes down hard: how hard, around 1 for a small hop. */
    var thump = 0f; private set

    /** Something happened to this kart. The view passes on the race's events. */
    fun on(type: EventType) {
        when (type) {
            EventType.HONK -> honking = 0.35f
            EventType.SPLASH -> shiver = 1f
            EventType.KNOCKOUT, EventType.PUNCH_HIT, EventType.LAP, EventType.PICK_UP, EventType.CATCH -> wag = 1f
            EventType.BOOST_START -> bounce.kick(0.9f)
            EventType.DRIFT_BURST -> bounce.kick(0.5f)
            EventType.BUMP, EventType.WALL_HIT, EventType.HONKED_AT, EventType.STUCK -> gaze.blinkNow()
            else -> {}
        }
        driver.on(type)
    }

    /**
     * [tumble] is what the whole kart does on top of its pose, such as rolling over; null for nothing. A driver who
     * has climbed out stays on the ground and does not tumble along.
     */
    fun update(race: Race, kart: Kart, pose: KartPose, tumble: FloatArray?, seconds: Float) {
        clock += seconds
        motion.update(pose, seconds, wild = kart.isOut)
        if (lastPhase == Phase.COUNTDOWN && race.phase == Phase.RACING) {
            launch = 1f
            bounce.kick(1.6f)
        }
        lastPhase = race.phase
        mood.update(race, kart, motion, seconds)
        honking = maxOf(0f, honking - seconds)
        launch = maxOf(0f, launch - seconds * 1.5f)
        wag = maxOf(0f, wag - seconds * 0.8f)
        shiver = maxOf(0f, shiver - seconds * 0.9f)

        moveBody(kart, seconds)
        moveFace(race, kart, seconds)
        for (wheel in wheels) wheel.update(kart, pose, seconds)
        driver.update(race, kart, pose, motion, mood, clock, seconds)

        val onFoot = kart.isOut && kart.outStage != OutStage.FLYING
        if (tumble != null) bones.moveAll(tumble, 0, if (onFoot) firstDriverBone else rig.count)
    }

    private fun moveBody(kart: Kart, seconds: Float) {
        val fast = speedShare(kart)
        // Coming down: the body gives way and swings back, more after a long flight.
        thump = 0f
        if (kart.height > 0.15f) airSeconds += seconds
        if (wasHigh && kart.height <= 0.02f) {
            thump = minOf(3f, 0.8f + airSeconds * 2.5f)
            bounce.kick(-thump * 1.1f)
            airSeconds = 0f
        }
        wasHigh = kart.height > 0.15f
        val give = bounce.step(0f, seconds).coerceIn(-0.2f, 0.16f)
        stretch = ease(stretch, if (kart.boosting) 0.11f else 0f, 9f, seconds)

        // The engine shakes the body: most when standing, and in bursts while waiting for GO.
        val engine = if (kart.isOut) 0f else 1.2f - fast * 0.5f + mood.revving * 1.6f * rev()
        val shake = sin(clock * 31f) * 0.008f * engine
        // A wet kart shakes itself dry, like a dog.
        val dry = shiver * shiver * sin(clock * 38f) * 0.09f
        // Ready to pounce: down at the back just before GO.
        val crouch = mood.revving * mood.ready
        local.clear().move(0f, shake + give * 0.12f - crouch * 0.03f, 0f)
            .turnZ(sin(clock * 27f + number) * 0.006f * engine + dry + sin(clock * 21f + number) * 0.035f * mood.fight)
            .turnX(-crouch * 0.05f)
            .scale(1f - give * 0.45f - stretch * 0.35f, 1f + give - stretch * 0.3f, 1f - give * 0.45f + stretch)
        bones.put(chassis, local, bones.matrices, -1)

        // The tip of the nose, with the face on it, turns into the bend before the kart does. The tail comes late, and wags.
        val left = -kart.steer
        val intoBend = noseYaw.step(left * 0.2f * minOf(1f, fast * 2f) + mood.looking * 0.12f, seconds)
        val sniff = nosePitch.step(-mood.effort * 0.05f + mood.fear * 0.08f - (motion.pushUp * 0.0012f).coerceIn(-0.08f, 0.08f), seconds)
        bones.put(nose, local.clear().move(0f, 0f, stretch * 0.5f).turnY(intoBend).turnX(sniff))
        val wagging = (wag * wag + mood.revving * mood.ready * 0.6f + mood.joy * 0.25f) * sin(clock * 17f) * 0.24f
        val behind = tailYaw.step((-motion.turning * 0.09f).coerceIn(-0.3f, 0.3f), seconds)
        bones.put(tail, local.clear().turnY(behind + wagging).turnX(mood.effort * 0.07f))

        // Exhaust pipes shake with the engine and swell with every bang.
        for (side in 0..1) {
            val bang = 0.5f + 0.5f * sin(clock * 38f + side * 2f)
            val swell = 1f + (0.2f * mood.effort + 0.16f * mood.revving * rev()) * bang
            bones.put(exhausts[side], local.clear().turnZ(sin(clock * 43f + side * 2f) * 0.025f * (engine + mood.effort * 2f)).turnX(-mood.effort * 0.12f).scale(swell))
        }

        // The wind-up key in the tail turns with the engine: lazily when standing, in jerks while revving, a blur at speed.
        if (!kart.isOut) keyTurn = (keyTurn + seconds * (2.2f + fast * 14f + mood.revving * rev() * 16f + mood.effort * 12f)) % (2f * PI)
        bones.put(key, local.clear().turn(keyAxis[0], keyAxis[1], keyAxis[2], keyTurn))

        // Clockwise for the driver when steering to the right.
        // With nobody's hands on it in a fight, it wobbles as the front wheels please.
        bones.put(steering, local.clear().turn(steeringAxis[0], steeringAxis[1], steeringAxis[2], -kart.steer * STEERING_TURN + mood.fight * sin(clock * 11f + number) * 0.5f))

        // The aerial leans back in the wind and whips with every push.
        aerial.update(
            bones, local,
            nodTo = soft(-motion.pushAhead * 0.011f - motion.pushUp * 0.003f, 0.3f) - fast * 0.08f,
            swayTo = soft(motion.pushLeft * 0.007f, 0.25f),
            seconds, ripple = clock * 23f, rippleSize = 0.01f * fast,
        )
    }

    /** Bursts of revving, about one and a half a second. */
    private fun rev(): Float {
        val beat = sin(clock * 4.7f + number)
        return if (beat > 0f) beat * beat else 0f
    }

    private fun moveFace(race: Race, kart: Kart, seconds: Float) {
        val left = -kart.steer
        // The eyes look into the bend, and at a rival who comes close.
        var wantYaw = left * 0.45f
        var wantPitch = -mood.fear * 0.3f
        val rival = nearest(race, kart)
        mood.looking = 0f
        if (rival != null) {
            val s = sin(kart.yaw)
            val c = cos(kart.yaw)
            val dx = rival.x - kart.x
            val dz = rival.z - kart.z
            val bearing = atan2(dx * c - dz * s, dx * s + dz * c)
            if (abs(bearing) > 0.3f) {
                wantYaw = bearing.coerceIn(-1.2f, 1.2f)
                mood.looking = wantYaw
            }
        }
        gaze.update(wantYaw * (1f - 0.6f * mood.effort), wantPitch, mood.fear < 0.5f && mood.dizzy < 0.5f, seconds)
        val size = eyeSize.step(1f + 0.32f * mood.fear + 0.07f * mood.joy - 0.05f * mood.effort, seconds).coerceIn(0.7f, 1.6f)
        // How far the upper lids come down, how they slant, and how far the lower lids come up.
        val relaxed = 0.1f + 0.34f * mood.smug + 0.2f * mood.effort - 0.22f * mood.fear + 0.2f * mood.dizzy + 0.36f * mood.sad + 0.08f * mood.joy + 0.12f * mood.fight
        val down = maxOf(relaxed, gaze.shut, shiver * shiver)
        val slant = 0.34f * mood.effort + 0.2f * mood.smug - 0.3f * mood.sad - 0.26f * mood.worry + 0.3f * mood.fight
        val up = maxOf(0.75f * mood.joy, 0.22f * mood.effort, 0.45f * mood.smug)
        for (k in 0..1) {
            val side = if (k == 0) 1f else -1f
            // Cross-eyed by nature. When dizzy, each eye rolls its own way.
            var yaw = gaze.yaw - side * CROSS_EYED
            var pitch = gaze.pitch
            if (mood.dizzy > 0.5f) {
                yaw = sin(clock * 10f * side + k) * 0.6f
                pitch = cos(clock * 10f * side + k) * 0.5f
            }
            bones.put(eyes[k], local.clear().turnY(yaw).turnX(-pitch).scale(size))
            bones.put(lids[k], local.clear().turnZ(slant * side).turnX(down * LID_CLOSES + (if (k == 0) 0f else 0.06f)).scale(size))
            bones.put(unders[k], local.clear().turnX(-up * UNDER_LID_RISES).scale(size))
        }

        // The mouth: a wide grin, clenched teeth, an O, or wide open for a honk.
        val honk = smooth(honking / 0.12f)
        val wobble = mood.dizzy * sin(clock * 9f)
        val wide = 1f + 0.22f * mood.effort - 0.4f * mood.fear + 0.14f * mood.joy - 0.12f * mood.smug + 0.25f * honk + 0.18f * wobble - 0.15f * mood.sad
        val open = 1f - 0.3f * mood.effort + 0.85f * mood.fear + 0.4f * mood.joy - 0.28f * mood.smug + 1.1f * honk - 0.2f * wobble - 0.3f * mood.sad + 0.25f * speedShare(kart)
        bones.put(mouth, local.clear().move(mood.smug * 0.07f, -(open - 1f) * 0.03f, 0f).scale(wide.coerceIn(0.4f, 1.6f), open.coerceIn(0.35f, 2.4f), 1f))
        val bite = 1f + 1.5f * mood.effort - 0.8f * mood.fear - 0.8f * honk - 0.5f * mood.dizzy + 1.2f * mood.fight
        bones.put(teeth, local.clear().move(0f, (open - 1f).coerceAtLeast(0f) * 0.05f, 0f).scale(wide.coerceIn(0.6f, 1.3f), bite.coerceIn(0.15f, 2.6f), 1f))
        // The tongue hangs out and flaps back in the wind, like a dog's out of a car window.
        val fast = speedShare(kart)
        val out = (0.2f + 0.5f * mood.joy + 0.8f * mood.dizzy + 0.65f * fast - 0.7f * mood.effort - 0.5f * mood.fear - 0.4f * mood.smug).coerceIn(0.12f, 1.5f)
        val flap = sin(clock * 21f) * 0.22f * fast
        bones.put(tongue[0], local.clear().turnX(fast * 0.55f + flap).turnZ(motion.pushLeft * 0.004f).scale(1f, out, 1f))
        bones.put(tongue[1], local.clear().turnX(fast * 0.7f + sin(clock * 21f - 1.2f) * 0.35f * fast))
    }

    /** The closest kart within a few metres that is still in the race. */
    private fun nearest(race: Race, kart: Kart): Kart? {
        var best: Kart? = null
        var least = NOTICES * NOTICES
        for (other in race.karts) {
            if (other === kart || other.isOut) continue
            val dx = other.x - kart.x
            val dz = other.z - kart.z
            val d = dx * dx + dz * dz
            if (d < least) {
                least = d
                best = other
            }
        }
        return best
    }

    private fun speedShare(kart: Kart) = (abs(kart.speed) / 34f).coerceIn(0f, 1.4f)

    /** One wheel with its wishbones, spring and tyre. */
    private inner class Wheel(name: String, private val index: Int) {
        val susp = rig.bone("susp_$name")
        private val shockTop = rig.bone("shock_top_$name")
        private val shockLow = rig.bone("shock_bot_$name")
        private val hub = rig.bone("hub_$name")
        private val rim = rig.bone("rim_$name")
        private val tyre = rig.bone("tyre_$name")
        private val front = index < 2
        private val side = if (index % 2 == 0) 1f else -1f
        private val radius = rig.number(if (front) "front_radius" else "back_radius")

        /** The share of the wheel's travel that reaches the foot of the spring, which stands on the wishbone. */
        private val share = rig.number("shock_share_$name")
        private val weight = Spring(7f, 0.42f, 1f)
        private var spin = 0f
        private var rolling = 0f
        private var flex = 0f

        fun update(kart: Kart, pose: KartPose, seconds: Float) {
            // A kart on its roof lets its wheels hang.
            val hangs = kart.isOut && kart.outStage != OutStage.DRAGGING && kart.outStage != OutStage.JUMPING_IN
            val up = if (hangs) -Chassis.SAG else pose.wheels[index]
            // How hard the wheel presses on the road: 1 standing still, 0 in the air. The tyre wobbles a little after a hit.
            val load = weight.step(((up + Chassis.SAG) / Chassis.SAG).coerceIn(0f, 3f), seconds).coerceIn(0f, 3.4f)
            val flat = radius * TYRE_GIVES * (load - 1f)
            bones.put(susp, local.clear().move(0f, up - flat, 0f), bones.matrices, -1)

            // The spring stands between the body and the wishbone, so it turns a little as it gets shorter.
            val tx = rig.x(shockTop); val ty = rig.y(shockTop); val tz = rig.z(shockTop)
            val lx = rig.x(shockLow); val ly = rig.y(shockLow); val lz = rig.z(shockLow)
            bones.carry(chassis, tx, ty, tz, a)
            bones.carry(chassis, lx, ly, lz, b)
            val restX = b[0]; val restY = b[1]; val restZ = b[2]
            bones.carry(susp, lx, ly, lz, b)
            val footX = restX + (b[0] - restX) * share
            val footY = restY + (b[1] - restY) * share
            val footZ = restZ + (b[2] - restZ) * share
            local.clear().turnFromTo(lx - tx, ly - ty, lz - tz, footX - a[0], footY - a[1], footZ - a[2])
            bones.pin(shockTop, local, tx, ty, tz, a[0], a[1], a[2])
            bones.pin(shockLow, local, lx, ly, lz, footX, footY, footZ)

            // Front wheels steer, the inner one a little more. A wheel that is pushed up leans in at the top.
            var steer = 0f
            if (front) {
                steer = -kart.steer * STEERS
                steer *= if (steer * side > 0f) 1.12f else 0.92f
            }
            bones.put(hub, local.clear().turnY(steer).turnZ(side * LEANS_IN * up))

            // Wheels on the road roll with it. In the air the front ones run out slowly, and the back ones race.
            val drive = when {
                kart.isOut -> 0f
                front -> kart.speed
                kart.boosting || launch > 0f -> kart.speed * 1.5f + 12f * launch
                kart.drift != 0 || kart.swirling -> kart.speed * 1.25f
                else -> kart.speed
            }
            val touches = load > 0.08f && !kart.isOut
            rolling = ease(rolling, if (touches || !front) drive else rolling, if (touches) 40f else if (kart.isOut) 0.8f else 6f, seconds)
            spin = (spin + rolling * seconds / radius) % (2f * PI)
            bones.put(rim, local.clear().turnX(spin))

            // The tyre: flatter and wider under weight, and in a bend the road pulls its foot sideways.
            flex = ease(flex, if (touches) (motion.pushLeft * 0.0012f * load).coerceIn(-0.06f, 0.06f) else 0f, 14f, seconds)
            val squash = flat / radius
            bones.put(tyre, local.clear().leanX(-flex / radius).scale(1f + 0.9f * squash, 1f - squash, 1f + 0.3f * squash).turnX(spin))

            // Dust: from wheels on grass, and from back wheels that slide or spin.
            val grass = if (side > 0f) kart.grassLeft else kart.grassRight
            val slides = if (!front && (kart.drift != 0 || kart.swirling || kart.sliding || kart.boosting)) 1f else 0f
            dust[index] = if (touches && abs(kart.speed) > 4f) maxOf(grass * 2f, slides).coerceIn(0f, 1f) else 0f
        }
    }

    private companion object {
        val WHEEL_NAMES = arrayOf("fl", "fr", "bl", "br")

        /** Radians of the steering wheel, and of the front wheels, at full lock. */
        const val STEERING_TURN = 1.5f
        const val STEERS = 0.5f

        /** Radians a wheel leans for each metre it is pushed up. */
        const val LEANS_IN = 0.45f

        /** Share of its radius that a tyre gives way under the weight of a resting kart. */
        const val TYRE_GIVES = 0.075f
        const val CROSS_EYED = 0.13f
        const val LID_CLOSES = 1.75f
        const val UNDER_LID_RISES = 0.85f

        /** Metres within which a kart looks at a rival. */
        const val NOTICES = 9f
    }
}

/**
 * How a kart feels, as amounts from 0 to 1 that fade in and out. The face of the kart and its driver mix them.
 */
internal class Mood {
    /** Boosting: clenched teeth. */
    var effort = 0f; private set

    /** In the air or shocked: wide eyes and an O. */
    var fear = 0f; private set
    var dizzy = 0f; private set
    var smug = 0f; private set

    /** Drifting, a good finish: squinting with joy. */
    var joy = 0f; private set

    /** Sliding, on grass, held by a plunger. */
    var worry = 0f; private set

    /** A bad finish. */
    var sad = 0f; private set

    /** Waiting for GO, and in the last second before it. */
    var revving = 0f; private set
    var ready = 0f; private set

    /** The drivers are fighting: the kart grits its teeth and rocks. */
    var fight = 0f; private set

    /** Which way the kart's eyes have found a rival, in radians to the left. Set by the face. */
    var looking = 0f

    fun update(race: Race, kart: Kart, motion: Motion, seconds: Float) {
        val flying = kart.outStage == OutStage.FLYING || (kart.height > 0.5f && !kart.isOut)
        val won = kart.finished && kart.place <= maxOf(1, race.karts.size / 3)
        val lost = kart.finished && kart.place > race.karts.size - maxOf(1, race.karts.size / 3)
        val waiting = race.phase == Phase.COUNTDOWN
        effort = ease(effort, if (kart.boosting && !kart.isOut) 1f else 0f, 10f, seconds)
        fear = ease(fear, if (kart.face == Face.SHOCKED || flying) 1f else 0f, 14f, seconds)
        dizzy = ease(dizzy, if (kart.face == Face.DIZZY || kart.swirling) 1f else 0f, 10f, seconds)
        smug = ease(smug, if (kart.face == Face.SMUG) 1f else 0f, 8f, seconds)
        joy = ease(joy, if (won || (kart.drift != 0 && !kart.isOut)) 1f else 0f, 6f, seconds)
        worry = ease(worry, if (kart.sliding || kart.isPulled || (kart.onGrass && abs(kart.speed) > 12f) || abs(motion.sliding) > 9f) 1f else 0f, 6f, seconds)
        sad = ease(sad, if (lost) 1f else 0f, 3f, seconds)
        fight = ease(fight, if (kart.fighting && !kart.isOut) 1f else 0f, 12f, seconds)
        revving = ease(revving, if (waiting) 1f else 0f, 8f, seconds)
        ready = ease(ready, if (waiting && race.countdown < 1f) 1f else 0f, 8f, seconds)
    }
}

internal fun length(x: Float, y: Float, z: Float) = sqrt(x * x + y * y + z * z)
