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
    fun aMelonHitsTheKartAheadAndIsUsedUp() {
        val race = race(ahead = 18f, left = 1.5f)
        race.karts[0].item = Item.MELON
        race.karts[0].itemUses = 1
        race.inputs[0].useItem = true
        race.step()
        race.inputs[0].useItem = false
        assertEquals(Item.NONE, race.karts[0].item)
        repeat(90) { race.step() }
        assertTrue(EventType.SPLAT in race.types())
        assertEquals(1, race.karts[0].stats.weaponHits)
        assertFalse(race.weapons.melons.any { it.active })
    }

    @Test
    fun greaseTakesTheGripForASecondButNotTheSpeed() {
        val race = race(ahead = 14f, left = 0f)
        race.karts[1].item = Item.GREASE
        race.karts[1].itemUses = 2
        race.inputs[1].useItem = true
        race.step()
        race.inputs[1].useItem = false
        val victim = race.karts[0]
        var greasy = 0
        repeat(120) {
            val before = victim.speed
            race.step()
            if (!victim.sliding) return@repeat
            greasy++
            assertTrue(victim.speed > before - 0.2f, "slowed from $before to ${victim.speed}")
        }
        assertTrue(greasy in 55..65, "$greasy steps")
        assertEquals(0, victim.stats.swirls)
        assertEquals(0, race.karts[1].stats.weaponHits - 1)
    }

    @Test
    fun aGiftBoxGivesAnItemAndComesBack() {
        val race = race(ahead = -10f, left = 0f)
        val kart = race.karts[0]
        val box = race.weapons.boxes[1]
        kart.sample = track.nearest(box.x, box.z, -1)
        kart.x = box.x
        kart.z = box.z
        race.step()
        assertTrue(kart.item != Item.NONE)
        assertEquals(kart.item.uses, kart.itemUses)
        assertFalse(box.isThere)
        repeat(60 * 5) { race.step() }
        assertTrue(box.isThere)
    }

    @Test
    fun boxesStandOnTheRoad() {
        val race = Race(track)
        assertTrue(race.weapons.boxes.size >= 24)
        for (box in race.weapons.boxes) {
            val i = track.nearest(box.x, box.z, -1)
            assertTrue(abs(track.offsetAt(box.x, box.z, i)) < track.halfWidth - 1f)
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
