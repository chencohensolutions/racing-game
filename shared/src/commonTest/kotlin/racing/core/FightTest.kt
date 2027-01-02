package racing.core

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class FightTest {
    private val track = Tracks.donutHills().track

    /** Two karts with people in them, level in the middle of a straight road, [gap] metres between their middles. */
    private fun sideBySide(gap: Float, speed: Float = 26f): Race {
        val race = Race(track, kartCount = 2, playerIds = setOf(0, 1))
        repeat(60 * 6) { race.step() }
        KartPhysics.place(race.karts[0], track, 30f, gap / 2)
        KartPhysics.place(race.karts[1], track, 30f, -gap / 2)
        for (kart in race.karts) KartPhysics.setSpeed(kart, speed)
        race.events.clear()
        return race
    }

    private fun count(race: Race, type: EventType): Int = (0 until race.events.size).count { race.events.type(it) == type }

    @Test
    fun driversSideBySideStartToFight() {
        val race = sideBySide(gap = 2.6f)
        race.step()
        val (a, b) = race.karts
        assertTrue(a.fighting && b.fighting, "They should fight")
        assertEquals(1, a.fightWith)
        assertEquals(0, b.fightWith)
        assertEquals(-a.fightSide, b.fightSide, "Each has the other on the opposite side")
        assertEquals(2, count(race, EventType.FIGHT_START))
    }

    @Test
    fun kartsFarApartLeaveEachOtherAlone() {
        val race = sideBySide(gap = 5f)
        repeat(30) { race.step() }
        assertFalse(race.karts[0].fighting || race.karts[1].fighting)
    }

    @Test
    fun nobodySteersInAFight() {
        val race = sideBySide(gap = 2.6f)
        race.step()
        repeat(40) {
            race.inputs[0].set(1f, boost = true, honk = false)
            race.step()
        }
        val kart = race.karts[0]
        assertTrue(kart.fighting)
        assertTrue(abs(kart.steer) < 0.05f, "The wheel is let go, but it is at ${kart.steer}")
        assertFalse(kart.boosting, "Hands are too busy to boost")
    }

    @Test
    fun moreSlapsWinAndTheLoserIsShovedAway() {
        val race = sideBySide(gap = 2.6f)
        race.step()
        val (a, b) = race.karts
        var steps = 0
        while (a.fighting && steps++ < 200) {
            // The first driver slaps four times as often.
            race.inputs[0].punch = steps % 6 == 0
            race.inputs[1].punch = steps % 24 == 0
            race.step()
        }
        assertTrue(abs(steps - (Fights.SECONDS / Race.STEP).toInt()) <= 2, "The fight took $steps steps")
        assertEquals(1, count(race, EventType.FIGHT_WON))
        assertEquals(1, a.stats.fightsWon)
        assertEquals(0, b.stats.fightsWon)
        assertEquals(Face.DIZZY, b.face)
        // The loser was on the right of the winner, and goes further right. Left of a kart is +x turned by its yaw.
        val leftwards = b.vx * kotlin.math.cos(a.yaw) - b.vz * kotlin.math.sin(a.yaw)
        assertTrue(leftwards < -5f, "The loser moves sideways at $leftwards")
        assertFalse(b.isOut, "In the middle of the road a shove only pushes")
        repeat(30) { race.step() }
        assertFalse(a.fighting || b.fighting, "Hands need a rest before the next fight")
    }

    @Test
    fun aFightThatIsTornApartHasNoWinner() {
        val race = sideBySide(gap = 2.6f)
        race.step()
        val (a, b) = race.karts
        KartPhysics.place(b, track, 60f, 0f)
        race.step()
        assertFalse(a.fighting || b.fighting)
        assertEquals(0, a.stats.fightsWon + b.stats.fightsWon)
    }

    @Test
    fun fightsHappenInARaceButDoNotTakeItOver() {
        var fights = 0
        var seconds = 0f
        for (seed in 1..3) {
            val race = Race(track, seed = seed, playerIds = emptySet())
            var steps = (300f / Race.STEP).toInt()
            while (race.phase != Phase.FINISHED && steps-- > 0) {
                race.step()
                race.events.clear()
            }
            fights += race.karts.sumOf { it.stats.fights } / 2
            seconds += race.karts.maxOf { it.finishTime }
        }
        println("Fights in 3 races: $fights, in $seconds s")
        assertTrue(fights in 6..150, "$fights fights in 3 races")
    }
}
