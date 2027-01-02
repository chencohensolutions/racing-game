package racing.puppet

import racing.core.EventType
import racing.core.Kart
import racing.core.KartPose
import racing.core.OutStage
import racing.core.Race
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The animal behind the wheel. It sits on the kart's body and feels every push: it is thrown back and leans into
 * bends, its head follows a moment later, its ears, tail and scarf later still. It steers with both hands, looks at
 * rivals, throws its arms up in the air, and climbs out to turn its kart over.
 */
internal class DriverPuppet(private val rig: KartRig, private val bones: Bones, private val number: Int) {
    private val local = Local()
    private val body = rig.bone("d_body")
    private val head = rig.bone("d_head")
    private val eyes = intArrayOf(rig.bone("d_eye_l"), rig.bone("d_eye_r"))
    private val lids = intArrayOf(rig.bone("d_lid_l"), rig.bone("d_lid_r"))
    private val jaw = rig.bone("d_jaw")
    private val ears = intArrayOf(rig.bone("d_ear_l"), rig.bone("d_ear_r"))
    private val throat = rig.bone("d_throat")
    private val upperArms = intArrayOf(rig.bone("d_arm_l"), rig.bone("d_arm_r"))
    private val foreArms = intArrayOf(rig.bone("d_fore_l"), rig.bone("d_fore_r"))
    private val feet = intArrayOf(rig.bone("d_foot_l"), rig.bone("d_foot_r"))
    private val hands = arrayOf(rig.point("hand_l"), rig.point("hand_r"))
    private val steering = rig.bone("steering")
    private val steeringAxis = rig.point("steering_axis")
    private val kind = rig.kind

    private val scarf = Whip(intArrayOf(rig.bone("d_scarf_a"), rig.bone("d_scarf_b"), rig.bone("d_scarf_c")), 1.7f, 0.34f, Whip.Axis.Y, most = 0.9f)
    private val top = Whip(intArrayOf(rig.bone("d_top_a"), rig.bone("d_top_b")), 3.1f, 0.1f, Whip.Axis.Z, most = 0.8f)
    private val tail = Whip(
        intArrayOf(rig.bone("d_tail_a"), rig.bone("d_tail_b")),
        pace = if (kind == "pig") 5.2f else if (kind == "cow") 1.8f else 4f, damping = if (kind == "duck") 0.4f else 0.14f, Whip.Axis.Y, most = 0.8f,
    )

    private val seat = Spring(2.7f, 0.33f)
    private val lean = Spring(2.1f, 0.5f)
    private val nod = Spring(2.3f, 0.45f)
    private val headYaw = Spring(3.2f, 0.72f)
    private val headNod = Spring(2.9f, 0.36f)
    private val headTilt = Spring(2.9f, 0.36f)
    private val earBack = arrayOf(Spring(4.4f, 0.22f), Spring(4.1f, 0.22f))
    private val earDroop = arrayOf(Spring(3.8f, 0.2f), Spring(4.2f, 0.2f))
    private val puff = Spring(3f, 0.4f)
    private val bellAhead = Spring(2.2f, 0.08f)
    private val bellLeft = Spring(2.4f, 0.08f)
    private val eyeSize = Spring(5f, 0.45f, 1f)
    private val gaze = Gaze(number + 90)

    private var armsUp = 0f
    private var fist = 0f
    private var horn = 0f
    private var no = 0f
    private var yes = 0f
    private var glance = 0f
    private var glanceAt = 0f
    private var nextGlance = 1f + number * 0.4f
    private var chatter = 0f

    /** A fight with the driver next door: how much it has taken over, a slap going out, and one coming in. */
    private var brawl = 0f
    private var slap = 0f
    private var slapHand = 0
    private var ouch = 0f
    private var ownHits = 0
    private var theirHits = 0
    private var nextChatter = 2f + number * 0.7f
    private val s = FloatArray(3)
    private val t = FloatArray(3)
    private val e = FloatArray(3)

    fun on(type: EventType) {
        when (type) {
            EventType.HONK -> horn = 0.35f
            EventType.KNOCKOUT, EventType.PUNCH_HIT, EventType.CATCH, EventType.FIGHT_WON -> { fist = 1.2f; yes = 0.6f }
            EventType.FIGHT_LOST, EventType.YANK -> no = 0.9f
            EventType.LAP, EventType.PICK_UP -> yes = 0.6f
            EventType.BUMP, EventType.WALL_HIT, EventType.STUCK, EventType.SPLASH -> { no = 0.7f; gaze.blinkNow() }
            EventType.HONKED_AT -> gaze.blinkNow()
            else -> {}
        }
    }

