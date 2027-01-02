package racing.core

import kotlin.math.abs
import kotlin.math.sqrt

/** An anvil that falls out of the sky on somebody. */
class Anvil {
    var active = false; internal set
    var x = 0f; internal set
    var z = 0f; internal set
    var sample = 0; internal set

    /** Seconds since it appeared high up. It lands after [Gifts.ANVIL_FALLS]. */
    var age = 0f; internal set
    var target = -1; internal set
    internal var owner = -1

    /** How it moves over the ground in its last moment, when it no longer follows its kart. */
    internal var vx = 0f
    internal var vz = 0f

    /** True when it landed on its kart. Then it stays on it for a moment. */
    var hit = false; internal set

    internal fun sync(s: StateStream) {
        active = s.flag(active)
        if (!active) return
        x = s.float(x)
        z = s.float(z)
        sample = s.int(sample)
        age = s.float(age)
        target = s.byte(target)
        owner = s.byte(owner)
        vx = s.float(vx)
        vz = s.float(vz)
        hit = s.flag(hit)
    }
}

/** A trampoline that somebody left on the road. Whoever drives on it flies. */
class Trampoline {
    var active = false; internal set
    var x = 0f; internal set
    var z = 0f; internal set
    var sample = 0; internal set
    var age = 0f; internal set

    /** Seconds since the last kart bounced off it. */
    var sprung = 9f; internal set
    internal var owner = -1

    internal fun sync(s: StateStream) {
        active = s.flag(active)
        if (!active) return
        x = s.float(x)
        z = s.float(z)
        sample = s.int(sample)
        age = s.float(age)
        sprung = s.float(sprung)
        owner = s.byte(owner)
    }
}

/** A gift bubble that isn't one: it shows the gift [shows], and punches whoever takes it. */
class JackBox {
    var active = false; internal set
    var x = 0f; internal set
    var z = 0f; internal set
    var sample = 0; internal set
    var age = 0f; internal set

    /** Seconds since it went off, or 0 while it waits. */
    var sprung = 0f; internal set
    var shows = Item.NONE; internal set
    internal var owner = -1

    internal fun sync(s: StateStream) {
        active = s.flag(active)
        if (!active) return
        x = s.float(x)
        z = s.float(z)
        sample = s.int(sample)
        age = s.float(age)
        sprung = s.float(sprung)
        shows = Item.entries[s.byte(shows.ordinal)]
        owner = s.byte(owner)
    }
}

/**
 * What the gifts do, apart from the plunger and the toilet, which are in [Weapons].
 *
 * Most of them only set a clock on a kart, and the driving rules look at it: [Kart.rocket], [Kart.flat] and so on.
 */
class Gifts internal constructor(private val race: Race, seed: Int) {
    val anvils: List<Anvil> = List(6) { Anvil() }
    val trampolines: List<Trampoline> = List(10) { Trampoline() }
    val jacks: List<JackBox> = List(10) { JackBox() }
    private val random = GameRandom(seed * 53 + 11)
    private val spare = KartInput()
    private var nextAnvil = 0
    private var nextTrampoline = 0
    private var nextJack = 0

    internal fun sync(s: StateStream) {
        random.sync(s)
        nextAnvil = s.byte(nextAnvil)
        nextTrampoline = s.byte(nextTrampoline)
        nextJack = s.byte(nextJack)
        for (anvil in anvils) anvil.sync(s)
        for (trampoline in trampolines) trampoline.sync(s)
        for (jack in jacks) jack.sync(s)
    }

