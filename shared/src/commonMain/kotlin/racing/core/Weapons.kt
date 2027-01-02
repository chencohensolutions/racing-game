package racing.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/** What a gift bubble can hold. Every one is good for one use. */
enum class Item {
    NONE, PLUNGER, TOILET,

    /** Jump when you like. */
    POGO,

    /** Fall slowly and fly far. */
    UMBRELLA,

    /** Very fast, straight ahead. */
    ROCKET,

    /** Falls on the leader and flattens them. */
    ANVIL,

    /** Rains on the kart ahead, so its road is wet. */
    CLOUD,

    /** Left on the road. Whoever drives on it flies. */
    TRAMPOLINE,

    /** A soap bubble that takes one hit. */
    BUBBLE,

    /** Blows everybody close aside. */
    TUBA,

    /** The kart ahead steers the wrong way round. */
    GLASSES,

    /** You steer the kart ahead. */
    REMOTE,

    /** Fishes a gift out of a kart ahead. */
    ROD,

    /** Somebody falls in love with you and stays behind you. */
    POTION,

    /** Looks like a gift, and punches whoever takes it. */
    JACK,

    /** Spins everybody close. */
    TORNADO,

    /**
     * A dog that runs to the kart ahead and hugs and licks its driver, who is slow and can hardly steer meanwhile.
     * It is the only gift that is in no bubble: stray dogs wait beside the road for somebody to take them along.
     */
    DOG,
}

/**
 * A clear bubble with one gift in it, which everybody can see from far away. Most float over the road, in one lane
 * or another, and a few hang in the air behind a ramp. After somebody takes it, another gift appears there.
 */
class GiftBox internal constructor(
    val x: Float,
    val z: Float,
    val sample: Int,
    /** Metres above the ground that a kart has to be to reach it. 0 for one that stands on the ground. */
    val height: Float,
    /** Height of the ramp under it, in a town. */
    internal val floor: Float,
    /** True for a stray dog that waits here, in no bubble. Another one comes when it was taken along. */
    val isStray: Boolean = false,
) {
    internal var wait = 0f
    var item = Item.NONE; internal set
    val isThere: Boolean get() = wait <= 0f
    val isInTheAir: Boolean get() = height > 0f
}

/**
 * A toilet plunger on a rope, flying to somebody's kart. A driver who catches it slams it on the road, where it sticks.
 * Its rope is still tied to the kart that fired it, and stops that kart when it has run out.
 */
class Plunger {
    var active = false; internal set
    var x = 0f; internal set
    var z = 0f; internal set
    var yaw = 0f; internal set

    /** Seconds since it was fired. */
    var age = 0f; internal set
    internal var speed = 0f
    var owner = -1; internal set

    var sample = 0; internal set

    /** Stuck on the road, by the kart [pinnedBy]. Then [age] counts from that moment. */
    var pinned = false; internal set
    internal var pinnedBy = -1

    /** Metres of rope that are out. The rope reels in while its kart comes closer, and never gives way again. */
    var rope = 0f; internal set

    internal fun sync(s: StateStream) {
        active = s.flag(active)
        if (!active) return
        pinned = s.flag(pinned)
        x = s.float(x)
        z = s.float(z)
        yaw = s.float(yaw)
        age = s.float(age)
        speed = s.float(speed)
        owner = s.byte(owner)
        sample = s.int(sample)
        if (!pinned) return
        pinnedBy = s.byte(pinnedBy)
        rope = s.float(rope)
    }
}

/** A toilet that walks on the road. Whoever hits it gets wet. */
class Toilet {
    var active = false; internal set
    var x = 0f; internal set
    var z = 0f; internal set
    var age = 0f; internal set
    var sample = 0; internal set

    /** Seconds since somebody drove into it, or 0. */
    var brokenFor = 0f; internal set
    internal var owner = -1

    /** 1 when it walks to the left of the road, -1 to the right. */
    internal var side = 1

    internal fun sync(s: StateStream) {
        active = s.flag(active)
        if (!active) return
        x = s.float(x)
        z = s.float(z)
        age = s.float(age)
        brokenFor = s.float(brokenFor)
        side = s.byte(side)
        owner = s.byte(owner)
        sample = s.int(sample)
    }
}