    fun update(race: Race, kart: Kart, pose: KartPose, motion: Motion, mood: Mood, clock: Float, seconds: Float) {
        fist = maxOf(0f, fist - seconds)
        horn = maxOf(0f, horn - seconds)
        no = maxOf(0f, no - seconds)
        yes = maxOf(0f, yes - seconds)
        val fast = (abs(kart.speed) / 34f).coerceIn(0f, 1.4f)
        val left = -kart.steer
        val onFoot = kart.isOut && kart.outStage != OutStage.FLYING
        feelTheFight(race, kart, seconds)
        // The side of the other driver, while they fight.
        val foe = kart.fightSide * brawl
        val swing = smooth(slap / SLAP_SECONDS)
        val hurt = smooth(ouch / OUCH_SECONDS)

        // The body: pressed into the seat by a bump, thrown back by the engine, leaning into the bend.
        val sit = seat.step((-motion.pushUp * 0.0017f).coerceIn(-0.08f, 0.07f), seconds) + abs(sin(clock * 19f)) * 0.05f * brawl
        val whirl = if (kart.swirling || kart.sliding) sin(clock * 17f) * 0.25f else 0f
        // It balances against the lean of the kart, but not while the kart rolls over.
        // In a fight it leans over to the other driver, lunges with every slap and is knocked back by theirs.
        val leaning = lean.step(if (kart.isOut) 0f else -left * 0.2f * minOf(1f, fast * 1.5f) - pose.roll * 0.6f + whirl, seconds) - foe * (0.2f + 0.14f * swing - 0.3f * hurt)
        val nodding = nod.step(
            if (kart.isOut) 0f else (-motion.pushAhead * 0.006f).coerceIn(-0.22f, 0.25f) + mood.effort * 0.17f + mood.revving * 0.1f - pose.pitch * 0.5f + mood.sad * 0.2f,
            seconds,
        )
        val twist = if (onFoot) 0f else left * 0.22f + foe * 0.8f
        val breath = sin(clock * 2.3f + number) * 0.012f
        if (onFoot) {
            standOutside(kart, clock)
        } else {
            local.clear().move(-kart.steer * 0.04f, sit, 0f).turnY(twist).turnX(nodding).turnZ(leaning).scale(1f - breath * 0.5f, 1f + breath + sit * 0.6f, 1f - breath * 0.5f)
            bones.put(body, local)
        }

        moveHead(race, kart, motion, mood, clock, seconds, left, fast, twist, nodding, leaning, onFoot, hurt)
        moveLooseParts(motion, mood, clock, seconds, fast)
        moveArms(kart, mood, clock, seconds, onFoot)
        moveFeet(kart, clock, onFoot)
    }