    /** Changes what a driver does with the wheel, before the kart moves. */
    internal fun control(kart: Kart, input: KartInput, driver: ComputerDriver, byComputer: Boolean, dt: Float) {
        kart.speedLimit = Float.MAX_VALUE
        if (kart.isOut) return
        if (kart.love > 0f) {
            // Somebody in love waits for the other one, and then stays right behind.
            val dear = race.karts[kart.loves]
            val gap = kart.travelled - dear.travelled
            if (dear.isOut || dear.finished) kart.love = 0f
            else if (gap > 0f) kart.speedLimit = maxOf(LOVE_SLOWEST, dear.speed * 0.6f)
            else if (gap > -LOVE_CLOSE) kart.speedLimit = maxOf(LOVE_SLOWEST, dear.speed)
        }
        if (kart.steering > 0f) {
            val toy = race.karts[kart.steers]
            // A computer driver steers its toy to the side of the road that is closest.
            toy.remoteSteer = if (byComputer) (if (race.track.offsetAt(toy.x, toy.z, toy.sample) >= 0f) -1f else 1f) else input.steer
            if (!byComputer) {
                // Both thumbs are on the remote control, so the kart has to find its own way for a moment.
                driver.drive(race, spare, dt)
                input.steer = spare.steer
            }
        }
        if (kart.licked > 0f) {
            // With a dog in the face, the wheel is hard to find.
            input.steer = input.steer * LICKED_STEERS + kotlin.math.sin(race.time * 9f + kart.id) * LICKED_WOBBLE
            kart.speedLimit = minOf(kart.speedLimit, kart.topSpeed * LICKED_SPEED)
        }
        if (kart.remote > 0f) input.steer = kart.remoteSteer
        if (kart.mirrored > 0f) input.steer = -input.steer
        if (kart.rocket > 0f) input.steer *= ROCKET_STEERS
    }

