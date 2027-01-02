package racing.core

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class WeaponsTest {
    private val track = Tracks.donutHills().track

    /** Two karts of which the second is [ahead] metres in front of and [left] metres beside the first. */
    private fun race(ahead: Float, left: Float): Race {
        val race = Race(track, kartCount = 2, playerIds = setOf(0, 1))
        repeat(60 * 4) { race.step() }
        KartPhysics.place(race.karts[0], track, 20f, 0f)
        KartPhysics.place(race.karts[1], track, 20f + ahead, left)
        for (kart in race.karts) KartPhysics.setSpeed(kart, 30f)
        race.events.clear()
        return race
    }

    private fun Race.types() = (0 until events.size).map { events.type(it) }

    @Test
    fun aPunchShovesTheKartBesideAndHasAWait() {
        for (side in listOf(1f, -1f)) {
            val race = race(ahead = 0f, left = 3.5f * side)
            race.inputs[0].punch = true
            race.step()
            assertEquals(side.toInt(), race.karts[0].punchSide)
            val before = track.offsetAt(race.karts[1].x, race.karts[1].z, race.karts[1].sample)
            repeat(20) { race.step() }
            val after = track.offsetAt(race.karts[1].x, race.karts[1].z, race.karts[1].sample)
            assertTrue((after - before) * side > 1f, "Moved ${after - before}")
            assertEquals(1, race.types().count { it == EventType.PUNCH }, "The punch has a wait")
        }
    }

    @Test
    fun aPunchOnTheBackCornerSwirls() {
        val race = race(ahead = 2.5f, left = 3f)
        race.inputs[0].punch = true
        race.step()
        assertTrue(race.karts[1].swirling)
    }

    @Test
    fun aPlungerHitsTheKartAheadAndIsUsedUp() {
        val race = race(ahead = 18f, left = 1.5f)
        race.karts[0].give(Item.PLUNGER)
        race.inputs[0].useItem = true
        race.step()
        race.inputs[0].useItem = false
        assertEquals(Item.NONE, race.karts[0].item)
        repeat(90) { race.step() }
        assertTrue(EventType.STUCK in race.types())
        assertEquals(1, race.karts[0].stats.weaponHits)
        assertFalse(race.weapons.plungers.any { it.active })
    }

    private fun Race.firePlunger(from: Int) {
        karts[from].giftCount = 0
        karts[from].give(Item.PLUNGER)
        inputs[from].useItem = true
        step()
        inputs[from].useItem = false
    }

    @Test
    fun aPlungerHoldsTheVictimBackAndPullsTheOther() {
        for (left in listOf(-1.5f, 0f, 1.5f)) {
            val race = race(ahead = 30f, left = left)
            val (owner, victim) = race.karts
            race.firePlunger(0)
            var steps = 0
            while (EventType.STUCK !in race.types() && steps++ < 120) race.step()
            assertTrue(victim.isPulled)
            assertEquals(0, victim.pulledBy)
            val before = victim.travelled - owner.travelled
            val speed = victim.speed
            repeat(45) { race.step() }
            assertTrue(victim.speed < speed * 0.8f, "Only from $speed to ${victim.speed}")
            assertTrue(owner.speed > KartRules.TOP_SPEED + 3f, "Pulled at ${owner.speed}")
            assertTrue(victim.travelled - owner.travelled < before - 6f)
            assertEquals(0, victim.stats.swirls)
            repeat(90) { race.step() }
            assertTrue(EventType.UNSTUCK in race.types())
            assertFalse(victim.isPulled)
            // Free again, and soon as fast as before.
            repeat(90) { race.step() }
            assertTrue(victim.speed > KartRules.TOP_SPEED * 0.85f, "Still at ${victim.speed}")
        }
    }

    @Test
    fun aPunchInTimePinsThePlungerOnTheRoadAndItsRopeStopsWhoFiredIt() {
        val race = race(ahead = 30f, left = 0f)
        val victim = race.karts[1]
        race.firePlunger(0)
        var steps = 0
        while (!race.weapons.plungerComesTo(victim) && steps++ < 200) race.step()
        assertTrue(steps in 5..199, "warned after $steps")
        // A person needs a moment to react.
        repeat(15) { race.step() }
        race.inputs[1].punch = true
        race.step()
        race.inputs[1].punch = false
        steps = 0
        while (EventType.CATCH !in race.types() && steps++ < 60) race.step()
        assertTrue(EventType.CATCH in race.types())
        val pin = race.weapons.plungers.single { it.active }
        assertTrue(pin.pinned)
        val x = pin.x
        val z = pin.z
        // Nothing happens to the one who fired while there is rope left: up to the plunger, and a little past it.
        val owner = race.karts[0]
        assertTrue(owner.speed > 25f)
        steps = 0
        while (EventType.YANK !in race.types() && steps++ < 240) {
            race.step()
            if (pin.active) assertEquals(x to z, pin.x to pin.z, "It stays where it was slammed down")
        }
        assertTrue(EventType.YANK in race.types(), "The rope never ran out")
        assertFalse(EventType.STUCK in race.types())
        // The rope took all speed away from the plunger, and whipped the kart around.
        val away = (owner.vx * (owner.x - x) + owner.vz * (owner.z - z)) / kotlin.math.sqrt((owner.x - x) * (owner.x - x) + (owner.z - z) * (owner.z - z))
        assertTrue(away < 0f, "Still leaving at $away")
        assertTrue(owner.swirling)
        assertFalse(pin.active)
        assertEquals(1, victim.stats.weaponHits)
        assertTrue(victim.speed > 25f, "The one who caught it drives on, at ${victim.speed}")
    }

    @Test
    fun aPinnedPlungerLetsGoWhenItsKartStaysAway() {
        val race = race(ahead = 30f, left = 0f)
        race.firePlunger(0)
        var steps = 0
        while (!race.weapons.plungerComesTo(race.karts[1]) && steps++ < 200) race.step()
        repeat(15) { race.step() }
        race.inputs[1].punch = true
        race.step()
        race.inputs[1].punch = false
        while (race.weapons.plungers.none { it.pinned } && steps++ < 400) race.step()
        // The one who fired stops short of it.
        KartPhysics.setSpeed(race.karts[0], 0f)
        race.inputs[0].set(0f, boost = false, honk = false)
        repeat((Weapons.PIN_SECONDS * 60).toInt() + 5) {
            KartPhysics.setSpeed(race.karts[0], 0f)
            race.step()
        }
        assertFalse(race.weapons.plungers.any { it.active })
        assertFalse(EventType.YANK in race.types())
    }

    @Test
    fun aToiletMakesTheKartBehindWetOnce() {
        val race = race(ahead = 14f, left = 0f)
        race.karts[1].give(Item.TOILET)
        race.inputs[1].useItem = true
        race.step()
        race.inputs[1].useItem = false
        val victim = race.karts[0]
        var wet = 0
        var sliding = 0
        repeat(240) {
            race.step()
            if (victim.wetness > 0f) wet++
            if (victim.sliding) sliding++
        }
        assertTrue(wet in 115..125, "Wet for $wet steps")
        assertTrue(sliding in 65..80, "Slid for $sliding steps")
        assertEquals(1, race.types().count { it == EventType.SPLASH })
        assertEquals(0, victim.stats.swirls)
        assertEquals(1, race.karts[1].stats.weaponHits)
        assertFalse(race.weapons.toilets.any { it.active })
    }

    @Test
    fun aToiletStaysOnTheRoad() {
        val race = race(ahead = -30f, left = 4f)
        val kart = race.karts[0]
        kart.give(Item.TOILET)
        race.inputs[0].useItem = true
        race.step()
        race.inputs[0].useItem = false
        val toilet = race.weapons.toilets.first { it.active }
        // Nobody else comes past it.
        KartPhysics.place(race.karts[1], track, 120f, 0f)
        val start = track.offsetAt(toilet.x, toilet.z, toilet.sample)
        var walked = 0f
        repeat(60 * 15) {
            race.step()
            val offset = track.offsetAt(toilet.x, toilet.z, toilet.sample)
            walked = maxOf(walked, abs(offset - start))
            assertTrue(abs(offset) < track.halfWidth * 0.8f)
        }
        assertTrue(walked > 3f, "Walked only $walked")
    }

    @Test
    fun aGiftBubbleGivesTheGiftItShowsAndComesBack() {
        val race = race(ahead = -10f, left = 0f)
        val kart = race.karts[0]
        val box = race.weapons.boxes.first { !it.isInTheAir }
        val shown = box.item
        assertTrue(shown != Item.NONE)
        kart.sample = track.nearest(box.x, box.z, -1)
        kart.x = box.x
        kart.z = box.z
        race.step()
        assertEquals(shown, kart.item)
        assertEquals(1, kart.giftCount)
        assertFalse(box.isThere)
        repeat(60 * 7) { race.step() }
        assertTrue(box.isThere)
        assertTrue(box.item != Item.NONE)
    }

    @Test
    fun everyGiftIsKeptUntilItIsUsed() {
        val race = race(ahead = -10f, left = 0f)
        val kart = race.karts[0]
        val taken = mutableListOf<Item>()
        for (box in race.weapons.boxes.filter { !it.isInTheAir }.take(5)) {
            taken += box.item
            kart.sample = track.nearest(box.x, box.z, -1)
            kart.x = box.x
            kart.z = box.z
            race.weapons.step(Race.STEP)
        }
        assertEquals(5, kart.giftCount)
        assertEquals(taken, List(5) { kart.gift(it) })
        // Any of them can be used, not only the oldest.
        kart.gifts[3] = Item.BUBBLE.ordinal
        race.inputs[0].useSlot = 3
        race.weapons.step(Race.STEP)
        assertEquals(4, kart.giftCount)
        assertTrue(kart.bubble > 0f)
        assertEquals(taken.filterIndexed { i, _ -> i != 3 }, List(4) { kart.gift(it) })
    }

    @Test
    fun bubblesFloatOverTheRoadAndHangBehindRamps() {
        val race = Race(track)
        val boxes = race.weapons.boxes
        assertTrue(boxes.size >= 20, "Only ${boxes.size}")
        val onRoad = boxes.filter { !it.isInTheAir && !it.isStray }
        assertTrue(onRoad.size >= 10, "Only ${onRoad.size} over the road")
        // Nothing beside the road hides them, and they are not all in one lane.
        for (box in onRoad) assertTrue(abs(track.offsetAt(box.x, box.z, box.sample)) < track.halfWidth - 2f, "Off the road")
        assertTrue(onRoad.any { track.offsetAt(it.x, it.z, it.sample) > 2f } && onRoad.any { track.offsetAt(it.x, it.z, it.sample) < -2f } && onRoad.any { abs(track.offsetAt(it.x, it.z, it.sample)) < 1f })
        for (box in boxes) {
            assertTrue(abs(track.offsetAt(box.x, box.z, box.sample)) < track.limit(box.sample) - 1f, "Behind the wall")
            assertFalse(track.isLoop(box.sample))
        }
        assertEquals(6, boxes.count { it.isInTheAir })
    }

    @Test
    fun strayDogsWaitBesideTheRoadAndAreInNoBubble() {
        val race = race(ahead = -10f, left = 0f)
        val strays = race.weapons.boxes.filter { it.isStray }
        assertTrue(strays.size in 3..8, "${strays.size} stray dogs")
        for (box in race.weapons.boxes) assertEquals(box.isStray, box.item == Item.DOG)
        val kart = race.karts[0]
        val stray = strays.first()
        assertTrue(abs(track.offsetAt(stray.x, stray.z, stray.sample)) > track.halfWidth * 0.7f)
        kart.sample = stray.sample
        kart.x = stray.x
        kart.z = stray.z
        race.weapons.step(Race.STEP)
        assertEquals(Item.DOG, kart.item)
        assertFalse(stray.isThere)
        KartPhysics.place(kart, track, 20f, 0f)
        repeat(60 * 13) { race.weapons.step(Race.STEP) }
        assertTrue(stray.isThere, "Another stray comes")
        assertEquals(Item.DOG, stray.item)
    }

    @Test
    fun aJumpOffARampReachesTheLowBubbleAndABoostedOneTheHighOne() {
        for (boost in listOf(false, true)) {
            val race = Race(track, kartCount = 1, playerIds = setOf(0))
            repeat(60 * 4) { race.step() }
            val kart = race.karts[0]
            val air = race.weapons.boxes.filter { it.isInTheAir }.sortedBy { track.wrap(it.sample - track.indexAt(60f)) }.take(2)
            KartPhysics.place(kart, track, 50f, 0f)
            KartPhysics.setSpeed(kart, if (boost) 50f else 36f)
            kart.boostMeter = 1f
            repeat(130) {
                race.inputs[0].set(0f, boost = boost, honk = false)
                race.step()
            }
            // A boost is good for both, and nobody gets the high one without.
            assertEquals(if (boost) 2 else 1, kart.giftCount, "boost $boost")
            assertFalse(air[0].isThere)
        }
    }

    @Test
    fun aQuickPunchTapIsNeverLost() {
        val session = RaceSession(Race(track, kartCount = 1))
        while (session.race.phase == Phase.COUNTDOWN) session.advance(0.1f)
        session.race.events.clear()
        session.setPlayerInput(0, 0f, boost = false, punch = true)
        session.advance(0.001f)
        session.setPlayerInput(0, 0f, boost = false)
        session.advance(0.02f)
        assertEquals(1, session.race.types().count { it == EventType.PUNCH })
    }
}