    private fun moveHead(
        race: Race, kart: Kart, motion: Motion, mood: Mood, clock: Float, seconds: Float,
        left: Float, fast: Float, twist: Float, nodding: Float, leaning: Float, onFoot: Boolean, hurt: Float,
    ) {
        // Now and then a look at whoever is closest: over the shoulder when they come from behind.
        nextGlance -= seconds
        glance -= seconds
        if (nextGlance <= 0f && !kart.isOut) {
            nextGlance = 0.6f
            val rival = closest(race, kart)
            if (rival != null) {
                val sn = sin(kart.yaw)
                val cs = cos(kart.yaw)
                val dx = rival.x - kart.x
                val dz = rival.z - kart.z
                val bearing = atan2(dx * cs - dz * sn, dx * sn + dz * cs)
                if (abs(bearing) > 0.5f) {
                    glanceAt = bearing.coerceIn(-2.2f, 2.2f)
                    glance = 0.55f + 0.03f * number
                    nextGlance = 2.2f + (number % 3) * 0.7f
                }
            }
        }
        var lookYaw = left * 0.42f * minOf(1f, fast * 2f)
        if (glance > 0f) lookYaw = glanceAt
        // Eye to eye with the other driver.
        lookYaw += (kart.fightSide * 1.45f - lookYaw) * brawl
        val dizzy = mood.dizzy
        if (onFoot && kart.outStage == OutStage.CLIMBING) no = maxOf(no, 0.1f)
        val shake = smooth(no / 0.3f) * sin(clock * 27f) * 0.45f
        val agree = smooth(yes / 0.3f) * sin(clock * 15f) * 0.22f
        val yaw = headYaw.step((lookYaw - twist).coerceIn(-2f, 2f), seconds) + shake + dizzy * sin(clock * 7f) * 0.4f - kart.fightSide * hurt * 0.7f
        // The head stays level while the body leans, and is a moment late for every push.
        val pitch = headNod.step(
            -nodding * 0.7f - (motion.pushAhead * 0.0045f).coerceIn(-0.2f, 0.2f) + (motion.pushUp * 0.0016f).coerceIn(-0.12f, 0.12f) - mood.fear * 0.18f + mood.sad * 0.25f,
            seconds,
        ) + agree + brawl * 0.1f - hurt * 0.25f
        val tilt = headTilt.step(-leaning * 0.65f + (motion.pushLeft * 0.0028f).coerceIn(-0.2f, 0.2f), seconds) + dizzy * cos(clock * 7f) * 0.25f + kart.fightSide * hurt * 0.35f
        bones.put(head, local.clear().turnY(yaw).turnX(pitch).turnZ(tilt))

        // Eyes go first, the head follows.
        gaze.update((lookYaw - twist - headYaw.value).coerceIn(-0.9f, 0.9f) + left * 0.15f, -mood.fear * 0.25f, mood.fear < 0.5f && dizzy < 0.5f, seconds)
        val size = eyeSize.step(1f + 0.3f * mood.fear + 0.06f * mood.joy - 0.04f * mood.effort, seconds).coerceIn(0.7f, 1.6f)
        val relaxed = 0.1f + 0.34f * mood.smug + 0.32f * mood.effort - 0.22f * mood.fear + 0.2f * dizzy + 0.38f * mood.sad + 0.3f * mood.joy + 0.24f * brawl
        // Eyes shut for a slap in the face.
        val down = maxOf(relaxed, gaze.shut, smooth(no / 0.5f) * 0.9f, hurt)
        val slant = 0.34f * mood.effort + 0.2f * mood.smug - 0.3f * mood.sad - 0.26f * mood.worry + 0.42f * brawl
        for (k in 0..1) {
            val side = if (k == 0) 1f else -1f
            var eyeYaw = gaze.yaw - side * 0.1f
            var eyePitch = gaze.pitch
            if (dizzy > 0.5f) {
                eyeYaw = sin(clock * 11f * side + k) * 0.6f
                eyePitch = cos(clock * 11f * side + k) * 0.5f
            }
            bones.put(eyes[k], local.clear().turnY(eyeYaw).turnX(-eyePitch).scale(size))
            bones.put(lids[k], local.clear().turnZ(slant * side).turnX(down * LID_CLOSES).scale(size))
        }

        // The mouth: screaming in the air, shouting with the boost, laughing in a drift, and a word now and then.
        nextChatter -= seconds
        chatter -= seconds
        if (nextChatter <= 0f) {
            chatter = 0.4f
            nextChatter = 2.5f + ((number * 7 + (clock * 3f).toInt()) % 5) * 0.8f
        }
        val talk = if (chatter > 0f) abs(sin(chatter * 16f)) * 0.5f else 0f
        val open = maxOf(
            0.85f * mood.fear, mood.effort * (0.45f + 0.2f * sin(clock * 31f)), mood.joy * (0.45f + 0.3f * sin(clock * 7f)),
            dizzy * (0.3f + 0.2f * sin(clock * 12f)), smooth(horn / 0.1f) * 0.7f, talk, mood.revving * 0.2f,
            // Shouting at each other, and a yelp.
            brawl * (0.45f + 0.35f * sin(clock * 23f + number)), hurt * 0.9f,
        )
        bones.put(jaw, local.clear().turnX(open * JAW_OPENS))
    }