    /** False when the gift could not be used, and stays with the kart. */
    internal fun use(kart: Kart, item: Item): Boolean {
        when (item) {
            Item.POGO -> {
                kart.riseSpeed = maxOf(kart.riseSpeed, 0f) + POGO_JUMP
                kart.pogo = POGO_SHOWS
                race.events.add(EventType.POGO, kart.id)
            }
            Item.UMBRELLA -> {
                kart.umbrella = UMBRELLA_SECONDS
                race.events.add(EventType.UMBRELLA, kart.id)
            }
            Item.ROCKET -> {
                kart.rocket = ROCKET_SECONDS
                kart.show(Face.SHOCKED, ROCKET_SECONDS)
                race.events.add(EventType.ROCKET, kart.id)
            }
            Item.ANVIL -> {
                val target = anvilTarget(kart) ?: return false
                val anvil = anvils[nextAnvil]
                nextAnvil = (nextAnvil + 1) % anvils.size
                anvil.active = true
                anvil.age = 0f
                anvil.hit = false
                anvil.target = target.id
                anvil.owner = kart.id
                anvil.x = target.x
                anvil.z = target.z
                anvil.sample = target.sample
                race.events.add(EventType.ANVIL, target.id)
            }
            Item.CLOUD -> {
                val target = rivalAhead(kart) ?: return false
                if (blocks(target)) return true
                target.rained = RAIN_SECONDS
                target.rainedBy = kart.id
                target.show(Face.SHOCKED, 1.5f)
                race.events.add(EventType.RAINED, target.id)
            }
            Item.TRAMPOLINE -> {
                val trampoline = trampolines[nextTrampoline]
                nextTrampoline = (nextTrampoline + 1) % trampolines.size
                trampoline.active = true
                trampoline.age = 0f
                trampoline.sprung = 9f
                trampoline.owner = kart.id
                trampoline.sample = kart.sample
                trampoline.x = kart.x - kotlin.math.sin(kart.yaw) * DROPPED_BEHIND
                trampoline.z = kart.z - kotlin.math.cos(kart.yaw) * DROPPED_BEHIND
                race.events.add(EventType.DROP, kart.id)
            }
            Item.BUBBLE -> {
                kart.bubble = BUBBLE_SECONDS
                race.events.add(EventType.BUBBLE, kart.id)
            }
            Item.TUBA -> blow(kart)
            Item.GLASSES -> {
                val target = rivalAhead(kart) ?: return false
                if (blocks(target)) return true
                target.mirrored = MIRROR_SECONDS
                target.show(Face.DIZZY, MIRROR_SECONDS)
                kart.stats.weaponHits++
                race.events.add(EventType.HYPNOTISED, target.id)
            }
            Item.REMOTE -> {
                val target = rivalAhead(kart) ?: return false
                if (blocks(target)) return true
                target.remote = REMOTE_SECONDS
                target.remoteSteer = 0f
                target.show(Face.SHOCKED, REMOTE_SECONDS)
                kart.steering = REMOTE_SECONDS
                kart.steers = target.id
                kart.show(Face.SMUG, REMOTE_SECONDS)
                kart.stats.weaponHits++
                race.events.add(EventType.REMOTE, target.id)
            }
            Item.ROD -> {
                val target = rodTarget(kart) ?: return false
                if (blocks(target)) return true
                val stolen = target.takeGift(target.giftCount - 1)
                kart.give(stolen)
                kart.rod = ROD_SHOWS
                kart.rodTo = target.id
                kart.rodItem = stolen
                target.show(Face.SHOCKED, 1.2f)
                kart.show(Face.SMUG, 1.2f)
                kart.stats.weaponHits++
                race.events.add(EventType.HOOKED, target.id)
            }
            Item.POTION -> {
                val target = nearest(kart, LOVE_REACH) ?: return false
                if (blocks(target)) return true
                target.love = LOVE_SECONDS
                target.loves = kart.id
                kart.stats.weaponHits++
                race.events.add(EventType.IN_LOVE, target.id)
            }
            Item.JACK -> {
                val jack = jacks[nextJack]
                nextJack = (nextJack + 1) % jacks.size
                jack.active = true
                jack.age = 0f
                jack.sprung = 0f
                jack.owner = kart.id
                jack.sample = kart.sample
                jack.shows = Item.entries[Item.POGO.ordinal + random.nextInt(Item.DOG.ordinal - Item.POGO.ordinal)]
                jack.x = kart.x - kotlin.math.sin(kart.yaw) * DROPPED_BEHIND
                jack.z = kart.z - kotlin.math.cos(kart.yaw) * DROPPED_BEHIND
                race.events.add(EventType.DROP, kart.id)
            }
            Item.TORNADO -> whirl(kart)
            Item.DOG -> {
                if (kart.dogStage != DogStage.HOME) return false
                val target = rivalAhead(kart) ?: return false
                kart.dogStage = DogStage.CHASING
                kart.dog = DOG_RUNS
                kart.dogTo = target.id
                race.events.add(EventType.DOG, kart.id)
            }
            Item.NONE, Item.PLUNGER, Item.TOILET -> return false
        }
        return true
    }

    /** True when using [item] now would do something. For computer drivers. */
    internal fun isUseful(kart: Kart, item: Item, plungerComes: Boolean): Boolean = when (item) {
        Item.POGO -> kart.height < 0.2f && someoneWithin(kart, 6f)
        Item.UMBRELLA -> kart.height > 1.2f && kart.riseSpeed < 2f
        Item.ROCKET -> race.track.sharpestTurn(kart.sample, 90f) < 0.012f && !kart.swirling
        Item.ANVIL -> anvilTarget(kart)?.let { it.place < kart.place } == true
        Item.CLOUD, Item.GLASSES, Item.REMOTE -> rivalAhead(kart)?.let { it.travelled > kart.travelled } == true
        Item.TRAMPOLINE, Item.JACK -> race.karts.any { it !== kart && !it.isOut && kart.travelled - it.travelled in 6f..30f }
        Item.BUBBLE -> plungerComes || someoneWithin(kart, 5f)
        Item.TUBA, Item.TORNADO -> someoneWithin(kart, 9f)
        Item.ROD -> rodTarget(kart) != null
        Item.POTION -> nearest(kart, LOVE_REACH)?.let { it.travelled > kart.travelled - 12f } == true
        Item.DOG -> kart.dogStage == DogStage.HOME && rivalAhead(kart)?.let { it.travelled > kart.travelled } == true
        Item.NONE, Item.PLUNGER, Item.TOILET -> false
    }

