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
        val goal = track.wrap(i + (ahead / track.step).toInt())
        // Cut towards the inside of the coming turn.
        val inside = (track.curvature(goal) * 60f).coerceIn(-1f, 1f) * track.halfWidth * 0.45f
        val offset = (lane * track.halfWidth * 0.62f + inside).coerceIn(-track.halfWidth * 0.65f, track.halfWidth * 0.65f)
        shoveFor = maxOf(0f, shoveFor - dt)
        if (shoveFor <= 0f && random.next() < (0.15f + 0.4f * temper) * dt) lookForVictim(race)
        val aim = if (shoveFor > 0f) shoveSide * track.halfWidth * 0.95f else offset
        val gx = track.x[goal] + track.dirZ[goal] * aim
        val gz = track.z[goal] - track.dirX[goal] * aim
        val wanted = atan2(gx - kart.x, gz - kart.z)
        val turn = wrapAngle(wanted - kart.yaw)
        val steer = (-turn * 2.6f).coerceIn(-1f, 1f)

        boostFor = maxOf(0f, boostFor - dt)
        val straight = track.sharpestTurn(i, 32f) < 0.022f
        if (boostFor <= 0f && straight && abs(turn) < 0.2f && kart.boostMeter > eagerness) boostFor = 0.9f

        if (shoveFor > 0f && kart.boostMeter > KartRules.METER_TO_START) boostFor = maxOf(boostFor, 0.3f)

        val honk = kart.honkWait <= 0f && random.next() < 0.08f * dt && race.someoneNear(kart)
        input.set(steer, boostFor > 0f, honk)
        input.punch = kart.punchWait <= 0f && random.next() < (0.08f + 0.25f * temper) * dt && race.weapons.punchTarget(kart) != null
        if (kart.punchWait <= 0f && race.weapons.plungerComesTo(kart) && random.next() < 0.4f * dt) input.punch = true
        input.useItem = when {
            kart.caughtFrom >= 0 -> random.next() < 0.9f * dt
            kart.item != Item.NONE -> random.next() < 0.7f * dt && itemIsUseful(race)
            else -> false
        }
    }

    private fun itemIsUseful(race: Race): Boolean {
        for (other in race.karts) {
            if (other === kart || other.isOut) continue
            val along = Weapons.alongNose(kart, other.x, other.z)
            val side = abs(Weapons.besideNose(kart, other.x, other.z))
            if (kart.item == Item.PLUNGER && along in 6f..40f && side < 3f + along * 0.15f) return true
            if (kart.item == Item.TOILET && along in -25f..-5f && side < 6f) return true
        }
        return false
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
}
