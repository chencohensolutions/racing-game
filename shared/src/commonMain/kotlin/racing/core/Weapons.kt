package racing.core

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sign
import kotlin.math.sin
import kotlin.math.sqrt

/** What a gift box can hold. */
enum class Item(val uses: Int) { NONE(0), MELON(3), GREASE(2) }

/** A gift box on the road. After somebody takes it, a new one appears in the same place a little later. */
class GiftBox(val x: Float, val z: Float, val sample: Int) {
    internal var wait = 0f
    val isThere: Boolean get() = wait <= 0f
}

/** A watermelon rolling along the road. */
class Melon {
    var active = false; internal set
    var x = 0f; internal set
    var z = 0f; internal set
    var yaw = 0f; internal set

    /** Seconds since it was fired. */
    var age = 0f; internal set
    internal var speed = 0f
    internal var owner = -1

    /** Rolls against the race, back to somebody behind. */
    internal var backwards = false
    var sample = 0; internal set

    internal fun sync(s: StateStream) {
        active = s.flag(active)
        if (!active) return
        backwards = s.flag(backwards)
        x = s.float(x)
        z = s.float(z)
        yaw = s.float(yaw)
        age = s.float(age)
        speed = s.float(speed)
        owner = s.byte(owner)
        sample = s.int(sample)
    }
}

/** A puddle of grease. */
class Puddle {
    var active = false; internal set
    var x = 0f; internal set
    var z = 0f; internal set
    var age = 0f; internal set
    var sample = 0; internal set
    internal var owner = -1

    internal fun sync(s: StateStream) {
        active = s.flag(active)
        if (!active) return
        x = s.float(x)
        z = s.float(z)
        age = s.float(age)
        owner = s.byte(owner)
        sample = s.int(sample)
    }
}

/** Gift boxes, watermelons, grease and boxing gloves. Everything has a fixed number of places, so a race creates no garbage. */
class Weapons internal constructor(private val race: Race, seed: Int) {
    val boxes: List<GiftBox>
    val melons: List<Melon> = List(16) { Melon() }
    val puddles: List<Puddle> = List(20) { Puddle() }
    private val random = GameRandom(seed * 17 + 5)
    private var nextMelon = 0
    private var nextPuddle = 0

    init {
        val track = race.track
        val rows = (track.length / BOX_ROW_EVERY).toInt()
        boxes = (0 until rows).flatMap { row ->
            val i = track.indexAt((row + 0.6f) * track.length / rows)
            BOX_OFFSETS.map { share ->
                val offset = share * track.halfWidth
                GiftBox(track.x[i] + track.dirZ[i] * offset, track.z[i] - track.dirX[i] * offset, i)
            }
        }
    }

    internal fun sync(s: StateStream) {
        random.sync(s)
        nextMelon = s.byte(nextMelon)
        nextPuddle = s.byte(nextPuddle)
        for (box in boxes) {
            // Most boxes are there, so one byte is enough for them.
            val gone = s.flag(!box.isThere)
            box.wait = if (gone) s.float(box.wait) else 0f
        }
        for (melon in melons) melon.sync(s)
        for (puddle in puddles) puddle.sync(s)
    }

    internal fun step(dt: Float) {
        for (kart in race.karts) {
            kart.punchWait = maxOf(0f, kart.punchWait - dt)
            kart.punchTime = maxOf(0f, kart.punchTime - dt)
            if (kart.isOut) continue
            val input = race.inputs[kart.id]
            if (input.punch) punch(kart)
            if (input.useItem) use(kart)
            pickUp(kart)
        }
        for (box in boxes) if (!box.isThere) box.wait -= dt
        for (melon in melons) if (melon.active) roll(melon, dt)
        for (puddle in puddles) if (puddle.active) wait(puddle, dt)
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
        // A fist on the back or front of a kart spins it, in the middle it only shoves.
        val along = alongNose(kart, target.x, target.z)
        target.vx += cos(kart.yaw) * side * PUNCH_POWER
        target.vz -= sin(kart.yaw) * side * PUNCH_POWER
        target.spin += along * side * -PUNCH_SPIN
        if (abs(along) > 1.3f) Collision.startSwirl(target) else target.show(Face.SHOCKED, 0.8f)
        markShoved(target, kart)
        kart.stats.weaponHits++
        race.events.add(EventType.PUNCH_HIT, target.id)
    }

    private fun use(kart: Kart) {
        if (kart.caughtFrom >= 0) {
            // Back to whoever threw it, also when that kart is behind.
            fire(kart, backwards = race.karts[kart.caughtFrom].travelled < kart.travelled)
            kart.caughtFrom = -1
            return
        }
        if (kart.itemUses <= 0) return
        when (kart.item) {
            Item.MELON -> fire(kart, backwards = false)
            Item.GREASE -> drop(kart)
            Item.NONE -> return
        }
        if (--kart.itemUses == 0) kart.item = Item.NONE
    }