    /** A soap bubble takes one hit for its kart, and is gone. */
    internal fun blocks(kart: Kart): Boolean {
        if (kart.bubble <= 0f) return false
        kart.bubble = 0f
        race.events.add(EventType.BUBBLE_POP, kart.id)
        return true
    }

    internal fun step(dt: Float) {
        for (kart in race.karts) {
            kart.pogo = maxOf(0f, kart.pogo - dt)
            kart.umbrella = maxOf(0f, kart.umbrella - dt)
            kart.rocket = maxOf(0f, kart.rocket - dt)
            kart.flat = maxOf(0f, kart.flat - dt)
            kart.rained = maxOf(0f, kart.rained - dt)
            kart.bubble = maxOf(0f, kart.bubble - dt)
            kart.tuba = maxOf(0f, kart.tuba - dt)
            kart.mirrored = maxOf(0f, kart.mirrored - dt)
            kart.remote = maxOf(0f, kart.remote - dt)
            kart.steering = maxOf(0f, kart.steering - dt)
            kart.rod = maxOf(0f, kart.rod - dt)
            kart.love = maxOf(0f, kart.love - dt)
            kart.tornado = maxOf(0f, kart.tornado - dt)
            // Under a rain cloud the road is wet all the time.
            if (kart.rained > 0f) kart.slippery = maxOf(kart.slippery, 0.15f)
            if (kart.isOut) {
                kart.rocket = 0f
                kart.bubble = 0f
                kart.umbrella = 0f
            }
            if (kart.bubble > 0f) bounceOff(kart)
            kart.licked = maxOf(0f, kart.licked - dt)
            if (kart.isOut) kart.licked = 0f
            if (kart.dogStage != DogStage.HOME) walk(kart, dt)
        }
        for (anvil in anvils) if (anvil.active) fall(anvil, dt)
        for (trampoline in trampolines) if (trampoline.active) wait(trampoline, dt)
        for (jack in jacks) if (jack.active) wait(jack, dt)
    }

    /** The kart in front. For the leader it is the one right behind. */
    internal fun rivalAhead(kart: Kart): Kart? {
        var best: Kart? = null
        var gap = AHEAD_REACH
        for (other in race.karts) {
            if (other === kart || !canBeHit(other)) continue
            val ahead = other.travelled - kart.travelled
            if (ahead <= 0f || ahead >= gap) continue
            best = other
            gap = ahead
        }
        if (best != null) return best
        gap = BEHIND_REACH
        for (other in race.karts) {
            if (other === kart || !canBeHit(other)) continue
            val behind = kart.travelled - other.travelled
            if (behind < 0f || behind >= gap) continue
            best = other
            gap = behind
        }
        return best
    }

    /** The leader, or the one behind when [kart] leads itself. */
    private fun anvilTarget(kart: Kart): Kart? {
        for (place in 1..race.karts.size) {
            val other = race.kartInPlace(place)
            if (other !== kart && !other.isOut && !other.finished) return other
        }
        return null
    }

    /** Somebody in front who has a gift, or anybody close who has one. */
    private fun rodTarget(kart: Kart): Kart? {
        var best: Kart? = null
        var gap = ROD_REACH
        for (other in race.karts) {
            if (other === kart || !canBeHit(other) || other.giftCount == 0) continue
            val ahead = other.travelled - kart.travelled
            val far = if (ahead > 0f) ahead else sqrt(distanceSquared(kart, other)) * 2f
            if (far >= gap) continue
            best = other
            gap = far
        }
        return best
    }

    private fun nearest(kart: Kart, reach: Float): Kart? {
        var best: Kart? = null
        var closest = reach * reach
        for (other in race.karts) {
            if (other === kart || !canBeHit(other)) continue
            val far = distanceSquared(kart, other)
            if (far >= closest) continue
            best = other
            closest = far
        }
        return best
    }