/** Gift boxes, plungers, toilets and boxing gloves. Everything has a fixed number of places, so a race creates no garbage. */
class Weapons internal constructor(private val race: Race, seed: Int) {
    val boxes: List<GiftBox>
    val plungers: List<Plunger> = List(16) { Plunger() }
    val toilets: List<Toilet> = List(20) { Toilet() }
    private val random = GameRandom(seed * 17 + 5)
    private var nextPlunger = 0
    private var nextToilet = 0

    init {
        val track = race.track
        val all = mutableListOf<GiftBox>()
        fun add(distance: Float, offset: Float, height: Float, stray: Boolean = false) {
            val i = track.indexAt(distance)
            val x = track.x[i] + track.dirZ[i] * offset
            val z = track.z[i] - track.dirX[i] * offset
            all += GiftBox(x, z, i, height, track.rampAt(x, z, i), stray)
        }
        val rows = (track.length / BOX_EVERY).toInt()
        for (row in 0 until rows) {
            val distance = (row + 0.6f) * track.length / rows
            val i = track.indexAt(distance)
            // Ramps get their own, in the air.
            if (track.isLoop(i) || track.jumps.any { distance > it.at - 10f && distance < it.at + it.length + 30f }) continue
            val stray = row % STRAY_EVERY == 2
            if (!stray) {
                // A bubble floats over the road, where nothing hides it: left, right or in the middle.
                add(distance, LANES[row % LANES.size] * track.halfWidth, 0f)
                continue
            }
            // A stray dog waits beside the road, in a bend on the inside: the grass on the outside only throws a kart at the fence.
            var bend = 0f
            for (k in -8..8) bend += track.curvature(track.wrap(i + k)) / 17f
            val side = if (abs(bend) > BEND) (if (bend > 0f) 1f else -1f) else if (row % 2 == 0) 1f else -1f
            val town = track.town
            if (town == null) {
                // On the grass, or on the edge of the road where rails leave no grass.
                val offset = if (track.isOpen(i)) track.halfWidth + BOX_BESIDE else minOf(track.halfWidth * 0.8f, track.limit(i) - 1.5f)
                add(distance, side * offset, 0f, true)
            } else {
                // On the pavement, or in the gutter where a house stands too close.
                val offset = floatArrayOf(track.halfWidth + 1.6f, track.halfWidth * 0.75f).firstOrNull {
                    !town.hitsWall(track.x[i] + track.dirZ[i] * side * it, track.z[i] - track.dirX[i] * side * it, 1.8f)
                }
                if (offset != null) add(distance, side * offset, 0f, true)
            }
        }
        for (jump in track.jumps) {
            // Where a kart is highest after the ramp, and further and higher, where only a fast one gets.
            val near = 0.56f * jump.rise
            val u = minOf(1f, near / jump.fall)
            add(jump.at + jump.rise + near, 0f, jump.height * (1.15f - (1f - u * u * (3f - 2f * u))))
            add(jump.at + jump.rise + 0.88f * jump.rise, 0f, jump.height * 1.6f)
        }
        boxes = all
        for (box in boxes) box.item = fill(box)
    }

    /** Any gift for a bubble on the ground. The ones in the air are harder to get, and hold the strongest. */
    private fun fill(box: GiftBox): Item = when {
        box.isStray -> Item.DOG
        box.isInTheAir -> BEST[random.nextInt(BEST.size)]
        else -> Item.entries[1 + random.nextInt(Item.DOG.ordinal - 1)]
    }

    internal fun sync(s: StateStream) {
        random.sync(s)
        nextPlunger = s.byte(nextPlunger)
        nextToilet = s.byte(nextToilet)
        for (box in boxes) {
            // Most boxes are there, so one byte is enough for them.
            val gone = s.flag(!box.isThere)
            box.wait = if (gone) s.float(box.wait) else 0f
            box.item = Item.entries[s.byte(box.item.ordinal)]
        }
        for (plunger in plungers) plunger.sync(s)
        for (toilet in toilets) toilet.sync(s)
    }