    /** Ears, tail, scarf and whatever else hangs on the driver. Each swings from what the kart feels. */
    private fun moveLooseParts(motion: Motion, mood: Mood, clock: Float, seconds: Float, fast: Float) {
        val wind = smooth(fast * 2f)
        // The scarf hangs down the back when standing, and flies and flutters at speed.
        scarf.update(
            bones, local,
            nodTo = -(1f - wind) * 0.5f - (motion.pushUp * 0.004f).coerceIn(-0.25f, 0.25f),
            swayTo = soft(motion.pushLeft * 0.008f, 0.4f),
            seconds, ripple = clock * (7f + 9f * fast), rippleSize = 0.055f * wind,
        )
        when (kind) {
            "duck" -> {
                // The wire on the helmet, and tail feathers that wag.
                top.update(bones, local, soft(-motion.pushAhead * 0.012f - motion.pushUp * 0.003f, 0.4f) - fast * 0.12f, soft(motion.pushLeft * 0.009f, 0.35f), seconds)
                tail.update(bones, local, -(motion.pushUp * 0.004f).coerceIn(-0.3f, 0.3f), (mood.joy + mood.effort * 0.6f + mood.revving * mood.ready) * sin(clock * 15f) * 0.45f, seconds)
            }
            "pig" -> {
                // A curly tail on a spring, and ears that flap back.
                tail.update(bones, local, -(motion.pushUp * 0.006f).coerceIn(-0.5f, 0.5f) - motion.pushAhead * 0.002f, (motion.pushLeft * 0.007f).coerceIn(-0.5f, 0.5f), seconds)
                for (k in 0..1) {
                    val side = if (k == 0) 1f else -1f
                    val back = earBack[k].step(-fast * 0.7f - (motion.pushAhead * 0.01f).coerceIn(-0.5f, 0.5f) + mood.fear * 0.25f, seconds) + sin(clock * 26f + k * 2f) * 0.09f * fast
                    val droop = earDroop[k].step(0.05f + (motion.pushUp * 0.005f).coerceIn(-0.3f, 0.5f) + mood.sad * 0.5f - mood.fear * 0.2f - side * motion.pushLeft * 0.003f, seconds)
                    bones.put(ears[k], local.clear().turnX(back.coerceIn(-1.2f, 0.5f)).turnZ(-side * droop))
                }
            }
            "cow" -> {
                tail.update(bones, local, -(motion.pushUp * 0.006f).coerceIn(-0.5f, 0.5f) + 0.12f * sin(clock * 1.9f + number), (motion.pushLeft * 0.012f).coerceIn(-0.6f, 0.6f) + 0.25f * sin(clock * 2.6f + number), seconds)
                for (k in 0..1) {
                    val side = if (k == 0) 1f else -1f
                    val back = earBack[k].step(fast * 0.55f + (motion.pushAhead * 0.008f).coerceIn(-0.3f, 0.5f), seconds) + sin(clock * 24f + k * 2f) * 0.08f * fast
                    val droop = earDroop[k].step(0.08f + (motion.pushUp * 0.006f).coerceIn(-0.35f, 0.6f) + mood.sad * 0.5f - mood.fear * 0.25f, seconds)
                    bones.put(ears[k], local.clear().turnY(side * back).turnZ(-side * droop))
                }
                // The bell swings for a long time.
                val ahead = bellAhead.step((motion.pushAhead * 0.012f).coerceIn(-0.7f, 0.7f), seconds)
                val sideways = bellLeft.step((-motion.pushLeft * 0.012f).coerceIn(-0.7f, 0.7f), seconds)
                bones.put(throat, local.clear().turnX(ahead.coerceIn(-0.9f, 0.9f)).turnZ(sideways.coerceIn(-0.9f, 0.9f)))
            }
            "frog" -> {
                // It blows up its throat every few seconds, and for every honk.
                val croak = if (sin(clock * 1.9f + number) > 0.8f || horn > 0f) 1f else 0f
                val blown = puff.step(croak, seconds).coerceIn(-0.2f, 1.4f)
                bones.put(throat, local.clear().scale(1f + 0.45f * blown, 1f + 0.35f * blown, 1f + 0.6f * blown))
            }
        }
    }