    private fun someoneWithin(kart: Kart, reach: Float) = nearest(kart, reach) != null

    /** The dog of [kart] runs to its target, hugs and licks the driver there until it is pushed off, and runs home. */
    private fun walk(kart: Kart, dt: Float) {
        val target = race.karts[kart.dogTo]
        kart.dog -= dt
        when (kart.dogStage) {
            DogStage.CHASING -> if (kart.dog <= 0f) {
                kart.dog = DOG_RUNS
                kart.dogStage = DogStage.RETURNING
                // Nobody to hug, or it bounces off a soap bubble.
                if (!canBeHit(target) || blocks(target)) return
                kart.dogStage = DogStage.HUGGING
                kart.dog = DOG_HUGS
                target.licked = DOG_HUGS
                target.lickedBy = kart.id
                target.boosting = false
                target.show(Face.SHOCKED, DOG_HUGS)
                kart.show(Face.SMUG, DOG_HUGS)
                kart.stats.weaponHits++
                race.events.add(EventType.LICKED, target.id)
            }
            // A honk, or the end of the driver's patience, and the dog is pushed off.
            DogStage.HUGGING -> if (kart.dog <= 0f || target.licked <= 0f || target.lickedBy != kart.id) {
                if (target.lickedBy == kart.id) target.licked = 0f
                kart.dog = DOG_RUNS
                kart.dogStage = DogStage.RETURNING
            }
            DogStage.RETURNING -> if (kart.dog <= 0f) {
                kart.dog = 0f
                kart.dogStage = DogStage.HOME
                // It brings a little something back.
                kart.boostMeter = minOf(1f, kart.boostMeter + DOG_BRINGS)
                race.events.add(EventType.DOG_HOME, kart.id)
            }
            DogStage.HOME -> {}
        }
    }

    /** A tuba, as loud as it gets: everybody close is blown away from it. */
    private fun blow(kart: Kart) {
        kart.tuba = TUBA_SHOWS
        kart.licked = 0f
        race.events.add(EventType.TUBA, kart.id)
        for (other in race.karts) {
            if (other === kart || !canBeHit(other)) continue
            val far = sqrt(distanceSquared(kart, other))
            if (far > TUBA_REACH || blocks(other)) continue
            val power = TUBA_POWER * (1f - 0.6f * far / TUBA_REACH)
            val awayX = if (far > 0.1f) (other.x - kart.x) / far else 1f
            val awayZ = if (far > 0.1f) (other.z - kart.z) / far else 0f
            push(other, awayX * power, awayZ * power, kart.id)
            if (other.height <= 0.1f) other.riseSpeed = 4f
            other.show(Face.SHOCKED, 1f)
            kart.stats.weaponHits++
            race.events.add(EventType.HONKED_AT, other.id)
        }
    }

    /** A tornado out of a jar: everybody close is spun around and lifted. */
    private fun whirl(kart: Kart) {
        kart.tornado = TORNADO_SHOWS
        race.events.add(EventType.TORNADO, kart.id)
        for (other in race.karts) {
            if (other === kart || !canBeHit(other)) continue
            if (distanceSquared(kart, other) > TORNADO_REACH * TORNADO_REACH || blocks(other)) continue
            other.spin += if (Weapons.besideNose(kart, other.x, other.z) > 0f) TORNADO_SPINS else -TORNADO_SPINS
            if (other.height <= 0.1f) other.riseSpeed = 5f
            Collision.startSwirl(other)
            kart.stats.weaponHits++
            race.events.add(EventType.SWIRL, other.id)
        }
    }