    internal fun step(dt: Float) {
        for (kart in race.karts) {
            kart.punchWait = maxOf(0f, kart.punchWait - dt)
            kart.punchTime = maxOf(0f, kart.punchTime - dt)
            if (kart.isOut) continue
            val input = race.inputs[kart.id]
            if (input.punch) punch(kart)
            if (input.useSlot >= 0) use(kart, input.useSlot)
            pickUp(kart)
        }
        for (box in boxes) if (!box.isThere) box.wait -= dt
        for (plunger in plungers) if (plunger.active) {
            if (plunger.pinned) hold(plunger, dt) else fly(plunger, dt)
        }
        for (kart in race.karts) pull(kart, dt)
        for (toilet in toilets) if (toilet.active) wander(toilet, dt)
    }

    /** The kart beside [kart] that a punch would hit, or null. */
    internal fun punchTarget(kart: Kart): Kart? {
        var best: Kart? = null
        var bestSide = PUNCH_REACH
        for (other in race.karts) {
            if (!canBeHit(other) || other === kart) continue
            val along = alongNose(kart, other.x, other.z)
            val side = abs(besideNose(kart, other.x, other.z))
            if (abs(along) > PUNCH_ALONG || side >= bestSide || side < 0.5f) continue
            best = other
            bestSide = side
        }
        return best
    }

    private fun punch(kart: Kart) {
        if (kart.punchWait > 0f) return
        kart.punchWait = PUNCH_COOLDOWN
        kart.punchTime = PUNCH_SECONDS
        race.events.add(EventType.PUNCH, kart.id)
        val target = punchTarget(kart)
        if (target == null) {
            kart.punchSide = if (kart.steer > 0f) -1 else 1
            return
        }
        val side = sign(besideNose(kart, target.x, target.z))
        kart.punchSide = side.toInt()
        if (race.gifts.blocks(target)) return
        // A fist on the back or front of a kart spins it, in the middle it only shoves.
        val along = alongNose(kart, target.x, target.z)
        val pushX = cos(kart.yaw) * side * PUNCH_POWER
        val pushZ = -sin(kart.yaw) * side * PUNCH_POWER
        target.vx += pushX
        target.vz += pushZ
        target.spin += along * side * -PUNCH_SPIN
        if (abs(along) > 1.3f) Collision.startSwirl(target) else target.show(Face.SHOCKED, 0.8f)
        Collision.jolt(target, pushX, pushZ, kart.id)
        kart.stats.weaponHits++
        race.events.add(EventType.PUNCH_HIT, target.id)
    }

    private fun use(kart: Kart, slot: Int) {
        val item = kart.takeGift(slot)
        val used = when (item) {
            Item.NONE -> return
            Item.PLUNGER -> { fire(kart); true }
            Item.TOILET -> { drop(kart); true }
            else -> race.gifts.use(kart, item)
        }
        if (used) kart.stats.gifts++ else {
            // Nobody to use it on: it is kept, behind the others, so that the next one comes up on the big button.
            kart.give(item)
            race.events.add(EventType.NO_TARGET, kart.id)
        }
    }

    private fun fire(kart: Kart) {
        val plunger = plungers[nextPlunger]
        nextPlunger = (nextPlunger + 1) % plungers.size
        plunger.active = true
        plunger.age = 0f
        plunger.owner = kart.id
        plunger.pinned = false
        plunger.yaw = kart.yaw
        plunger.speed = maxOf(kart.speed, 20f) + PLUNGER_SPEED
        plunger.x = kart.x + sin(plunger.yaw) * 2.6f
        plunger.z = kart.z + cos(plunger.yaw) * 2.6f
        plunger.sample = kart.sample
        race.events.add(EventType.FIRE, kart.id)
    }

    private fun drop(kart: Kart) {
        val toilet = toilets[nextToilet]
        nextToilet = (nextToilet + 1) % toilets.size
        toilet.active = true
        toilet.age = 0f
        toilet.brokenFor = 0f
        toilet.side = if (kart.id % 2 == 0) 1 else -1
        toilet.owner = kart.id
        toilet.sample = kart.sample
        toilet.x = kart.x - sin(kart.yaw) * 3f
        toilet.z = kart.z - cos(kart.yaw) * 3f
        race.events.add(EventType.DROP, kart.id)
    }