    private fun fire(kart: Kart, backwards: Boolean) {
        val melon = melons[nextMelon]
        nextMelon = (nextMelon + 1) % melons.size
        melon.active = true
        melon.age = 0f
        melon.owner = kart.id
        melon.backwards = backwards
        melon.yaw = if (backwards) wrapAngle(kart.yaw + PI.toFloat()) else kart.yaw
        melon.speed = if (backwards) BACK_SPEED else maxOf(kart.speed, 20f) + MELON_SPEED
        melon.x = kart.x + sin(melon.yaw) * 2.6f
        melon.z = kart.z + cos(melon.yaw) * 2.6f
        melon.sample = kart.sample
        race.events.add(EventType.FIRE, kart.id)
    }

    private fun drop(kart: Kart) {
        val puddle = puddles[nextPuddle]
        nextPuddle = (nextPuddle + 1) % puddles.size
        puddle.active = true
        puddle.age = 0f
        puddle.owner = kart.id
        puddle.sample = kart.sample
        puddle.x = kart.x - sin(kart.yaw) * 3f
        puddle.z = kart.z - cos(kart.yaw) * 3f
        race.events.add(EventType.GREASE, kart.id)
    }

    private fun pickUp(kart: Kart) {
        if (kart.item != Item.NONE) return
        for (box in boxes) {
            if (!box.isThere || distanceSquared(kart, box.x, box.z) > BOX_REACH * BOX_REACH) continue
            box.wait = BOX_RETURNS_AFTER
            // Leaders get more grease, and karts at the back more watermelons.
            val back = (kart.place - 1f) / maxOf(1, race.karts.size - 1)
            kart.item = if (random.next() < 0.35f + 0.4f * back) Item.MELON else Item.GREASE
            kart.itemUses = kart.item.uses
            race.events.add(EventType.PICK_UP, kart.id)
            return
        }
    }

    private fun roll(melon: Melon, dt: Float) {
        val track = race.track
        melon.age += dt
        if (melon.age > MELON_SECONDS) {
            melon.active = false
            return
        }
        melon.sample = track.nearest(melon.x, melon.z, melon.sample)
        melon.yaw = wrapAngle(melon.yaw + wrapAngle(melonAim(melon) - melon.yaw) * minOf(1f, 7f * dt))
        melon.x += sin(melon.yaw) * melon.speed * dt
        melon.z += cos(melon.yaw) * melon.speed * dt
        if (track.town?.hitsWall(melon.x, melon.z, MELON_SIZE) == true) {
            melon.active = false
            return
        }
        for (kart in race.karts) {
            if (!canBeHit(kart) || (kart.id == melon.owner && melon.age < 1f)) continue
            val catching = kart.punchWait > PUNCH_COOLDOWN - CATCH_SECONDS && kart.caughtFrom < 0 && kart.id != melon.owner
            val reach = if (catching) CATCH_REACH else MELON_REACH
            if (distanceSquared(kart, melon.x, melon.z) > reach * reach) continue
            melon.active = false
            val side = if (besideNose(kart, melon.x, melon.z) > 0f) 1f else -1f
            if (catching) {
                kart.caughtFrom = melon.owner
                kart.punchSide = side.toInt()
                kart.show(Face.SMUG, 1.5f)
                race.events.add(EventType.CATCH, kart.id)
                return
            }
            // A push to the other side and a small hop. It never spins the kart.
            kart.vx = kart.vx * MELON_KEEPS - cos(kart.yaw) * side * MELON_PUSH
            kart.vz = kart.vz * MELON_KEEPS + sin(kart.yaw) * side * MELON_PUSH
            if (kart.height <= 0.1f) kart.riseSpeed = 3f
            kart.show(Face.SHOCKED, 0.8f)
            markShoved(kart, race.karts[melon.owner])
            if (kart.id != melon.owner) race.karts[melon.owner].stats.weaponHits++
            race.events.add(EventType.SPLAT, kart.id)
            return
        }
    }

    /** True while a watermelon rolls towards [kart] and is almost there, so a punch now can catch it. */
    fun melonComesTo(kart: Kart): Boolean {
        if (kart.caughtFrom >= 0 || !canBeHit(kart)) return false
        return melons.any { melon ->
            if (!melon.active || melon.owner == kart.id) return@any false
            val dx = kart.x - melon.x
            val dz = kart.z - melon.z
            val ahead = dx * sin(melon.yaw) + dz * cos(melon.yaw)
            val beside = abs(dx * cos(melon.yaw) - dz * sin(melon.yaw))
            ahead > 0f && beside < 3f && ahead < WARN_SECONDS * (melon.speed - kart.speed * cos(melon.yaw - kart.yaw))
        }
    }