    /** A kart in a soap bubble is round and bouncy: whoever drives into it is thrown back. */
    private fun bounceOff(kart: Kart) {
        for (other in race.karts) {
            if (other === kart || other.isOut || other.safe > 0f || abs(other.height - kart.height) > 1.5f) continue
            val far = sqrt(distanceSquared(kart, other))
            if (far > BUBBLE_SIZE || far < 0.1f) continue
            val awayX = (other.x - kart.x) / far
            val awayZ = (other.z - kart.z) / far
            val leaving = (other.vx - kart.vx) * awayX + (other.vz - kart.vz) * awayZ
            if (leaving >= BUBBLE_THROWS) continue
            push(other, awayX * (BUBBLE_THROWS - leaving), awayZ * (BUBBLE_THROWS - leaving), kart.id)
            // And its nose is turned away.
            other.spin += if (Weapons.besideNose(other, kart.x, kart.z) > 0f) -BUBBLE_TURNS else BUBBLE_TURNS
        }
    }

    private fun fall(anvil: Anvil, dt: Float) {
        val target = race.karts[anvil.target]
        val before = anvil.age
        anvil.age += dt
        if (anvil.age > ANVIL_FALLS + ANVIL_STAYS) {
            anvil.active = false
            return
        }
        // It follows its kart down. In the last moment it only keeps going the way the kart went, so a quick swerve
        // or hard braking can still dodge it.
        if (anvil.hit || anvil.age < ANVIL_FALLS - ANVIL_FREE) {
            anvil.x = target.x
            anvil.z = target.z
            anvil.vx = target.vx
            anvil.vz = target.vz
            anvil.sample = target.sample
        } else if (before < ANVIL_FALLS) {
            anvil.x += anvil.vx * dt
            anvil.z += anvil.vz * dt
        }
        if (before >= ANVIL_FALLS || anvil.age < ANVIL_FALLS) return
        val dx = target.x - anvil.x
        val dz = target.z - anvil.z
        if (!canBeHit(target) || target.height > 2.5f || dx * dx + dz * dz > ANVIL_SIZE * ANVIL_SIZE || blocks(target)) return
        anvil.hit = true
        target.flat = FLAT_SECONDS
        target.vx *= ANVIL_KEEPS
        target.vz *= ANVIL_KEEPS
        target.riseSpeed = minOf(target.riseSpeed, 0f)
        target.boosting = false
        target.rocket = 0f
        target.show(Face.DIZZY, FLAT_SECONDS)
        race.karts[anvil.owner].stats.weaponHits++
        race.events.add(EventType.ANVIL_HIT, target.id)
    }

    private fun wait(trampoline: Trampoline, dt: Float) {
        trampoline.age += dt
        trampoline.sprung += dt
        if (trampoline.age > TRAMPOLINE_SECONDS) {
            trampoline.active = false
            return
        }
        for (kart in race.karts) {
            if (kart.isOut || kart.height > 0.8f || kart.riseSpeed > TRAMPOLINE_JUMP * 0.5f) continue
            if (kart.id == trampoline.owner && trampoline.age < OWN_REST) continue
            val dx = kart.x - trampoline.x
            val dz = kart.z - trampoline.z
            if (dx * dx + dz * dz > TRAMPOLINE_SIZE * TRAMPOLINE_SIZE) continue
            kart.riseSpeed = TRAMPOLINE_JUMP
            kart.show(Face.SHOCKED, 1f)
            trampoline.sprung = 0f
            race.events.add(EventType.BOUNCED, kart.id)
        }
    }

    private fun wait(jack: JackBox, dt: Float) {
        jack.age += dt
        if (jack.sprung > 0f) {
            jack.sprung += dt
            if (jack.sprung > JACK_SHOWS) jack.active = false
            return
        }
        if (jack.age > JACK_SECONDS) {
            jack.active = false
            return
        }
        for (kart in race.karts) {
            if (!canBeHit(kart) || kart.height > 1f) continue
            if (kart.id == jack.owner && jack.age < OWN_REST) continue
            val dx = kart.x - jack.x
            val dz = kart.z - jack.z
            if (dx * dx + dz * dz > Weapons.BOX_REACH * Weapons.BOX_REACH) continue
            jack.sprung = dt
            if (blocks(kart)) return
            // A fist from below, right on the nose.
            val side = if (Weapons.besideNose(kart, jack.x, jack.z) > 0f) -1f else 1f
            kart.vx *= JACK_KEEPS
            kart.vz *= JACK_KEEPS
            kart.riseSpeed = 7f
            kart.noseSpeed += 3f
            kart.spin += side * JACK_SPINS
            kart.boosting = false
            kart.rocket = 0f
            Collision.startSwirl(kart)
            if (kart.id != jack.owner) race.karts[jack.owner].stats.weaponHits++
            race.events.add(EventType.JACK, kart.id)
            return
        }
    }