    private fun moveArms(kart: Kart, mood: Mood, clock: Float, seconds: Float, onFoot: Boolean) {
        val flying = kart.outStage == OutStage.FLYING || (kart.height > 0.45f && !kart.isOut)
        val cheering = kart.finished && mood.joy > 0.5f
        armsUp = ease(armsUp, if (flying || cheering) 1f else 0f, if (flying) 12f else 6f, seconds)
        for (k in 0..1) {
            val side = if (k == 0) 1f else -1f
            val hand = hands[k]
            val shoulder = upperArms[k]
            bones.carry(body, rig.x(shoulder), rig.y(shoulder), rig.z(shoulder), s)
            if (onFoot) {
                // Pushing the kart over, pulling it, and arms up for the jump back in. Places are seen from the driver's own body.
                val x: Float; val y: Float; val z: Float
                when (kart.outStage) {
                    OutStage.FLIPPING -> { x = side * 0.3f; y = 0.15f + 0.45f * sin(minOf(1f, kart.outProgress * 1.4f) * PI); z = 0.55f }
                    OutStage.DRAGGING -> { x = side * 0.1f; y = -0.12f; z = 0.6f }
                    OutStage.JUMPING_IN -> { x = side * 0.45f; y = 0.6f; z = 0.1f }
                    else -> { x = side * 0.55f + sin(clock * 20f + k) * 0.1f; y = 0.2f; z = 0.2f }
                }
                bones.carry(body, rig.x(shoulder) + x, rig.y(shoulder) + y, rig.z(shoulder) + z, t)
            } else {
                // Hands on the wheel, and they go round with it.
                bones.carry(steering, hand[0], hand[1], hand[2], t)
                // The right hand hits the horn in the middle of the wheel.
                if (k == 1 && horn > 0f) {
                    val press = smooth(horn / 0.1f)
                    bones.carry(steering, rig.x(steering) + steeringAxis[0] * 0.08f, rig.y(steering) + steeringAxis[1] * 0.08f, rig.z(steering) + steeringAxis[2] * 0.08f, e)
                    for (i in 0..2) t[i] += (e[i] - t[i]) * press
                }
                // Arms up in the air, waving. One fist up for a hit.
                val up = maxOf(armsUp, if (k == 0) smooth(fist / 0.25f) else 0f)
                if (up > 0.01f) {
                    val wave = if (kart.finished) 6f else 14f
                    bones.carry(body, rig.x(shoulder) + side * 0.3f + sin(clock * wave + k * 2.1f) * 0.14f, rig.y(shoulder) + 0.62f, rig.z(shoulder) + 0.08f + cos(clock * wave + k) * 0.08f, e)
                    for (i in 0..2) t[i] += (e[i] - t[i]) * up
                }
                // A fight: both hands let go of the wheel and windmill at the other driver, who is out to one side.
                // A slap that lands is one arm stretched all the way, coming down from above.
                if (brawl > 0.01f) {
                    val turn = clock * 17f + k * PI + number
                    val far = 0.5f + 0.5f * sin(turn)
                    val lands = if (k == slapHand) smooth(slap / SLAP_SECONDS) else 0f
                    val out = 0.3f + 0.6f * far + (1.3f - 0.3f - 0.6f * far) * lands
                    val high = 0.1f + 0.3f * cos(turn) + (0.55f * sin(lands * PI) + 0.1f - 0.1f - 0.3f * cos(turn)) * lands
                    e[0] = s[0] + kart.fightSide * out
                    e[1] = s[1] + high
                    e[2] = s[2] + 0.12f + 0.12f * sin(turn * 0.5f + k)
                    for (i in 0..2) t[i] += (e[i] - t[i]) * brawl
                }
            }
            reach(k, side)
        }
    }

    /** Bends one arm so that its hand is at [t], with the shoulder at [s] and the elbow out to the side and down. */
    private fun reach(k: Int, side: Float) {
        val upper = upperArms[k]
        val fore = foreArms[k]
        val hand = hands[k]
        val ux = rig.x(fore) - rig.x(upper); val uy = rig.y(fore) - rig.y(upper); val uz = rig.z(fore) - rig.z(upper)
        val fx = hand[0] - rig.x(fore); val fy = hand[1] - rig.y(fore); val fz = hand[2] - rig.z(fore)
        val l1 = length(ux, uy, uz)
        val l2 = length(fx, fy, fz)
        var dx = t[0] - s[0]; var dy = t[1] - s[1]; var dz = t[2] - s[2]
        val far = length(dx, dy, dz).coerceAtLeast(1e-4f)
        dx /= far; dy /= far; dz /= far
        val d = far.coerceIn(abs(l1 - l2) + 0.03f, l1 + l2 - 0.004f)
        val along = (l1 * l1 - l2 * l2 + d * d) / (2f * d)
        val out = sqrt(maxOf(0f, l1 * l1 - along * along))
        // The elbow points away from the body, down and a little back, across the line from shoulder to hand.
        var px = side * 0.8f; var py = -0.55f; var pz = -0.25f
        val dot = px * dx + py * dy + pz * dz
        px -= dx * dot; py -= dy * dot; pz -= dz * dot
        val pl = length(px, py, pz).coerceAtLeast(1e-4f)
        e[0] = s[0] + dx * along + px / pl * out
        e[1] = s[1] + dy * along + py / pl * out
        e[2] = s[2] + dz * along + pz / pl * out
        val hx = s[0] + dx * d; val hy = s[1] + dy * d; val hz = s[2] + dz * d
        bones.pin(upper, local.clear().turnFromTo(ux, uy, uz, e[0] - s[0], e[1] - s[1], e[2] - s[2]), rig.x(upper), rig.y(upper), rig.z(upper), s[0], s[1], s[2])
        bones.pin(fore, local.clear().turnFromTo(fx, fy, fz, hx - e[0], hy - e[1], hz - e[2]), rig.x(fore), rig.y(fore), rig.z(fore), e[0], e[1], e[2])
    }

