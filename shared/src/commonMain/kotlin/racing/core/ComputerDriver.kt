package racing.core

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sign

/** Steers a kart along the track. Each driver keeps to its own lane and has its own habits. */
internal class ComputerDriver(private val kart: Kart, seed: Int) {
    private val random = GameRandom(seed)
    private val lane = random.next() * 2f - 1f
    private val eagerness = 0.35f + random.next() * 0.5f
    private val temper = random.next()

    /** How much it likes to leave the road for a gift, 0 to 1. */
    private val greed = random.next()
    private var boostFor = 0f
    private var shoveFor = 0f
    private var shoveSide = 0f

    fun sync(s: StateStream) {
        random.sync(s)
        boostFor = s.float(boostFor)
        shoveFor = s.float(shoveFor)
        shoveSide = s.float(shoveSide)
    }

    fun drive(race: Race, input: KartInput, dt: Float) {
        val track = race.track
        val i = kart.sample
        val ahead = 7f + kart.speed * 0.38f
        var goal = track.wrap(i + (ahead / track.step).toInt())
        // Cut towards the inside of the coming turn.
        val inside = (track.curvature(goal) * 60f).coerceIn(-1f, 1f) * track.halfWidth * 0.45f
        val offset = (lane * track.halfWidth * 0.62f + inside).coerceIn(-track.halfWidth * 0.65f, track.halfWidth * 0.65f)
        shoveFor = maxOf(0f, shoveFor - dt)
        if (shoveFor <= 0f && random.next() < (0.15f + 0.4f * temper) * dt) lookForVictim(race)
        val gift = if (shoveFor > 0f) null else race.weapons.boxFor(kart, greed)
        val aim = if (shoveFor > 0f) shoveSide * track.halfWidth * 0.95f else gift?.let { track.offsetAt(it.x, it.z, it.sample) } ?: around(race, offset)
        // It drives in a straight line to a point shortly before the gift, and is level with the road again when it gets there.
        if (gift != null) {
            val before = track.wrap(gift.sample - i) - (LEVEL_BEFORE / track.step).toInt()
            if (before > track.wrap(goal - i)) goal = track.wrap(i + before)
        }
        val gx = track.x[goal] + track.dirZ[goal] * aim
        val gz = track.z[goal] - track.dirX[goal] * aim
        val wanted = atan2(gx - kart.x, gz - kart.z)
        val turn = wrapAngle(wanted - kart.yaw)
        val steer = (-turn * 2.6f).coerceIn(-1f, 1f)

        boostFor = maxOf(0f, boostFor - dt)
        val straight = track.sharpestTurn(i, 32f) < 0.022f
        if (boostFor <= 0f && straight && abs(turn) < 0.2f && kart.boostMeter > eagerness) boostFor = 0.9f

        if (shoveFor > 0f && kart.boostMeter > KartRules.METER_TO_START) boostFor = maxOf(boostFor, 0.3f)

        // It takes a computer driver a moment to think of the horn when a dog licks its face.
        val honk = kart.honkWait <= 0f && (random.next() < 0.08f * dt && race.someoneNear(kart) || kart.licked > 0f && random.next() < 0.5f * dt)
        input.set(steer, boostFor > 0f, honk)
        input.punch = kart.punchWait <= 0f && random.next() < (0.08f + 0.25f * temper) * dt && race.weapons.punchTarget(kart) != null
        if (kart.punchWait <= 0f && race.weapons.plungerComesTo(kart) && random.next() < 0.4f * dt) input.punch = true
        input.useSlot = -1
        if (kart.giftCount > 0 && random.next() < 0.9f * dt) {
            // The first gift that would do something now.
            val plungerComes = race.weapons.plungerComesTo(kart)
            for (slot in 0 until kart.giftCount) if (itemIsUseful(race, kart.gift(slot), plungerComes)) {
                input.useSlot = slot
                break
            }
        }
    }

    private fun itemIsUseful(race: Race, item: Item, plungerComes: Boolean): Boolean {
        if (item != Item.PLUNGER && item != Item.TOILET) return race.gifts.isUseful(kart, item, plungerComes)
        for (other in race.karts) {
            if (other === kart || other.isOut) continue
            val along = Weapons.alongNose(kart, other.x, other.z)
            val side = abs(Weapons.besideNose(kart, other.x, other.z))
            if (item == Item.PLUNGER && along in 6f..40f && side < 3f + along * 0.15f) return true
            if (item == Item.TOILET && along in -25f..-5f && side < 6f) return true
        }
        return false
    }

    /** Where across the road to drive: [offset], or past a kart right ahead that is much slower, on the side with more road. */
    private fun around(race: Race, offset: Float): Float {
        val track = race.track
        val own = track.offsetAt(kart.x, kart.z, kart.sample)
        for (other in race.karts) {
            if (other === kart || other.isOut) continue
            val gap = other.travelled - kart.travelled
            if (gap < 2f || gap > SEES_SLOW || other.speed > kart.speed - MUCH_SLOWER) continue
            val theirs = track.offsetAt(other.x, other.z, other.sample)
            if (abs(theirs - own) > PASS_BESIDE && abs(theirs - offset) > PASS_BESIDE) continue
            return theirs + if (theirs > 0f) -PASS_BESIDE else PASS_BESIDE
        }
        return offset
    }

    /** Picks a fight only with a kart beside this one that is closer to the edge of the road. */
    private fun lookForVictim(race: Race) {
        val track = race.track
        val own = track.offsetAt(kart.x, kart.z, kart.sample)
        for (other in race.karts) {
            if (other === kart || other.isOut || other.safe > 0f) continue
            if (abs(other.travelled - kart.travelled) > 4f) continue
            val theirs = track.offsetAt(other.x, other.z, other.sample)
            if (abs(theirs - own) > 6f || abs(theirs) < abs(own) || abs(theirs) < track.halfWidth * 0.3f) continue
            shoveFor = 0.8f
            shoveSide = sign(theirs)
            return
        }
    }

    private companion object {
        /** So many metres before a gift beside the road, a computer driver wants to be level with the road again. */
        const val LEVEL_BEFORE = 12f

        /** It drives around a kart that is up to this far ahead and this much slower (m/s), this far beside it. */
        const val SEES_SLOW = 22f
        const val MUCH_SLOWER = 5f
        const val PASS_BESIDE = 3.4f
    }
}