    private fun pickUp(kart: Kart) {
        if (kart.giftCount >= Kart.MOST_GIFTS) return
        for (box in boxes) {
            if (!box.isThere || distanceSquared(kart, box.x, box.z) > BOX_REACH * BOX_REACH) continue
            if (abs(kart.height + kart.floor - box.height - box.floor) > if (box.isInTheAir) AIR_REACH else GROUND_REACH) continue
            kart.give(box.item)
            box.wait = if (box.isStray) STRAY_RETURNS_AFTER else BOX_RETURNS_AFTER
            box.item = fill(box)
            race.events.add(EventType.PICK_UP, kart.id)
            return
        }
    }

    /**
     * A gift bubble on the ground, a little ahead of [kart], that a computer driver goes for. The more gifts it has
     * already, and the less greedy it is, the fewer it fetches.
     */
    internal fun boxFor(kart: Kart, greed: Float): GiftBox? {
        if (kart.giftCount >= 3 || kart.swirling || kart.fighting) return null
        val track = race.track
        val own = track.offsetAt(kart.x, kart.z, kart.sample)
        for ((k, box) in boxes.withIndex()) {
            if (!box.isThere || box.isInTheAir) continue
            val ahead = track.wrap(box.sample - kart.sample) * track.step
            if (ahead < 4f || ahead > FETCH_FROM) continue
            // The same driver always wants the same bubbles, so it does not change its mind on the way.
            if ((k * 7 + kart.id * 3) % 10 >= (greed * 6f + 2f - kart.giftCount * 2f)) continue
            // Only when there is road enough left to get across to it without a sharp turn.
            if (ahead < 4f + FETCH_ROOM * abs(track.offsetAt(box.x, box.z, box.sample) - own)) continue
            return box
        }
        return null
    }

    /** A plunger on a kart holds it back, and its rope pulls the one who fired it forwards. */
    private fun pull(kart: Kart, dt: Float) {
        kart.pulling = maxOf(0f, kart.pulling - dt)
        if (kart.pulled <= 0f) {
            kart.pulled = maxOf(-PULL_REST, kart.pulled - dt)
            return
        }
        kart.pulled -= dt
        val owner = race.karts[kart.pulledBy]
        val far = distanceSquared(kart, owner.x, owner.z)
        val isBehind = owner.travelled < kart.travelled
        // It pops off when the other one has caught up, or is gone.
        val arrived = !isBehind || far < ROPE_SHORTEST * ROPE_SHORTEST
        if (kart.pulled <= 0f || arrived || far > ROPE_LONGEST * ROPE_LONGEST || kart.isOut || owner.isOut || kart.safe > 0f) {
            kart.pulled = 0f
            race.events.add(EventType.UNSTUCK, kart.id)
            return
        }
        // The rope pulls at the back of one kart, and at the front of the other.
        val length = kotlin.math.sqrt(far).coerceAtLeast(1f)
        kart.spin -= besideNose(kart, owner.x, owner.z) / length * ROPE_TURNS * dt
        kart.noseSpeed += ROPE_LIFTS * dt
        owner.pulling = 0.1f
        owner.spin += besideNose(owner, kart.x, kart.z) / length * ROPE_TURNS * dt
    }