    /** Slaps are counted by the race. A new one of ours swings an arm, a new one of theirs lands in the face. */
    private fun feelTheFight(race: Race, kart: Kart, seconds: Float) {
        brawl = ease(brawl, if (kart.fighting && !kart.isOut) 1f else 0f, if (kart.fighting) 16f else 9f, seconds)
        slap = maxOf(0f, slap - seconds)
        ouch = maxOf(0f, ouch - seconds)
        if (!kart.fighting) {
            ownHits = 0
            theirHits = 0
            return
        }
        val rival = race.karts.getOrNull(kart.fightWith) ?: return
        if (kart.fightHits > ownHits) {
            slap = SLAP_SECONDS
            slapHand = 1 - slapHand
        }
        if (rival.fightHits > theirHits) {
            ouch = OUCH_SECONDS
            gaze.blinkNow()
        }
        ownHits = kart.fightHits
        theirHits = rival.fightHits
    }

    private fun moveFeet(kart: Kart, clock: Float, onFoot: Boolean) {
        val walks = onFoot && kart.outStage == OutStage.DRAGGING
        for (k in 0..1) {
            val step = if (walks) sin(clock * 24f + k * PI) else 0f
            bones.put(feet[k], local.clear().move(0f, maxOf(0f, step) * 0.12f, step * 0.16f).turnX(-step * 0.3f))
        }
    }

    /** The driver outside the kart. Places are in the kart's own space: x is its left side, z its front. */
    private fun standOutside(kart: Kart, clock: Float) {
        val progress = kart.outProgress.coerceIn(0f, 1f)
        val step = sin(clock * 24f)
        val seatX = rig.x(body); val seatY = rig.y(body); val seatZ = rig.z(body)
        local.clear()
        when (kart.outStage) {
            OutStage.CLIMBING -> {
                // Pops out from under the kart.
                val out = smooth(progress * 1.6f)
                local.move(out * BESIDE - seatX, STANDING - (1f - out) * 0.9f + sin(out * PI) * 0.9f - seatY, -seatZ).turnY(-QUARTER).turnZ((1f - out) * 2f)
            }
            OutStage.FLIPPING -> {
                val heave = sin(minOf(1f, progress * 1.4f) * PI)
                local.move(BESIDE - heave * 0.1f - seatX, STANDING + heave * 0.35f - seatY, -seatZ).turnY(-QUARTER).turnX(heave * 0.5f)
            }
            OutStage.DRAGGING -> {
                // Walks from the side to the front, then pulls backwards, leaning away from the kart.
                val walk = smooth(progress * 4f)
                val pull = 0.25f + 0.3f * abs(sin(progress * 2f * PI))
                local.move(BESIDE * (1f - smooth(walk * 2f - 1f)) - seatX, STANDING + abs(step) * 0.14f - seatY, IN_FRONT * smooth(walk * 2f) - seatZ)
                    .turnY(-QUARTER - QUARTER * walk).turnX(-pull * walk).turnZ(step * 0.16f)
            }
            else -> {
                // A proud leap back into the seat.
                val x = smooth(progress)
                local.move(0f, (STANDING - seatY) * (1f - x) + sin(progress * PI) * 2.2f, (IN_FRONT - seatZ) * (1f - x)).turnY(-PI * (1f - x)).turnX(progress * 2f * PI)
            }
        }
        bones.put(body, local, bones.matrices, -1)
    }

    private fun closest(race: Race, kart: Kart): Kart? {
        var best: Kart? = null
        var least = 64f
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

    private companion object {
        const val QUARTER = PI / 2
        const val LID_CLOSES = 1.75f
        const val JAW_OPENS = 0.55f
        const val SLAP_SECONDS = 0.22f
        const val OUCH_SECONDS = 0.28f

        /** Height of the seat point of a driver who stands on the ground, and where it stands next to and in front of the kart. */
        const val STANDING = 0.36f
        const val BESIDE = 2.4f
        const val IN_FRONT = 3f
    }
}
