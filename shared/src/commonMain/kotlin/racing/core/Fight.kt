package racing.core

import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sign
import kotlin.math.sin

/**
 * Two karts that drive side by side within arm's reach: the drivers let go of their steering wheels and go for each
 * other with their hands. For a moment nobody steers. Whoever lands more slaps, one for every PUNCH, shoves the other away.
 *
 * Only the hands are special. Tyres, springs and bumps go on as always, so where the loser ends up is up to the road.
 */
internal class Fights(private val race: Race, seed: Int) {
    private val random = GameRandom(seed * 131 + 7)

    fun sync(s: StateStream) {
        random.sync(s)
    }

    /** Before a kart moves. Hands that fight can't steer, boost or honk, and every PUNCH is a slap. */
    fun control(kart: Kart, input: KartInput, byComputer: Boolean, dt: Float) {
        kart.fightRest = maxOf(0f, kart.fightRest - dt)
        if (!kart.fighting) return
        // Each computer driver has its own pace, so some are easy to beat and some take fast fingers.
        if (byComputer) input.punch = random.next() < (2.2f + 0.35f * (kart.id * 7 % 5)) * dt
        input.set(0f, boost = false, honk = false)
        input.brake = false
        if (!input.punch) return
        input.punch = false
        kart.fightHits++
        race.events.add(EventType.FIGHT_HIT, kart.id)
    }

    /** After the karts have moved and bumped. */
    fun step(dt: Float) {
        val karts = race.karts
        for (a in karts) {
            if (!a.fighting || a.fightWith < a.id) continue
            val b = karts[a.fightWith]
            if (!canFight(a) || !canFight(b) || abs(beside(a, b)) > TORN_APART || abs(ahead(a, b)) > TORN_APART) {
                stop(a)
                stop(b)
                continue
            }
            a.fight -= dt
            b.fight = a.fight
            hold(a, b, dt)
            if (a.fight <= 0f) decide(a, b)
        }
        if (race.time < QUIET_START) return
        for (i in karts.indices) for (j in i + 1 until karts.size) {
            val a = karts[i]
            val b = karts[j]
            if (a.fighting || b.fighting || a.fightRest > 0f || b.fightRest > 0f) continue
            if (canFight(a) && canFight(b) && inReach(a, b)) start(a, b)
        }
    }

    private fun canFight(kart: Kart) = !kart.isOut && kart.safe <= 0f && !kart.swirling && !kart.finished && kart.height < HIGH

    /** Side by side, going the same way at about the same speed. */
    private fun inReach(a: Kart, b: Kart): Boolean {
        if (abs(a.x - b.x) > REACH || abs(a.z - b.z) > REACH) return false
        if (abs(ahead(a, b)) > LEVEL || abs(beside(a, b)) !in CLOSEST..REACH) return false
        if (abs(wrapAngle(a.yaw - b.yaw)) > SAME_WAY) return false
        return a.speed > SLOWEST && b.speed > SLOWEST && abs(a.speed - b.speed) < SAME_SPEED
    }

    private fun start(a: Kart, b: Kart) {
        for (kart in arrayOf(a, b)) {
            val other = if (kart === a) b else a
            kart.fight = SECONDS
            kart.fightWith = other.id
            kart.fightSide = if (beside(kart, other) > 0f) 1 else -1
            kart.fightHits = 0
            kart.drift = 0
            kart.turnHeld = 0f
            kart.stats.fights++
            race.events.add(EventType.FIGHT_START, kart.id)
        }
    }

    /** They hold on to each other: the speeds come together, and the gap stays an arm's length. */
    private fun hold(a: Kart, b: Kart, dt: Float) {
        val together = minOf(1f, GRIP * dt) / 2
        val dvx = b.vx - a.vx
        val dvz = b.vz - a.vz
        a.vx += dvx * together
        a.vz += dvz * together
        b.vx -= dvx * together
        b.vz -= dvz * together
        val s = sin(a.yaw)
        val c = cos(a.yaw)
        val side = beside(a, b)
        val pull = ((side - sign(side) * GAP) * 30f).coerceIn(-30f, 30f) * dt / 2
        val level = (ahead(a, b) * 14f).coerceIn(-20f, 20f) * dt / 2
        a.vx += c * pull + s * level
        a.vz += -s * pull + c * level
        b.vx -= c * pull + s * level
        b.vz -= -s * pull + c * level
    }

    private fun decide(a: Kart, b: Kart) {
        // With as many slaps each, the one further back in the race wants it more.
        val winner = if (a.fightHits > b.fightHits || (a.fightHits == b.fightHits && a.place > b.place)) a else b
        val loser = if (winner === a) b else a
        val side = sign(beside(winner, loser))
        val pushX = cos(winner.yaw) * side * SHOVE
        val pushZ = -sin(winner.yaw) * side * SHOVE
        // A soap bubble takes the shove.
        if (!race.gifts.blocks(loser)) {
            loser.vx += pushX
            loser.vz += pushZ
            Collision.jolt(loser, pushX, pushZ, winner.id)
            // Whoever shoves is pushed back, but sits firmly.
            winner.vx -= pushX * BRACED
            winner.vz -= pushZ * BRACED
        }
        loser.show(Face.DIZZY, 1f)
        winner.show(Face.SMUG, 1.3f)
        winner.boostMeter = minOf(1f, winner.boostMeter + PRIZE)
        winner.stats.fightsWon++
        stop(a)
        stop(b)
        race.events.add(EventType.FIGHT_WON, winner.id)
        race.events.add(EventType.FIGHT_LOST, loser.id)
    }

    private fun stop(kart: Kart) {
        kart.fight = 0f
        kart.fightWith = -1
        kart.fightRest = REST
    }

    /** How far [b] is ahead of [a], and to its left. */
    private fun ahead(a: Kart, b: Kart) = Weapons.alongNose(a, b.x, b.z)
    private fun beside(a: Kart, b: Kart) = Weapons.besideNose(a, b.x, b.z)

    companion object {
        const val SECONDS = 1.5f

        /** Seconds before the same driver has its hands free for the next fight. */
        const val REST = 4f
        private const val QUIET_START = 2f

        /** Metres between the middles of two karts: touching, as far as arms reach, and the gap they hold while fighting. */
        private const val CLOSEST = 1.9f
        private const val REACH = 3.1f
        private const val GAP = 2.6f
        private const val LEVEL = 1.3f
        private const val TORN_APART = 4.4f
        private const val SAME_WAY = 0.35f
        private const val SLOWEST = 8f
        private const val SAME_SPEED = 7f
        private const val HIGH = 0.6f
        private const val GRIP = 10f

        /** Metres a second sideways for the loser. At the edge of the road about 10 tips a kart over. */
        private const val SHOVE = 9f
        private const val BRACED = 0.4f
        private const val PRIZE = 0.2f
    }
}
