package racing.core

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

enum class Phase { COUNTDOWN, RACING, FINISHED }

/**
 * One race: the rules, every kart and the computer drivers.
 *
 * [step] always moves the race by the same amount of time, so the same seed and inputs give the same race.
 * Karts without a player are driven by the computer. Once the player's kart finishes, the computer drives it home.
 */
class Race(
    val track: Track,
    kartCount: Int = 8,
    val laps: Int = 3,
    seed: Int = 1,
    private val playerIds: Set<Int> = setOf(0),
) {
    val karts: List<Kart> = List(kartCount) { Kart(it) }
    val inputs: List<KartInput> = List(kartCount) { KartInput() }
    val events = RaceEvents()

    var phase = Phase.COUNTDOWN; private set

    /** Seconds since GO. */
    var time = 0f; private set

    /** Seconds until GO. */
    var countdown = COUNTDOWN_SECONDS; private set

    private val drivers = List(kartCount) { ComputerDriver(karts[it], seed * 31 + it * 977 + 1) }
    private val order = karts.toTypedArray()

    init {
        require(playerIds.all { it in 0 until kartCount }) { "A player has no kart" }
        val random = GameRandom(seed)
        for (kart in karts) {
            // The player starts at the back, where overtaking is most fun.
            val slot = kartCount - 1 - kart.id
            val side = if (slot % 2 == 0) 1f else -1f
            KartPhysics.place(kart, track, -4f - slot * 3.2f, side * track.halfWidth * 0.38f)
            if (kart.id !in playerIds) kart.topSpeed = KartRules.TOP_SPEED * (0.92f + random.next() * 0.06f)
        }
        updatePlaces()
    }

    fun lapOf(kart: Kart): Int = ((kart.travelled / track.length).toInt() + 1).coerceIn(1, laps)

    /** Share of the whole race a kart has driven, 0 to 1. */
    fun progressOf(kart: Kart): Float = (kart.travelled / (track.length * laps)).coerceIn(0f, 1f)

    /** Karts from first to last. */
    fun kartInPlace(place: Int): Kart = order[place - 1]

    fun step() {
        val dt = STEP
        if (phase == Phase.COUNTDOWN) {
            val before = countdown
            countdown -= dt
            if (countdown <= 0f) {
                countdown = 0f
                phase = Phase.RACING
                events.add(EventType.GO, -1)
            } else if (before.toInt() != countdown.toInt() || before == COUNTDOWN_SECONDS) {
                events.add(EventType.COUNTDOWN, -1)
            }
            return
        }
        time += dt
        for (k in karts.indices) {
            val kart = karts[k]
            val input = inputs[k]
            if (k !in playerIds || kart.finished) drivers[k].drive(this, input, dt)
            if (k !in playerIds) kart.catchUp = 1f + ((order[0].travelled - kart.travelled) / 1200f).coerceIn(0f, 0.07f)
            if (input.honk && kart.out <= 0f) honk(kart)
            val lapBefore = lapOf(kart)
            val bonus = 1f + 0.12f * (kart.place - 1)
            KartPhysics.step(kart, input, track, dt, bonus, events)
            if (!kart.finished) {
                if (kart.travelled >= track.length * laps) finish(kart)
                else if (lapOf(kart) > lapBefore) events.add(EventType.LAP, k)
            }
        }
        separateKarts()
        knockOutShovedKarts()
        updatePlaces()
        if (phase == Phase.RACING && playerIds.isNotEmpty() && playersFinished()) phase = Phase.FINISHED
        if (phase == Phase.RACING && allFinished()) phase = Phase.FINISHED
    }

    internal fun someoneNear(kart: Kart): Boolean {
        for (other in karts) if (other !== kart && distanceSquared(kart, other) < 49f) return true
        return false
    }

    private fun playersFinished(): Boolean {
        for (id in playerIds) if (!karts[id].finished) return false
        return true
    }

    private fun allFinished(): Boolean {
        for (kart in karts) if (!kart.finished) return false
        return true
    }

    private fun finish(kart: Kart) {
        kart.finished = true
        kart.finishTime = time
        events.add(EventType.FINISH, kart.id)
    }

    private fun honk(kart: Kart) {
        if (kart.honkWait > 0f) return
        kart.honkWait = KartRules.HONK_COOLDOWN
        kart.stats.honks++
        events.add(EventType.HONK, kart.id)
        for (other in karts) {
            if (other === kart || other.out > 0f || distanceSquared(kart, other) > KartRules.HONK_RANGE * KartRules.HONK_RANGE) continue
            if (other.height <= 0f) other.riseSpeed = 5.5f
            other.slippery = 0.6f
            other.show(Face.SHOCKED, 1f)
            events.add(EventType.HONKED_AT, other.id)
        }
    }

    private fun separateKarts() {
        val reach = KartRules.RADIUS * 2
        for (i in karts.indices) for (j in i + 1 until karts.size) {
            val a = karts[i]
            val b = karts[j]
            if (a.out > 0f || b.out > 0f || a.safe > 0f || b.safe > 0f) continue
            val d2 = distanceSquared(a, b)
            if (d2 >= reach * reach) continue
            val d = sqrt(d2)
            val nx = if (d > 0.001f) (b.x - a.x) / d else 1f
            val nz = if (d > 0.001f) (b.z - a.z) / d else 0f
            val overlap = (reach - d) / 2
            a.x -= nx * overlap
            a.z -= nz * overlap
            b.x += nx * overlap
            b.z += nz * overlap
            val already = (b.pushX - a.pushX) * nx + (b.pushZ - a.pushZ) * nz
            if (already > 2f) continue
            shove(a, b, nx, nz)
            a.stats.bumps++
            b.stats.bumps++
            a.show(Face.SHOCKED, 0.5f)
            b.show(Face.SHOCKED, 0.5f)
            events.add(EventType.BUMP, a.id)
        }
    }

    /** Whoever drives into the other does the shoving. The other one is pushed away much harder. */
    private fun shove(a: Kart, b: Kart, nx: Float, nz: Float) {
        // Only what differs between the two counts, not the speed they share along the road.
        val roadX = track.dirX[a.sample]
        val roadZ = track.dirZ[a.sample]
        val shared = minOf(alongRoad(a, roadX, roadZ), alongRoad(b, roadX, roadZ))
        val aIn = speedInto(a, nx, nz, roadX, roadZ, shared)
        val bIn = speedInto(b, -nx, -nz, roadX, roadZ, shared)
        val attacker = if (aIn >= bIn) a else b
        val victim = if (attacker === a) b else a
        val towards = if (attacker === a) 1f else -1f
        var power = 3.5f + maxOf(aIn, bIn).coerceAtMost(14f) * 0.8f
        if (attacker.boosting || attacker.burst > 0f) power = power * 1.35f + 2f
        victim.pushX += nx * towards * power
        victim.pushZ += nz * towards * power
        attacker.pushX -= nx * towards * power * 0.3f
        attacker.pushZ -= nz * towards * power * 0.3f
        if (power < KartRules.HARD_SHOVE) return
        victim.slippery = 0.5f
        victim.shoved = KartRules.SHOVE_MEMORY
        victim.shovedBy = attacker.id
    }

    private fun alongRoad(kart: Kart, roadX: Float, roadZ: Float): Float =
        kart.speed * (sin(kart.motionYaw) * roadX + cos(kart.motionYaw) * roadZ)

    /** How fast a kart drives in the direction [nx], [nz], where its rival is. Driving away counts as 0. */
    private fun speedInto(kart: Kart, nx: Float, nz: Float, roadX: Float, roadZ: Float, shared: Float): Float {
        val across = kart.speed * (sin(kart.motionYaw) * roadZ - cos(kart.motionYaw) * roadX)
        val sideways = across * (nx * roadZ - nz * roadX)
        val forwards = (alongRoad(kart, roadX, roadZ) - shared) * (nx * roadX + nz * roadZ)
        return maxOf(0f, sideways) + maxOf(0f, forwards)
    }

    private fun knockOutShovedKarts() {
        for (kart in karts) {
            if (!KartPhysics.isOverTheEdge(kart, track)) continue
            KartPhysics.knockOut(kart, track)
            val attacker = karts[kart.shovedBy]
            attacker.stats.knockouts++
            attacker.boostMeter = minOf(1f, attacker.boostMeter + KartRules.KNOCKOUT_METER)
            attacker.show(Face.SMUG, 1.5f)
            events.add(EventType.KNOCKOUT, attacker.id)
            events.add(EventType.OUT, kart.id)
        }
    }

    private fun distanceSquared(a: Kart, b: Kart): Float {
        val dx = a.x - b.x
        val dz = a.z - b.z
        return dx * dx + dz * dz
    }

    private fun isAhead(a: Kart, b: Kart): Boolean = when {
        a.finished && b.finished -> a.finishTime < b.finishTime
        a.finished != b.finished -> a.finished
        else -> a.travelled > b.travelled
    }

    private fun updatePlaces() {
        // Insertion sort: the order barely changes between steps, and this creates no garbage.
        for (i in 1 until order.size) {
            val kart = order[i]
            var j = i - 1
            while (j >= 0 && isAhead(kart, order[j])) {
                order[j + 1] = order[j]
                j--
            }
            order[j + 1] = kart
        }
        for (i in order.indices) {
            val kart = order[i]
            if (time > 1f && i + 1 < kart.place && kart.face == Face.HAPPY) kart.show(Face.SMUG, 1.2f)
            kart.place = i + 1
        }
    }

    companion object {
        const val STEP = 1f / 60f
        const val COUNTDOWN_SECONDS = 3f
    }
}