    private fun fly(plunger: Plunger, dt: Float) {
        val track = race.track
        plunger.age += dt
        if (plunger.age > PLUNGER_SECONDS) {
            plunger.active = false
            return
        }
        plunger.sample = track.nearest(plunger.x, plunger.z, plunger.sample)
        plunger.yaw = wrapAngle(plunger.yaw + wrapAngle(plungerAim(plunger) - plunger.yaw) * minOf(1f, 7f * dt))
        plunger.x += sin(plunger.yaw) * plunger.speed * dt
        plunger.z += cos(plunger.yaw) * plunger.speed * dt
        if (track.town?.hitsWall(plunger.x, plunger.z, PLUNGER_SIZE) == true) {
            plunger.active = false
            return
        }
        for (kart in race.karts) {
            if (!canBeHit(kart) || kart.id == plunger.owner || kart.pulled > -PULL_REST) continue
            val catching = kart.punchWait > PUNCH_COOLDOWN - CATCH_SECONDS
            val reach = if (catching) CATCH_REACH else PLUNGER_REACH
            if (distanceSquared(kart, plunger.x, plunger.z) > reach * reach) continue
            if (!catching && race.gifts.blocks(kart)) {
                plunger.active = false
                return
            }
            if (catching) {
                // Slammed on the road right there, with all of the rope between it and its kart still out.
                val owner = race.karts[plunger.owner]
                plunger.pinned = true
                plunger.pinnedBy = kart.id
                plunger.age = 0f
                plunger.rope = sqrt(distanceSquared(owner, plunger.x, plunger.z))
                kart.punchSide = if (besideNose(kart, plunger.x, plunger.z) > 0f) 1 else -1
                kart.show(Face.SMUG, 1.5f)
                race.events.add(EventType.CATCH, kart.id)
                return
            }
            plunger.active = false
            kart.pulled = PULL_SECONDS
            kart.pulledBy = plunger.owner
            if (kart.height <= 0.1f) kart.riseSpeed = 2f
            kart.show(Face.SHOCKED, PULL_SECONDS)
            race.karts[plunger.owner].show(Face.SMUG, PULL_SECONDS)
            race.karts[plunger.owner].stats.weaponHits++
            race.events.add(EventType.STUCK, kart.id)
            return
        }
    }

    /**
     * A plunger that is stuck on the road is an anchor for the kart on the other end of its rope. That kart drives up
     * to it and past it, and then the rope runs out: it takes away all speed along the rope and a little more, and
     * because it is tied to the nose, it whips the kart around.
     */
    private fun hold(plunger: Plunger, dt: Float) {
        plunger.age += dt
        val kart = race.karts[plunger.owner]
        if (plunger.age > PIN_SECONDS || kart.isOut || kart.safe > 0f || kart.finished) {
            plunger.active = false
            return
        }
        val dx = kart.x - plunger.x
        val dz = kart.z - plunger.z
        val far = sqrt(dx * dx + dz * dz)
        plunger.rope = minOf(plunger.rope, maxOf(far, ROPE_PINNED))
        if (far <= plunger.rope) return
        val awayX = dx / far
        val awayZ = dz / far
        val leaving = kart.vx * awayX + kart.vz * awayZ
        if (leaving <= 0f) return
        if (leaving < YANK_FROM) {
            // Too slow for a jerk: the rope only holds.
            kart.vx -= awayX * leaving
            kart.vz -= awayZ * leaving
            return
        }
        val pushX = -awayX * leaving * (1f + YANK_BOUNCE)
        val pushZ = -awayZ * leaving * (1f + YANK_BOUNCE)
        kart.vx += pushX
        kart.vz += pushZ
        // The anchor is hardly ever straight behind. Whichever side it is on, the nose goes there.
        val beside = besideNose(kart, plunger.x, plunger.z)
        val side = if (abs(beside) > 0.05f) sign(beside) else if (kart.id % 2 == 0) 1f else -1f
        kart.spin += side * (YANK_TURNS + abs(beside) / far * leaving * 0.2f)
        // The back of the kart comes up.
        kart.noseSpeed -= leaving * YANK_DIPS
        if (kart.height <= 0.1f) kart.riseSpeed = 2.5f
        kart.boosting = false
        Collision.startSwirl(kart)
        Collision.jolt(kart, pushX, pushZ, plunger.pinnedBy)
        race.karts[plunger.pinnedBy].show(Face.SMUG, 1.5f)
        race.karts[plunger.pinnedBy].stats.weaponHits++
        race.events.add(EventType.YANK, kart.id)
        plunger.active = false
    }