    private fun push(kart: Kart, x: Float, z: Float, from: Int) {
        kart.vx += x
        kart.vz += z
        Collision.jolt(kart, x, z, from)
    }

    private fun canBeHit(kart: Kart) = !kart.isOut && kart.safe <= 0f && !kart.finished

    private fun distanceSquared(a: Kart, b: Kart): Float = (a.x - b.x) * (a.x - b.x) + (a.z - b.z) * (a.z - b.z)

    companion object {
        /** So high a pogo spring throws a kart, in metres a second upwards. */
        const val POGO_JUMP = 13f
        const val POGO_SHOWS = 0.7f
        const val UMBRELLA_SECONDS = 6f

        /** Share of its weight that a kart under an open umbrella still falls with. */
        const val UMBRELLA_WEIGHT = 0.2f
        const val ROCKET_SECONDS = 2.6f
        const val ROCKET_SPEED = 26f
        private const val ROCKET_STEERS = 0.3f
        const val ANVIL_FALLS = 1.1f
        const val ANVIL_STAYS = 1.4f
        private const val ANVIL_FREE = 0.35f
        private const val ANVIL_SIZE = 2.4f
        private const val ANVIL_KEEPS = 0.45f
        const val FLAT_SECONDS = 2.5f

        /** Share of its speed that a flat kart still reaches. */
        const val FLAT_SPEED = 0.55f
        const val RAIN_SECONDS = 5f
        const val TRAMPOLINE_SECONDS = 25f
        private const val TRAMPOLINE_JUMP = 14f
        private const val TRAMPOLINE_SIZE = 2.4f
        const val BUBBLE_SECONDS = 10f
        private const val BUBBLE_SIZE = 3.9f
        private const val BUBBLE_THROWS = 9f
        private const val BUBBLE_TURNS = 1.2f
        const val TUBA_SHOWS = 0.9f
        private const val TUBA_REACH = 16f
        private const val TUBA_POWER = 15f
        const val MIRROR_SECONDS = 2.5f
        const val REMOTE_SECONDS = 2.5f
        const val ROD_SHOWS = 0.6f
        private const val ROD_REACH = 70f
        const val LOVE_SECONDS = 6f
        private const val LOVE_REACH = 50f
        private const val LOVE_CLOSE = 5f
        private const val LOVE_SLOWEST = 8f
        const val JACK_SECONDS = 30f
        const val JACK_SHOWS = 1.2f
        private const val JACK_KEEPS = 0.35f
        private const val JACK_SPINS = 7f
        const val TORNADO_SHOWS = 1.4f
        private const val TORNADO_REACH = 14f
        private const val TORNADO_SPINS = 9f
        /** Seconds the dog needs to run to a kart, and home again. */
        const val DOG_RUNS = 0.8f

        /** Seconds it hugs and licks, unless a honk scares it off sooner. */
        const val DOG_HUGS = 1.8f
        private const val LICKED_STEERS = 0.3f
        private const val LICKED_WOBBLE = 0.4f
        private const val LICKED_SPEED = 0.7f
        private const val DOG_BRINGS = 0.15f
        private const val DROPPED_BEHIND = 3.5f

        /** Seconds in which the one who dropped something can't drive into it. */
        private const val OWN_REST = 2f
        private const val AHEAD_REACH = 90f
        private const val BEHIND_REACH = 50f
    }
}
