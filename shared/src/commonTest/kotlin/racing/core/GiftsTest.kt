package racing.core

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class GiftsTest {
    private val track = Tracks.donutHills().track

    /** Two players, of which the second is [ahead] metres in front of and [left] metres beside the first, on a straight. */
    private fun race(ahead: Float, left: Float = 0f, at: Float = START, players: Set<Int> = setOf(0, 1)): Race {
        val race = Race(track, kartCount = 2, playerIds = players)
        repeat(60 * 4) { race.step() }
        KartPhysics.place(race.karts[0], track, at, 0f)
        KartPhysics.place(race.karts[1], track, at + ahead, left)
        for (kart in race.karts) {
            KartPhysics.setSpeed(kart, 30f)
            kart.giftCount = 0
        }
        race.step()
        race.events.clear()
        return race
    }

    private fun Race.types() = (0 until events.size).map { events.type(it) }

    private fun Race.use(kart: Int, item: Item) {
        karts[kart].giftCount = 0
        karts[kart].give(item)
        inputs[kart].useSlot = 0
        step()
        inputs[kart].useSlot = -1
    }

    private fun Race.run(steps: Int, each: () -> Unit = {}) = repeat(steps) {
        step()
        each()
    }

    @Test
    fun aPogoSpringThrowsTheKartUp() {
        val race = race(ahead = -60f)
        val kart = race.karts[0]
        race.use(0, Item.POGO)
        var highest = 0f
        race.run(90) { highest = maxOf(highest, kart.height) }
        assertTrue(highest in 2.5f..5f, "Jumped $highest")
        assertTrue(kart.height < 0.1f, "Still in the air")
        assertEquals(0, kart.giftCount)
    }

    @Test
    fun anUmbrellaMakesAJumpLast() {
        fun airSeconds(umbrella: Boolean): Float {
            val race = race(ahead = -60f, at = START - 25f)
            val kart = race.karts[0]
            race.use(0, Item.POGO)
            if (umbrella) race.use(0, Item.UMBRELLA)
            var steps = 0
            race.run(200) { if (kart.height > 0.2f) steps++ }
            return steps * Race.STEP
        }
        val plain = airSeconds(false)
        val gliding = airSeconds(true)
        assertTrue(gliding > plain * 1.5f, "$gliding s against $plain s")
    }

    @Test
    fun aRocketIsFastAndHardToSteer() {
        val race = race(ahead = -80f, at = START - 25f)
        val kart = race.karts[0]
        race.use(0, Item.ROCKET)
        var fastest = 0f
        var steered = 0f
        race.run(120) {
            race.inputs[0].set(1f, boost = false, honk = false)
            fastest = maxOf(fastest, kart.speed)
            steered = maxOf(steered, abs(kart.steer))
        }
        assertTrue(fastest > KartRules.TOP_SPEED + 18f, "Only $fastest")
        assertTrue(steered < 0.4f, "Steered $steered")
        race.run(120)
        assertEquals(0f, kart.rocket)
    }

    @Test
    fun anAnvilFlattensTheLeader() {
        val race = race(ahead = 30f, at = START - 20f)
        val leader = race.karts[1]
        race.use(0, Item.ANVIL)
        assertEquals(1, race.gifts.anvils.single { it.active }.target)
        race.run(50)
        assertEquals(0f, leader.flat, "It takes a moment to fall")
        race.run(30)
        assertTrue(leader.flat > 0f, "It missed")
        assertTrue(EventType.ANVIL_HIT in race.types())
        assertTrue(leader.speed < 24f, "Still at ${leader.speed}")
        race.run(60 * 4)
        assertEquals(0f, leader.flat)
        assertFalse(race.gifts.anvils.any { it.active })
    }

    @Test
    fun aQuickSwerveDodgesTheAnvil() {
        val race = race(ahead = 30f, at = START - 20f)
        val leader = race.karts[1]
        race.use(0, Item.ANVIL)
        race.run(80) { race.inputs[1].set(if (race.gifts.anvils.first().age > 0.55f) 1f else 0f, boost = true, honk = false) }
        assertEquals(0f, leader.flat)
        assertFalse(EventType.ANVIL_HIT in race.types())
    }

    @Test
    fun theLeaderDropsTheAnvilOnTheOneBehind() {
        val race = race(ahead = -40f)
        race.use(0, Item.ANVIL)
        assertEquals(1, race.gifts.anvils.single { it.active }.target)
    }

    @Test
    fun aRainCloudMakesTheRoadOfTheKartAheadSlippery() {
        val race = race(ahead = 30f)
        race.use(0, Item.CLOUD)
        val wet = race.karts[1]
        assertTrue(wet.rained > 0f)
        assertEquals(0f, race.karts[0].rained)
        race.run(60)
        assertTrue(wet.slippery > 0f)
        race.run(60 * 6)
        assertEquals(0f, wet.slippery)
    }

    @Test
    fun aTrampolineThrowsWhoeverDrivesOverIt() {
        val race = race(ahead = -25f)
        val behind = race.karts[1]
        race.use(0, Item.TRAMPOLINE)
        val trampoline = race.gifts.trampolines.single { it.active }
        var highest = 0f
        race.run(150) { highest = maxOf(highest, behind.height) }
        assertTrue(EventType.BOUNCED in race.types())
        assertTrue(highest > 3f, "Only $highest high")
        assertTrue(trampoline.active, "It stays for the next one")
        assertEquals(0f, race.karts[0].height, "The one who dropped it drove on")
    }

    @Test
    fun aSoapBubbleTakesOneHit() {
        val race = race(ahead = 18f, left = 1f)
        val victim = race.karts[1]
        race.use(1, Item.BUBBLE)
        assertTrue(victim.bubble > 0f)
        race.use(0, Item.PLUNGER)
        race.run(90)
        assertTrue(EventType.BUBBLE_POP in race.types())
        assertFalse(EventType.STUCK in race.types())
        assertEquals(0f, victim.bubble)
        // The next one gets through.
        KartPhysics.place(race.karts[0], track, START, 0f)
        KartPhysics.place(victim, track, START + 18f, 1f)
        for (kart in race.karts) KartPhysics.setSpeed(kart, 30f)
        race.run(100)
        race.use(0, Item.PLUNGER)
        race.run(90)
        assertTrue(EventType.STUCK in race.types())
    }

    @Test
    fun aSoapBubbleThrowsBackWhoeverDrivesIntoIt() {
        fun closest(bubble: Boolean): Float {
            val race = race(ahead = 0f, left = 5f)
            val own = race.karts[0]
            val other = race.karts[1]
            if (bubble) race.use(0, Item.BUBBLE)
            var closest = 9f
            race.run(50) {
                race.inputs[1].set(0.6f, boost = false, honk = false)
                closest = minOf(closest, kotlin.math.hypot(own.x - other.x, own.z - other.z))
            }
            if (bubble) assertTrue(own.bubble > 0f, "A bump does not pop it")
            return closest
        }
        val plain = closest(false)
        val bouncy = closest(true)
        assertTrue(bouncy > plain + 0.4f && bouncy > 2.9f, "As close as $bouncy with a bubble, $plain without")
    }

    @Test
    fun aTubaBlowsEverybodyCloseAside() {
        val race = race(ahead = 2f, left = 4f)
        val other = race.karts[1]
        val before = track.offsetAt(other.x, other.z, other.sample)
        race.use(0, Item.TUBA)
        race.run(30)
        val after = track.offsetAt(other.x, other.z, other.sample)
        assertTrue(after - before > 2.5f, "Moved ${after - before}")
        assertTrue(race.karts[0].tuba > 0f)
    }

    @Test
    fun hypnosisGlassesMirrorTheSteeringOfTheKartAhead() {
        val race = race(ahead = 30f)
        val victim = race.karts[1]
        race.use(0, Item.GLASSES)
        race.run(45) { race.inputs[1].set(1f, boost = false, honk = false) }
        assertTrue(victim.steer < -0.5f, "Steers ${victim.steer}")
        race.run(150) { race.inputs[1].set(1f, boost = false, honk = false) }
        assertTrue(victim.steer > 0.5f, "Steers ${victim.steer} afterwards")
    }

    @Test
    fun aRemoteControlSteersTheKartAhead() {
        val race = race(ahead = 30f)
        val toy = race.karts[1]
        val own = race.karts[0]
        race.use(0, Item.REMOTE)
        assertEquals(1, own.steers)
        val before = track.offsetAt(toy.x, toy.z, toy.sample)
        val ownBefore = track.offsetAt(own.x, own.z, own.sample)
        race.run(100) {
            race.inputs[0].set(-1f, boost = false, honk = false)
            race.inputs[1].set(1f, boost = false, honk = false)
        }
        // Left for the one with the remote is left for the toy, whatever its own driver does.
        assertTrue(track.offsetAt(toy.x, toy.z, toy.sample) > before + 3f, "The toy went to ${track.offsetAt(toy.x, toy.z, toy.sample)}")
        // And the own kart found its way meanwhile.
        assertTrue(abs(track.offsetAt(own.x, own.z, own.sample) - ownBefore) < track.halfWidth, "Own kart went to ${track.offsetAt(own.x, own.z, own.sample)}")
        race.run(120)
        assertEquals(0f, toy.remote)
    }

    @Test
    fun aFishingRodTakesAGiftFromTheKartAhead() {
        val race = race(ahead = 30f)
        race.karts[1].give(Item.ANVIL)
        race.use(0, Item.ROD)
        assertEquals(0, race.karts[1].giftCount)
        assertEquals(Item.ANVIL, race.karts[0].item)
        assertEquals(1, race.karts[0].giftCount)
        assertTrue(EventType.HOOKED in race.types())
    }

    @Test
    fun aGiftWithNobodyToUseItOnIsKept() {
        val race = race(ahead = 30f)
        race.use(0, Item.ROD)
        assertEquals(Item.ROD, race.karts[0].item, "Nobody has a gift to fish for")
        assertTrue(EventType.NO_TARGET in race.types())
        // It goes behind the others, so that it does not keep the big button for itself.
        race.karts[0].give(Item.POGO)
        race.events.clear()
        race.inputs[0].useSlot = 0
        race.step()
        race.inputs[0].useSlot = -1
        assertEquals(Item.POGO, race.karts[0].gift(0))
        assertEquals(Item.ROD, race.karts[0].gift(1))
    }

    @Test
    fun aLovePotionKeepsTheRivalBehind() {
        val race = race(ahead = 25f, at = 300f, players = emptySet())
        val inLove = race.karts[1]
        val dear = race.karts[0]
        inLove.topSpeed = KartRules.TOP_SPEED * 1.05f
        // This is about love alone: no fight when the two are side by side.
        for (kart in race.karts) kart.fightRest = 60f
        // Computer drivers decide for themselves when to use a gift, so this one is used for them.
        assertTrue(race.gifts.use(dear, Item.POTION))
        assertEquals(0, inLove.loves)
        var passed = false
        var ledAfterwards = 0
        race.run(60 * 5) {
            if (dear.travelled > inLove.travelled) passed = true
            if (passed && inLove.travelled > dear.travelled + 6f) ledAfterwards++
        }
        assertTrue(passed, "The one in love never let the other one by")
        assertEquals(0, ledAfterwards, "It overtook again while in love")
        race.run(60 * 2)
        assertEquals(0f, inLove.love)
    }

    @Test
    fun aJackInTheBoxPunchesWhoeverTakesIt() {
        val race = race(ahead = -25f)
        val behind = race.karts[1]
        race.use(0, Item.JACK)
        val jack = race.gifts.jacks.single { it.active }
        assertTrue(jack.shows != Item.NONE)
        race.run(120)
        assertTrue(EventType.JACK in race.types())
        assertTrue(behind.stats.swirls > 0)
        assertEquals(0, behind.giftCount, "It is no gift")
        assertFalse(jack.active)
        assertEquals(1, race.karts[0].stats.weaponHits)
    }

    @Test
    fun aTornadoSpinsEverybodyClose() {
        val race = race(ahead = 6f, left = 3f)
        race.use(0, Item.TORNADO)
        assertTrue(race.karts[1].swirling)
        assertFalse(race.karts[0].swirling)
    }

    @Test
    fun aDogHugsTheDriverAheadWhoIsSlowAndCanHardlySteer() {
        val race = race(ahead = 30f, at = START - 25f)
        val own = race.karts[0]
        val victim = race.karts[1]
        race.use(0, Item.DOG)
        assertEquals(DogStage.CHASING, own.dogStage)
        race.run(30)
        assertEquals(0f, victim.licked, "The dog needs a moment to get there")
        race.run(25)
        assertEquals(DogStage.HUGGING, own.dogStage)
        assertTrue(victim.licked > 0f)
        var steered = 0f
        var slowest = 99f
        race.run(100) {
            race.inputs[1].set(1f, boost = false, honk = false)
            steered = maxOf(steered, victim.steer)
            slowest = minOf(slowest, victim.speed)
        }
        assertTrue(steered < 0.75f, "Steered $steered")
        assertTrue(slowest < KartRules.TOP_SPEED * 0.75f, "Never slower than $slowest")
        race.run(70)
        assertEquals(0f, victim.licked, "Pushed off after a while")
        assertEquals(DogStage.HOME, own.dogStage, "And home again")
        assertTrue(EventType.DOG_HOME in race.types())
    }

    @Test
    fun aHonkScaresTheDogOff() {
        val race = race(ahead = 30f, at = START - 25f)
        race.use(0, Item.DOG)
        race.run(60)
        assertTrue(race.karts[1].licked > 0f)
        race.inputs[1].set(0f, boost = false, honk = true)
        race.run(2)
        assertEquals(0f, race.karts[1].licked)
        assertEquals(DogStage.RETURNING, race.karts[0].dogStage)
    }

    @Test
    fun computerDriversFetchAndUseGifts() {
        val race = Race(track, kartCount = 8, playerIds = emptySet(), seed = 3)
        var most = 0
        val used = mutableSetOf<EventType>()
        var steps = 0
        while (race.phase != Phase.FINISHED && steps++ < 60 * 400) {
            race.step()
            most = maxOf(most, race.karts.maxOf { it.giftCount })
            for (i in 0 until race.events.size) used += race.events.type(i)
            race.events.clear()
        }
        assertEquals(Phase.FINISHED, race.phase, "Nobody finished")
        val gifts = race.karts.sumOf { it.stats.gifts }
        println("Gifts used in a race: $gifts, most held at once $most, kinds of events ${used.size}")
        assertTrue(gifts in 25..400, "$gifts gifts used")
        val kinds = listOf(EventType.POGO, EventType.ROCKET, EventType.ANVIL_HIT, EventType.RAINED, EventType.BOUNCED, EventType.TUBA, EventType.HYPNOTISED, EventType.REMOTE, EventType.IN_LOVE, EventType.TORNADO)
        assertTrue(kinds.count { it in used } >= 7, "Only ${kinds.filter { it in used }} happened")
    }

    private companion object {
        /** The only straight of the track without a ramp. It is 80 metres long, then comes a loop. */
        const val START = 775f
    }
}