    /** True while a plunger flies towards [kart] and is almost there, so a punch now can catch it. */
    fun plungerComesTo(kart: Kart): Boolean {
        if (kart.pulled > -PULL_REST || !canBeHit(kart)) return false
        return plungers.any { plunger ->
            if (!plunger.active || plunger.pinned || plunger.owner == kart.id) return@any false
            val dx = kart.x - plunger.x
            val dz = kart.z - plunger.z
            val ahead = dx * sin(plunger.yaw) + dz * cos(plunger.yaw)
            val beside = abs(dx * cos(plunger.yaw) - dz * sin(plunger.yaw))
            ahead > 0f && beside < 3f && ahead < WARN_SECONDS * (plunger.speed - kart.speed * cos(plunger.yaw - kart.yaw))
        }
    }

    /** Follows the bends of the road, and leans towards a kart close in front. */
    private fun plungerAim(plunger: Plunger): Float {
        val track = race.track
        val ahead = track.wrap(plunger.sample + 5)
        val beside = track.offsetAt(plunger.x, plunger.z, plunger.sample)
        val offset = beside.coerceIn(-track.halfWidth * 0.9f, track.halfWidth * 0.9f)
        var goalX = track.x[ahead] + track.dirZ[ahead] * offset
        var goalZ = track.z[ahead] - track.dirX[ahead] * offset
        if (track.town != null) {
            // Fired into a side street, it flies straight on.
            val away = wrapAngle(kotlin.math.atan2(goalX - plunger.x, goalZ - plunger.z) - plunger.yaw)
            if (abs(beside) > track.halfWidth * 1.6f || abs(away) > 1f) {
                goalX = plunger.x + sin(plunger.yaw) * 10f
                goalZ = plunger.z + cos(plunger.yaw) * 10f
            }
        }
        var nearest = PLUNGER_SIGHT * PLUNGER_SIGHT
        for (kart in race.karts) {
            if (kart.id == plunger.owner || !canBeHit(kart)) continue
            val dx = kart.x - plunger.x
            val dz = kart.z - plunger.z
            val d2 = dx * dx + dz * dz
            val inFront = dx * sin(plunger.yaw) + dz * cos(plunger.yaw)
            if (d2 > nearest || inFront < 0.8f * sqrt(d2)) continue
            nearest = d2
            goalX = kart.x
            goalZ = kart.z
        }
        return kotlin.math.atan2(goalX - plunger.x, goalZ - plunger.z)
    }

    /** It walks from side to side on the road, until somebody drives into it. */
    private fun wander(toilet: Toilet, dt: Float) {
        toilet.age += dt
        if (toilet.brokenFor > 0f) {
            toilet.brokenFor += dt
            if (toilet.brokenFor > BROKEN_SECONDS) toilet.active = false
            return
        }
        if (toilet.age > TOILET_SECONDS) {
            toilet.active = false
            return
        }
        val track = race.track
        val offset = track.offsetAt(toilet.x, toilet.z, toilet.sample)
        // Dropped in a side street or on the grass, it stays there.
        if (abs(offset) < track.halfWidth) {
            if (offset * toilet.side > track.halfWidth * 0.7f) toilet.side = -toilet.side
            toilet.x += track.dirZ[toilet.sample] * toilet.side * TOILET_WALKS * dt
            toilet.z -= track.dirX[toilet.sample] * toilet.side * TOILET_WALKS * dt
        }
        for (kart in race.karts) {
            if (!canBeHit(kart) || kart.height > 1.2f || kart.wet > -KartRules.DRY_REST) continue
            if (kart.id == toilet.owner && toilet.age < 2f) continue
            if (distanceSquared(kart, toilet.x, toilet.z) > TOILET_REACH * TOILET_REACH) continue
            toilet.brokenFor = dt
            if (race.gifts.blocks(kart)) return
            kart.wet = KartRules.WET_SECONDS
            kart.vx *= TOILET_KEEPS
            kart.vz *= TOILET_KEEPS
            // The wheels jump over it, on the side that it was hit with, and it turns the kart.
            val beside = besideNose(kart, toilet.x, toilet.z).coerceIn(-1f, 1f)
            if (kart.height <= 0.1f) kart.riseSpeed = 3f
            kart.noseSpeed += 2.6f
            kart.rollSpeed += beside * 3f
            kart.spin += beside * 1.5f
            kart.show(Face.SHOCKED, KartRules.WET_SECONDS)
            if (kart.id != toilet.owner) race.karts[toilet.owner].stats.weaponHits++
            race.events.add(EventType.SPLASH, kart.id)
            return
        }
    }

