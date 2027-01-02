package racing.core

import kotlin.math.abs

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
    playerIds: Set<Int> = setOf(0),
) {
    val karts: List<Kart> = List(kartCount) { Kart(it) }
    val inputs: List<KartInput> = List(kartCount) { KartInput() }
    val events = RaceEvents()
    val weapons = Weapons(this, seed)
    val gifts = Gifts(this, seed)
    val signs = Signs(this)
    private val fights = Fights(this, seed)

    var phase = Phase.COUNTDOWN; private set

    /** Seconds since GO. */
    var time = 0f; private set

    /** Seconds until GO. */
    var countdown = COUNTDOWN_SECONDS; private set

    /** Karts with a person behind the wheel. The computer drives the others, and takes over when somebody leaves. */
    private val players = BooleanArray(kartCount) { it in playerIds }

    private val drivers = List(kartCount) { ComputerDriver(karts[it], seed * 31 + it * 977 + 1) }
    private val contact = Contact()
    private val order = karts.toTypedArray()

    init {
        require(playerIds.all { it in 0 until kartCount }) { "A player has no kart" }
        val random = GameRandom(seed)
        for (kart in karts) {
            // The player starts at the back, where overtaking is most fun.
            val slot = kartCount - 1 - kart.id
            val side = if (slot % 2 == 0) 1f else -1f
            KartPhysics.place(kart, track, -4f - slot * 3.2f, side * track.halfWidth * 0.38f)
            if (!players[kart.id]) kart.topSpeed = KartRules.TOP_SPEED * (0.9f + random.next() * 0.09f)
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
            if (!players[k] || kart.finished) drivers[k].drive(this, input, dt)
            gifts.control(kart, input, drivers[k], byComputer = !players[k] || kart.finished, dt)
            fights.control(kart, input, byComputer = !players[k] || kart.finished, dt)
            if (!players[k]) kart.catchUp = 1f + ((order[0].travelled - kart.travelled) / 1600f).coerceIn(0f, 0.04f)
            if (input.honk && !kart.isOut) honk(kart)
            val lapBefore = lapOf(kart)
            val bonus = 1f + 0.12f * (kart.place - 1)
            KartPhysics.step(kart, input, track, dt, bonus, events)
            if (track.town != null && kart.lostFor > KartRules.LOST_LONGEST && (!players[k] || kart.finished || isFarAway(kart))) takeBack(kart)
            if (!kart.finished) {
                if (kart.travelled >= track.length * laps) finish(kart)
                else if (lapOf(kart) > lapBefore) events.add(EventType.LAP, k)
            }
        }
        separateKarts()
        fights.step(dt)
        weapons.step(dt)
        gifts.step(dt)
        signs.step(dt)
        knockOutShovedKarts()
        updatePlaces()
        if (phase == Phase.RACING && players.any { it } && playersFinished()) phase = Phase.FINISHED
        if (phase == Phase.RACING && allFinished()) phase = Phase.FINISHED
    }

    /** On open streets: puts a lost kart back on the lap. */
    fun takeBack(kart: Kart) {
        if (track.town != null && phase != Phase.COUNTDOWN && !kart.isOut) TownDriving.takeBack(kart, track)
    }

    private fun isFarAway(kart: Kart) = TownDriving.isTooFar(kart, track)

    internal fun someoneNear(kart: Kart): Boolean {
        for (other in karts) if (other !== kart && distanceSquared(kart, other) < 49f) return true
        return false
    }

    fun isPlayer(kart: Int): Boolean = players[kart]

    /** Hands a kart to a person, or back to the computer. */
    internal fun setPlayer(kart: Int, isPlayer: Boolean) {
        players[kart] = isPlayer
        karts[kart].catchUp = 1f
    }

    /** Writes or reads everything that changes during a race. */
    internal fun sync(s: StateStream) {
        phase = Phase.entries[s.byte(phase.ordinal)]
        time = s.float(time)
        countdown = s.float(countdown)
        for (i in karts.indices) {
            players[i] = s.flag(players[i])
            karts[i].sync(s)
            inputs[i].sync(s)
            drivers[i].sync(s)
        }
        weapons.sync(s)
        fights.sync(s)
        gifts.sync(s)
        signs.sync(s)
        for (i in order.indices) order[i] = karts[s.byte(order[i].id)]
    }

    private fun playersFinished(): Boolean {
        for (id in players.indices) if (players[id] && !karts[id].finished) return false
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
        // A honk scares a dog off.
        kart.licked = 0f
        kart.stats.honks++
        events.add(EventType.HONK, kart.id)
        for (other in karts) {
            if (other === kart || other.isOut || distanceSquared(kart, other) > KartRules.HONK_RANGE * KartRules.HONK_RANGE) continue
            if (other.height <= 0f) other.riseSpeed = 5.5f
            other.slippery = 0.6f
            other.show(Face.SHOCKED, 1f)
            events.add(EventType.HONKED_AT, other.id)
        }
    }

    private fun separateKarts() {
        for (i in karts.indices) for (j in i + 1 until karts.size) {
            val a = karts[i]
            val b = karts[j]
            if (a.isOut || b.isOut || a.safe > 0f || b.safe > 0f) continue
            if (distanceSquared(a, b) > 18f || abs(a.height - b.height) > 1f) continue
            if (!Collision.find(a, b, contact)) continue
            val swirlsBefore = a.stats.swirls + b.stats.swirls
            val impact = Collision.resolve(a, b, contact)
            if (impact < 1.5f) continue
            a.stats.bumps++
            b.stats.bumps++
            if (!a.swirling) a.show(Face.SHOCKED, 0.5f)
            if (!b.swirling) b.show(Face.SHOCKED, 0.5f)
            events.add(EventType.BUMP, a.id)
            events.add(EventType.BUMP, b.id)
            if (a.stats.swirls + b.stats.swirls == swirlsBefore) continue
            if (a.swirling) events.add(EventType.SWIRL, a.id)
            if (b.swirling) events.add(EventType.SWIRL, b.id)
        }
    }

    private fun knockOutShovedKarts() {
        for (kart in karts) {
            if (KartPhysics.isOverTheEdge(kart, track) && Tumble.trip(kart)) OffRoadRescue.start(kart)
            // Only a kart that really falls over is out.
            if (kart.outStage != OutStage.FLYING || kart.tipped || abs(kart.roll) < TIPPED) continue
            kart.tipped = true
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
        private const val TIPPED = 1.2f
    }
}