    /** Follows the bends of the road, and leans towards a kart close in front. */
    private fun melonAim(melon: Melon): Float {
        val track = race.track
        val ahead = track.wrap(melon.sample + if (melon.backwards) -5 else 5)
        val beside = track.offsetAt(melon.x, melon.z, melon.sample)
        val offset = beside.coerceIn(-track.halfWidth * 0.9f, track.halfWidth * 0.9f)
        var goalX = track.x[ahead] + track.dirZ[ahead] * offset
        var goalZ = track.z[ahead] - track.dirX[ahead] * offset
        if (track.town != null) {
            // Fired into a side street, it rolls straight on.
            val away = wrapAngle(kotlin.math.atan2(goalX - melon.x, goalZ - melon.z) - melon.yaw)
            if (abs(beside) > track.halfWidth * 1.6f || abs(away) > 1f) {
                goalX = melon.x + sin(melon.yaw) * 10f
                goalZ = melon.z + cos(melon.yaw) * 10f
            }
        }
        var nearest = MELON_SIGHT * MELON_SIGHT
        for (kart in race.karts) {
            if (kart.id == melon.owner || !canBeHit(kart)) continue
            val dx = kart.x - melon.x
            val dz = kart.z - melon.z
            val d2 = dx * dx + dz * dz
            val inFront = dx * sin(melon.yaw) + dz * cos(melon.yaw)
            if (d2 > nearest || inFront < 0.8f * sqrt(d2)) continue
            nearest = d2
            goalX = kart.x
            goalZ = kart.z
        }
        return kotlin.math.atan2(goalX - melon.x, goalZ - melon.z)
    }

    private fun wait(puddle: Puddle, dt: Float) {
        puddle.age += dt
        if (puddle.age > PUDDLE_SECONDS) {
            puddle.active = false
            return
        }
        for (kart in race.karts) {
            if (!canBeHit(kart) || kart.height > 0.3f || kart.swirling) continue
            if (kart.id == puddle.owner && puddle.age < 2f) continue
            if (distanceSquared(kart, puddle.x, puddle.z) > PUDDLE_REACH * PUDDLE_REACH) continue
            // Only the grip goes, never the speed.
            if (kart.greased > -KartRules.GREASE_REST) continue
            kart.greased = GREASE_SECONDS
            kart.show(Face.SHOCKED, GREASE_SECONDS)
            if (kart.id != puddle.owner) race.karts[puddle.owner].stats.weaponHits++
            race.events.add(EventType.SLIP, kart.id)
        }
    }

    private fun markShoved(victim: Kart, attacker: Kart) {
        victim.slippery = maxOf(victim.slippery, 0.6f)
        victim.shoved = KartRules.SHOVE_MEMORY
        victim.shovedBy = attacker.id
    }

    private fun canBeHit(kart: Kart) = !kart.isOut && kart.safe <= 0f && kart.calm <= 0f

    private fun distanceSquared(kart: Kart, x: Float, z: Float): Float = (kart.x - x) * (kart.x - x) + (kart.z - z) * (kart.z - z)

    companion object {
        const val PUNCH_SECONDS = 0.45f
        const val PUNCH_COOLDOWN = 1.3f
        const val PUDDLE_SECONDS = 25f
        private const val GREASE_SECONDS = 1f
        private const val PUNCH_REACH = 5.5f
        private const val PUNCH_ALONG = 3.4f
        private const val PUNCH_POWER = 11f
        private const val PUNCH_SPIN = 3.2f
        private const val BOX_ROW_EVERY = 150f
        private const val BOX_REACH = 2.1f
        private const val BOX_RETURNS_AFTER = 4f
        private const val MELON_SPEED = 26f
        private const val MELON_SECONDS = 3f
        private const val MELON_REACH = 2f
        private const val MELON_KEEPS = 0.94f
        private const val MELON_PUSH = 8f
        private const val CATCH_REACH = 4f
        private const val WARN_SECONDS = 0.85f

        /** A punch catches a watermelon that arrives this soon after it. */
        private const val CATCH_SECONDS = 0.9f
        private const val BACK_SPEED = 20f
        private const val MELON_SIZE = 0.6f
        private const val MELON_SIGHT = 22f
        private const val PUDDLE_REACH = 2.3f
        private val BOX_OFFSETS = floatArrayOf(-0.66f, -0.22f, 0.22f, 0.66f).toList()

        internal fun alongNose(kart: Kart, x: Float, z: Float): Float = (x - kart.x) * sin(kart.yaw) + (z - kart.z) * cos(kart.yaw)

        /** Positive is on the left. */
        internal fun besideNose(kart: Kart, x: Float, z: Float): Float = (x - kart.x) * cos(kart.yaw) - (z - kart.z) * sin(kart.yaw)
    }
}
