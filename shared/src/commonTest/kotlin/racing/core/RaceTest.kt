package racing.core

import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RaceTest {
    private val track = Tracks.donutHills().track

    private fun run(race: Race, maxSeconds: Float = 200f, each: (Race) -> Unit = {}) {
        var steps = (maxSeconds / Race.STEP).toInt()
        while (race.phase != Phase.FINISHED && steps-- > 0) {
            race.step()
            race.events.clear()
            each(race)
        }
    }

    @Test
    fun computerDriversFinishInAboutNinetySeconds() {
        val race = Race(track, seed = 3, playerIds = emptySet())
        run(race)
        assertEquals(Phase.FINISHED, race.phase)
        val times = race.karts.map { it.finishTime }
        assertTrue(times.min() > 75f, "Too fast: $times")
        assertTrue(times.max() < 110f, "Too slow: $times")
    }

    @Test
    fun raceStaysClose() {
        val race = Race(track, seed = 5, playerIds = emptySet())
        run(race)
        val times = race.karts.map { it.finishTime }.sorted()
        assertTrue(times.last() - times.first() < 15f, "Spread out: $times")
    }

    @Test
    fun kartsNeverLeaveTheRoad() {
        val race = Race(track, seed = 9, playerIds = emptySet())
        run(race) {
            for (kart in it.karts) {
                val i = track.nearest(kart.x, kart.z, -1)
                val offset = abs(track.offsetAt(kart.x, kart.z, i))
                assertTrue(offset < track.halfWidth + KartRules.RADIUS, "Kart ${kart.id} is $offset m from the centre")
            }
        }
    }

    @Test
    fun aKartThatNeverSteersStillMovesAndNeverStops() {
        val race = Race(track, kartCount = 1, seed = 1)
        repeat(60 * 30) { race.step() }
        val kart = race.karts[0]
        assertTrue(kart.speed > 5f, "Stuck at speed ${kart.speed}")
        assertTrue(kart.stats.wallHits > 0)
        assertTrue(kart.travelled > 100f, "Only drove ${kart.travelled} m")
    }

    @Test
    fun nobodyMovesBeforeGo() {
        val race = Race(track)
        val x = race.karts[0].x
        repeat(60 * 2) { race.step() }
        assertEquals(Phase.COUNTDOWN, race.phase)
        assertEquals(x, race.karts[0].x)
        repeat(70) { race.step() }
        assertEquals(Phase.RACING, race.phase)
    }

    @Test
    fun sameSeedGivesTheSameRace() {
        fun result(): List<Float> = Race(track, seed = 42, playerIds = emptySet()).also { run(it) }.karts.map { it.finishTime }
        assertEquals(result(), result())
    }

    @Test
    fun everyPlaceIsTakenOnce() {
        val race = Race(track, seed = 2, playerIds = emptySet())
        run(race) { r -> assertEquals((1..8).toList(), r.karts.map { it.place }.sorted()) }
        for (p in 1..7) assertTrue(race.kartInPlace(p).finishTime <= race.kartInPlace(p + 1).finishTime)
    }

    @Test
    fun steeringRightTurnsRight() {
        val race = Race(track, kartCount = 1)
        repeat(60 * 4) { race.step() }
        val before = race.karts[0].yaw
        race.inputs[0].set(1f, boost = false, honk = false)
        repeat(20) { race.step() }
        assertTrue(wrapAngle(race.karts[0].yaw - before) < -0.1f)
    }

    @Test
    fun holdingATurnDriftsAndLettingGoGivesABurst() {
        val race = Race(track, kartCount = 1)
        repeat(60 * 5) { race.step() }
        val kart = race.karts[0]
        race.inputs[0].set(-1f, boost = false, honk = false)
        repeat(20) { race.step() }
        assertEquals(0, kart.drift, "Drift started too early")
        repeat(8) { race.step() }
        assertEquals(-1, kart.drift)
        kart.driftTime = 1f
        race.inputs[0].set(0f, boost = false, honk = false)
        race.events.clear()
        race.step()
        assertEquals(0, kart.drift)
        assertEquals(EventType.DRIFT_BURST, race.events.type(0))
    }

    @Test
    fun boostIsFasterAndRunsOut() {
        val race = Race(track, kartCount = 1)
        repeat(60 * 5) { race.step() }
        val kart = race.karts[0]
        val normal = kart.speed
        kart.boostMeter = 1f
        race.inputs[0].set(0f, boost = true, honk = false)
        repeat(40) { race.step() }
        assertTrue(kart.boosting)
        assertTrue(kart.speed > normal + 5f, "${kart.speed} against $normal")
        repeat(60 * 2) { race.step() }
        assertTrue(kart.boostMeter < KartRules.METER_TO_START)
    }

    @Test
    fun honkMakesNeighboursHopButNotTheHonker() {
        val race = Race(track, seed = 1)
        repeat(60 * 3 + 5) { race.step() }
        race.events.clear()
        race.inputs[0].set(0f, boost = false, honk = true)
        race.step()
        assertEquals(1, race.karts[0].stats.honks)
        assertEquals(0f, race.karts[0].height)
        assertTrue(race.karts[1].height > 0f)
        assertEquals(Face.SHOCKED, race.karts[1].face)
        race.step()
        assertEquals(1, race.karts[0].stats.honks, "The honk has a cooldown")
    }

    @Test
    fun lapsOnlyCountForwards() {
        val race = Race(track, kartCount = 1)
        val kart = race.karts[0]
        assertTrue(kart.travelled < 0f)
        assertEquals(1, race.lapOf(kart))
        // Facing backwards at the start must not count as a lap.
        kart.yaw = wrapAngle(kart.yaw + PI_F)
        kart.motionYaw = kart.yaw
        repeat(60 * 8) { race.step() }
        assertTrue(kart.travelled < 0f)
        assertEquals(1, race.lapOf(kart))
        assertTrue(kart.stats.backwardsSeconds > 1f)
        assertFalse(kart.finished)
    }

    @Test
    fun everyoneGetsAnAwardAndOnlyOneWins() {
        val race = Race(track, seed = 6, playerIds = emptySet())
        run(race)
        val awards = Awards.give(race)
        assertEquals(8, awards.size)
        assertEquals(Award.WINNER, awards[race.kartInPlace(1).id])
        for (award in Award.entries - Award.TRIED_HARD) assertTrue(awards.count { it == award } <= 1)
    }
}