    private fun canBeHit(kart: Kart) = !kart.isOut && kart.safe <= 0f && kart.calm <= 0f

    private fun distanceSquared(kart: Kart, x: Float, z: Float): Float = (kart.x - x) * (kart.x - x) + (kart.z - z) * (kart.z - z)

    companion object {
        const val PUNCH_SECONDS = 0.45f
        const val PUNCH_COOLDOWN = 1.3f
        const val TOILET_SECONDS = 25f
        private const val PUNCH_REACH = 5.5f
        private const val PUNCH_ALONG = 3.4f
        private const val PUNCH_POWER = 11f
        private const val PUNCH_SPIN = 3.2f
        private const val BOX_EVERY = 75f

        /** A computer driver sees a bubble from this far, and goes for it with this many metres of road for each metre to the side. */
        private const val FETCH_FROM = 80f
        private const val FETCH_ROOM = 5f

        /** A road that turns more than this (1 / its radius in metres) counts as a bend. */
        private const val BEND = 0.006f

        /** Where across the road the bubbles float, one after the other, as a part of half the road's width. */
        private val LANES = floatArrayOf(-0.55f, 0.55f, 0f)

        /** So far beside the road the stray dogs wait, on the grass behind the kerb. */
        private const val BOX_BESIDE = 3.2f
        internal const val BOX_REACH = 2.4f
        private const val GROUND_REACH = 1.2f
        private const val AIR_REACH = 1.5f
        private const val BOX_RETURNS_AFTER = 6f

        /** Every so many places for a gift, a stray dog waits instead of a bubble. */
        private const val STRAY_EVERY = 5
        private const val STRAY_RETURNS_AFTER = 12f
        private val BEST = arrayOf(Item.ROCKET, Item.ANVIL, Item.TORNADO, Item.REMOTE, Item.POTION, Item.TUBA, Item.GLASSES)
        private const val PLUNGER_SPEED = 26f
        private const val PLUNGER_SECONDS = 2.2f
        private const val PLUNGER_REACH = 2f
        private const val PULL_SECONDS = 2f

        /** Seconds after a plunger came off in which no other one sticks. */
        internal const val PULL_REST = 1.5f
        private const val ROPE_SHORTEST = 4.5f
        private const val ROPE_LONGEST = 75f
        private const val ROPE_TURNS = 14f
        private const val ROPE_LIFTS = 8f
        private const val CATCH_REACH = 4f
        private const val WARN_SECONDS = 0.85f

        /** A punch catches a plunger that arrives this soon after it. */
        private const val CATCH_SECONDS = 0.9f

        /** A plunger that was slammed on the road lets go after this long, if its kart never ran out of rope. */
        const val PIN_SECONDS = 5f

        /** The least rope between an anchor and its kart. */
        const val ROPE_PINNED = 7f
        private const val YANK_FROM = 6f
        private const val YANK_BOUNCE = 0.3f
        private const val YANK_TURNS = 4.5f
        private const val YANK_DIPS = 0.1f
        private const val PLUNGER_SIZE = 0.6f
        private const val PLUNGER_SIGHT = 22f
        private const val TOILET_REACH = 2.2f
        private const val TOILET_WALKS = 1.6f
        private const val TOILET_KEEPS = 0.8f
        private const val BROKEN_SECONDS = 1.3f

        internal fun alongNose(kart: Kart, x: Float, z: Float): Float = (x - kart.x) * sin(kart.yaw) + (z - kart.z) * cos(kart.yaw)

        /** Positive is on the left. */
        internal fun besideNose(kart: Kart, x: Float, z: Float): Float = (x - kart.x) * cos(kart.yaw) - (z - kart.z) * sin(kart.yaw)
    }
}
